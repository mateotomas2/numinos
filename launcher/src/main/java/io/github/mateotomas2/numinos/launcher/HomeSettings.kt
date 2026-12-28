package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import kotlin.math.roundToInt

/** Which apps the home screen shows, and the other choices of the settings. */
class HomeSettings(private val prefs: SharedPreferences) {

    enum class Shown(val title: Int) {
        RECENT(R.string.show_recent), MOST_USED_FIRST(R.string.show_most_first), MOST_USED_LAST(R.string.show_most_last), NONE(R.string.show_none);

        val isByUse get() = this == MOST_USED_FIRST || this == MOST_USED_LAST
    }

    var shown: Shown
        get() = Shown.entries.find { it.name == prefs.getString("home_shown", null) } ?: Shown.RECENT
        set(value) = prefs.edit { putString("home_shown", value.name) }

    var count: Int
        get() = prefs.getInt("home_count", 5)
        set(value) = prefs.edit { putInt("home_count", value) }

    /** What to choose from. [onShown] and [onCount] hear each change, while the sheet stays open. After [onLetters] the screen has to be made again. */
    fun fill(sheet: Sheet, onShown: () -> Unit, onCount: () -> Unit, onLetters: () -> Unit) = sheet.run {
        heading(context.getString(R.string.on_home))
        val choices = mutableMapOf<Shown, View>()
        lateinit var amount: View
        for (one in Shown.entries) {
            choices[one] = choice(context.getString(one.title), one == shown) {
                shown = one
                choices.forEach { (each, row) -> mark(row, each == one) }
                amount.visibility = visibleIf(one != Shown.NONE)
                onShown()
            }
        }
        amount = slider(R.string.how_many, MOST - LEAST, count - LEAST, { "${LEAST + it}" }) {
            count = LEAST + it
            onCount()
        }
        amount.visibility = visibleIf(shown != Shown.NONE)
        heading(context.getString(R.string.work_not_measured))
        letters(onLetters)
        players()
        heading(context.getString(R.string.gestures))
        text(context.getString(R.string.gestures_about))
    }

    /** Its name takes the size chosen, and the rest when you lift the finger. */
    private fun Sheet.letters(onChosen: () -> Unit) {
        val sizes = LetterSize.CHOICES
        val current = LetterSize.of(context)
        lateinit var name: TextView
        val row = slider(
            R.string.letters_everywhere, sizes.lastIndex, sizes.indexOf(current).coerceAtLeast(0), { context.getString(R.string.percent, (sizes[it] * 100).roundToInt()) },
            onChosen = {
                if (sizes[it] != LetterSize.of(context)) {
                    LetterSize.set(context, sizes[it])
                    onChosen()
                }
            },
        ) { name.textSize = 18 * sizes[it] / current }
        name = row.findViewById(R.id.amount_title)
    }

    private fun Sheet.players() {
        heading(context.getString(R.string.open_videos_with))
        val rows = mutableListOf<View>()
        for (isSmartTube in listOf(false, true)) {
            rows += choice(if (isSmartTube) "SmartTube" else "YouTube", isSmartTube == VideoPlayer.isSmartTube(context)) { row ->
                if (isSmartTube && VideoPlayer.smartTube(context) == null) {
                    Toast.makeText(context, R.string.no_smart_tube, Toast.LENGTH_LONG).show()
                } else {
                    VideoPlayer.choose(context, isSmartTube)
                    rows.forEach { mark(it, it == row) }
                }
            }
        }
    }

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
        const val LEAST = 3
        const val MOST = 15
    }
}
