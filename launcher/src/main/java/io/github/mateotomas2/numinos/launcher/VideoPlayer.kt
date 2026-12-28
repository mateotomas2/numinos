package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit

/** The app that opens your videos: YouTube or SmartTube. */
object VideoPlayer {
    private const val YOUTUBE = "com.google.android.youtube"

    /** Its stable and beta versions, with their names of now and of before. */
    private val SMART_TUBE = listOf(
        "org.smarttube.stable", "org.smarttube.beta", "app.smarttube", "app.smarttube.fdroid",
        "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta",
    )

    /** The one installed, if any. */
    fun smartTube(context: Context) = SMART_TUBE.find {
        try {
            context.packageManager.getPackageInfo(it, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun isSmartTube(context: Context) = prefs(context).getBoolean("smart_tube", false)

    fun choose(context: Context, isSmartTube: Boolean) = prefs(context).edit { putBoolean("smart_tube", isSmartTube) }

    /** YouTube also if you uninstalled the other. */
    fun packageOf(context: Context) = (if (isSmartTube(context)) smartTube(context) else null) ?: YOUTUBE

    private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
}
