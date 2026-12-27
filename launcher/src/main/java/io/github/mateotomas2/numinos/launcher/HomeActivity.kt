package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** The home screen: a clock and the pinned apps. Drag down for the search, Back or Home to return to the clock. */
class HomeActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }
    private val keyboard by lazy { getSystemService(InputMethodManager::class.java) }

    private lateinit var home: SwipeDownLayout
    private lateinit var chooseHome: View
    private lateinit var pinned: LinearLayout
    private lateinit var hint: View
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
    private val pins by lazy { Pins(prefs) }
    private var dialog: AlertDialog? = null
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
        val scroll = findViewById<ScrollView>(R.id.scroll)
        home.canSwipe = { scroll.scrollY == 0 }
        pinned = findViewById(R.id.pinned)
        hint = findViewById(R.id.hint)
        findViewById<View>(R.id.clock).setOnClickListener { openAlarms() }
        val datePattern = DateFormat.getBestDateTimePattern(resources.configuration.locales[0], "EEEEdMMMM")
        findViewById<TextClock>(R.id.date).run {
            format12Hour = datePattern
            format24Hour = datePattern
            setOnClickListener { openCalendar() }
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
        list.setOnItemLongClickListener { _, _, position, _ -> showActions(adapter.getItem(position)!!); true }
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
        dialog?.dismiss()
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
                showPinned()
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

    private fun showPinned() {
        pinned.removeAllViews()
        val groups = pins.grouped(apps.all)
        for ((category, members) in groups) {
            val title = layoutInflater.inflate(R.layout.category_title, pinned, false) as TextView
            title.text = category
            pinned.addView(title)
            for (app in members) {
                val row = layoutInflater.inflate(R.layout.pinned_row, pinned, false) as TextView
                row.text = if (app.isWork) getString(R.string.app_work, app.label) else app.label
                row.alpha = if (app.isWork && apps.isWorkPaused) 0.5f else 1f
                row.setOnClickListener { open(app) }
                row.setOnLongClickListener { showActions(app); true }
                pinned.addView(row)
            }
        }
        hint.visibility = visibleIf(groups.isEmpty())
    }

    private fun showActions(app: App) {
        val actions = mutableListOf<Pair<Int, () -> Unit>>()
        if (pins.categoryOf(app) == null) {
            actions += R.string.pin to { chooseCategory(app) }
        } else {
            actions += R.string.unpin to { pins.remove(app); showPinned() }
            actions += R.string.change_category to { chooseCategory(app) }
        }
        actions += R.string.info to { showInfo(app) }
        dialog = AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(Array(actions.size) { getString(actions[it].first) }) { _, chosen -> actions[chosen].second() }
            .show()
    }

    private fun chooseCategory(app: App) {
        val others = pins.grouped(apps.all).keys.filter { it != pins.categoryOf(app) }
        if (others.isEmpty()) return nameCategory(app)
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.category)
            .setItems((others + getString(R.string.new_category)).toTypedArray()) { _, chosen ->
                if (chosen < others.size) pin(app, others[chosen]) else nameCategory(app)
            }
            .show()
    }

    private fun nameCategory(app: App) {
        val content = layoutInflater.inflate(R.layout.category_name, null)
        val name = content.findViewById<EditText>(R.id.name)
        fun save() {
            if (name.text.isNotBlank()) pin(app, name.text.toString().trim())
        }
        val naming = AlertDialog.Builder(this)
            .setTitle(R.string.new_category)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ -> save() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        name.setOnEditorActionListener { _, _, _ -> save(); naming.dismiss(); true }
        naming.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        naming.show()
        name.requestFocus()
        dialog = naming
    }

    private fun pin(app: App, category: String) {
        val used = pins.put(app, category)
        showPinned()
        Toast.makeText(this, getString(R.string.pinned_in, used), Toast.LENGTH_SHORT).show()
    }

    private fun showInfo(app: App) {
        try {
            getSystemService(LauncherApps::class.java).startAppDetailsActivity(app.info.componentName, app.info.user, null, null)
        } catch (_: ActivityNotFoundException) {
            refreshApps()
        } catch (_: SecurityException) {
            refreshApps()
        }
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

    private fun openAlarms() = startOr(R.string.no_clock_app, Intent(AlarmClock.ACTION_SHOW_ALARMS))

    /** Opens the calendar on today. */
    private fun openCalendar() {
        val today = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
        ContentUris.appendId(today, System.currentTimeMillis())
        startOr(R.string.no_calendar_app, Intent(Intent.ACTION_VIEW, today.build()))
    }

    private fun startOr(missing: Int, intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, missing, Toast.LENGTH_SHORT).show()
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
