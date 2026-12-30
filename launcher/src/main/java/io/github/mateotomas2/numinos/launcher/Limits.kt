package io.github.mateotomas2.numinos.launcher

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject
import java.time.LocalDate

/** How long you want to use each app per day at most, by package. It always reads what is saved, as several screens change it. */
class Limits(context: Context) {

    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** In milliseconds, or null without a limit. */
    fun of(app: App) = if (app.isMeasured) read(LIMITS).millis(app.packageName) else null

    /** The same for today, with the time you added. Null also when you lifted it for today. */
    fun today(packageName: String): Long? {
        val limit = read(LIMITS).millis(packageName) ?: return null
        val added = extras().millis(packageName) ?: return limit
        return if (added == LIFTED) null else maxOf(limit, added)
    }

    fun today(app: App) = if (app.isMeasured) today(app.packageName) else null

    /** Null takes it away. */
    fun set(app: App, millis: Long?) {
        save(LIMITS, read(LIMITS).put(app.packageName, millis))
        save(EXTRAS, extras().put(app.packageName, null)) // A new limit counts from now on.
    }

    /** Until its time today reaches this. */
    fun extend(app: App, until: Long) = save(EXTRAS, extras().put(app.packageName, until))

    fun lift(app: App) = extend(app, LIFTED)

    val packages get() = read(LIMITS).keys().asSequence().toList()

    val isEmpty get() = read(LIMITS).length() == 0

    /** What was added lasts until midnight. */
    private fun extras() = LocalDate.now().toString().let { day ->
        read(EXTRAS).takeIf { it.optString(DAY) == day } ?: JSONObject().put(DAY, day)
    }

    private fun JSONObject.millis(packageName: String) = if (has(packageName)) getLong(packageName) else null
    private fun read(what: String) = JSONObject(prefs.getString(what, null) ?: "{}")
    private fun save(what: String, value: JSONObject) = prefs.edit { putString(what, value.toString()) }

    private companion object {
        const val LIMITS = "limits"
        const val EXTRAS = "limit_extras"
        const val DAY = "day" // No package has a name without a dot.
        const val LIFTED = Long.MAX_VALUE
    }
}
