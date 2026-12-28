package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit

/** The size of the letters in all of NuminOS, on top of the one chosen in Android. */
object LetterSize {
    val CHOICES = listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f)

    fun of(context: Context) = prefs(context).getFloat("letter_size", 1f)

    fun set(context: Context, size: Float) = prefs(context).edit { putFloat("letter_size", size) }

    /** For attachBaseContext of every activity. */
    fun wrap(base: Context): Context {
        val size = of(base)
        if (size == 1f) return base
        return base.createConfigurationContext(Configuration().apply { fontScale = base.resources.configuration.fontScale * size })
    }

    private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
}
