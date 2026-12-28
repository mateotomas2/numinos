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
import android.content.pm.ShortcutInfo
import android.os.Bundle
import android.os.UserManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.DragEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/** The home screen: a clock and the latest apps. Drag down for every app or, further, the search, and left for the pinned apps. */
class HomeActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }
    private val keyboard by lazy { getSystemService(InputMethodManager::class.java) }

    private lateinit var home: GestureLayout
    private lateinit var chooseHome: View
    private lateinit var recent: LinearLayout
    private lateinit var menu: AppCarousel
    private lateinit var browser: AppCarousel
    private lateinit var hint: View
    private lateinit var usageToday: TextView
    private lateinit var search: GestureLayout
    private lateinit var results: AppCarousel
    private lateinit var field: SearchField
    private lateinit var tabs: View
    private lateinit var personalTab: TextView
    private lateinit var workTab: TextView
    private lateinit var categoryBar: HorizontalScrollView
    private lateinit var categoryTabs: LinearLayout
    private lateinit var workPaused: View
    private lateinit var nothingFound: View
    private lateinit var listArea: View
    private lateinit var list: ListView
    private lateinit var adapter: ArrayAdapter<App>

    private var apps = Apps(emptyList(), null, false)
    private val organizer by lazy { Organizer.of(this) }
    private val recents by lazy { Recents(prefs) }
    private val usage by lazy { Usage(applicationContext) }
    private var today: Map<String, Long>? = null // Null without the permission.
    private var lastSeen = emptyMap<String, Long>()
    private var category: String? = null // The one the list is narrowed to.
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
        findViewById<View>(R.id.root).keepClearOfSystemBars()

        home = findViewById(R.id.home)
        val scroll = findViewById<ScrollView>(R.id.scroll)
        home.canSwipeDown = { scroll.scrollY == 0 }
        recent = findViewById(R.id.recent)
        hint = findViewById(R.id.hint)
        hint.visibility = visibleIf(!prefs.getBoolean("menu_used", false))
        menu = findViewById(R.id.menu)
        browser = findViewById(R.id.browser)
        val content = findViewById<View>(R.id.content)
        connect(home, menu, content)
        home.browser = browser
        browser.onOpening = {
            browser.groups = groups()
            if (apps.all.isEmpty()) openSearch() // They are still loading.
            apps.all.isNotEmpty()
        }
        browser.onShown = { content.alpha = 1 - it }
        browser.onChosen = { app -> if (!open(app)) browser.close() }
        browser.onSearch = { from ->
            if (from.category != null || from.isWork) onWorkTab = from.isWork
            category = from.category
            openSearch()
        }
        menu.onChosen = { app ->
            prefs.edit().putBoolean("menu_used", true).apply()
            hint.visibility = View.GONE
            if (!open(app)) menu.close()
        }
        usageToday = findViewById(R.id.usage)
        usageToday.setOnClickListener { if (today == null) offerUsage() else showWeek() }
        findViewById<View>(R.id.clock).setOnClickListener { openAlarms() }
        findViewById<View>(R.id.open_chat).setOnClickListener { startActivity(Intent(this, ChatActivity::class.java)) }
        val datePattern = DateFormat.getBestDateTimePattern(resources.configuration.locales[0], "EEEEdMMMM")
        findViewById<TextClock>(R.id.date).run {
            format12Hour = datePattern
            format24Hour = datePattern
            setOnClickListener { openCalendar() }
        }
        chooseHome = findViewById(R.id.choose_home)
        chooseHome.setOnClickListener { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }

        search = findViewById(R.id.search)
        results = findViewById(R.id.results)
        connect(search, results, findViewById(R.id.search_content))
        search.setOnDragListener { _, event -> moveCategory(event) }
        results.onChosen = { app -> if (!open(app)) results.close() }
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
        personalTab.setOnClickListener { onWorkTab = false; category = null; showResults() }
        workTab = findViewById(R.id.work_tab)
        workTab.setOnClickListener { onWorkTab = true; category = null; showResults() }
        categoryBar = findViewById(R.id.category_bar)
        categoryTabs = findViewById(R.id.category_tabs)
        workPaused = findViewById(R.id.work_paused)
        findViewById<View>(R.id.activate_work).setOnClickListener { activateWork() }
        nothingFound = findViewById(R.id.nothing_found)
        listArea = findViewById(R.id.list_area)
        search.canDragLeft = { it < listArea.bottom } // The categories below move sideways themselves.
        results.onOpening = ::showResultsInCarousel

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

    /** The [content] gives way to the carousel. */
    private fun connect(layout: GestureLayout, carousel: AppCarousel, content: View) {
        layout.carousel = carousel
        carousel.onShown = { content.alpha = 1 - it }
    }

    /** The carousel takes what the list shows. */
    private fun showResultsInCarousel(): Boolean {
        if (list.visibility != View.VISIBLE || adapter.isEmpty) return false
        results.items = List(adapter.count) { itemOf(adapter.getItem(it)!!) }
        hideKeyboard()
        return true
    }

    private fun itemOf(app: App) = AppCarousel.Item(app, app.label, null, timeOf(app), strengthOf(app))

    /** Every app and then each category, first the personal ones and then those of work, unless it is paused. */
    private fun groups(): List<AppCarousel.Group> {
        fun of(isWork: Boolean, name: Int, taken: List<String>): List<AppCarousel.Group> {
            val inProfile = apps.all.filter { it.isWork == isWork }
            val items = inProfile.map(::itemOf)
            return listOf(AppCarousel.Group(getString(name), null, isWork, items)) + organizer.categoriesIn(inProfile).map { category ->
                val shown = if (category in taken) getString(R.string.app_work, category) else category
                AppCarousel.Group(shown, category, isWork, items.filter { organizer.isIn(it.app, category) })
            }
        }
        val personal = of(isWork = false, R.string.all_categories, emptyList())
        if (apps.workProfile == null || apps.isWorkPaused) return personal
        return personal + of(isWork = true, R.string.work, personal.mapNotNull { it.category })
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

    /** Until now the carousel stayed, or the clock would flash before the app appears. */
    override fun onResume() {
        super.onResume()
        menu.close(animate = false)
        browser.close(animate = false)
        results.close(animate = false)
    }

    override fun onStop() {
        super.onStop()
        menu.close(animate = false)
        browser.close(animate = false)
        results.close(animate = false)
        showRecent() // With the app just opened, so little moves on the way back.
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
        category = null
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
            val times = if (usage.isAllowed) usage.days(1).values.single() else null
            val seen = if (times != null) usage.lastSeen() else emptyMap()
            runOnUiThread {
                apps = loaded
                today = times
                lastSeen = seen
                showRecent()
                showPinned()
                showResults(keepPosition = true)
            }
        }
    }

    private fun showResults(keepPosition: Boolean = false) {
        val isPaused = onWorkTab && apps.isWorkPaused
        val isSearching = field.text.isNotBlank()
        val inProfile = apps.all.filter { it.isWork == onWorkTab }
        val categories = organizer.categoriesIn(inProfile)
        if (category !in categories) category = null
        val narrowedTo = category
        // Typing searches every category, so the chosen one only counts while browsing.
        val results = when {
            isSearching -> inProfile.search(field.text.toString(), organizer::categoriesOf)
            narrowedTo != null -> inProfile.filter { organizer.isIn(it, narrowedTo) }
            else -> inProfile
        }
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(results)
        adapter.notifyDataSetChanged()
        if (!keepPosition) list.setSelection(0)

        tabs.visibility = visibleIf(apps.workProfile != null)
        personalTab.isSelected = !onWorkTab
        workTab.isSelected = onWorkTab
        categoryBar.visibility = visibleIf(!isPaused && !isSearching && categories.isNotEmpty())
        showCategoryTabs(categories)
        workPaused.visibility = visibleIf(isPaused)
        list.visibility = visibleIf(!isPaused)
        nothingFound.visibility = visibleIf(!isPaused && results.isEmpty() && isSearching)
    }

    private fun showCategoryTabs(categories: List<String>) {
        categoryTabs.removeAllViews()
        for (option in listOf(null) + categories) {
            val tab = layoutInflater.inflate(R.layout.category_tab, categoryTabs, false) as TextView
            tab.text = option ?: getString(R.string.all_categories)
            tab.isSelected = option == category
            tab.setOnClickListener {
                category = option
                hideKeyboard() // Choosing a category means looking through it, not typing.
                showResults()
            }
            if (option != null) tab.setOnLongClickListener {
                tab.startDragAndDrop(null, View.DragShadowBuilder(tab), tab, 0).also { if (it) tab.alpha = 0.3f }
            }
            categoryTabs.addView(tab)
        }
    }

    /** The others make room as the held category passes over them. It can't go before the tab with every app. */
    private fun moveCategory(event: DragEvent): Boolean {
        val held = event.localState as? View ?: return false
        if (held.parent != categoryTabs) return true // The tabs were made again meanwhile.
        when (event.action) {
            DragEvent.ACTION_DRAG_LOCATION -> {
                val edge = 48 * resources.displayMetrics.density
                if (event.x < edge) categoryBar.smoothScrollBy(-edge.toInt(), 0)
                if (event.x > categoryBar.width - edge) categoryBar.smoothScrollBy(edge.toInt(), 0)
                val x = event.x + categoryBar.scrollX - categoryTabs.left
                val others = (0 until categoryTabs.childCount).map(categoryTabs::getChildAt) - held
                val place = others.count { it.left + it.width / 2 < x }.coerceAtLeast(1)
                if (place != categoryTabs.indexOfChild(held)) {
                    TransitionManager.beginDelayedTransition(categoryTabs, ChangeBounds().setDuration(150))
                    categoryTabs.removeView(held)
                    categoryTabs.addView(held, place)
                }
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                held.alpha = 1f
                val order = (1 until categoryTabs.childCount).map { (categoryTabs.getChildAt(it) as TextView).text.toString() }
                if (order != organizer.categoriesIn(apps.all.filter { it.isWork == onWorkTab })) {
                    organizer.setOrder(order)
                    showPinned()
                }
            }
        }
        return true
    }

    private fun showRecent() {
        recent.removeAllViews()
        showUsageToday()
        for (app in recents.latest(apps.all, lastSeen, RECENT)) {
            val row = layoutInflater.inflate(R.layout.recent_row, recent, false)
            row.findViewById<TextView>(R.id.label).run {
                text = nameOf(app)
                alpha = strengthOf(app)
            }
            row.findViewById<TextView>(R.id.time).text = timeOf(app)
            row.setOnClickListener { open(app) }
            row.setOnLongClickListener { showActions(app); true }
            recent.addView(row)
        }
    }

    private fun showPinned() {
        menu.items = organizer.pinnedGroups(apps.all).flatMap { (category, members) ->
            members.mapIndexed { i, app -> AppCarousel.Item(app, nameOf(app), category.takeIf { i == 0 }, timeOf(app), strengthOf(app)) }
        }
    }

    private fun nameOf(app: App) = if (app.isWork) getString(R.string.app_work, app.label) else app.label

    private fun timeOf(app: App) = today?.of(app)?.takeIf { it >= WORTH_SHOWING }?.let { duration(it) }

    /** Names fade as you use the app more. Paused ones are faint too. */
    private fun strengthOf(app: App) = when {
        app.isWork && apps.isWorkPaused -> 0.5f
        else -> 1 - FADE * ((today?.of(app) ?: 0).toFloat() / LONG_USE).coerceAtMost(1f)
    }

    private fun showUsageToday() {
        val total = today?.inAll(apps.all)
        usageToday.text = if (total == null) getString(R.string.see_usage) else getString(R.string.usage_today, duration(total))
        usageToday.visibility = visibleIf(if (total == null) !prefs.getBoolean("usage_refused", false) else total >= 60_000)
    }

    private fun offerUsage() {
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.see_usage)
            .setMessage(R.string.usage_about)
            .setPositiveButton(R.string.allow) { _, _ -> Usage.openSettings(this) }
            .setNegativeButton(R.string.dont_show) { _, _ -> prefs.edit().putBoolean("usage_refused", true).apply(); showUsageToday() }
            .show()
        dialog?.findViewById<TextView>(android.R.id.message)?.typeface = resources.getFont(R.font.nunito)
    }

    /** The total of each day, and then how long each app takes on an average day. */
    private fun showWeek() {
        thread {
            val week = usage.days(7)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val content = layoutInflater.inflate(R.layout.week, null)
                val rows = content.findViewById<LinearLayout>(R.id.rows)
                fun add(name: String, millis: Long) {
                    val row = layoutInflater.inflate(R.layout.week_row, rows, false)
                    row.findViewById<TextView>(R.id.label).text = name
                    row.findViewById<TextView>(R.id.time).text = duration(millis)
                    rows.addView(row)
                }
                val totals = week.mapValues { it.value.inAll(apps.all) }.filterValues { it > 0 } // Android may have forgotten the first days.
                val dayName = DateTimeFormatter.ofPattern("EEEE", resources.configuration.locales[0])
                totals.entries.reversed().forEach { (day, total) -> add(day.format(dayName).replaceFirstChar { it.uppercase() }, total) }

                val title = layoutInflater.inflate(R.layout.category_title, rows, false) as TextView
                title.setText(R.string.usage_average)
                title.setPadding(0, title.paddingTop, 0, title.paddingBottom)
                rows.addView(title)
                apps.all.filter { it.isMeasured }.distinctBy { it.packageName }
                    .map { app -> app.label to week.values.sumOf { it.of(app) } / totals.size.coerceAtLeast(1) }
                    .filter { it.second >= 60_000 }.sortedByDescending { it.second }.take(12)
                    .forEach { (name, average) -> add(name, average) }
                dialog = AlertDialog.Builder(this).setTitle(R.string.usage_week).setView(content).show()
            }
        }
    }

    private fun showActions(app: App) {
        val isPinned = organizer.isPinned(app)
        val actions = listOf<Pair<Int, () -> Unit>>(
            (if (isPinned) R.string.unpin else R.string.pin) to { setPinned(app, !isPinned) },
            R.string.categories to { chooseCategories(app) },
            if (app.shortcut == null) R.string.info to { if (!showInfo(app)) refreshApps() } else R.string.delete to { delete(app, app.shortcut) },
        )
        dialog = AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(Array(actions.size) { getString(actions[it].first) }) { _, chosen -> actions[chosen].second() }
            .show()
    }

    private fun delete(app: App, shortcut: ShortcutInfo) {
        organizer.setPinned(app, false)
        remove(shortcut)
        refreshApps()
    }

    private fun setPinned(app: App, pin: Boolean) {
        organizer.setPinned(app, pin)
        showPinned()
        if (pin) Toast.makeText(this, R.string.pinned, Toast.LENGTH_SHORT).show()
    }

    private fun chooseCategories(app: App) {
        val names = organizer.categoriesIn(apps.all)
        if (names.isEmpty()) return nameCategory(app, emptyList())
        val checked = BooleanArray(names.size) { organizer.isIn(app, names[it]) }
        fun chosen() = names.filterIndexed { i, _ -> checked[i] }
        dialog = AlertDialog.Builder(this)
            .setTitle(app.label)
            .setMultiChoiceItems(names.toTypedArray(), checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.save) { _, _ -> setCategories(app, chosen()) }
            .setNeutralButton(R.string.new_category) { _, _ -> nameCategory(app, chosen()) }
            .show()
    }

    /** Adds the app to a new category, besides the [others] already chosen for it. */
    private fun nameCategory(app: App, others: List<String>) {
        val content = layoutInflater.inflate(R.layout.category_name, null)
        val name = content.findViewById<EditText>(R.id.name)
        fun save() {
            if (name.text.isNotBlank()) setCategories(app, others + name.text.toString().trim())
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

    private fun setCategories(app: App, categories: List<String>) {
        organizer.setCategories(app, categories)
        showPinned()
        showResults(keepPosition = true)
    }

    /** False if it could not. */
    private fun open(app: App): Boolean {
        val isOpen = start(app)
        if (isOpen) {
            recents.add(app)
            closeSearchOnStop = true // Not now, or the clock would flash before the app appears.
        } else {
            refreshApps() // It was uninstalled or disabled while the list was on screen.
        }
        return isOpen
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

    private companion object {
        const val RECENT = 5
        const val WORTH_SHOWING = 5 * 60_000L
        const val LONG_USE = 60 * 60_000L // A day's use that fades the name completely...
        const val FADE = 0.6f // ...which still leaves it readable.
    }
}
