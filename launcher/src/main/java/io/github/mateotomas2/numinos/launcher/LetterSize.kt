package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit

/** The size of the letters in all of NuminOS, on top of the one chosen in Android. */
object LetterSize {
    const val KEY = "letter_size"

    /** In percent. */
    const val LEAST = 80
    const val MOST = 150

    fun of(context: Context) = prefs(context).getFloat(KEY, 1f)

    fun set(context: Context, size: Float) = prefs(context).edit { putFloat(KEY, size) }

    /** For attachBaseContext of every activity. */
    fun wrap(base: Context): Context {
        val size = of(base)
        if (size == 1f) return base
        return base.createConfigurationContext(Configuration().apply { fontScale = base.resources.configuration.fontScale * size })
    }

    private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
}
