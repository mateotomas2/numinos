package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** [title] is its first line. [color] is its place among the [Notes.COLORS]. [deleted] is when it went to the trash, or 0. */
data class Note(val id: String, val title: String, val changed: Long, val color: Int, val deleted: Long) {
    val daysLeft get() = Notes.DAYS - TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - deleted).toInt()
}

/** The notes: a Markdown file for each and an index with the rest. Only for the main thread. */
class Notes(context: Context) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("notes", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "notes")

    /** With the trash. The files rule: one that is not in the index is still a note. */
    private val index: List<Note>
        get() {
            val files = folder.list().orEmpty().filter { it.endsWith(END) }.map { it.removeSuffix(END) }
            val saved = JSONArray(prefs.getString("all", "[]"))
            val known = List(saved.length()) { i ->
                saved.getJSONObject(i).run { Note(getString("id"), getString("title"), getLong("changed"), optInt("color"), getLong("deleted")) }
            }.filter { it.id in files }
            val new = files - known.map { it.id }.toSet()
            return new.map { Note(it, Markdown.titleOf(textOf(it)), fileOf(it).lastModified(), 0, 0) } + known
        }

    /** In your order. New ones go first. */
    val all get() = index.filter { it.deleted == 0L }

    /** The last deleted first. Those of more than 30 days ago go away for good. */
    val trash: List<Note>
        get() {
            val (old, rest) = index.filter { it.deleted > 0 }.partition { it.daysLeft <= 0 }
            old.forEach { forget(it.id) }
            return rest.sortedByDescending { it.deleted }
        }

    /** Its Markdown, or null if it is not there or is in the trash. */
    fun read(id: String): String? = if (index.any { it.id == id && it.deleted == 0L }) textOf(id) else null

    /** Its first lines, for its card. Empty if it can't be read. */
    fun startOf(note: Note): String = runCatching {
        AtomicFile(fileOf(note.id)).openRead().bufferedReader().useLines { lines -> lines.take(30).joinToString("\n") { it.take(500) } }
    }.getOrDefault("")

    /** The Markdown of all of them by id, in your order. */
    fun texts() = all.associate { it.id to textOf(it.id) }

    /** Returns its id, a new one if it had none. */
    @Throws(IOException::class)
    fun save(id: String?, markdown: String): String {
        val notes = index
        val changed = System.currentTimeMillis()
        val name = id ?: generateSequence(changed) { it + 1 }.map { it.toString(36) }.first { !fileOf(it).exists() }
        folder.mkdirs()
        val file = AtomicFile(fileOf(name))
        val out = file.startWrite()
        try {
            out.write(markdown.toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
        val title = Markdown.titleOf(markdown)
        val isKnown = notes.any { it.id == name }
        save(if (isKnown) notes.map { if (it.id == name) it.copy(title = title, changed = changed) else it } else listOf(Note(name, title, changed, 0, 0)) + notes)
        return name
    }

    /** Of all of them, or only of those in [ids]. The rest stay where they are. */
    fun setOrder(ids: List<String>) = save(index.inOrder(ids) { it.id })

    fun setColor(id: String, color: Int) = change(id) { it.copy(color = color) }

    /** To the trash. */
    fun delete(id: String) = change(id) { it.copy(deleted = System.currentTimeMillis()) }

    fun restore(id: String) = change(id) { it.copy(deleted = 0) }

    /** For good. */
    fun forget(id: String) {
        AtomicFile(fileOf(id)).delete()
        ToolUndo(context).forgetNote(id)
        save(index.filter { it.id != id })
    }

    private fun change(id: String, how: (Note) -> Note) = save(index.map { if (it.id == id) how(it) else it })

    private fun save(notes: List<Note>) = prefs.edit {
        putString("all", JSONArray(notes.map {
            JSONObject().put("id", it.id).put("title", it.title).put("changed", it.changed).put("color", it.color).put("deleted", it.deleted)
        }).toString())
    }

    private fun textOf(id: String) = AtomicFile(fileOf(id)).readFully().decodeToString()

    private fun fileOf(id: String) = File(folder, id + END)

    companion object {
        const val DAYS = 30

        /** The papers, with their names. The first is that of the new ones. */
        val COLORS = listOf(
            R.color.paper_yellow to R.string.paper_yellow,
            R.color.paper_rose to R.string.paper_rose,
            R.color.paper_green to R.string.paper_green,
            R.color.paper_blue to R.string.paper_blue,
            R.color.paper_sand to R.string.paper_sand,
        )
        private const val END = ".md"
    }
}
