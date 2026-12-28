package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import org.json.JSONObject

/** Remembers when each app was opened from here: all there is to know about work apps, or without the usage permission. */
class Recents(private val prefs: SharedPreferences) {

    // The chat also adds to them, so it always reads what is saved.
    private val opened: Map<String, Long>
        get() = JSONObject(prefs.getString("opened", null) ?: "{}").run { keys().asSequence().associateWith { getLong(it) } }

    fun add(app: App) {
        val opened = (opened + (app.key to System.currentTimeMillis())).entries.sortedByDescending { it.value }.take(REMEMBERED).associate { it.toPair() }
        prefs.edit().putString("opened", JSONObject(opened).toString()).apply()
    }

    /** The last apps used, newest first. [seen] is what Android knows, by package. */
    fun latest(all: List<App>, seen: Map<String, Long>, count: Int): List<App> {
        val opened = opened
        return all
            .map { it to maxOf(opened[it.key] ?: 0, seen.of(it)) }
            .filter { (_, time) -> time > 0 }
            // Some apps have several icons, and Android doesn't say which was used: prefer the one opened from here.
            .sortedWith(compareByDescending<Pair<App, Long>> { it.second }.thenByDescending { opened[it.first.key] ?: 0 })
            .map { it.first }
            .distinctBy { if (it.shortcut != null) it.key else it.user to it.packageName }
            .take(count)
    }

    private companion object {
        const val REMEMBERED = 30
    }
}
