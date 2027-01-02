package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread
import kotlin.math.hypot

/** The home screen: a clock and the latest apps. Drag down for the categories and their apps or, further, the search, left for the pinned apps, and up for the notes, books, videos and journal. */
class HomeActivity : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Look.wrap(base))

    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }
    private val keyboard by lazy { getSystemService(InputMethodManager::class.java) }

    private lateinit var home: GestureLayout
    private lateinit var chooseHome: View
    private lateinit var scroll: ScrollView
    private lateinit var clock: View
    private lateinit var recent: LinearLayout
    private lateinit var menu: AppCarousel
    private lateinit var browser: AppCarousel
    private lateinit var things: AppCarousel
    private lateinit var hint: TextView
    private lateinit var usageToday: TextView
    private val events by lazy { EventLine(this, findViewById(R.id.event), prefs, actions, { apps }, ::openCalendar) }
    private lateinit var search: View
    private lateinit var field: SearchField
    private lateinit var categoryBar: HorizontalScrollView
    private lateinit var categoryTabs: LinearLayout
    private lateinit var update: View
    private lateinit var phrase: TextView
    private lateinit var wallpaper: WallpaperView
    private lateinit var look: HomeLook
    private var heldX = 0f
    private var heldY = 0f
    private val rescuing = Runnable { settingsMenu.showStyles() }
    private var letters = "" // Those that this screen was made with.
    private lateinit var workPaused: View
    private lateinit var nothingFound: View
    private lateinit var list: ListView
    private lateinit var adapter: ArrayAdapter<App>
    private lateinit var beside: ArrayAdapter<App> // The category at a side of the list.

    private var apps = Apps(emptyList(), null, false)
    private val organizer by lazy { Organizer.of(this) }
    private val recents by lazy { Recents(prefs) }
    private val usage by lazy { Usage(applicationContext) }
    private var today: Map<String, Long>? = null // Null without the permission.
    private var lastSeen = emptyMap<String, Long>()

    /** The time that the home screen counts for the most used apps, if it shows them, and which of the choices it is for. */
    private var counted: Pair<HomeSettings.Shown, Map<String, Long>>? = null
    private var category: String? = null // The one the list is narrowed to...
    private var isNarrowed = false // ...also while you type, because you chose it afterwards.

    /** What is written looks in every app, those of work too. */
    private val looksEverywhere get() = field.text.isNotBlank() && !isNarrowed
    private var isSeen = false
    private val settings by lazy { HomeSettings(prefs) }
    private val actions by lazy {
        AppActions(this, open = { open(it) }, onOrganized = { showRecent(); showPinned(); showResults(keepPosition = true) }, onMissing = ::refreshApps)
    }
    private val limits by lazy { Limits(this) }
    private val bookMenu by lazy { BookMenu(this) }
    private val videoMenu by lazy { VideoMenu(this, allow = ::allowVideo) }
    private val noteMenu by lazy { NoteMenu(this) }
    private val updater by lazy { Updater(this, actions, ::showUpdate) }
    private val settingsMenu by lazy {
        SettingsMenu(this, actions, settings, updater, events, onShown = ::showWhatWasChosen, onCount = ::showRecent, onLook = ::showLook, onLetters = ::changeLetters, onUsage = ::askForUsage)
    }
    private val changes by lazy { AppChanges(this, ::refreshApps) }
    private var closeSearchOnStop = false
    private var refreshes = 0
    private var isChangingLetters = false
    private val pinnedLog by lazy { GestureLog(prefs, "pinned") }
    private val stepsLog by lazy { GestureLog(prefs, "steps") }
    private var lastLog: GestureLog? = null // Of the gesture that opened the app on screen...
    private var lastOpened = 0L // ...and when.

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
        scroll = findViewById(R.id.scroll)
        clock = findViewById(R.id.clock)
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) scroll.post(::fitRecent) }
        clock.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) scroll.post(::fitRecent) }
        home.canSwipeDown = { scroll.scrollY == 0 }
        recent = findViewById(R.id.recent)
        hint = findViewById(R.id.hint)
        menu = findViewById(R.id.menu)
        browser = findViewById(R.id.browser)
        val content = findViewById<View>(R.id.content)
        home.carousel = menu
        menu.onShown = { cover(content, WallpaperView.Menu.PINNED, it) }
        home.browser = browser
        browser.onOpening = {
            browser.groups = groups()
            browser.showsHint = !prefs.getBoolean("steps_used", false)
            if (apps.all.isEmpty()) openSearch() // They are still loading.
            apps.all.isNotEmpty()
        }
        browser.onShown = { cover(content, WallpaperView.Menu.CATEGORIES, it) }
        browser.onChosen = { app -> if (!open(app)) browser.close() }
        browser.onSearch = { from ->
            if (from?.isWork == true && apps.isWorkPaused) activateWork() else look(from)
        }
        for (carousel in listOf(menu, browser)) carousel.actionsOf = actions::of
        things = findViewById(R.id.things)
        home.things = things
        home.canSwipeUp = { !scroll.canScrollVertically(1) }
        things.onSearch = null
        things.onOpening = {
            val find = if (Search.of(this).isOn) listOf(R.string.search_things to ::openFinder) else emptyList()
            things.items = (listOf(R.string.notes to noteMenu::show, R.string.books to bookMenu::show, R.string.videos to videoMenu::show, R.string.journal to ::openJournal) + find).map { (name, show) ->
                AppCarousel.Item(null, getString(name), null, null, 1f, listOf(Action(getString(name)) {
                    things.close()
                    show()
                }))
            }
            true
        }
        things.onShown = { cover(content, WallpaperView.Menu.THINGS, it) }
        browser.onEntered = { learned("steps_used") }
        things.onEnd = { end, _ -> if (end == AppCarousel.End.OPENED) learned("things_used") }
        browser.onEnd = { end, millis -> log(stepsLog, end, millis) }
        menu.onEnd = { end, millis -> log(pinnedLog, end, millis) }
        menu.onChosen = { app ->
            learned("menu_used")
            if (!open(app)) menu.close()
        }
        usageToday = findViewById(R.id.usage)
        usageToday.setOnClickListener { askForUsage() }
        clock.setOnClickListener { openAlarms() }
        findViewById<View>(R.id.open_chat).setOnClickListener { startActivity(Intent(this, ChatActivity::class.java)) }
        phrase = findViewById(R.id.phrase)
        phrase.setOnClickListener { settingsMenu.showPhrases() }
        wallpaper = findViewById(R.id.wallpaper)
        look = HomeLook(findViewById(android.R.id.content), wallpaper)
        letters = Look(this).home
        update = findViewById(R.id.update)
        update.setOnClickListener { updater.offered?.let(updater::show) }
        findViewById<View>(R.id.open_settings).setOnClickListener { settingsMenu.show() }
        val datePattern = DateFormat.getBestDateTimePattern(resources.configuration.locales[0], "EEEdMMM")
        findViewById<TextClock>(R.id.date).run {
            format12Hour = datePattern
            format24Hour = datePattern
            setOnClickListener { openCalendar(false) }
        }
        chooseHome = findViewById(R.id.choose_home)
        chooseHome.setOnClickListener { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }

        search = findViewById(R.id.search)
        search.setOnDragListener { _, event -> moveCategory(event) }
        field = findViewById(R.id.field)
        field.onBack = ::closeSearch
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (s.isNullOrBlank() && after > 0) isNarrowed = false // Typing looks in all of them, unless you choose one afterwards.
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = showResults()
        })
        field.setOnEditorActionListener { _, _, _ ->
            if (field.text.isNotBlank() && adapter.count > 0) open(adapter.getItem(0)!!)
            true
        }
        categoryBar = findViewById(R.id.category_bar)
        categoryTabs = findViewById(R.id.category_tabs)
        workPaused = findViewById(R.id.work_paused)
        findViewById<View>(R.id.activate_work).setOnClickListener { activateWork() }
        nothingFound = findViewById(R.id.nothing_found)

        adapter = AppAdapter()
        list = findViewById(R.id.apps)
        list.adapter = adapter
        beside = AppAdapter()
        findViewById<ListView>(R.id.beside).adapter = beside
        findViewById<SidePager>(R.id.list_area).run {
            onPeek = { side ->
                val next = sectionBeside(side)
                beside.clear()
                if (next != null && !(next.isWork && apps.isWorkPaused)) beside.addAll(appsIn(next))
                next != null
            }
            onTurned = { side -> sectionBeside(side)?.let(::enter) }
        }
        list.setOnItemClickListener { _, _, position, _ -> open(adapter.getItem(position)!!) }
        list.setOnItemLongClickListener { _, _, position, _ -> actions.show(adapter.getItem(position)!!); true }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) = Unit
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
            }
        })
        if (savedInstanceState?.getBoolean("settings") == true) home.post { settingsMenu.showLetterSize() }
    }

    private inner class AppAdapter : ArrayAdapter<App>(this, R.layout.app_row) {
        override fun getView(position: Int, old: View?, parent: ViewGroup) = (super.getView(position, old, parent) as TextView).apply {
            val app = getItem(position)!!
            if (looksEverywhere) text = nameOf(app)
            alpha = if (app.isWork && apps.isWorkPaused) PAUSED else 1f
        }
    }

    /** Looks through the apps [from] the drag down, or types if there are none. */
    private fun look(from: AppCarousel.Group?) {
        if (from != null) onWorkTab = from.isWork
        category = from?.category
        openSearch(toType = from == null)
    }

    /** What you have done once needs no hint any more. */
    private fun learned(what: String) {
        if (prefs.getBoolean(what, false)) return
        prefs.edit().putBoolean(what, true).apply()
        showHint()
    }

    private fun showHint() {
        val hints = listOf("steps_used" to R.string.hint_down, "menu_used" to R.string.hint_left, "things_used" to R.string.hint_up)
        hint.text = hints.filter { !prefs.getBoolean(it.first, false) }.joinToString("\n") { getString(it.second) }
        hint.visibility = visibleIf(hint.text.isNotEmpty() && chooseHome.visibility != View.VISIBLE) // One thing at a time.
    }

    /** The [content] gives way to a carousel. */
    private fun cover(content: View, menu: WallpaperView.Menu, shown: Float) {
        content.alpha = 1 - shown
        wallpaper.hide(menu, shown)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        wallpaper.touch(event)
        rescue(event)
        return super.dispatchTouchEvent(event)
    }

    /** Two fingers held still open the styles, whatever the AI has made of this screen. */
    private fun rescue(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2 && home.visibility == View.VISIBLE) {
            heldX = event.x
            heldY = event.y
            home.postDelayed(rescuing, RESCUE_MILLIS)
        } else if (event.actionMasked != MotionEvent.ACTION_MOVE || hypot(event.x - heldX, event.y - heldY) > 24 * resources.displayMetrics.density) {
            home.removeCallbacks(rescuing)
        }
    }

    /** What is behind the menus of this screen, or null while there is nothing. */
    val scene get() = if (::wallpaper.isInitialized) wallpaper else null

    /** Its limit counts the same from a video. */
    private fun allowVideo(open: () -> Unit) {
        val name = VideoPlayer.packageOf(this)
        val player = apps.all.find { it.packageName == name && it.isMeasured } ?: return open()
        actions.withinLimit(player, open = open)
    }

    private fun itemOf(app: App) = AppCarousel.Item(app, app.label, null, timeOf(app), strengthOf(app))

    /** A list to look through: every app of a profile, one of its categories or the [OTHERS]. */
    private data class Section(val name: String, val category: String?, val isWork: Boolean) {
        fun holds(app: App, organizer: Organizer) = app.isWork == isWork && when (category) {
            null -> true
            OTHERS -> organizer.categoryOf(app) == null
            else -> organizer.isIn(app, category)
        }
    }

    /** First the personal ones and then those of work. */
    private fun sections(): List<Section> {
        val (atWork, own) = apps.all.partition { it.isWork }
        val personal = organizer.categoriesIn(own)
        val work = organizer.categoriesIn(atWork)
        fun hasOthers(all: List<App>) = all.any { organizer.categoryOf(it) == null }
        return buildList {
            add(Section(getString(R.string.all_categories), null, false))
            personal.forEach { add(Section(it, it, false)) }
            if (personal.isNotEmpty() && hasOthers(own)) add(Section(getString(R.string.others), OTHERS, false))
            if (apps.workProfile == null) return@buildList
            add(Section(getString(R.string.work), null, true))
            if (apps.isWorkPaused) return@buildList
            work.forEach { add(Section(if (it in personal) getString(R.string.app_work, it) else it, it, true)) }
            if (work.isNotEmpty() && hasOthers(atWork)) add(Section(getString(R.string.others_work), OTHERS, true))
        }
    }

    /** The same, but every app of a profile only when it has no categories, as there would be too many. */
    private fun groups(): List<AppCarousel.Group> {
        val items = apps.all.map(::itemOf)
        val sections = sections()
        return sections.filter { one -> one.category != null || sections.count { it.isWork == one.isWork } == 1 }
            .map { section ->
                if (section.isWork && apps.isWorkPaused) return@map pausedWork()
                AppCarousel.Group(section.name, section.category, section.isWork, items.filter { section.holds(it.app!!, organizer) })
            }
            .filter { it.items.isNotEmpty() }
    }

    /** It keeps its place, to wake it up from there. */
    private fun pausedWork() = AppCarousel.Group(getString(R.string.work_in_pause), null, true, listOf(getString(R.string.activate)).map { name ->
        AppCarousel.Item(null, name, null, null, 1f, listOf(Action(name) {
            browser.close()
            activateWork()
        }))
    })

    private fun log(log: GestureLog, end: AppCarousel.End, millis: Long) {
        log.add(end, millis)
        if (end != AppCarousel.End.OPENED) return
        lastLog = log
        lastOpened = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        isSeen = true
        if (Look(this).home != letters) recreate() // The AI changed them meanwhile.
        if (SystemClock.elapsedRealtime() - lastOpened < TOO_SOON) lastLog?.addMistake()
        lastLog = null
        val isHome = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        chooseHome.visibility = visibleIf(!isHome)
        showHint()
        registerReceiver(profileChanges, IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
        })
        changes.start()
        events.start()
        refreshApps()
        showUpdate()
        showLook()
        updater.refresh()
        Search.of(this).forgetGone()
    }

    /** Until now the carousel stayed, or the clock would flash before the app appears. */
    override fun onResume() {
        super.onResume()
        bookMenu.onResume()
        things.close(animate = false)
        menu.close(animate = false)
        browser.close(animate = false)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        bookMenu.onResult(requestCode, data)
        noteMenu.onResult(requestCode, data)
        settingsMenu.onResult(requestCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = events.onPermission(requestCode)

    override fun onStop() {
        super.onStop()
        isSeen = false
        things.close(animate = false)
        menu.close(animate = false)
        browser.close(animate = false)
        showRecent() // With the app just opened, so little moves on the way back.
        scroll.scrollTo(0, 0)
        wallpaper.stop()
        unregisterReceiver(profileChanges)
        changes.stop()
        events.stop()
        if (closeSearchOnStop) closeSearch()
    }

    /** Pressing Home arrives here, also while the search is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        actions.sheet?.dismiss()
        listOf(noteMenu.sheet, bookMenu.sheet, videoMenu.sheet).forEach { it?.dismiss() }
        closeSearch()
    }

    /** There is nothing behind the home screen, so Back never leaves it. */
    @Suppress("OVERRIDE_DEPRECATION")
    @android.annotation.SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = closeSearch()

    private fun openSearch(toType: Boolean = true) {
        home.visibility = View.GONE
        wallpaper.visibility = View.GONE // The list is easier to read on plain paper.
        wallpaper.stop()
        search.visibility = View.VISIBLE
        showResults()
        if (!toType) return
        field.requestFocus()
        field.post { keyboard.showSoftInput(field, 0) }
    }

    private fun closeSearch() {
        closeSearchOnStop = false
        if (search.visibility != View.VISIBLE) return
        hideKeyboard()
        category = null
        isNarrowed = false
        field.text.clear()
        search.visibility = View.GONE
        home.visibility = View.VISIBLE
        showLook()
    }

    private fun hideKeyboard() {
        keyboard.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun refreshApps() {
        val turn = ++refreshes
        thread {
            val loaded = loadApps(applicationContext)
            val times = if (usage.isAllowed) usage.days(1).values.single() else null
            if (times != null) LimitWatch.look(applicationContext)
            val seen = if (times != null) usage.lastSeen() else emptyMap()
            val shown = settings.shown
            val count = if (times == null) null else when (shown) {
                HomeSettings.Shown.TODAY -> times
                HomeSettings.Shown.WEEK -> usage.days(7).values.average(loaded.all)
                HomeSettings.Shown.MONTH -> usage.lastMonth()
                HomeSettings.Shown.ALWAYS -> usage.always()
                HomeSettings.Shown.RECENT, HomeSettings.Shown.NONE -> null
            }
            runOnUiThread {
                if (turn != refreshes) return@runOnUiThread // A newer one is on its way.
                apps = loaded
                today = times
                lastSeen = seen
                counted = count?.let { shown to it }
                showRecent()
                showPinned()
                showResults(keepPosition = true)
                events.refresh() // Those of work may have come or gone.
            }
        }
    }

    private fun showResults(keepPosition: Boolean = false) {
        val sections = sections()
        val section = chosenOf(sections)
        val isPaused = section.isWork && apps.isWorkPaused && !looksEverywhere
        category = section.category
        val results = if (looksEverywhere) found(apps.all) else appsIn(section)
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(results)
        adapter.notifyDataSetChanged()
        if (!keepPosition) list.setSelection(0)

        categoryBar.visibility = visibleIf(sections.size > 1)
        showTabs(sections, section.takeUnless { looksEverywhere })
        workPaused.visibility = visibleIf(isPaused)
        list.visibility = visibleIf(!isPaused)
        nothingFound.visibility = visibleIf(!isPaused && results.isEmpty() && field.text.isNotBlank())
    }

    private fun chosenOf(sections: List<Section>) =
        sections.find { it.category == category && it.isWork == onWorkTab } ?: sections.first { it.category == null && it.isWork == onWorkTab }

    /** With what is written, if anything. */
    private fun appsIn(section: Section): List<App> {
        val all = apps.all.filter { section.holds(it, organizer) }
        return if (field.text.isBlank()) all else found(all)
    }

    /** Those of work go last while it is paused, as they can't be opened at once. */
    private fun found(all: List<App>) = all.search(field.text.toString(), organizer::categoryOf).sortedBy { it.isWork && apps.isWorkPaused }

    private fun sectionBeside(side: Int): Section? = sections().let { it.getOrNull(it.indexOf(chosenOf(it)) + side) }

    private fun enter(section: Section) {
        onWorkTab = section.isWork
        category = section.category
        isNarrowed = true
        showResults()
    }

    private fun showTabs(sections: List<Section>, chosen: Section?) {
        if (sections != (0 until categoryTabs.childCount).map { categoryTabs.getChildAt(it).tag }) {
            categoryTabs.removeAllViews()
            for (section in sections) {
                val tab = layoutInflater.inflate(R.layout.category_tab, categoryTabs, false) as TextView
                tab.text = section.name
                tab.tag = section
                tab.setOnClickListener { enter(section) }
                if (section.category != null && section.category != OTHERS) tab.setOnLongClickListener {
                    tab.startDragAndDrop(null, View.DragShadowBuilder(tab), tab, 0).also { if (it) tab.alpha = 0.3f }
                }
                categoryTabs.addView(tab)
            }
        }
        for (i in sections.indices) categoryTabs.getChildAt(i).isSelected = sections[i] == chosen
        categoryBar.post {
            val tab = categoryTabs.findViewWithTag<View>(chosen ?: return@post) ?: return@post
            categoryBar.smoothScrollTo(tab.left - (categoryBar.width - tab.width) / 2, 0)
        }
    }

    /** The others make room as the held category passes over them. It stays in its profile, between the tab with every app and the others. */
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
                val isWork = (held.tag as Section).isWork
                val first = others.indexOfFirst { (it.tag as Section).isWork == isWork } + 1
                val last = others.indexOfLast { (it.tag as Section).run { this.isWork == isWork && category != OTHERS } } + 1
                val place = others.count { it.left + it.width / 2 < x }.coerceIn(first, last)
                if (place != categoryTabs.indexOfChild(held)) {
                    TransitionManager.beginDelayedTransition(categoryTabs, ChangeBounds().setDuration(150))
                    categoryTabs.removeView(held)
                    categoryTabs.addView(held, place)
                }
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                held.alpha = 1f
                val isWork = (held.tag as Section).isWork
                val order = (0 until categoryTabs.childCount).map { categoryTabs.getChildAt(it).tag as Section }
                    .filter { it.isWork == isWork }.mapNotNull { it.category } - OTHERS
                if (order != organizer.categoriesIn(apps.all.filter { it.isWork == isWork })) {
                    organizer.setOrder(order)
                    showPinned()
                    showResults(keepPosition = true)
                }
            }
        }
        return true
    }

    private fun showRecent() {
        recent.removeAllViews()
        showUsageToday()
        val shown = settings.shown
        val times = counted?.takeIf { it.first == shown }?.second // Without the permission they are the recent ones.
        for (app in if (times != null) mostUsed(times) else recents.latest(apps.all, lastSeen, if (shown == HomeSettings.Shown.NONE) 0 else settings.count)) {
            val row = layoutInflater.inflate(R.layout.recent_row, recent, false)
            row.findViewById<TextView>(R.id.label).run {
                text = nameOf(app)
                alpha = strengthOf(app)
            }
            row.findViewById<TextView>(R.id.time).alpha = (1 + strengthOf(app)) / 2 // It is quiet already.
            row.findViewById<TextView>(R.id.time).text = when {
                times == null || shown == HomeSettings.Shown.TODAY -> timeOf(app)
                shown == HomeSettings.Shown.WEEK -> getString(R.string.per_day, duration(times.of(app)))
                shown == HomeSettings.Shown.MONTH -> getString(R.string.per_month, roughly(times.of(app)))
                else -> getString(R.string.in_all, roughly(times.of(app)))
            }
            row.setTag(R.id.usage, useOf(app)) // For the background.
            row.setOnClickListener { open(app) }
            row.setOnLongClickListener {
                if (home.isMoving) return@setOnLongClickListener false // It is a drag that goes slowly.
                home.letGo()
                actions.show(app)
                true
            }
            recent.addView(row)
        }
        fitRecent()
    }

    private fun mostUsed(times: Map<String, Long>): List<App> {
        val used = apps.all.filter { times.of(it) >= WORTH_SHOWING }.distinctBy { it.packageName }.sortedByDescending { times.of(it) }
        // Early in the day there are few, so the recent ones fill the rest.
        val names = used.map { it.packageName }
        val more = if (settings.shown == HomeSettings.Shown.TODAY) {
            recents.latest(apps.all, lastSeen, apps.all.size).filter { !it.isMeasured || it.packageName !in names }
        } else {
            emptyList()
        }
        val most = (used + more).take(settings.count)
        return if (settings.isMostUsedLast) most.reversed() else most
    }

    /** Nobody needs the minutes of many hours. */
    private fun roughly(millis: Long) = duration(if (millis >= 10 * 3_600_000L) millis / 3_600_000 * 3_600_000 else millis)

    private fun showWhatWasChosen() = when {
        !settings.shown.isByUse || counted?.first == settings.shown -> showRecent()
        usage.isAllowed -> refreshApps()
        else -> offerUsage()
    }

    /** The phrase and the style. */
    private fun showLook() {
        phrase.text = settings.phrase
        phrase.textSize = settings.phraseSize.toFloat()
        phrase.visibility = visibleIf(settings.phrase != null)
        if (search.visibility == View.VISIBLE) return
        val before = look.hasScene
        wallpaper.start()
        if (!isSeen) wallpaper.stop() // Nobody is looking.
        look.show()
        if (look.hasScene == before) fitRecent() else showRecent()
    }

    /** The settings can stay open, to try others. */
    private fun changeLetters(staysOpen: Boolean) {
        isChangingLetters = staysOpen
        recreate()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("settings", isChangingLetters)
    }

    private fun showUpdate() {
        update.visibility = visibleIf(updater.offered != null)
    }

    /** So that the apps fit without scrolling. */
    private fun fitRecent() {
        look.fit()
    }

    private fun showPinned() {
        menu.items = organizer.pinnedGroups(apps.all).flatMap { (category, members) ->
            members.mapIndexed { i, app -> AppCarousel.Item(app, nameOf(app), category.takeIf { i == 0 }, timeOf(app), strengthOf(app)) }
        }
    }

    private fun nameOf(app: App) = if (app.isWork) getString(R.string.app_work, app.label) else app.label

    private fun timeOf(app: App): String? {
        val time = today?.of(app)?.takeIf { it >= WORTH_SHOWING } ?: return null
        val limit = limits.of(app) ?: return duration(time)
        return getString(R.string.time_of_limit, duration(time), duration(limit))
    }

    /** Names fade as you use the app more. Paused ones are faint too. */
    private fun strengthOf(app: App) = when {
        app.isWork && apps.isWorkPaused -> PAUSED
        else -> look.strengthAfter(useOf(app))
    }

    /** How much of a long use it has today, up to 1. */
    private fun useOf(app: App) = ((today?.of(app) ?: 0).toFloat() / LONG_USE).coerceAtMost(1f)

    private fun showUsageToday() {
        val total = today?.inAll(apps.all)
        wallpaper.screenTime = ((total ?: 0).toFloat() / MUCH_USE).coerceAtMost(1f)
        usageToday.text = if (total == null) getString(R.string.see_usage) else getString(R.string.usage_beside, duration(total))
        usageToday.contentDescription = if (total == null) null else getString(R.string.usage_today, duration(total))
        usageToday.visibility = visibleIf(if (total == null) !prefs.getBoolean("usage_refused", false) else total >= 60_000)
    }

    private fun askForUsage() = if (today == null) offerUsage() else showWeek()

    private fun offerUsage() = actions.show(getString(R.string.see_usage)) {
        text(getString(R.string.usage_about))
        button(getString(R.string.allow)) { Usage.openSettings(context) }
        action(getString(R.string.dont_show)) {
            prefs.edit().putBoolean("usage_refused", true).apply()
            showUsageToday()
        }
    }

    /** The total of each day, how long each app takes on an average day, and how the gestures go. */
    private fun showWeek() {
        thread {
            val week = usage.days(7)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                actions.show(getString(R.string.usage_week)) { fillWeek(week) }
            }
        }
    }

    private fun Sheet.fillWeek(week: Map<LocalDate, Map<String, Long>>) {
        fun add(name: String, value: String) = add<View>(R.layout.week_row).run {
            findViewById<TextView>(R.id.label).text = name
            findViewById<TextView>(R.id.time).text = value
        }
        val dayName = DateTimeFormatter.ofPattern("EEEE", resources.configuration.locales[0])
        week.mapValues { it.value.inAll(apps.all) }.filterValues { it > 0 }.entries.reversed()
            .forEach { (day, total) -> add(day.format(dayName).replaceFirstChar { it.uppercase() }, duration(total)) }

        val limited = limits.packages.mapNotNull { name -> apps.all.find { it.isMeasured && it.packageName == name } }
        heading(getString(R.string.limits))
        for (app in limited) {
            val used = today?.of(app) ?: 0
            value(app.label, getString(R.string.time_of_limit, duration(used), duration(limits.of(app)!!))) { actions.chooseLimit(app) }
        }
        heading(getString(if (limited.isEmpty()) R.string.limits_none else R.string.limits_about))

        heading(getString(R.string.usage_average))
        val averages = week.values.average(apps.all)
        apps.all.filter { averages.of(it) >= WORTH_SHOWING }.distinctBy { it.packageName }.sortedByDescending { averages.of(it) }.take(12)
            .forEach { add(it.label, duration(averages.of(it))) }
        for ((title, log) in listOf(R.string.gesture_steps to stepsLog, R.string.gesture_pinned to pinnedLog)) {
            if (log.isEmpty) continue
            heading(getString(title))
            add(getString(R.string.gesture_opened), "${log.opened}")
            add(getString(R.string.gesture_time), getString(R.string.gesture_seconds, log.averageMillis / 1000f))
            add(getString(R.string.gesture_mistaken), "${log.mistaken}")
            add(getString(R.string.gesture_cancelled), "${log.cancelled}")
            if (log.searched > 0) add(getString(R.string.gesture_searched), "${log.searched}")
        }
    }

    /** False if it could not. With a limit it first has to look at the time, so the carousel stays until it knows. */
    private fun open(app: App): Boolean {
        if (limits.today(app) == null) return openNow(app)
        actions.withinLimit(app, onPause = ::closeCarousels) { if (!openNow(app)) closeCarousels() }
        return true
    }

    private fun closeCarousels() = listOf(menu, browser).forEach { it.close() }

    private fun openNow(app: App): Boolean {
        val isOpen = start(app)
        if (isOpen) {
            recents.add(app)
            closeSearchOnStop = true // Not now, or the clock would flash before the app appears.
        } else {
            refreshApps() // It was uninstalled or disabled while the list was on screen.
        }
        return isOpen
    }

    private fun openJournal() = JournalActivity.open(this)

    private fun openFinder() = startActivity(Intent(this, SearchActivity::class.java))

    private fun openAlarms() = startOr(R.string.no_clock_app, Intent(AlarmClock.ACTION_SHOW_ALARMS))

    /** Opens the calendar on today. That of work is another app, and nobody tells which: first the same one that you use. */
    private fun openCalendar(isWork: Boolean) {
        val today = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
        ContentUris.appendId(today, System.currentTimeMillis())
        val intent = Intent(Intent.ACTION_VIEW, today.build())
        if (isWork) {
            val own = intent.resolveActivity(packageManager)?.packageName
            val work = apps.all.filter { it.isWork }
            val app = work.find { it.packageName == own } ?: work.find { "calendar" in it.packageName } ?: work.find { "outlook" in it.packageName }
            if (app != null && open(app)) return
        }
        startOr(R.string.no_calendar_app, intent)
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
        const val OTHERS = "" // The category of the apps that have none.
        const val TOO_SOON = 5_000L // To have wanted that app.
        const val WORTH_SHOWING = 60_000L
        const val RESCUE_MILLIS = 800L
        const val LONG_USE = 60 * 60_000L // A day's use that fades the name as much as it can.
        const val MUCH_USE = 4 * 3_600_000L // Of all the apps, in a day.
        const val PAUSED = 0.5f // How visible the apps of work are then.
    }
}
