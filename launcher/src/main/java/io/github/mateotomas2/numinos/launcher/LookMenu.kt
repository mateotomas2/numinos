package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import io.github.mateotomas2.numinos.launcher.Look.Amount
import org.json.JSONObject
import kotlin.math.roundToInt

/** The settings of how the home screen looks. It changes behind them: after [onLook] at once, and after [onLetters] the screen has to be made again, with these settings open or not. */
class LookMenu(private val activity: Activity, private val actions: AppActions, private val onLook: () -> Unit, private val onLetters: (Boolean) -> Unit) {
    private val wallpapers = Wallpapers(activity)
    private val panels = Panels(activity)
    private val look = Look(activity)
    private val styles = HomeStyles(activity)

    fun addTo(sheet: Sheet) = sheet.run {
        value(string(R.string.styles), "", R.drawable.ic_styles, ::showStyles)
        if (Wallpapers.IS_POSSIBLE) {
            value(string(R.string.wallpaper), wallpapers.chosen?.nameIn(activity) ?: string(R.string.wallpaper_plain), R.drawable.ic_image, { showAll(wallpapers) })
            value(string(R.string.design_ask), "", R.drawable.ic_chat) { activity.startActivity(Intent(activity, ChatActivity::class.java)) }
        }
        value(string(R.string.design_more), "", R.drawable.ic_settings, ::showMore)
    }

    private fun showMore() = open(R.string.design_more) {
        if (Wallpapers.IS_POSSIBLE) value(string(R.string.panels), nameOfPanels(), R.drawable.ic_glass, ::showPanels)
        val kinds = listOf(look.clockLetter.title, look.letter.title).distinct().joinToString(", ")
        value(string(R.string.letters), kinds, R.drawable.ic_letters, ::showLetters)
        value(string(R.string.spaces), "", R.drawable.ic_spaces, ::showSpaces)
    }

    private fun nameOfPanels() = if (look.isPanelOnApps || look.isPanelOnClock || look.isPanelOnButtons) panels.current.nameIn(activity) else string(R.string.glass_none)

    /** The backgrounds or the panels. */
    private fun showAll(kind: Shaders): Unit = open(if (kind is Panels) R.string.panel_kind else R.string.wallpaper) {
        val chosen = if (kind is Panels) kind.current else kind.chosen
        val adjust = value(string(if (kind is Panels) R.string.panel_adjust else R.string.wallpaper_adjust), "", R.drawable.ic_settings) { showControls(kind) }
        adjust.visibility = visibleIf(chosen?.controls?.isNotEmpty() == true)
        val rows = mutableListOf<View>()
        for (one in if (kind is Panels) kind.all else listOf(null) + kind.all) {
            rows += choice(one?.nameIn(activity) ?: string(R.string.wallpaper_plain), one?.name == chosen?.name) { row ->
                kind.chosen = one
                rows.forEach { mark(it, it == row) }
                adjust.visibility = visibleIf(one?.controls?.isNotEmpty() == true)
                onLook()
            }
        }
        text(string(if (kind is Panels) R.string.panel_about else R.string.wallpaper_about))
        action(string(R.string.wallpaper_make)) { activity.startActivity(Intent(activity, ChatActivity::class.java)) }
        if (kind.own.isNotEmpty()) action(string(if (kind is Panels) R.string.panel_delete else R.string.wallpaper_delete)) { showOwn(kind) }
    }

