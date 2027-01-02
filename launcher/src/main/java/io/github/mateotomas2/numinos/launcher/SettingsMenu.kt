package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Intent
import android.text.format.Formatter
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

/**
 * The settings: a short list with what each one is now, and a sheet for each. [onShown] hears when the home screen shows
 * other apps, [onCount] when it shows more, fewer or in another order, [onLook] when its phrase or style change, after [onLetters] the screen has to be made again, and [onUsage] shows the time in each app.
 */
class SettingsMenu(
    private val activity: Activity,
    private val actions: AppActions,
    private val settings: HomeSettings,
    private val updater: Updater,
    private val events: EventLine,
    private val onShown: () -> Unit,
    private val onCount: () -> Unit,
    private val onLook: () -> Unit,
    onLetters: (Boolean) -> Unit,
    private val onUsage: () -> Unit,
) {
    private val styles = StyleMenu(activity, actions, onLook, onLetters)
    private val search by lazy { Search.of(activity) }
    private val backup by lazy { BackupMenu(activity, actions) }

    fun show() = actions.show(string(R.string.settings)) {
        val apps = if (settings.shown == HomeSettings.Shown.NONE) string(R.string.show_none) else "${string(settings.shown.short)}, ${settings.count}"
        group {
            value(string(R.string.settings_apps), apps, R.drawable.ic_apps, ::showApps)
            value(string(R.string.phrase), settings.phrase ?: string(R.string.phrase_none), R.drawable.ic_phrase, ::showPhrases)
            value(string(R.string.event), events.state, R.drawable.ic_event, events::showSettings)
        }
        group { styles.addTo(this) }
        group {
            value(string(R.string.open_videos_with), nameOfPlayer(VideoPlayer.isSmartTube(activity)), R.drawable.ic_video, ::showPlayers)
            if (Search.IS_POSSIBLE) value(string(R.string.search_things), nameOf(search.state), R.drawable.ic_search, ::showSearch)
        }
        group {
            value(string(R.string.usage_and_limits), "", R.drawable.ic_limit, onUsage)
            value(string(R.string.gestures), "", R.drawable.ic_gestures, ::showGestures)
            value(string(R.string.backup), backup.lastDay, R.drawable.ic_backup, backup::show)
            value(string(R.string.update_search), updater.version, R.drawable.ic_version, updater::search)
        }
    }

    private fun showApps() = actions.show(string(R.string.settings_apps)) {
        val used = HomeSettings.Shown.entries.filter { it.isByUse }
        var period = settings.shown.takeIf { it.isByUse } ?: HomeSettings.Shown.TODAY
        val choices = mutableMapOf<HomeSettings.Shown?, View>() // Null is for the most used.
        lateinit var periods: View
        lateinit var amount: View
        lateinit var order: View
        fun update() {
            val shown = settings.shown
            choices.forEach { (each, row) -> mark(row, each == shown.takeUnless { it.isByUse }) }
            periods.visibility = visibleIf(shown.isByUse)
            order.visibility = visibleIf(shown.isByUse)
            amount.visibility = visibleIf(shown != HomeSettings.Shown.NONE)
        }
        fun show(one: HomeSettings.Shown) {
            settings.shown = one
            update()
            onShown()
        }
        for (one in listOf(HomeSettings.Shown.RECENT, null, HomeSettings.Shown.NONE)) {
            choices[one] = choice(string(one?.title ?: R.string.show_most), false) { show(one ?: period) }
            if (one == null) periods = pills(used.associateWith { string(it.title) }, period) {
                period = it
                show(it)
            }
        }
        order = choice(string(R.string.most_used_last), settings.isMostUsedLast) { row ->
            settings.isMostUsedLast = !row.isSelected
            mark(row, settings.isMostUsedLast)
            onCount()
        }
        val least = HomeSettings.LEAST
        amount = slider(R.string.how_many, HomeSettings.MOST - least, settings.count - least, { "${least + it}" }) {
            settings.count = least + it
            onCount()
        }
        update()
        heading(string(R.string.work_not_measured))
    }

    fun showPhrases() = actions.show(string(R.string.phrase)) {
        text(string(R.string.phrase_about))
        val field = add<EditText>(R.layout.sheet_phrases)
        field.setText(settings.phrases)
        slider(R.string.phrase_size, HomeSettings.LARGEST - HomeSettings.SMALLEST, settings.phraseSize - HomeSettings.SMALLEST, { "${HomeSettings.SMALLEST + it}" }) {
            settings.phraseSize = HomeSettings.SMALLEST + it
            onLook()
        }
        button(string(R.string.save)) {
            settings.phrases = field.text.toString().trim()
            onLook()
        }
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    fun showLetterSize() = styles.showLetterSize()

    fun showStyles() = styles.showStyles()

    fun onResult(request: Int, data: Intent?) {
        styles.onResult(request, data)
        backup.onResult(request, data)
    }

    private fun showPlayers() = actions.show(string(R.string.open_videos_with)) {
        for (isSmartTube in listOf(false, true)) {
            choice(nameOfPlayer(isSmartTube), isSmartTube == VideoPlayer.isSmartTube(activity)) {
                if (isSmartTube && VideoPlayer.smartTube(activity) == null) {
                    Toast.makeText(activity, R.string.no_smart_tube, Toast.LENGTH_LONG).show()
                } else {
                    VideoPlayer.choose(activity, isSmartTube)
                    dismiss()
                }
            }
        }
    }

    private fun showGestures() = actions.show(string(R.string.gestures)) { text(string(R.string.gestures_about)) }

    private fun nameOf(state: Search.State) = when (state) {
        Search.State.Off -> string(R.string.search_off)
        is Search.State.Downloading -> activity.getString(R.string.percent, state.percent)
        is Search.State.Preparing -> string(R.string.search_preparing)
        is Search.State.On -> state.model.title
    }

    /** It goes on if you close it, and changes with what happens. */
    private fun showSearch(): Unit = actions.show(string(R.string.search_things)) {
        fun fill() {
            rows.removeAllViews()
            when (val now = search.state) {
                Search.State.Off -> {
                    text(string(R.string.search_about))
                    search.error?.let { heading(string(it)) }
                    for (model in SearchModel.entries) {
                        val row = add<View>(R.layout.sheet_model)
                        row.findViewById<TextView>(R.id.label).text = activity.getString(R.string.search_model, model.title, Formatter.formatShortFileSize(activity, model.size))
                        row.findViewById<TextView>(R.id.about).setText(model.about)
                        row.setOnClickListener { search.turnOn(model) }
                    }
                }
                is Search.State.Downloading -> {
                    text(activity.getString(R.string.search_downloading, now.model.title))
                    add<ProgressBar>(R.layout.sheet_progress).progress = now.percent
                    action(string(android.R.string.cancel), search::turnOff)
                }
                is Search.State.Preparing -> {
                    text(string(R.string.search_preparing_about))
                    action(string(android.R.string.cancel), search::turnOff)
                }
                is Search.State.On -> {
                    text(activity.getString(R.string.search_ready, now.model.title))
                    if (now.left > 0) heading(activity.resources.getQuantityString(R.plurals.search_left, now.left, now.left))
                    button(string(R.string.search_things)) { activity.startActivity(Intent(activity, SearchActivity::class.java)) }
                    action(string(R.string.search_turn_off), search::turnOff)
                }
            }
        }
        val onChange = ::fill
        search.listeners += onChange
        setOnDismissListener { search.listeners -= onChange }
        fill()
    }

    private fun nameOfPlayer(isSmartTube: Boolean) = if (isSmartTube) "SmartTube" else "YouTube"

    private fun string(id: Int) = activity.getString(id)
}
