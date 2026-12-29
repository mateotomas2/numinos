package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager

/** The [field] of a screen with its bar of styles, for the notes and the journal. It asks to [save] soon after each change. */
class NoteEditor(private val activity: Activity, private val save: () -> Unit) {
    val field: NoteField = activity.findViewById(R.id.note)
    private val keyboard = activity.getSystemService(InputMethodManager::class.java)
    private val later = Runnable { save() }

    init {
        field.onEdited = {
            field.removeCallbacks(later)
            field.postDelayed(later, 700)
        }
        field.onMoved = ::showState
        // When the keyboard comes, the cursor stays in sight.
        view(R.id.scroll).addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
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
    }

    private fun view(id: Int) = activity.findViewById<View>(id)

    private fun onTap(button: Int, run: () -> Unit) = view(button).setOnClickListener { run() }

    /** What was waiting to be saved no longer is. */
    fun stopWaiting() {
        field.removeCallbacks(later)
    }

    /** Brings the keyboard, as soon as nothing is over the screen. */
    fun startWriting() {
        field.requestFocus()
        if (activity.hasWindowFocus()) return showKeyboard()
        field.viewTreeObserver.addOnWindowFocusChangeListener(object : ViewTreeObserver.OnWindowFocusChangeListener {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) return
                field.viewTreeObserver.removeOnWindowFocusChangeListener(this)
                showKeyboard()
            }
        })
    }

    private fun showKeyboard() {
        field.post { if (field.isShown) keyboard.showSoftInput(field, 0) }
    }

    fun hideKeyboard() {
        keyboard.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun showState() {
        val style = field.style
        val kind = field.kind
        fun show(button: Int, isOn: Boolean) {
            view(button).isSelected = isOn
        }
        show(R.id.bold, style and Markdown.BOLD != 0)
        show(R.id.italic, style and Markdown.ITALIC != 0)
        show(R.id.title, kind == Kind.TITLE || kind == Kind.SUBTITLE)
        show(R.id.list, kind == Kind.BULLET || kind == Kind.NUMBER)
        show(R.id.todo, kind == Kind.TODO || kind == Kind.DONE)
        show(R.id.quote, kind == Kind.QUOTE)
        for ((button, can) in listOf(R.id.undo to field.canUndo, R.id.redo to field.canRedo)) view(button).run {
            isEnabled = can
            alpha = if (can) 1f else 0.3f
        }
    }
}
