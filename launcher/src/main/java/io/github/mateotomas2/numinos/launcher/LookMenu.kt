package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import io.github.mateotomas2.numinos.launcher.Look.Amount
import kotlin.math.roundToInt

/** The settings of how the home screen looks. It changes behind them: after [onLook] at once, and after [onLetters] the screen has to be made again. */
class LookMenu(private val activity: Activity, private val actions: AppActions, private val onLook: () -> Unit, private val onLetters: () -> Unit) {
    private val wallpapers = Wallpapers(activity)
    private val look = Look(activity)

    fun addTo(sheet: Sheet) = sheet.run {
        if (Wallpapers.IS_POSSIBLE) {
            value(string(R.string.wallpaper), wallpapers.chosen?.nameIn(activity) ?: string(R.string.wallpaper_plain), R.drawable.ic_image, ::showWallpapers)
            value(string(R.string.glass), string(nameOfGlass()), R.drawable.ic_glass, ::showGlass)
        }
        val kinds = listOf(look.clockLetter.title, look.letter.title).distinct().joinToString(", ")
        value(string(R.string.letters), kinds, R.drawable.ic_letters, ::showLetters)
        value(string(R.string.spaces), "", R.drawable.ic_spaces, ::showSpaces)
    }

    private fun nameOfGlass() = when {
        look.isGlassOnApps && look.isGlassOnClock -> R.string.glass_both
        look.isGlassOnApps -> R.string.glass_apps
        look.isGlassOnClock -> R.string.glass_clock
        else -> R.string.glass_none
    }

    private fun showWallpapers(): Unit = open(R.string.wallpaper) {
        val chosen = wallpapers.chosen
        val rows = mutableListOf<View>()
        for (one in listOf(null) + wallpapers.all) {
            rows += choice(one?.nameIn(activity) ?: string(R.string.wallpaper_plain), one?.name == chosen?.name) { row ->
                wallpapers.chosen = one
                rows.forEach { mark(it, it == row) }
                onLook()
            }
        }
        text(string(R.string.wallpaper_about))
        action(string(R.string.wallpaper_make)) { activity.startActivity(Intent(activity, ChatActivity::class.java)) }
        if (wallpapers.own.isNotEmpty()) action(string(R.string.wallpaper_delete), ::showOwn)
    }

    private fun showOwn() = open(R.string.wallpaper_delete) {
        for (one in wallpapers.own) action(one.name) {
            wallpapers.remove(one.name)
            onLook()
            showWallpapers()
        }
    }

    private fun showGlass() = open(R.string.glass) {
        if (wallpapers.chosen == null) text(string(R.string.glass_about))
        choice(string(R.string.glass_apps), look.isGlassOnApps) { row ->
            look.isGlassOnApps = !row.isSelected
            mark(row, look.isGlassOnApps)
            onLook()
        }
        choice(string(R.string.glass_clock), look.isGlassOnClock) { row ->
            look.isGlassOnClock = !row.isSelected
            mark(row, look.isGlassOnClock)
            onLook()
        }
        amount(Amount.BLUR) { activity.getString(R.string.percent, it) }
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
                onLetters()
            }
        }
        val sample = text(string(R.string.letters_sample))
        val size = sample.textSize
        val current = (LetterSize.of(activity) * 100).roundToInt()
        slider(R.string.letters_everywhere, LetterSize.MOST - LetterSize.LEAST, current - LetterSize.LEAST, { activity.getString(R.string.percent, LetterSize.LEAST + it) }, onChosen = {
            if (it + LetterSize.LEAST != current) {
                LetterSize.set(activity, (LetterSize.LEAST + it) / 100f)
                onLetters()
            }
        }) { sample.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * (LetterSize.LEAST + it) / current) }
        val weights = Look.WEIGHTS.keys.toList()
        val names = listOf(R.string.weight_light, R.string.weight_normal, R.string.weight_medium)
        slider(R.string.letters_weight, weights.lastIndex, weights.indexOf(look.weight), { string(names[it]) }, onChosen = {
            if (weights[it] != look.weight) {
                look.weight = weights[it]
                onLetters()
            }
        }) { sample.typeface = look.letter.at(weights[it], activity.resources) }
        action(string(R.string.look_reset)) {
            look.resetLetters()
            onLetters()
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
