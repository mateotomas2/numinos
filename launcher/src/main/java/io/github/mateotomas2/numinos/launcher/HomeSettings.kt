package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.LocalDate

/** Which apps the home screen shows, and the phrase under the clock. */
class HomeSettings(private val prefs: SharedPreferences) {

    enum class Shown(val title: Int, val short: Int = title) {
        RECENT(R.string.show_recent, R.string.show_recent_short),
        TODAY(R.string.period_today, R.string.show_today_short),
        WEEK(R.string.period_week, R.string.show_week_short),
        MONTH(R.string.period_month, R.string.show_month_short),
        ALWAYS(R.string.period_always, R.string.show_always_short),
        NONE(R.string.show_none);

        val isByUse get() = this != RECENT && this != NONE
    }

    var shown: Shown
        get() = when (val saved = prefs.getString("home_shown", null)) {
            OLD_FIRST, OLD_LAST -> Shown.WEEK
            else -> Shown.entries.find { it.name == saved } ?: Shown.RECENT
        }
        set(value) {
            val isLast = isMostUsedLast // An old choice said both things at once.
            prefs.edit {
                putString("home_shown", value.name)
                putBoolean("home_most_last", isLast)
            }
        }

    /** The most used one goes at the bottom, nearer the thumb. */
    var isMostUsedLast: Boolean
        get() = prefs.getBoolean("home_most_last", prefs.getString("home_shown", null) == OLD_LAST)
        set(value) = prefs.edit { putBoolean("home_most_last", value) }

    var count: Int
        get() = prefs.getInt("home_count", 5)
        set(value) = prefs.edit { putInt("home_count", value) }

    /** One in each line. */
    var phrases: String
        get() = prefs.getString("phrases", "")!!
        set(value) = prefs.edit { putString("phrases", value) }

    /** That of today, if you wrote any. */
    val phrase: String?
        get() = phrases.lines().map { it.trim() }.filter { it.isNotEmpty() }.let { if (it.isEmpty()) null else it[(LocalDate.now().toEpochDay() % it.size).toInt()] }

    var phraseSize: Int
        get() = prefs.getInt("phrase_size", 18)
        set(value) = prefs.edit { putInt("phrase_size", value) }

    companion object {
        private const val OLD_FIRST = "MOST_USED_FIRST" // Until 0.21.1.
        private const val OLD_LAST = "MOST_USED_LAST"
        const val LEAST = 3
        const val MOST = 15
        const val SMALLEST = 12
        const val LARGEST = 36
    }
}
