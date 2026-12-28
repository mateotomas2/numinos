package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import androidx.core.content.edit

/** Counts how a [gesture] goes, to tell which way of choosing apps works. It never leaves the phone. */
class GestureLog(private val prefs: SharedPreferences, private val gesture: String) {

    val opened get() = count(OPENED)
    val searched get() = count(SEARCHED)
    val cancelled get() = count(CANCELLED)

    /** Apps left so soon that they were surely not the one you wanted. */
    val mistaken get() = count(MISTAKEN)

    /** From touching the screen to opening the app. */
    val averageMillis get() = if (opened == 0L) 0 else count(MILLIS) / opened
    val isEmpty get() = opened + searched + cancelled == 0L

    fun add(end: AppCarousel.End, millis: Long) = when (end) {
        AppCarousel.End.OPENED -> {
            add(OPENED, 1)
            add(MILLIS, millis)
        }
        AppCarousel.End.SEARCHED -> add(SEARCHED, 1)
        AppCarousel.End.CANCELLED -> add(CANCELLED, 1)
    }

    fun addMistake() = add(MISTAKEN, 1)

    private fun key(what: String) = "gesture_${gesture}_$what"
    private fun count(what: String) = prefs.getLong(key(what), 0)
    private fun add(what: String, more: Long) = prefs.edit { putLong(key(what), count(what) + more) }

    private companion object {
        const val OPENED = "opened"
        const val SEARCHED = "searched"
        const val CANCELLED = "cancelled"
        const val MISTAKEN = "mistaken"
        const val MILLIS = "millis"
    }
}
