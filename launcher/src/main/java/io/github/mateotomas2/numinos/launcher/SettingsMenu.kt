package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Intent
import android.text.format.Formatter
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * The settings: a short list with what each one is now, and a sheet for each. [onShown] hears when the home screen shows
 * other apps, [onCount] when it shows more, fewer or in another order, [onLook] when its phrase or background change, and after [onLetters] the screen has to be made again.
 */
class SettingsMenu(
    private val activity: Activity,
    private val actions: AppActions,
    private val settings: HomeSettings,
    private val updater: Updater,
    private val onShown: () -> Unit,
    private val onCount: () -> Unit,
    private val onLook: () -> Unit,
    private val onLetters: () -> Unit,
) {
    private val wallpapers = Wallpapers(activity)
    private val search by lazy { Search.of(activity) }

    fun show() = actions.show(string(R.string.settings)) {
        val apps = if (settings.shown == HomeSettings.Shown.NONE) string(R.string.show_none) else "${string(settings.shown.short)}, ${settings.count}"
        value(string(R.string.settings_apps), apps, ::showApps)
        value(string(R.string.phrase), settings.phrase ?: string(R.string.phrase_none), ::showPhrases)
        if (Wallpapers.IS_POSSIBLE) value(string(R.string.wallpaper), wallpapers.chosen?.nameIn(activity) ?: string(R.string.wallpaper_plain), ::showWallpapers)
        value(string(R.string.letters_everywhere), percent(LetterSize.of(activity)), ::showLetters)
        value(string(R.string.videos), nameOfPlayer(VideoPlayer.isSmartTube(activity)), ::showPlayers)
        if (Search.IS_POSSIBLE) value(string(R.string.search_things), nameOf(search.state), ::showSearch)
        value(string(R.string.gestures), "", ::showGestures)
        value(string(R.string.version), updater.version, updater::search)
    }

    private fun showApps() = actions.show(string(R.string.settings_apps)) {
        val choices = mutableMapOf<HomeSettings.Shown, View>()
        lateinit var amount: View
        lateinit var order: View
        for (one in HomeSettings.Shown.entries) {
            choices[one] = choice(string(one.title), one == settings.shown) {
                settings.shown = one
                choices.forEach { (each, row) -> mark(row, each == one) }
                amount.visibility = visibleIf(one != HomeSettings.Shown.NONE)
                order.visibility = visibleIf(one.isByUse)
                onShown()
            }
        }
        order = choice(string(R.string.most_used_last), settings.isMostUsedLast) { row ->
            settings.isMostUsedLast = !row.isSelected
            mark(row, settings.isMostUsedLast)
            onCount()
        }
        order.visibility = visibleIf(settings.shown.isByUse)
        val least = HomeSettings.LEAST
        amount = slider(R.string.how_many, HomeSettings.MOST - least, settings.count - least, { "${least + it}" }) {
            settings.count = least + it
            onCount()
        }
        amount.visibility = visibleIf(settings.shown != HomeSettings.Shown.NONE)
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

    /** The home screen changes behind it with each tap. */
    private fun showWallpapers(): Unit = actions.show(string(R.string.wallpaper)) {
        window!!.setDimAmount(0f)
        val chosen = wallpapers.chosen
        val rows = mutableListOf<View>()
        for (one in listOf(null) + wallpapers.all) {
            rows += choice(one?.nameIn(activity) ?: string(R.string.wallpaper_plain), one?.name == chosen?.name) { row ->
                wallpapers.chosen = one
                rows.forEach { mark(it, it == row) }
                onLook()
            }
        }
        slider(R.string.wallpaper_strength, STRENGTHS.lastIndex, STRENGTHS.indexOfFirst { it >= wallpapers.strength - 0.01f }.coerceAtLeast(0), { percent(STRENGTHS[it]) }) {
            wallpapers.strength = STRENGTHS[it]
            onLook()
        }
        text(string(R.string.wallpaper_about))
        action(string(R.string.wallpaper_make)) { activity.startActivity(Intent(activity, ChatActivity::class.java)) }
        if (wallpapers.own.isNotEmpty()) action(string(R.string.wallpaper_delete), ::showOwn)
    }

    private fun showOwn() = actions.show(string(R.string.wallpaper_delete)) {
        for (one in wallpapers.own) action(one.name) {
            wallpapers.remove(one.name)
            onLook()
            showWallpapers()
        }
    }

    /** The title takes the size chosen, and the rest when you lift the finger. */
    fun showLetters() = actions.show(string(R.string.letters_everywhere)) {
        val sizes = LetterSize.CHOICES
        val current = LetterSize.of(activity)
        val sample = text(string(R.string.letters_sample))
        val size = sample.textSize
        slider(R.string.letters_everywhere, sizes.lastIndex, sizes.indexOf(current).coerceAtLeast(0), { percent(sizes[it]) }, onChosen = {
            if (sizes[it] != LetterSize.of(activity)) {
                LetterSize.set(activity, sizes[it])
                onLetters()
            }
        }) { sample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * sizes[it] / current) }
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

    private fun percent(part: Float) = activity.getString(R.string.percent, (part * 100).roundToInt())

    private fun string(id: Int) = activity.getString(id)

    /** [onMoved] hears every change and [onChosen] the last one. */
    private fun Sheet.slider(title: Int, most: Int, now: Int, textOf: (Int) -> String, onChosen: (Int) -> Unit = {}, onMoved: (Int) -> Unit): View {
        val row = add<View>(R.layout.sheet_amount)
        row.findViewById<TextView>(R.id.amount_title).setText(title)
        val number = row.findViewById<TextView>(R.id.number)
        number.text = textOf(now)
        row.findViewById<SeekBar>(R.id.bar).run {
            contentDescription = context.getString(title)
            max = most
            progress = now
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = onChosen(bar.progress)
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    number.text = textOf(progress)
                    onMoved(progress)
                }
            })
        }
        return row
    }

    private companion object {
        val STRENGTHS = listOf(0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1f)
    }
}
