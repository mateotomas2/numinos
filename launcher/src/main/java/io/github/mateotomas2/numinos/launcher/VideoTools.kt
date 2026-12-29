package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The videos for the model. The titles of the new ones come later, when the quick menu asks YouTube for them. */
class VideoTools(context: Context) : SectionTools(context, Section.VIDEOS) {
    private val videos = Videos(context)

    override val rules = "Videos: they are links to YouTube that the person saved. Only save links that they give you, never from memory. Each video has " +
        "one category or none, apart from those of the apps but named in the same way."

    override val tools = listOf(
        Tool("list_videos", "The person's saved videos, with their ids and category, in their order, and the order of the categories.", changes = false) { list() },
        Tool(
            "add_videos", "Saves videos or playlists of YouTube, in a category if they ask for it.",
            """"links":{"type":"array","items":{"type":"string"}},"category":{"type":"string"}""", setOf("category"), run = ::add,
        ),
        Tool(
            "change_videos", "Puts videos in a category, creating it if needed, or marks them as seen or not. An empty category leaves them in none.",
            """$IDS,"category":{"type":"string"},"seen":{"type":"boolean"}""", setOf("category", "seen"), run = ::change,
        ),
        Tool("remove_videos", "Removes saved videos.", IDS, run = ::remove),
        Tool("order_videos", "Puts these videos first, in this order. The others go after, as they are now.", IDS, run = ::order),
        Tool(
            "rename_video_category", "Renames a category of videos. If the new name already exists, the two are merged.",
            """"from":{"type":"string","description":"Its exact current name"},"to":{"type":"string"}""",
        ) { rename(it.getString("from"), it.getString("to")) },
        Tool(
            "order_video_categories", "Changes the order of the categories of videos. Those you leave out go after, as they are now.",
            """"categories":{"type":"array","items":{"type":"string"},"description":"Exact names, first to last"}""",
        ) { orderCategories(it.getJSONArray("categories")) },
    )

    override val search = searchTool("saved videos") { hit ->
        videos.find(hit.key)?.let { JSONObject().put("id", idsOf(listOf(it.key))[it.key]).put("title", it.name).put("category", it.category ?: JSONObject.NULL) }
    }

    private fun list(): Outcome {
        val all = videos.all
        val ids = idsOf(all.map { it.key })
        val rows = all.map {
            JSONObject().put("id", ids[it.key]).put("title", it.name).put("category", it.category ?: JSONObject.NULL).put("seen", it.isSeen)
        }
        val answer = JSONObject().put("categories_in_order", JSONArray(videos.categories)).put("videos", JSONArray(rows))
        return done(answer.toString(), context.getString(R.string.tool_videos_looked), listOf(all.joinToString { it.name }).filter { it.isNotEmpty() })
    }

    private fun add(input: JSONObject): Outcome {
        val given = input.get("links") as? JSONArray ?: JSONArray().put(input.get("links"))
        val texts = List(given.length()) { given.getString(it) }
        val links = texts.mapNotNull(Videos::linkIn).distinctBy(Videos::keyOf)
        val wrong = texts.filter { Videos.linkIn(it) == null }
        val warning = if (wrong.isEmpty()) "" else " These are not links to YouTube: $wrong"
        if (links.isEmpty()) return failure("nothing was saved.$warning")
        val before = videos.all.map { it.key }.toSet()
        val category = clean(input.text("category"))?.let(videos::addCategory)
        val saved = links.asReversed().map { videos.add(it, null) }.asReversed() // The last one saved goes first.
        for (video in saved) if (category != null || video.key !in before) videos.setCategory(video.key, category)
        val ids = idsOf(saved.map { it.key }).values
        val known = saved.count { it.key in before }
        val note = if (known == 0) "" else " $known of them were already there."
        return done("Done. Their ids are $ids.$note$warning", context.getString(R.string.tool_videos_added), listOfNotNull(category) + saved.map { it.name })
    }

