package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The books for the model, which can't open the files. */
class BookTools(context: Context) : SectionTools(context, Section.BOOKS) {
    private val books = Books(context)

    /** Without the PDFs that you didn't choose, which can be bills or anything else. */
    private val visible get() = books.all.filter { it.isThere && (it.inMenu || !it.isPdf) }

    override val rules = "Books: you can see the list, order it and choose which ones they see in NuminOS. You can't read, add or delete them, and you don't see the PDFs that they have not chosen."

    override val tools = listOf(
        Tool("list_books", "The person's books, with their ids, in their order, how much of each is read and whether it is shown.", changes = false) { list() },
        Tool("show_books", "Chooses whether these books are shown.", """$IDS,"shown":{"type":"boolean"}""") { show(it, it.getBoolean("shown")) },
        Tool("order_books", "Puts these books first, in this order. The others go after, as they are now.", IDS, run = ::order),
    )

    override val search = searchTool("books, by their title and author,") { hit ->
        visible.find { it.path == hit.key }?.let { JSONObject().put("id", idsOf(listOf(it.path))[it.path]).put("title", it.title).put("author", it.author) }
    }

    private fun list(): Outcome {
        val all = visible
        val ids = idsOf(all.map { it.path })
        val rows = all.map { book ->
            val read = runCatching { books.progress(book.path) }.getOrNull() ?: 0.0
            JSONObject().put("id", ids[book.path]).put("title", book.title).put("author", book.author)
                .put("percent_read", (read * 100).toInt()).put("shown", book.inMenu)
        }
        return done(JSONObject().put("books", JSONArray(rows)).toString(), context.getString(R.string.tool_books_looked), listOf(all.joinToString { it.title }).filter { it.isNotEmpty() })
    }

    private fun show(input: JSONObject, isShown: Boolean): Outcome {
        val (found, warning) = find(input, "ids", visible.map { it.path })
        if (found.isEmpty()) return failure("no books were changed.$warning")
        found.forEach { books.setInMenu(it, isShown) }
        return done("Done.$warning", context.getString(if (isShown) R.string.tool_books_shown else R.string.tool_books_hidden), titlesOf(found))
    }

    private fun order(input: JSONObject): Outcome {
        val all = visible.map { it.path }
        val (first, warning) = find(input, "ids", all)
        if (first.isEmpty()) return failure("no books were moved.$warning")
        books.setOrder(first + (all - first.toSet()))
        return done("Done.$warning", context.getString(R.string.tool_books_ordered), titlesOf(first))
    }

    private fun titlesOf(paths: List<String>): List<String> {
        val titles = books.all.associate { it.path to it.title }
        return paths.map(titles::getValue)
    }

    override fun state() = books.all.associate { it.path to it.inMenu.toString() } + (ORDER to JSONArray(books.all.map { it.path }).toString())

    override fun putBack(values: Map<String, String?>): Boolean {
        for ((path, isShown) in values - ORDER) books.setInMenu(path, isShown.toBoolean())
        values[ORDER]?.let { books.setOrder(namesIn(it)) }
        return true
    }

    private companion object {
        const val IDS = """"ids":{"type":"array","items":{"type":"integer"}}"""
    }
}
