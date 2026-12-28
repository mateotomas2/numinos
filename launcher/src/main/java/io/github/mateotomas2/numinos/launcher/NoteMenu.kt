package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import java.io.IOException
import java.time.LocalDate
import kotlin.concurrent.thread

/** Your notes in the quick menu, and the sheets to organize them. [close] takes the menu away. */
class NoteMenu(private val activity: Activity, private val actions: AppActions, private val close: () -> Unit) {
    private val notes = Notes(activity)

    fun group(): AppCarousel.Group {
        val rows = notes.inMenu.map { note ->
            val actions = listOf(
                Action(string(R.string.open)) { NoteActivity.open(activity, note.id) },
                Action(string(R.string.remove_from_menu)) { notes.setInMenu(note.id, false) },
                Action(string(R.string.share)) { share(note) },
                Action(string(R.string.delete)) { delete(note) },
            )
            AppCarousel.Item(null, nameOf(note), null, null, 1f, actions)
        }
        val new = row(string(R.string.note_new_row)) { NoteActivity.open(activity) }
        val configure = row(string(R.string.configure)) {
            close()
            show()
        }
        return AppCarousel.Group(string(R.string.notes), null, false, listOf(new) + rows + configure)
    }

    private fun row(name: String, run: () -> Unit) = AppCarousel.Item(null, name, null, null, 1f, listOf(Action(name, run)))

    private fun show() = actions.show(string(R.string.notes)) {
        val all = notes.all
        val deleted = notes.trash.size
        text(string(if (all.isEmpty()) R.string.notes_none else R.string.notes_about))
        action(string(R.string.note_new)) { NoteActivity.open(activity) }
        if (all.isNotEmpty()) action(string(R.string.notes_all), ::showAll)
        if (all.isNotEmpty()) action(string(R.string.notes_export), ::chooseFolder)
        if (deleted > 0) action(string(R.string.notes_trash), ::showTrash)
        if (all.isNotEmpty()) heading(string(R.string.books_in_menu))
        for (note in all) choice(nameOf(note), note.inMenu) { row ->
            notes.setInMenu(note.id, !row.isSelected)
            mark(row, !row.isSelected)
        }
    }

    private fun showAll() = actions.show(string(R.string.notes_all)) {
        for (note in notes.all) action(nameOf(note)) { show(note) }
    }

    private fun show(note: Note) = actions.show(nameOf(note)) {
        action(string(R.string.open)) { NoteActivity.open(activity, note.id) }
        action(string(R.string.share)) { share(note) }
        action(string(R.string.delete)) { delete(note) }
    }

    private fun showTrash(): Unit = actions.show(string(R.string.notes_trash)) {
        text(string(R.string.notes_trash_about))
        for (note in notes.trash) {
            val left = activity.resources.getQuantityString(R.plurals.days_left, note.daysLeft, note.daysLeft)
            action("${nameOf(note)} · $left") { showDeleted(note) }
        }
    }

    private fun showDeleted(note: Note) = actions.show(nameOf(note)) {
        button(string(R.string.note_restore)) { notes.restore(note.id) }
        action(string(R.string.note_forget)) {
            notes.forget(note.id)
            if (notes.trash.isNotEmpty()) showTrash()
        }
    }

    private fun delete(note: Note) {
        notes.delete(note.id)
        say(string(R.string.note_deleted))
    }

    private fun share(note: Note) {
        val markdown = notes.read(note.id) ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, markdown).putExtra(Intent.EXTRA_SUBJECT, note.title)
        activity.startActivity(Intent.createChooser(send, null))
    }

    private fun chooseFolder() {
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), EXPORT)
        } catch (_: ActivityNotFoundException) {
            say(string(R.string.notes_not_exported))
        }
    }

    /** A copy of each note, in a new folder inside the chosen one. */
    fun onResult(request: Int, data: Intent?) {
        val tree = data?.data ?: return
        if (request != EXPORT) return
        val files = notes.all.map { fileNameOf(nameOf(it)) to notes.read(it.id).orEmpty() }
        thread {
            val isDone = runCatching { export(activity.applicationContext, tree, "NuminOS ${LocalDate.now()}", files) }.isSuccess
            activity.runOnUiThread {
                say(if (isDone) activity.resources.getQuantityString(R.plurals.notes_exported, files.size, files.size) else string(R.string.notes_not_exported))
            }
        }
    }

    private fun export(context: Context, tree: Uri, name: String, files: List<Pair<String, String>>) {
        val resolver = context.contentResolver
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val folder = DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, name) ?: throw IOException()
        for ((file, markdown) in files) {
            val uri = DocumentsContract.createDocument(resolver, folder, "text/markdown", file) ?: throw IOException() // It numbers those with the same name.
            resolver.openOutputStream(uri)?.use { it.write(markdown.toByteArray()) } ?: throw IOException()
        }
    }

    private fun nameOf(note: Note) = note.title.ifEmpty { string(R.string.note_untitled) }

    private fun string(id: Int) = activity.getString(id)

    private fun say(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXPORT = 2 // The books use 1.

        /** Without what some storages don't allow. */
        internal fun fileNameOf(title: String) = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").trim(' ', '.').take(60).trim().ifEmpty { "NuminOS" } + ".md"
    }
}
