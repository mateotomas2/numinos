package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.LocalDate

/** Which apps the home screen shows, and the phrase under the clock. */
class HomeSettings(private val prefs: SharedPreferences) {

    enum class Shown(val title: Int, val short: Int = title) {
        RECENT(R.string.show_recent, R.string.show_recent_short),
        MOST_USED_FIRST(R.string.show_most_first, R.string.show_most_short),
        MOST_USED_LAST(R.string.show_most_last, R.string.show_most_short),
        NONE(R.string.show_none);

        val isByUse get() = this == MOST_USED_FIRST || this == MOST_USED_LAST
    }

    var shown: Shown
        get() = Shown.entries.find { it.name == prefs.getString("home_shown", null) } ?: Shown.RECENT
        set(value) = prefs.edit { putString("home_shown", value.name) }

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
        const val LEAST = 3
        const val MOST = 15
        const val SMALLEST = 12
        const val LARGEST = 36
    }
}
