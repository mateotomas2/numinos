package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the model can do on the phone: arrange the apps into categories, show some of them and, if you share it, see how long you use them. Use it on the main thread. */
class CategoryTools(private val context: Context, private val chatId: String) {

    private val organizer = Organizer.of(context)

    /** The apps the model may see and change. */
    var apps: List<App> = emptyList()

    /** Apps that changed category since [startTurn]. */
    val changed = mutableSetOf<String>()

    /** Also true if only the order of the categories changed. */
    var hasChanged = false
        private set

    fun startTurn() {
        changed.clear()
        hasChanged = false
    }

    /** The apps as they are right now. */
    fun list() = JSONObject().put("categories_in_order", JSONArray(organizer.categoriesIn(apps))).put("apps", JSONArray(apps.map { app ->
        JSONObject()
            .put("id", idOf(app))
            .put("name", app.label)
            .put("package", app.packageName)
            .put("work", app.isWork)
            .put("shortcut", app.shortcut != null)
            .put("category", organizer.categoryOf(app) ?: JSONObject.NULL)
    })).toString()

    var sharesUsage = false

    /** What Android knows about each package. Only needed when the model asks for it. */
    var habits: Map<String, Usage.Habit> = emptyMap()

    private fun usage(): Outcome {
        if (!sharesUsage) {
            val answer = "Error: the person doesn't share how long they use their apps. If they want to, they can turn on " +
                "\"${context.getString(R.string.share_usage)}\" in the ⋮ menu, \"${context.getString(R.string.privacy)}\", and ask again."
            return Outcome(answer, context.getString(R.string.tool_usage_off), emptyList(), true)
        }
        val rows = apps.map { app ->
            val habit = if (app.isMeasured) habits[app.packageName] else null
            val row = JSONObject().put("id", idOf(app)).put("name", app.label)
            if (!app.isMeasured) return@map row.put("unknown", true)
            row.put("minutes_last_30_days", (habit?.millis ?: 0) / 60_000)
                .put("last_used", habit?.lastUsed?.toString() ?: JSONObject.NULL)
                .put("installed", Instant.ofEpochMilli(app.info!!.firstInstallTime).atZone(ZoneId.systemDefault()).toLocalDate().toString())
        }
        val most = apps.filter { it.isMeasured }.map { it.label to (habits[it.packageName]?.millis ?: 0) }.sortedByDescending { it.second }
        return Outcome(
            JSONObject().put("today", LocalDate.now().toString()).put("apps", JSONArray(rows)).toString(),
            context.getString(R.string.tool_usage_done), most.map { (name, millis) -> "$name: ${context.duration(millis)}" }, false,
        )
    }

    /** An earlier answer of [usage], without what you no longer share. */
    fun stillShared(usage: String): String {
        if (!sharesUsage) return "The person no longer shares this."
        val shared = apps.map { idOf(it) }.toSet()
        val answer = JSONObject(usage)
        return answer.put("apps", JSONArray(answer.getJSONArray("apps").objects().filter { it.getInt("id") in shared })).toString()
    }

    val tools = listOf(
        Tool(LIST, "The apps on the phone, with their ids and current category, and the order of the categories.", changes = false) {
            Outcome(list(), context.getString(R.string.tool_list_done), listOf(apps.joinToString { it.label }), false)
        },
        Tool(
            USAGE,
            "How long the person used each app in about the last 30 days, and when they last used it. A null last_used means that the phone has no record. " +
                "Work apps are unknown, not unused.",
            changes = false,
        ) { usage() },
        Tool(
            "set_categories",
            "Puts apps in categories, creating them if needed. An app can only be in one, so each app listed leaves the one it was in. Apps not listed stay as they are.",
            """"categories":{"type":"array","items":{"type":"object","additionalProperties":false,"required":["name","apps"],"properties":{
                "name":{"type":"string"},"apps":{"type":"array","items":{"type":"integer"},"description":"App ids"}}}}""",
        ) { setCategories(it.getJSONArray("categories")) },
        Tool(
            "rename_category", "Renames a category. If the new name already exists, the two are merged.",
            """"from":{"type":"string","description":"Its exact current name"},"to":{"type":"string"}""",
        ) { rename(it.getString("from"), it.getString("to")) },
        Tool(
            "order_categories", "Changes the order in which the categories appear. Those you leave out go after, as they are now.",
            """"categories":{"type":"array","items":{"type":"string"},"description":"Exact names, first to last"}""",
        ) { order(it.getJSONArray("categories")) },
        Tool(
            SHOW, "Shows apps to the person as cards with the icon and the name. Tapping one opens its Android page.",
            """"apps":{"type":"array","items":{"type":"object","additionalProperties":false,"required":["id"],"properties":{
                "id":{"type":"integer"},"note":{"type":"string","description":"Why it is here, in a few words of the person's language, such as: not opened since May"}}}}""",
            changes = false,
        ) { show(it.getJSONArray("apps")) },
        Tool(
            "clear_categories", "Leaves apps without a category. A category with no apps left disappears.",
            """"apps":{"type":"array","items":{"type":"integer"},"description":"App ids"}""",
        ) { clear(it.getJSONArray("apps")) },
    )

