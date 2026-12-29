package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/** Your notes on a board, as pieces of paper. */
class NoteMenu(private val activity: Activity) {
    private val notes = Notes(activity)
    private val copies = FileCopies(activity, EXPORT, "NuminOS", R.plurals.notes_exported, R.string.notes_not_exported) {
        notes.all.map { fileNameOf(nameOf(it)) to notes.read(it.id).orEmpty() }
    }
    private var board: Board<Note>? = null

    /** The one on screen, if any. */
    var sheet: CardSheet? = null
        private set

    fun show() {
        if (sheet?.isOpen == true) return reload()
        val next = CardSheet(activity, string(R.string.notes), ::reload)
        sheet = next
        board = Board(next.cards, R.layout.card_note, { it.id }, ::fill, { NoteActivity.open(activity, it.id) }, ::showMenu) {
            notes.setOrder(it)
            reload()
        }
        next.setBar(R.string.note_new, { NoteActivity.open(activity) }) {
            if (notes.all.isNotEmpty()) action(string(R.string.notes_export), copies::chooseFolder)
            if (notes.trash.isNotEmpty()) action(string(R.string.notes_trash), ::showTrash)
        }
        reload()
        next.show()
    }

    private fun reload() {
        val all = notes.all
        board?.show(all)
        sheet?.sayNothing(if (all.isEmpty()) R.string.notes_none else null)
    }

    /** The first line goes on top as the title, unless it is a long one or part of a list. */
    private fun fill(card: View, note: Note) {
        card.findViewById<View>(R.id.paper).backgroundTintList = ColorStateList.valueOf(activity.getColor(paperOf(note)))
        val lines = Markdown.parse(notes.startOf(note)).dropWhile { it.text.isBlank() && it.mark == null }
        val first = lines.firstOrNull()
        val hasTitle = first != null && first.text.length <= LONGEST_TITLE && first.mark?.kind in listOf(null, Kind.TITLE, Kind.SUBTITLE)
        card.findViewById<TextView>(R.id.title).run {
            visibility = visibleIf(hasTitle || first == null)
            text = nameOf(note)
        }
        card.findViewById<TextView>(R.id.text).run {
            val rest = if (hasTitle) lines.drop(1).dropWhile { it.text.isBlank() && it.mark == null } else lines
            text = noteText(Markdown.write(rest)).apply { arrange(textSize, activity.getColor(R.color.paper_quiet)) }
        }
    }

    private fun paperOf(note: Note) = (Notes.COLORS.getOrNull(note.color) ?: Notes.COLORS.first()).first

    private fun over(title: String, fill: Sheet.() -> Unit) = sheet!!.over(title, fill)

    private fun showMenu(note: Note) {
        over(nameOf(note)) {
            action(string(R.string.open)) { NoteActivity.open(activity, note.id) }
            action(string(R.string.share)) { share(note) }
            action(string(R.string.delete)) {
                notes.delete(note.id)
                say(string(R.string.note_deleted))
            }
            val papers = add<ViewGroup>(R.layout.note_papers)
            for ((i, paper) in Notes.COLORS.withIndex()) (papers.getChildAt(i) as ImageView).run {
                backgroundTintList = ColorStateList.valueOf(activity.getColor(paper.first))
                contentDescription = string(paper.second)
                isSelected = paper.first == paperOf(note)
                if (isSelected) setImageResource(R.drawable.ic_check)
                setOnClickListener {
                    notes.setColor(note.id, i)
                    dismiss()
                }
            }
        }
    }

    private fun showTrash() {
        over(string(R.string.notes_trash)) {
            text(string(R.string.notes_trash_about))
            for (note in notes.trash) {
                val left = activity.resources.getQuantityString(R.plurals.days_left, note.daysLeft, note.daysLeft)
                action("${nameOf(note)} · $left") { showDeleted(note) }
            }
        }
    }

    private fun showDeleted(note: Note) {
        over(nameOf(note)) {
            button(string(R.string.note_restore)) { notes.restore(note.id) }
            action(string(R.string.note_forget)) {
                notes.forget(note.id)
                if (notes.trash.isNotEmpty()) showTrash()
            }
        }
    }

    private fun share(note: Note) {
        val markdown = notes.read(note.id) ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, markdown).putExtra(Intent.EXTRA_SUBJECT, note.title)
        activity.startActivity(Intent.createChooser(send, null))
    }

    fun onResult(request: Int, data: Intent?) = copies.onResult(request, data)

    private fun nameOf(note: Note) = note.title.ifEmpty { string(R.string.note_untitled) }

    private fun string(id: Int) = activity.getString(id)

    private fun say(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val LONGEST_TITLE = 60 // Letters.
        private const val EXPORT = 2 // The books use 1.

        /** Without what some storages don't allow. */
        internal fun fileNameOf(title: String) = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").trim(' ', '.').take(60).trim().ifEmpty { "NuminOS" } + ".md"
    }
}
