package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.io.IOException

/** A note on the whole screen. It saves itself. */
class NoteActivity : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    private val notes by lazy { Notes(this) }
    private lateinit var field: NoteField
    private var id: String? = null // Null until a new one has something.
    private var onDisk = "" // The file, as it was last read or written here...
    private var saved = "" // ...and the same as this screen would write it.
    private var opened = ""
    private val later = Runnable { save() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.note)
        findViewById<View>(R.id.root).keepClearOfSystemBars()
        field = findViewById(R.id.note)
        field.onEdited = {
            field.removeCallbacks(later)
            field.postDelayed(later, 700)
        }
        field.onMoved = ::showState
        // When the keyboard comes, the cursor stays in sight.
        findViewById<View>(R.id.scroll).addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top < oldBottom - oldTop) field.post { field.bringPointIntoView(field.selectionEnd) }
        }
        onTap(R.id.undo) { field.undo() }
        onTap(R.id.redo) { field.redo() }
        onTap(R.id.bold) { field.toggle(Markdown.BOLD) }
        onTap(R.id.italic) { field.toggle(Markdown.ITALIC) }
        onTap(R.id.title) { field.cycle(Kind.TITLE, Kind.SUBTITLE) }
        onTap(R.id.list) { field.cycle(Kind.BULLET, Kind.NUMBER) }
        onTap(R.id.todo) { field.cycle(Kind.TODO, Kind.DONE) }
        onTap(R.id.quote) { field.cycle(Kind.QUOTE) }
        load(savedInstanceState?.getString(ID) ?: intent.getStringExtra(ID), savedInstanceState?.getInt(CURSOR) ?: 0)
    }

    private fun onTap(button: Int, run: () -> Unit) = findViewById<View>(button).setOnClickListener { run() }

    private fun load(id: String?, cursor: Int = 0) {
        this.id = id
        onDisk = id?.let(notes::read).orEmpty()
        opened = onDisk
        field.open(onDisk, cursor)
        saved = field.text.toMarkdown()
        if (id != null) return
        field.requestFocus()
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        field.post { getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    /** Another note, with this one still open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val next = intent.getStringExtra(ID)
        if (next != null && next == id) return
        leave()
        setIntent(intent)
        load(next)
    }

    /** It may have changed, or gone, while this was in the background. Not before, as another note may be on its way in [onNewIntent]. */
    override fun onResume() {
        super.onResume()
        val id = id ?: return
        val now = notes.read(id) ?: return finish()
        if (now != onDisk) load(id, field.selectionEnd)
        onScreen = id
    }

    override fun onPause() {
        super.onPause()
        if (isFinishing) leave() else save()
        onScreen = null
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString(ID, id)
        state.putInt(CURSOR, field.selectionEnd)
    }

    private fun save() {
        field.removeCallbacks(later)
        val markdown = field.text.toMarkdown()
        if (markdown == saved || id == null && markdown.isBlank()) return
        try {
            id = notes.save(id, markdown)
            onScreen = id
            onDisk = markdown
            saved = markdown
        } catch (_: IOException) {
            Toast.makeText(this, R.string.note_not_saved, Toast.LENGTH_LONG).show()
        }
    }

    /** A note left empty goes to the trash, with what it had when it was opened, unless the chat has written in it since. */
    private fun leave() {
        save()
        val id = id ?: return
        if (saved.isNotBlank() || notes.read(id) != onDisk) return
        if (opened.isBlank()) return notes.forget(id)
        try {
            notes.save(id, opened)
            notes.delete(id)
        } catch (_: IOException) {
            // It stays as an empty note.
        }
    }

    private fun showState() {
        val style = field.style
        val kind = field.kind
        fun show(button: Int, isOn: Boolean) {
            findViewById<View>(button).isSelected = isOn
        }
        show(R.id.bold, style and Markdown.BOLD != 0)
        show(R.id.italic, style and Markdown.ITALIC != 0)
        show(R.id.title, kind == Kind.TITLE || kind == Kind.SUBTITLE)
        show(R.id.list, kind == Kind.BULLET || kind == Kind.NUMBER)
        show(R.id.todo, kind == Kind.TODO || kind == Kind.DONE)
        show(R.id.quote, kind == Kind.QUOTE)
        for ((button, can) in listOf(R.id.undo to field.canUndo, R.id.redo to field.canRedo)) findViewById<View>(button).run {
            isEnabled = can
            alpha = if (can) 1f else 0.3f
        }
    }

    companion object {
        private const val ID = "id"
        private const val CURSOR = "cursor"

        /** The one you see and may be writing in, which nobody else should change. */
        var onScreen: String? = null
            private set

        /** Without an [id], a new one. */
        fun open(context: Context, id: String? = null) =
            context.startActivity(Intent(context, NoteActivity::class.java).putExtra(ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