    private fun setCategories(categories: JSONArray): Outcome {
        val chosen = LinkedHashMap<App, String?>()
        val unknown = mutableListOf<Any>()
        val lines = mutableListOf<String>()
        for (category in categories.objects()) {
            val name = clean(category.getString("name")) ?: return failure("a category has no name")
            val members = find(category.getJSONArray("apps"), unknown)
            for (app in members) chosen[app] = name
            if (members.isNotEmpty()) lines += "$name: ${members.joinToString { it.label }}"
        }
        return apply(chosen, unknown, R.string.tool_set_done, lines)
    }

    private fun rename(from: String, to: String): Outcome {
        val name = clean(to) ?: return failure("the new name is empty")
        val members = apps.filter { organizer.isIn(it, from) }
        if (members.isEmpty()) return failure("there is no category called $from")
        organizer.rename(from, name, isNewChange = !hasChanged, by = chatId)
        hasChanged = true
        changed += members.map { it.key }
        return Outcome("Done", context.getString(R.string.tool_rename_done, from, name), listOf(members.joinToString { it.label }), false)
    }

    private fun clear(appIds: JSONArray): Outcome {
        val unknown = mutableListOf<Any>()
        val members = find(appIds, unknown)
        return apply(members.associateWith { null }, unknown, R.string.tool_clear_done, listOf(members.joinToString { it.label }))
    }

    /** The ones it leaves out go after, as they were. */
    private fun order(names: JSONArray): Outcome {
        val current = organizer.categoriesIn(apps)
        val asked = List(names.length()) { names.getString(it).trim() }
        val known = asked.mapNotNull { name -> current.find { it.equals(name, ignoreCase = true) } }.distinct()
        if (known.isEmpty()) return failure("none of these categories exist. They are: $current")
        val order = known + (current - known.toSet())
        organizer.arrangeOrder(order, isNewChange = !hasChanged, by = chatId)
        hasChanged = true
        return Outcome("Done. The order is now: $order", context.getString(R.string.tool_order_done), order, false)
    }

    private fun show(chosen: JSONArray): Outcome {
        val unknown = mutableListOf<Any>()
        val cards = chosen.objects().mapNotNull { one ->
            find(JSONArray().put(one.get("id")), unknown).firstOrNull()?.let { AppCard(it.key, it.label, one.text("note").trim()) }
        }.distinctBy { it.key }
        if (cards.isEmpty()) return failure("no apps to show. These ids don't exist: $unknown")
        val warning = if (unknown.isEmpty()) "" else " These ids don't exist: $unknown"
        return Outcome("The person sees them.$warning", context.getString(R.string.tool_show_done), cards.map { it.name }, false, cards)
    }

    private fun apply(categories: Map<App, String?>, unknown: List<Any>, title: Int, lines: List<String>): Outcome {
        val warning = if (unknown.isEmpty()) "" else " These ids don't exist: $unknown"
        if (categories.isEmpty()) return failure("no apps were changed.$warning")
        organizer.arrange(categories, isNewChange = !hasChanged, by = chatId)
        hasChanged = true
        changed += categories.keys.map { it.key }
        return Outcome("Changed ${categories.size} apps.$warning", context.getString(title), lines, false)
    }

    private fun failure(reason: String) = context.failedTool(reason)

    private fun find(appIds: JSONArray, unknown: MutableList<Any>) = (0 until appIds.length()).mapNotNull { i ->
        apps.find { idOf(it) == appIds.optInt(i, -1) } ?: null.also { unknown += appIds.get(i) }
    }

    private fun idOf(app: App) = organizer.idOf(app)

    private fun clean(name: String) = name.trim().take(30).ifEmpty { null }

    companion object {
        const val LIST = "list_apps"
        const val USAGE = "app_usage"
        const val SHOW = "show_apps"

        /** How to use them, for the model. */
        fun rules(language: String) = listOf(
            "Apps: call list_apps first. It gives the ids that the other tools need.",
            "When asked to organize all the apps, put every app in exactly one category, use 4 to 9 categories and avoid categories with a single app. " +
                "Otherwise change only what they ask. What they ask for always matters more than this rule.",
            "Name categories in $language with one or two plain words, no emoji. Reuse an existing category's exact name when it fits.",
            "Call app_usage only when they ask about their use of the apps or want it taken into account. Some apps, such as a keyboard, a bank or " +
                "an authenticator, matter even if they are rarely opened. State the facts kindly and don't lecture.",
            "When your answer singles out certain apps, such as those they could delete, call show_apps instead of naming them in the text. Tapping one there " +
                "shows what they can do with it, such as opening, pinning or uninstalling it. Say in one or two sentences what the text adds, without " +
                "repeating the apps or their notes.",
            "A shortcut is a web app or a page that the app in its package added to the home screen. Its use is unknown. To remove one, the person holds " +
                "it in the search of the home screen.",
        )
    }
}
