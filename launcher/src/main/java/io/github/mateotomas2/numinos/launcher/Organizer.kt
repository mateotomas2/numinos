package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Remembers which apps are pinned under the clock and which categories each app is in. One doesn't depend on the other.
 * Categories stay in the order they were created and vanish when empty. Apps that are missing right now are left out of
 * what it returns, but it remembers them in case they come back.
 */
class Organizer(private val prefs: SharedPreferences) {

    private val byCategory = LinkedHashMap<String, MutableSet<String>>()
    private val pinned: MutableSet<String>

    init {
        // Version 0.3.0 only had pinned apps in categories, saved as "pins".
        val saved = JSONArray(prefs.getString("categories", null) ?: prefs.getString("pins", "[]"))
        for (i in 0 until saved.length()) {
            val apps = saved.getJSONObject(i).getJSONArray("apps")
            byCategory[saved.getJSONObject(i).getString("category")] = List(apps.length()) { apps.getString(it) }.toMutableSet()
        }
        pinned = (prefs.getStringSet("pinned", null) ?: byCategory.values.flatten()).toMutableSet()
    }

    fun isPinned(app: App) = app.key in pinned

    fun setPinned(app: App, pin: Boolean) {
        if (pin) pinned += app.key else pinned -= app.key
        save()
    }

    /** The categories that hold at least one of these apps. */
    fun categoriesIn(apps: List<App>) = byCategory.keys.filter { category -> apps.any { isIn(it, category) } }

    fun isIn(app: App, category: String) = byCategory[category]?.contains(app.key) == true

    /** Replaces the app's categories. A name that only differs in case from an existing category means that one. */
    fun setCategories(app: App, categories: List<String>) {
        byCategory.values.forEach { it -= app.key }
        for (category in categories) {
            val name = byCategory.keys.find { it.equals(category, ignoreCase = true) } ?: category
            byCategory.getOrPut(name) { mutableSetOf() } += app.key
        }
        byCategory.values.removeAll { it.isEmpty() }
        save()
    }

    /** Pinned apps without a category come first, under null. An app in several categories shows once, in the first. */
    fun pinnedGroups(all: List<App>): List<Pair<String?, List<App>>> {
        val groups = all.filter(::isPinned).groupBy { app -> byCategory.keys.find { isIn(app, it) } }
        return (listOf(null) + byCategory.keys).mapNotNull { category -> groups[category]?.let { category to it } }
    }

    private fun save() {
        val json = JSONArray(byCategory.map { (category, apps) ->
            JSONObject().put("category", category).put("apps", JSONArray(apps))
        })
        prefs.edit().putString("categories", json.toString()).putStringSet("pinned", pinned.toSet()).apply()
    }
}
