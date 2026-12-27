package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** The apps kept under the clock, by category. Categories stay in the order they were created and vanish when empty. */
class Pins(private val prefs: SharedPreferences) {

    private val byCategory = LinkedHashMap<String, MutableList<String>>()

    init {
        val saved = JSONArray(prefs.getString("pins", "[]"))
        for (i in 0 until saved.length()) {
            val apps = saved.getJSONObject(i).getJSONArray("apps")
            byCategory[saved.getJSONObject(i).getString("category")] = MutableList(apps.length()) { apps.getString(it) }
        }
    }

    fun categoryOf(app: App) = byCategory.entries.find { app.key in it.value }?.key

    /** Leaves out apps that are missing right now, but remembers them in case they come back. */
    fun grouped(all: List<App>): Map<String, List<App>> =
        byCategory.mapValues { (_, keys) -> all.filter { it.key in keys } }.filterValues { it.isNotEmpty() }

    /** Pins the app, or moves it if it was pinned elsewhere. Returns the category used, which may differ in case. */
    fun put(app: App, category: String): String {
        val name = byCategory.keys.find { it.equals(category, ignoreCase = true) } ?: category
        byCategory.values.forEach { it.remove(app.key) }
        byCategory.getOrPut(name) { mutableListOf() }.add(app.key)
        save()
        return name
    }

    fun remove(app: App) {
        byCategory.values.forEach { it.remove(app.key) }
        save()
    }

    private fun save() {
        byCategory.values.removeAll { it.isEmpty() }
        val json = JSONArray(byCategory.map { (category, apps) ->
            JSONObject().put("category", category).put("apps", JSONArray(apps))
        })
        prefs.edit().putString("pins", json.toString()).apply()
    }
}
