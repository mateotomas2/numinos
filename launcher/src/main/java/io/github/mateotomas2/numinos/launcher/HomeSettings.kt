package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.edit

/** Which apps the home screen shows. */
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

    /** What to choose from. Both hear each change, while the sheet stays open. */
    fun fill(sheet: Sheet, onShown: () -> Unit, onCount: () -> Unit) = sheet.run {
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
        amount = add(R.layout.sheet_amount)
        amount.visibility = visibleIf(shown != Shown.NONE)
        val number = amount.findViewById<TextView>(R.id.number)
        number.text = "$count"
        amount.findViewById<SeekBar>(R.id.bar).run {
            max = MOST - LEAST
            progress = count - LEAST
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    count = LEAST + progress
                    number.text = "$count"
                    onCount()
                }
            })
        }
        heading(context.getString(R.string.work_not_measured))
        heading(context.getString(R.string.gestures))
        text(context.getString(R.string.gestures_about))
    }

    private companion object {
        const val LEAST = 3
        const val MOST = 15
    }
}
