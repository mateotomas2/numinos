package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/** The notes for the model. It can't delete them for good, nor change the one you have on screen. */
class NoteTools(context: Context) : SectionTools(context, Section.NOTES) {
    private val notes = Notes(context)

    /** The text of each note as the model knows it, so that it can't replace what it hasn't read. */
    private val known = mutableMapOf<String, String>()

    override val rules = "Notes: read a note before you rewrite it. Change only what they ask and keep the rest word for word. A note is Markdown " +
        "with only these: # and ## titles, **bold**, *italic*, - lists, 1. lists, - [ ] and - [x] tasks and > quotes. Its first line is its title."

    override val tools = listOf(
        Tool(
            "list_notes", "The person's notes, with their ids, in their order. With search, only those that have all its words.",
            """"search":{"type":"string"}""", setOf("search"), changes = false,
        ) { list(it.text("search")) },
        Tool("read_note", "The whole text of a note.", ID, changes = false) { on(it, ::read) },
        Tool("add_note", "Writes a new note.", TEXT) { add(it.getString("text")) },
        Tool(
            "edit_note", "Changes a note. With old, only that part becomes text. Without it, text replaces the whole note, which you must have read.",
            """$ID,$TEXT,"old":{"type":"string","description":"Exact part of the note, which appears only once"}""", setOf("old"),
        ) { input -> on(input) { edit(it, input.text("old"), input.getString("text")) } },
        Tool("append_to_note", "Adds text at the end of a note, on a new line.", "$ID,$TEXT") { input -> on(input) { append(it, input.getString("text")) } },
        Tool("delete_notes", "Moves notes to the trash, where they stay for ${Notes.DAYS} days.", IDS, run = ::delete),
        Tool("order_notes", "Puts these notes first, in this order. The others go after, as they are now.", IDS, run = ::order),
    )

    override val search = searchTool("notes") { hit ->
        idsOf(listOf(hit.key))[hit.key].takeIf { notes.read(hit.key) != null }?.let { JSONObject().put("id", it).put("title", hit.title).put("part", hit.text) }
    }

    private fun list(search: String): Outcome {
        val words = search.searchable().split(' ').filter { it.isNotBlank() }
        val texts = if (words.isEmpty()) emptyMap() else notes.texts().mapValues { it.value.searchable() }
        val found = notes.all.filter { note -> words.all { it in texts[note.id].orEmpty() } }
        val ids = idsOf(found.map { it.id })
        val rows = found.map { note ->
            val day = Instant.ofEpochMilli(note.changed).atZone(ZoneId.systemDefault()).toLocalDate()
            JSONObject().put("id", ids[note.id]).put("title", note.title).put("changed", day.toString())
        }
        val title = if (words.isEmpty()) string(R.string.tool_notes_looked) else string(R.string.tool_notes_searched, search.trim())
        return done(JSONObject().put("notes", JSONArray(rows)).toString(), title, listOf(found.joinToString { nameOf(it.id) }).filter { it.isNotEmpty() })
    }

    /** Runs [what] with the note that the [input] asks for. */
    private fun on(input: JSONObject, what: (String) -> Outcome): Outcome {
        val (found, warning) = find(input, "id", notes.all.map { it.id })
        return what(found.firstOrNull() ?: return failure("there is no such note.$warning"))
    }

    private fun read(id: String): Outcome {
        val text = notes.read(id).orEmpty()
        val isLong = text.length > MOST
        if (!isLong) known[id] = text
        val answer = JSONObject().put("text", text.take(MOST))
        if (isLong) answer.put("warning", "This is only the beginning, so you can't replace the whole note. You can change a part or add to it.")
        return done(answer.toString(), string(R.string.tool_note_read, nameOf(id)))
    }

    private fun add(text: String): Outcome {
        if (text.isBlank()) return failure("the note is empty")
        val id = notes.save(null, text)
        known[id] = text
        return done("Done. Its id is ${idsOf(listOf(id))[id]}", string(R.string.tool_note_added, nameOf(id)), listOf(text))
    }

    private fun edit(id: String, old: String, text: String): Outcome {
        val now = notes.read(id).orEmpty()
        if (old.isEmpty() && now != known[id]) return failure("the note is not as you last read it. Read it again and then change it")
        if (old.isNotEmpty() && now.split(old).size != 2) return failure("the old part must appear exactly once in the note, word for word. Read the note again")
        val next = if (old.isEmpty()) text else now.replace(old, text)
        return write(id, now, next, R.string.tool_note_edited, if (old.isEmpty()) listOf(text) else listOf("$old  →  $text"))
    }

    private fun append(id: String, text: String): Outcome {
        val now = notes.read(id).orEmpty()
        return write(id, now, if (now.isBlank()) text else now.trimEnd('\n') + "\n" + text, R.string.tool_note_appended, listOf(text))
    }

    private fun write(id: String, now: String, next: String, title: Int, lines: List<String>): Outcome {
        if (id == NoteActivity.onScreen) return failure(OPEN)
        if (next.isBlank()) return failure("the note would be empty. To delete it, use delete_notes")
        notes.save(id, next)
        if (known[id] == now) known[id] = next // Otherwise there is something in it that the model hasn't read.
        return done("Done", string(title, nameOf(id)), lines.filter { it.isNotBlank() })
    }

    private fun delete(input: JSONObject): Outcome {
        val (found, warning) = find(input, "ids", notes.all.map { it.id })
        if (found.isEmpty()) return failure("no notes were deleted.$warning")
        if (NoteActivity.onScreen in found) return failure(OPEN)
        val names = found.map(::nameOf)
        found.forEach(notes::delete)
        return done("Moved ${found.size} notes to the trash.$warning", string(R.string.tool_notes_deleted), names)
    }

    private fun order(input: JSONObject): Outcome {
        val all = notes.all.map { it.id }
        val (first, warning) = find(input, "ids", all)
        if (first.isEmpty()) return failure("no notes were moved.$warning")
        notes.setOrder(first + (all - first.toSet()))
        return done("Done.$warning", string(R.string.tool_notes_ordered), first.map(::nameOf))
    }

    override fun state() = notes.texts() + (ORDER to JSONArray(notes.all.map { it.id }).toString())

    override fun putBack(values: Map<String, String?>): Boolean {
        var isWhole = true
        for ((id, text) in values - ORDER) isWhole = putBack(id, text) && isWhole
        values[ORDER]?.let { notes.setOrder(namesIn(it)) }
        return isWhole
    }

    private fun putBack(id: String, text: String?): Boolean {
        if (id == NoteActivity.onScreen) return false
        if (text == null) {
            notes.delete(id)
            return true
        }
        notes.restore(id)
        val now = notes.read(id) ?: return false // You deleted it for good.
        return now == text || try {
            notes.save(id, text)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun nameOf(id: String) = notes.all.find { it.id == id }?.title?.take(40)?.ifEmpty { null } ?: string(R.string.note_untitled)

    private fun string(id: Int, vararg values: Any) = context.getString(id, *values)

    private companion object {
        const val MOST = 40_000 // Letters.
        const val OPEN = "the person has this note open on the screen. Ask them to close it first"
        const val ID = """"id":{"type":"integer"}"""
        const val IDS = """"ids":{"type":"array","items":{"type":"integer"}}"""
        const val TEXT = """"text":{"type":"string"}"""
    }
}
