package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The questions of the journal for the model. What you write in it is out of its reach. */
class JournalTools(context: Context) : SectionTools(context, Section.JOURNAL) {
    private val journal = Journal(context)

    override val rules = "Journal: the person writes a page each day, and can add to it one of the questions of a list. You can only see and change that list. " +
        "You can never read or change what they write. Good questions are short, open and kind. Suggest them, and put in the list those they want."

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