    /** A color has a slider for each side of it. */
    private fun showControls(kind: Shaders): Unit = open(if (kind is Panels) R.string.panel_adjust else R.string.wallpaper_adjust) {
        val one = (if (kind is Panels) kind.current else kind.chosen) ?: return@open
        for (control in one.controls) {
            fun set(value: Double) {
                kind.setValue(one, control, value)
                onLook()
            }
            if (!control.isColor) {
                val now = (kind.valueOf(one, control) - control.least) / (control.most - control.least)
                slider(control.nameIn(activity), 100, (now * 100).roundToInt(), { activity.getString(R.string.percent, it) }, isSeenAlone = true) {
                    set(control.least + (control.most - control.least) * it / 100)
                }
                continue
            }
            heading(control.nameIn(activity))
            val parts = FloatArray(3).also { Color.colorToHSV(kind.valueOf(one, control).toInt(), it) }
            fun part(title: Int, i: Int, most: Int) = slider(string(title), most, (parts[i] * if (i == 0) 1 else 100).roundToInt(), { "$it" }, isSeenAlone = true) {
                parts[i] = if (i == 0) it.toFloat() else it / 100f
                set(Color.HSVToColor(parts).toDouble())
            }
            part(R.string.color_hue, 0, 360)
            part(R.string.color_strength, 1, 100)
            part(R.string.color_light, 2, 100)
        }
        action(string(R.string.look_reset)) {
            kind.setValues(one.name, JSONObject())
            onLook()
            showControls(kind)
        }
    }

    fun showStyles(): Unit = open(R.string.styles) {
        fun use(style: String) {
            val before = look.letters
            styles.use(style)
            if (look.letters == before) onLook() else onLetters(false)
        }
        button(string(R.string.style_save)) { nameStyle() }
        styles.previous?.let { before -> action(string(R.string.style_previous)) { use(before) } }
        val now = styles.current()
        for ((name, style) in styles.own + styles.ours) choice(name, style == now) {
            dismiss()
            use(style)
        }
        text(string(R.string.style_about))
        if (styles.own.isNotEmpty()) action(string(R.string.style_delete)) {
            open(R.string.style_delete) {
                for (name in styles.own.keys) action(name) {
                    styles.remove(name)
                    showStyles()
                }
            }
        }
    }

    private fun nameStyle() = actions.show(string(R.string.style_save)) {
        val name = add<EditText>(R.layout.category_name)
        name.setHint(R.string.style_hint)
        fun save() {
            val given = name.text.toString().trim()
            if (given.isEmpty()) return
            if (styles.ours.keys.any { it.equals(given, ignoreCase = true) }) return Toast.makeText(activity, R.string.style_taken, Toast.LENGTH_SHORT).show()
            styles.save(given)
            Toast.makeText(activity, R.string.style_saved, Toast.LENGTH_SHORT).show()
        }
        name.setOnEditorActionListener { _, _, _ -> save(); dismiss(); true }
        button(string(R.string.save), ::save)
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        name.requestFocus()
    }

    private fun showOwn(kind: Shaders) = open(if (kind is Panels) R.string.panel_delete else R.string.wallpaper_delete) {
        for (one in kind.own) action(one.name) {
            kind.remove(one.name)
            onLook()
            showAll(kind)
        }
    }

    private fun showPanels() = open(R.string.panels) {
        value(string(R.string.panel_kind), panels.current.nameIn(activity), R.drawable.ic_glass) { showAll(panels) }
        if (panels.current.controls.isNotEmpty()) value(string(R.string.panel_adjust), "", R.drawable.ic_settings) { showControls(panels) }
        if (wallpapers.chosen == null && panels.current.name == Panels.GLASS) text(string(R.string.glass_about))
        val switches = mutableListOf<Pair<View, () -> Boolean>>()
        fun switch(name: Int, now: () -> Boolean, set: (Boolean) -> Unit) {
            switches += choice(string(name), now()) {
                set(!now())
                for ((row, isOn) in switches) mark(row, isOn()) // One can turn another off.
                onLook()
            } to now
        }
        heading(string(R.string.panel_where))
        switch(R.string.glass_apps, { look.isPanelOnApps }) { look.isPanelOnApps = it }
        switch(R.string.glass_clock, { look.isPanelOnClock }) { look.isPanelOnClock = it }
        switch(R.string.panel_buttons, { look.isPanelOnButtons }) { look.isPanelOnButtons = it }
        switch(R.string.glass_numbers, { look.areNumbersGlass }) { look.areNumbersGlass = it }
        heading(string(R.string.panel_shape))
        switch(R.string.panel_split, { look.isPanelSplit }) { look.isPanelSplit = it }
        switch(R.string.panel_border, { look.hasPanelBorder }) { look.hasPanelBorder = it }
        amount(Amount.FROST) { activity.getString(R.string.percent, it) }
        amount(Amount.ROUND) { "$it" }
    }

