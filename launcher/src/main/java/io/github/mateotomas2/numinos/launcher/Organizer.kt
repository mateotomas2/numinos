package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Remembers which apps are pinned and the category of each app, if any. One doesn't depend on the other.
 * New categories go last, and they vanish when empty. Apps that are missing right now are left out of
 * what it returns, but it remembers them in case they come back.
 */
class Organizer(private val prefs: SharedPreferences) {

    private var byCategory: LinkedHashMap<String, MutableSet<String>>
    private val pinned: MutableSet<String>
    private val ids = JSONObject(prefs.getString("ai_app_ids", null) ?: "{}")

    init {
        // Version 0.3.0 only had pinned apps in categories, saved as "pins".
        byCategory = parse(prefs.getString("categories", null) ?: prefs.getString("pins", null) ?: "[]")
        pinned = (prefs.getStringSet("pinned", null) ?: byCategory.values.flatten()).toMutableSet()
    }

    fun isPinned(app: App) = app.key in pinned

    fun setPinned(app: App, pin: Boolean) {
        if (pin) pinned += app.key else pinned -= app.key
        save()
    }

    /** The categories that hold at least one of these apps. */
    fun categoriesIn(apps: List<App>) = byCategory.keys.filter { category -> apps.any { isIn(it, category) } }

    /** Also those whose apps are missing right now. */
    val allCategories get() = byCategory.keys.toList()

    fun categoryOf(app: App) = byCategory.keys.find { isIn(app, it) }

    fun isIn(app: App, category: String) = byCategory[category]?.contains(app.key) == true

    /** Moves the app to [category], or out of any. A name that only differs in case from an existing category means that one. */
    fun setCategory(app: App, category: String?) {
        prefs.edit().remove("categories_before").apply() // Undoing would lose this change.
        put(app, category)
        save()
    }

    /**
     * Replaces the category of these apps and leaves the others alone. [isNewChange] starts what [undo] reverts;
     * without it, this adds to the change before. [by] is the chat that asks for it.
     */
    fun arrange(categories: Map<App, String?>, isNewChange: Boolean, by: String) {
        rememberForUndo(isNewChange, by)
        categories.forEach { (app, name) -> put(app, name) }
        save()
    }

    /** Merges the two if [to] already exists. */
    fun rename(from: String, to: String, isNewChange: Boolean, by: String) {
        rememberForUndo(isNewChange, by)
        val renamed = LinkedHashMap<String, MutableSet<String>>()
        val target = byCategory.keys.find { it != from && it.equals(to, ignoreCase = true) } ?: to
        for ((category, apps) in byCategory) renamed.getOrPut(if (category == from) target else category) { mutableSetOf() } += apps
        byCategory = renamed
        save()
    }

    fun setOrder(names: List<String>) {
        prefs.edit().remove("categories_before").apply()
        sort(names)
        save()
    }

    fun arrangeOrder(names: List<String>, isNewChange: Boolean, by: String) {
        rememberForUndo(isNewChange, by)
        sort(names)
        save()
    }

    /** Categories that are not in [names], such as those of the other profile, keep their place. */
    private fun sort(names: List<String>) {
        val next = names.filter { it in byCategory }.distinct().iterator()
        byCategory = byCategory.keys.map { if (it in names) next.next() else it }.associateWithTo(LinkedHashMap()) { byCategory.getValue(it) }
    }

    private fun rememberForUndo(isNewChange: Boolean, by: String) {
        if (isNewChange || by != changedBy) prefs.edit().putString("categories_before", serialize()).putString("categories_changed_by", by).apply()
    }

    /** The chat that made the change that [undo] reverts, or null if there is nothing to undo. */
    val changedBy: String? get() = if (prefs.contains("categories_before")) prefs.getString("categories_changed_by", null) else null

    /** A number for the app that never changes, as saved chats refer to it. */
    @Synchronized
    fun idOf(app: App): Int {
        if (!ids.has(app.key)) {
            ids.put(app.key, ids.length() + 1)
            prefs.edit().putString("ai_app_ids", ids.toString()).apply()
        }
        return ids.getInt(app.key)
    }

    fun undo() {
        byCategory = parse(prefs.getString("categories_before", null) ?: return)
        prefs.edit().remove("categories_before").apply()
        save()
    }

    private fun put(app: App, category: String?) {
        byCategory.values.forEach { it -= app.key }
        if (category == null) return
        val name = byCategory.keys.find { it.equals(category, ignoreCase = true) } ?: category
        byCategory.getOrPut(name) { mutableSetOf() } += app.key
    }

    /** Pinned apps without a category come first, under null. */
    fun pinnedGroups(all: List<App>): List<Pair<String?, List<App>>> {
        val groups = all.filter(::isPinned).groupBy(::categoryOf)
        return (listOf(null) + byCategory.keys).mapNotNull { category -> groups[category]?.let { category to it } }
    }

    private fun save() {
        byCategory.values.removeAll { it.isEmpty() }
        prefs.edit().putString("categories", serialize()).putStringSet("pinned", pinned.toSet()).apply()
    }

    private fun serialize() = JSONArray(byCategory.map { (category, apps) ->
        JSONObject().put("category", category).put("apps", JSONArray(apps))
    }).toString()

    /** Until version 0.20.0 an app could be in several categories. It stays in the first. */
    private fun parse(json: String): LinkedHashMap<String, MutableSet<String>> {
        val seen = mutableSetOf<String>()
        return JSONArray(json).objects().associateTo(LinkedHashMap()) { saved ->
            val apps = saved.getJSONArray("apps")
            saved.getString("category") to List(apps.length()) { apps.getString(it) }.filter(seen::add).toMutableSet()
        }
    }

    companion object {
        private var shared: Organizer? = null

        /** Everyone uses the same one, so neither overwrites the other's changes. Main thread only. */
        fun of(context: Context) = shared
            ?: Organizer(context.applicationContext.getSharedPreferences("launcher", Context.MODE_PRIVATE)).also { shared = it }
    }
}