    private fun change(input: JSONObject): Outcome {
        val (found, warning) = find(input, "ids", videos.all.map { it.key })
        if (found.isEmpty()) return failure("no videos were changed.$warning")
        val isMoved = input.has("category")
        val isSeen = if (input.isNull("seen")) null else input.getBoolean("seen")
        if (!isMoved && isSeen == null) return failure("say a category, or whether they are seen")
        val category = clean(input.text("category"))?.let(videos::addCategory)
        videos.edit { all ->
            all.map { if (it.key in found) it.copy(category = if (isMoved) category else it.category, isSeen = isSeen ?: it.isSeen) else it }
        }
        val where = if (isMoved) category ?: context.getString(R.string.no_category) else null
        val seen = isSeen?.let { context.getString(if (it) R.string.mark_seen else R.string.mark_unseen) }
        return done("Changed ${found.size} videos.$warning", context.getString(R.string.tool_videos_changed), listOfNotNull(where, seen) + namesOf(found))
    }

    private fun remove(input: JSONObject): Outcome {
        val (found, warning) = find(input, "ids", videos.all.map { it.key })
        if (found.isEmpty()) return failure("no videos were removed.$warning")
        // With the links, to get them back from the chat when it is late to undo.
        val lines = videos.all.filter { it.key in found }.map { listOfNotNull(it.title, it.link).joinToString("\n") }
        videos.edit { all -> all.filter { it.key !in found } }
        return done("Removed ${found.size} videos.$warning", context.getString(R.string.tool_videos_removed), lines)
    }

    private fun order(input: JSONObject): Outcome {
        val all = videos.all.map { it.key }
        val (first, warning) = find(input, "ids", all)
        if (first.isEmpty()) return failure("no videos were moved.$warning")
        videos.setOrder(first + (all - first.toSet()))
        return done("Done.$warning", context.getString(R.string.tool_videos_ordered), namesOf(first))
    }

    private fun rename(from: String, to: String): Outcome {
        val name = clean(to) ?: return failure("the new name is empty")
        val current = videos.categories.find { it.equals(from.trim(), ignoreCase = true) } ?: return failure("there is no category called $from. They are: ${videos.categories}")
        videos.rename(current, name)
        return done("Done", context.getString(R.string.tool_rename_done, current, name))
    }

    private fun orderCategories(names: JSONArray): Outcome {
        val current = videos.categories
        val known = List(names.length()) { names.getString(it).trim() }.mapNotNull { name -> current.find { it.equals(name, ignoreCase = true) } }.distinct()
        if (known.isEmpty()) return failure("none of these categories exist. They are: $current")
        val order = known + (current - known.toSet())
        videos.setCategoryOrder(order)
        return done("Done. The order is now: $order", context.getString(R.string.tool_order_done), order)
    }

    private fun clean(name: String) = name.trim().take(30).ifEmpty { null }

    private fun namesOf(keys: List<String>): List<String> {
        val names = videos.all.associate { it.key to it.name }
        return keys.map(names::getValue)
    }

    override fun state() = videos.all.associate { it.key to jsonOf(it) } +
        (ORDER to JSONArray(videos.all.map { it.key }).toString()) + (CATEGORIES to JSONArray(videos.categories).toString())

    /** Its title may come at any moment, which is not a change of yours. */
    override fun isSame(name: String, one: String?, other: String?): Boolean {
        if (name == ORDER || name == CATEGORIES || one == null || other == null) return super.isSame(name, one, other)
        val before = videoOf(one)
        val after = videoOf(other)
        return before.category == after.category && before.isSeen == after.isSeen
    }

    override fun putBack(values: Map<String, String?>): Boolean {
        val old = (values - ORDER - CATEGORIES).mapValues { (_, json) -> json?.let(::videoOf) }
        videos.edit { all ->
            val kept = all.mapNotNull { if (it.key in old) old[it.key]?.run { it.copy(category = category, isSeen = isSeen) } else it }
            old.values.filterNotNull().filter { one -> all.none { it.key == one.key } } + kept
        }
        values[ORDER]?.let { videos.setOrder(namesIn(it)) }
        // Never without the category of a video, which would get lost.
        val names = values[CATEGORIES]?.let(::namesIn) ?: videos.categories
        videos.setCategories((names + videos.all.mapNotNull { it.category }).distinct())
        return true
    }

    private fun jsonOf(video: Video) = JSONObject().put("link", video.link).put("title", video.title).put("named", video.isNamed)
        .put("category", video.category).put("seen", video.isSeen).toString()

    private fun videoOf(json: String) = JSONObject(json).run {
        Video(getString("link"), text("title").ifEmpty { null }, getBoolean("named"), text("category").ifEmpty { null }, getBoolean("seen"))
    }

    private companion object {
        const val CATEGORIES = "categories"
        const val IDS = """"ids":{"type":"array","items":{"type":"integer"}}"""
    }
}
