package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The questions of the journal for the model. */
class JournalQuestionTools(context: Context) : SectionTools(context, Section.QUESTIONS) {
    private val journal = Journal(context)

    override val rules = "Journal questions: the person writes a page each day in a journal, and can add to it one of the questions of a list, which you can change. Good questions are " +
        "short, open and kind. Suggest them, and put in the list those they want."

    override val tools = listOf(
        Tool("read_journal_questions", "The list of questions for the journal.", changes = false) {
            done(JSONObject().put("questions", JSONArray(journal.questions)).toString(), context.getString(R.string.tool_journal_looked))
        },
        Tool(
            "set_journal_questions", "Replaces the whole list. First read it, and keep the questions that the person doesn't want to change.",
            """"questions":{"type":"array","items":{"type":"string"}}""", run = ::set,
        ),
    )

    private fun set(input: JSONObject): Outcome {
        val given = input.get("questions") as? JSONArray ?: JSONArray().put(input.get("questions")) // Some models forget the list.
        journal.questions = List(given.length(), given::getString)
        return done("Done", context.getString(R.string.tool_journal_set), journal.questions)
    }

    override fun state() = mapOf(QUESTIONS to journal.questions.joinToString("\n"))

    override fun putBack(values: Map<String, String?>): Boolean {
        values[QUESTIONS]?.let { journal.questions = it.lines() }
        return true
    }

    private companion object {
        const val QUESTIONS = "questions"
    }
}

/** The pages of the journal for the model, which can't change them. */
class JournalTools(context: Context) : SectionTools(context, Section.JOURNAL) {
    private val journal = Journal(context)

    override val rules = "Journal: what the person writes each day, and very personal. You can read it, but not change it. Read only the days that you need. " +
        "Speak of it with care, without judging or diagnosing, and quote it as little as you can, because your answers stay in the chat."

    override val tools = listOf(
        Tool(
            "list_journal_days", "Today's date and the days with something written, without the text.",
            """"from":{"type":"string","description":"First day, such as 2026-01-31"},"to":{"type":"string","description":"Last day"}""", setOf("from", "to"), changes = false,
        ) { list(dayOf(it.text("from")), dayOf(it.text("to"))) },
        Tool(READ, "What the person wrote on those days, in Markdown.", """"days":{"type":"array","items":{"type":"string"},"description":"Such as 2026-01-31"}""", changes = false, run = ::read),
    )

    override val search = searchTool("parts of the journal") { JSONObject().put("day", it.key).put("part", it.text) }

    private fun dayOf(text: String) = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

    private fun list(from: LocalDate?, to: LocalDate?): Outcome {
        val days = journal.days.filter { (from == null || it >= from) && (to == null || it <= to) }.sorted()
        return done(JSONObject().put("today", LocalDate.now().toString()).put("days", JSONArray(days.map { it.toString() })).toString(), context.getString(R.string.tool_pages_listed))
    }

    private fun read(input: JSONObject): Outcome {
        val given = input.get("days") as? JSONArray ?: JSONArray().put(input.get("days")) // Some models forget the list.
        val written = journal.days
        val days = List(given.length()) { dayOf(given.getString(it)) }.filterNotNull().filter { it in written }.distinct().sorted()
        if (days.isEmpty()) return failure("nothing is written on those days. Call list_journal_days to see which have something")
        val pages = JSONObject()
        var room = MOST
        val read = days.takeWhile { day ->
            val text = journal.read(day)
            if (room > 0) pages.put(day.toString(), text.take(room))
            (room > 0).also { room -= text.length }
        }
        val answer = JSONObject().put("pages", pages)
        if (room < 0) answer.put("warning", "It was too long, so the last page here is cut or some days are missing. Ask for fewer days.")
        val locale = context.resources.configuration.locales[0]
        val names = read.joinToString { it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) }
        return done(answer.toString(), context.resources.getQuantityString(R.plurals.tool_pages_read, read.size, read.size), listOf(names))
    }

    override fun state() = emptyMap<String, String>()

    override fun putBack(values: Map<String, String?>) = true

    companion object {
        const val READ = "read_journal_pages"
        const val FIND = SEARCH + "journal"
        private const val MOST = 40_000 // Letters.
    }
}

/** What was said in the other chats. There is no other way to see them. */
class OtherChatTools(context: Context) : SectionTools(context, Section.CHATS) {
    override val rules = "Other chats: what the person and the AI said in them, which you can only search. Use it when they speak of something from another chat."

    override val tools = emptyList<Tool>()

    override val search = searchTool("other chats") { JSONObject().put("title", it.title).put("part", it.text) }

    override fun state() = emptyMap<String, String>()

    override fun putBack(values: Map<String, String?>) = true
}
