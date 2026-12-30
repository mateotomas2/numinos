package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * What the model changed the last time, in whichever chat, to go back to what there was before. It leaves alone what you
 * have changed since. The apps have their own way, in [Organizer], and this only knows if they are part of it.
 */
class ToolUndo(context: Context) {

    /** The [name] is one of [SectionTools.state]. Null if it wasn't there. */
    class Change(val name: String, val before: String?, val after: String?)

    private val file = AtomicFile(File(context.filesDir, "chat_undo.json"))
    private val organizer = Organizer.of(context)
    private val sections = SectionTools.all(context)

    /** The chat that made the changes, or null if there is nothing left to undo. */
    val changedBy: String?
        get() {
            val saved = read() ?: return organizer.changedBy
            val by = saved.getString(BY)
            val canUndo = saved.has(APPS) && organizer.changedBy == by || sections.any { section ->
                val changes = changesIn(saved, section)
                val now = if (changes.isEmpty()) emptyMap() else section.state()
                changes.any { section.isSame(it.name, now[it.name], it.after) && !section.isSame(it.name, it.before, it.after) }
            }
            return by.takeIf { canUndo }
        }

    /** [isNew] forgets what could be undone until now. Without it, this adds to the same. */
    fun add(by: String, isNew: Boolean, section: SectionTools, changes: List<Change>) = write(by, isNew) { saved ->
        val all = saved.optJSONObject(section.section.key) ?: JSONObject().also { saved.put(section.section.key, it) }
        for (change in changes) {
            val earlier = all.optJSONObject(change.name)?.let { changeOf(change.name, it) }
            // If you changed it yourself in between, going back only reaches what you left.
            val before = if (earlier != null && section.isSame(change.name, earlier.after, change.before)) earlier.before else change.before
            all.put(change.name, JSONObject().put(BEFORE, before).put(AFTER, change.after)) // Nulls are not written.
        }
    }

    fun addApps(by: String, isNew: Boolean) = write(by, isNew) { it.put(APPS, true) }

    /** False if something stays because you have changed it since. */
    fun undo(): Boolean {
        val saved = read()
        if (saved == null) {
            organizer.undo()
            return true
        }
        val canUndoApps = organizer.changedBy == saved.getString(BY)
        if (saved.has(APPS) && canUndoApps) organizer.undo()
        var isWhole = !saved.has(APPS) || canUndoApps
        for (section in sections) {
            val changes = changesIn(saved, section).ifEmpty { continue }
            val now = section.state()
            val (untouched, touched) = changes.partition { section.isSame(it.name, now[it.name], it.after) }
            if (touched.any { !section.isSame(it.name, it.before, it.after) }) isWhole = false
            if (!section.putBack(untouched.associate { it.name to it.before })) isWhole = false
        }
        file.delete()
        return isWhole
    }

    /** When you delete that chat, what it changed is not kept for it. */
    fun forget(by: String) {
        if (read()?.getString(BY) == by) file.delete()
    }

    /** A note that you delete for good doesn't stay here. */
    fun forgetNote(id: String) {
        val saved = read() ?: return
        if (saved.optJSONObject(Section.NOTES.key)?.remove(id) != null) write(saved)
    }

    private fun changesIn(saved: JSONObject, section: SectionTools) =
        saved.optJSONObject(section.section.key)?.let { all -> all.keys().asSequence().map { changeOf(it, all.getJSONObject(it)) }.toList() }.orEmpty()

    private fun changeOf(name: String, saved: JSONObject): Change {
        fun value(which: String) = if (saved.has(which)) saved.getString(which) else null
        return Change(name, value(BEFORE), value(AFTER))
    }

    private fun read() = runCatching { JSONObject(file.readFully().decodeToString()) }.getOrNull()

    private fun write(by: String, isNew: Boolean, fill: (JSONObject) -> Unit) {
        val saved = read()?.takeIf { !isNew && it.getString(BY) == by } ?: JSONObject().put(BY, by)
        fill(saved)
        write(saved)
    }

    private fun write(saved: JSONObject) {
        try {
            val out = file.startWrite()
            out.write(saved.toString().toByteArray())
            file.finishWrite(out)
        } catch (_: IOException) {
            file.delete() // Better none than an old one.
        }
    }

    private companion object {
        const val BY = "by"
        const val APPS = "apps"
        const val BEFORE = "before"
        const val AFTER = "after"
    }
}