    /** What changes every screen waits until you lift the finger, with a sample meanwhile. */
    fun showLetters(): Unit = open(R.string.letters) {
        value(string(R.string.letters_clock), look.clockLetter.title) {
            showKinds(R.string.letters_clock, look.clockLetter) {
                look.clockLetter = it
                onLook()
            }
        }
        amount(Amount.CLOCK_SIZE) { "$it" }
        val clock = look.clockLetter
        slider(R.string.clock_weight, clock.boldest / 10 - clock.lightest / 10, look[Amount.CLOCK_WEIGHT].coerceIn(clock.lightest, clock.boldest) / 10 - clock.lightest / 10, { "${clock.lightest + it * 10}" }, isSeenAlone = true) {
            look[Amount.CLOCK_WEIGHT] = clock.lightest + it * 10
            onLook()
        }
        value(string(R.string.letters_rest), look.letter.title) {
            showKinds(R.string.letters_rest, look.letter) {
                look.letter = it
                onLetters(true)
            }
        }
        val sample = text(string(R.string.letters_sample))
        val size = sample.textSize
        val current = (LetterSize.of(activity) * 100).roundToInt()
        slider(R.string.letters_everywhere, LetterSize.MOST - LetterSize.LEAST, current - LetterSize.LEAST, { activity.getString(R.string.percent, LetterSize.LEAST + it) }, onChosen = {
            if (it + LetterSize.LEAST != current) {
                LetterSize.set(activity, (LetterSize.LEAST + it) / 100f)
                onLetters(true)
            }
        }) { sample.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * (LetterSize.LEAST + it) / current) }
        val weights = Look.WEIGHTS.keys.toList()
        val names = listOf(R.string.weight_light, R.string.weight_normal, R.string.weight_medium)
        slider(R.string.letters_weight, weights.lastIndex, weights.indexOf(look.weight), { string(names[it]) }, onChosen = {
            if (weights[it] != look.weight) {
                look.weight = weights[it]
                onLetters(true)
            }
        }) { sample.typeface = look.letter.at(weights[it], activity.resources) }
        action(string(R.string.look_reset)) {
            look.resetLetters()
            onLetters(true)
        }
    }

    /** Each one written with its own letter. */
    private fun showKinds(title: Int, current: Letter, onTap: (Letter) -> Unit) = open(title) {
        val rows = mutableListOf<View>()
        for (one in Letter.entries) {
            rows += choice(one.title, one == current) { row ->
                rows.forEach { mark(it, it == row) }
                onTap(one)
            }.also { it.findViewById<TextView>(R.id.label).typeface = one.at(400, activity.resources) }
        }
    }

    private fun showSpaces(): Unit = open(R.string.spaces) {
        val all = arrayOf(Amount.CLOCK_HEIGHT, Amount.CLOCK_GAP, Amount.ROWS, Amount.MARGINS, Amount.LETTERS)
        if (!look.places.isEmpty) {
            text(string(R.string.places_about))
            action(string(R.string.places_reset)) {
                look.places = Spots.NONE
                onLook()
                showSpaces()
            }
        }
        for (one in all) amount(one) { "$it" }
        action(string(R.string.look_reset)) {
            look.reset(*all)
            onLook()
            showSpaces()
        }
    }

    private fun Sheet.amount(one: Amount, textOf: (Int) -> String) = slider(one.title, one.most - one.least, look[one] - one.least, { textOf(one.least + it) }, isSeenAlone = true) {
        look[one] = one.least + it
        onLook()
    }

    /** Without darkening the home screen, to see how it changes. */
    private fun open(title: Int, fill: Sheet.() -> Unit) = actions.show(string(title)) {
        window!!.setDimAmount(0f)
        fill()
    }

    private fun string(id: Int) = activity.getString(id)
}
