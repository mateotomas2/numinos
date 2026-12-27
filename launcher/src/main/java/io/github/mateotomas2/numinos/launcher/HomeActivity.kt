package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** The home screen: a clock. Drag down for the search, Back or Home to return to the clock. */
class HomeActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }
    private val keyboard by lazy { getSystemService(InputMethodManager::class.java) }

    private lateinit var home: SwipeDownLayout
    private lateinit var chooseHome: View
    private lateinit var search: View
    private lateinit var field: SearchField
    private lateinit var tabs: View
    private lateinit var personalTab: TextView
    private lateinit var workTab: TextView
    private lateinit var workPaused: View
    private lateinit var nothingFound: View
    private lateinit var list: ListView
    private lateinit var adapter: ArrayAdapter<App>

    private var apps = Apps(emptyList(), null, false)
    private var closeSearchOnStop = false

    private var onWorkTab
        get() = apps.workProfile != null && prefs.getBoolean("work_tab", false)
        set(value) = prefs.edit().putBoolean("work_tab", value).apply()

    private val profileChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshApps()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.home)
        keepClearOfSystemBars(findViewById(R.id.root))

        home = findViewById(R.id.home)
        home.onSwipeDown = ::openSearch
        findViewById<View>(R.id.clock).setOnClickListener { openAlarms() }
        val datePattern = DateFormat.getBestDateTimePattern(resources.configuration.locales[0], "EEEEdMMMM")
        findViewById<TextClock>(R.id.date).run {
            format12Hour = datePattern
            format24Hour = datePattern
        }
        chooseHome = findViewById(R.id.choose_home)
        chooseHome.setOnClickListener { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }

        search = findViewById(R.id.search)
        field = findViewById(R.id.field)
        field.onBack = ::closeSearch
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = showResults()
        })
        field.setOnEditorActionListener { _, _, _ ->
            if (field.text.isNotBlank() && adapter.count > 0) open(adapter.getItem(0)!!)
            true
        }
        tabs = findViewById(R.id.tabs)
        personalTab = findViewById(R.id.personal_tab)
        personalTab.setOnClickListener { onWorkTab = false; showResults() }
        workTab = findViewById(R.id.work_tab)
        workTab.setOnClickListener { onWorkTab = true; showResults() }
        workPaused = findViewById(R.id.work_paused)
        findViewById<View>(R.id.activate_work).setOnClickListener { activateWork() }
        nothingFound = findViewById(R.id.nothing_found)

        adapter = ArrayAdapter(this, R.layout.app_row)
        list = findViewById(R.id.apps)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> open(adapter.getItem(position)!!) }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) = Unit
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
            }
        })
    }

    override fun onStart() {
        super.onStart()
        val isHome = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        chooseHome.visibility = visibleIf(!isHome)
        registerReceiver(profileChanges, IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
        })
        refreshApps()
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(profileChanges)
        if (closeSearchOnStop) closeSearch()
    }

    /** Pressing Home arrives here, also while the search is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        closeSearch()
    }

    /** There is nothing behind the home screen, so Back never leaves it. */
    @Suppress("OVERRIDE_DEPRECATION")
    @android.annotation.SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = closeSearch()

    private fun openSearch() {
        home.visibility = View.GONE
        search.visibility = View.VISIBLE
        showResults()
        field.requestFocus()
        field.post { keyboard.showSoftInput(field, 0) }
    }

    private fun closeSearch() {
        closeSearchOnStop = false
        if (search.visibility != View.VISIBLE) return
        hideKeyboard()
        field.text.clear()
        search.visibility = View.GONE
        home.visibility = View.VISIBLE
    }

    private fun hideKeyboard() {
        keyboard.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun refreshApps() {
        thread {
            val loaded = loadApps(applicationContext)
            runOnUiThread {
                apps = loaded
                showResults(keepPosition = true)
            }
        }
    }

    private fun showResults(keepPosition: Boolean = false) {
        val isPaused = onWorkTab && apps.isWorkPaused
        val results = apps.all.filter { it.isWork == onWorkTab }.search(field.text.toString())
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(results)
        adapter.notifyDataSetChanged()
        if (!keepPosition) list.setSelection(0)

        tabs.visibility = visibleIf(apps.workProfile != null)
        personalTab.isSelected = !onWorkTab
        workTab.isSelected = onWorkTab
        workPaused.visibility = visibleIf(isPaused)
        list.visibility = visibleIf(!isPaused)
        nothingFound.visibility = visibleIf(!isPaused && results.isEmpty() && field.text.isNotBlank())
    }

    private fun open(app: App) {
        try {
            getSystemService(LauncherApps::class.java).startMainActivity(app.info.componentName, app.info.user, null, null)
            closeSearchOnStop = true // Not now, or the clock would flash before the app appears.
        } catch (_: ActivityNotFoundException) {
            refreshApps() // It was uninstalled or disabled while the list was on screen.
        } catch (_: SecurityException) {
            refreshApps()
        }
    }

    private fun openAlarms() {
        try {
            startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_clock_app, Toast.LENGTH_SHORT).show()
        }
    }

    /** Android asks for the work password if there is one, then [profileChanges] hears about it. */
    private fun activateWork() {
        try {
            getSystemService(UserManager::class.java).requestQuietModeEnabled(false, apps.workProfile ?: return)
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.only_as_home, Toast.LENGTH_LONG).show()
        }
    }

    private fun keepClearOfSystemBars(root: View) {
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                insets.run {
                    view.setPadding(systemWindowInsetLeft, systemWindowInsetTop, systemWindowInsetRight, systemWindowInsetBottom)
                    consumeSystemWindowInsets()
                }
            }
        }
    }

    private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE
}
