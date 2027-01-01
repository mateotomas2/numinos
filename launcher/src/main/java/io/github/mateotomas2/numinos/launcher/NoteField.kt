package io.github.mateotomas2.numinos.launcher

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import kotlin.math.abs
import kotlin.math.sign

/** Where a note is written, with its styles in sight. */
@SuppressLint("AppCompatCustomView") // The app doesn't use AppCompat.
class NoteField(context: Context, attrs: AttributeSet?) : EditText(context, attrs) {
    /** After each change of the text. */
    var onEdited: () -> Unit = {}

    /** The styles at the cursor, or what can be undone, may be others. */
    var onMoved: () -> Unit = {}

    private class State(val markdown: String, val start: Int, val end: Int)

    private val past = ArrayDeque<State>()
    private val future = ArrayDeque<State>()
    private var lastEdit = 0L
    private var lastDirection = 0 // 1 when writing and -1 when deleting.

    private var isReady = false // EditText already calls some methods before there is anything here.
    private var isOwn = false // Changes made here, not by the keyboard.
    private var isChanging = false
    private var wanted: Int? = null // The styles chosen for what comes next, without a selection.
    private var lastCursor = 0
    private val quiet = context.getColor(R.color.text_quiet)

    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    /** The selection in the order of the text. Dragging it backwards leaves its start after its end, and Android has none at times, which it tells as -1. */
    private val first get() = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
    private val last get() = maxOf(selectionStart, selectionEnd).coerceAtLeast(0)

    /** The kind of the line at the cursor. */
    val kind get() = text.markAt(text.lineStart(first))?.kind

    /** The styles that the whole selection has, or those of what you write next. */
    val style: Int
        get() {
            val start = first
            val end = last
            if (start == end) return wanted ?: styleBefore(text, start)
            val styles = text.stylesIn(start, end).filterIndexed { i, _ -> !text[start + i].isWhitespace() }
            return if (styles.isEmpty()) 0 else styles.fold(3) { all, one -> all and one.toInt() }
        }

    init {
        isSaveEnabled = false // Android would lose the styles. The activity reads the file again.
        addTextChangedListener(Changes())
        isReady = true
    }

    /** Starts with another note. */
    fun open(markdown: String, cursor: Int = 0) {
        past.clear()
        future.clear()
        show(State(markdown, cursor, cursor))
    }

    private fun show(state: State) {
        own { setText(noteText(state.markdown)) }
        setSelection(state.start.coerceIn(0, length()), state.end.coerceIn(0, length()))
        lastDirection = 0 // What comes next is undone on its own.
        onMoved()
    }

    fun undo() = travel(past, future)

    fun redo() = travel(future, past)

    private fun travel(from: ArrayDeque<State>, to: ArrayDeque<State>) {
        val state = from.removeLastOrNull() ?: return
        to.addLast(now())
        show(state)
        onEdited()
    }

    private fun now() = State(text.toMarkdown(), first, last)

    private fun remember() {
        past.addLast(now())
        if (past.size > MOST) past.removeFirst()
        future.clear()
    }

    /** Turns [style] on or off in the selection or, without one, in what you write next. */
    fun toggle(style: Int) {
        val isOn = this.style and style == 0
        val start = first
        val end = last
        if (start == end) {
            wanted = this.style xor style
            onMoved()
        } else edit { setStyle(style, start, end, isOn) }
    }

    /** Gives the lines of the selection the kind that follows theirs in [kinds], and none after the last. */
    fun cycle(vararg kinds: Kind) {
        val next = kinds.getOrNull(kinds.indexOf(kind) + 1)
        val from = first
        val to = last
        edit {
            var start = lineStart(to)
            val first = lineStart(from)
            while (true) {
                setMark(start, next?.let { markAt(start)?.with(it) ?: Mark(it) })
                if (start <= first) break
                start = lineStart(start - 1)
            }
        }
    }

    /** At the end, after an empty line, with the cursor on the line below it. */
    fun addQuote(quote: String) = edit {
        if (isBlank()) clear()
        val breaks = if (isEmpty()) 0 else 2 - takeLastWhile { it == '\n' }.length.coerceAtMost(2)
        append("\n".repeat(breaks)).append(noteText("${Kind.QUOTE.prefix}$quote\n"))
        setSelection(length)
    }

    private fun edit(change: Editable.() -> Unit) {
        remember()
        BaseInputConnection.removeComposingSpans(text)
        beginBatchEdit()
        own { text.change() }
        endBatchEdit()
        wanted = null
        lastDirection = 0 // What comes next is undone on its own.
        onEdited()
        onMoved()
    }

    private fun own(change: () -> Unit) {
        isOwn = true
        change()
        text.arrange(textSize, quiet)
        isOwn = false
        checkLines()
    }

    /** Android sometimes fails to tell its own layout about a change with the cursor at the start, and then touching the text crashes. This makes the layout again. */
    private fun checkLines() {
        val layout = layout ?: return
        if (layout.getLineStart(layout.lineCount) != length()) breakStrategy = breakStrategy
    }

    private fun styleBefore(text: Editable, at: Int) = if (at == 0 || text[at - 1] == '\n') 0 else text.stylesIn(at - 1, at)[0].toInt()

    /**
     * Keyboards replace the whole word with each letter, and Android then moves or drops the styles inside it. So they are
     * noted before, and the letters that are still there get them back.
     */
    private inner class Changes : TextWatcher {
        private var from = 0
        private var added = 0
        private var oldText = ""
        private var oldStyles = ByteArray(0)
        private var oldMark: Mark? = null

        override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) {
            if (isOwn) return
            isChanging = true
            val now = SystemClock.uptimeMillis()
            val direction = (after - count).sign
            if (now - lastEdit > PAUSE || direction != 0 && direction != lastDirection) remember()
            if (direction != 0) lastDirection = direction
            lastEdit = now
            from = start
            added = after
            oldText = text.substring(start, start + count)
            oldStyles = this@NoteField.text.stylesIn(start, start + count)
            oldMark = this@NoteField.text.markAt(start)
        }

        override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit

        override fun afterTextChanged(text: Editable) {
            if (isOwn) return
            val new = text.substring(from, from + added)
            val same = new.commonPrefixWith(oldText).length
            val sameEnd = new.drop(same).commonSuffixWith(oldText.drop(same)).length
            val typed = same until added - sameEnd
            own {
                val style = wanted ?: if (same == 0 && oldStyles.isNotEmpty()) oldStyles[0].toInt() else if (same > 0) oldStyles[same - 1].toInt() else styleBefore(text, from)
                text.setStyles(from, ByteArray(added) { i ->
                    if (i < same) oldStyles[i] else if (i in typed) style.toByte() else oldStyles[oldText.length - added + i]
                })
                val mark = oldMark
                if (mark != null && same > 0 && text.markAt(from) == null) {
                    text.delete(from, from + 1)
                    text.addMark(from, mark)
                }
                if (!typed.isEmpty() && new.substring(typed).run { endsWith('\n') && count { it == '\n' } == 1 }) goOn(text, from + typed.last)
            }
            if (!typed.isEmpty()) wanted = null
            isChanging = false
            onEdited()
            onMoved()
        }

        /** After breaking a line [at] a place, a list goes on in the next. In an empty item, it ends. */
        private fun goOn(text: Editable, at: Int) {
            val start = text.lineStart(at)
            val next = text.markAt(start)?.next() ?: return
            val isLast = at + 1 == text.length || text[at + 1] == '\n'
            if (at == start + 1 && isLast) text.delete(start, at + 1) else text.addMark(at + 1, next)
        }
    }

    /** Never before the hidden tab of a line: coming from its right, it goes to the line above. */
    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        if (!isReady || isOwn) return
        val before = lastCursor
        lastCursor = start
        if (isChanging) return
        wanted = null
        if (start == end && start >= 0 && text.markAt(start) != null) return setSelection(if (before == start + 1 && start > 0) start - 1 else start + 1)
        onMoved()
    }

    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility") // The box can also be ticked with the button of the bar.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.x
            downY = event.y
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        if (event.actionMasked == MotionEvent.ACTION_UP && abs(event.x - downX) < slop && abs(event.y - downY) < slop && event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) {
            val line = boxAt(event.x, event.y)
            if (line != null) {
                super.onTouchEvent(MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }) // Neither the cursor nor the keyboard come.
                val mark = text.markAt(line)!!
                edit { setMark(line, mark.with(if (mark.kind == Kind.TODO) Kind.DONE else Kind.TODO)) }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** The start of the line whose box is there, if any. */
    private fun boxAt(x: Float, y: Float): Int? {
        val layout = layout ?: return null
        val height = y.toInt() - totalPaddingTop + scrollY
        val row = layout.getLineForVertical(height)
        val start = layout.getLineStart(row)
        val kind = text.markAt(start)?.kind
        if (kind != Kind.TODO && kind != Kind.DONE || height > layout.getLineBottom(row)) return null
        val isRight = layout.getParagraphDirection(row) < 0
        val isOnBox = if (isRight) x > totalPaddingLeft + layout.getParagraphRight(row) else x < totalPaddingLeft + layout.getParagraphLeft(row)
        return start.takeIf { isOnBox }
    }

    /** Copying takes the Markdown, which other apps understand, and pasting reads it. */
    override fun onTextContextMenuItem(id: Int): Boolean {
        val start = first
        val end = last
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        when (id) {
            android.R.id.undo -> undo()
            android.R.id.redo -> redo()
            android.R.id.copy, android.R.id.cut -> {
                if (start == end) return false
                clipboard.setPrimaryClip(ClipData.newPlainText(null, noteCopy(start, end)))
                if (id == android.R.id.cut) edit { delete(start, end) }
                setSelection(if (id == android.R.id.cut) start.coerceAtMost(length()) else end) // Also closes the menu.
            }
            android.R.id.paste -> {
                val pasted = noteText(clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: return false)
                edit {
                    replace(start, end, pasted)
                    setSelection(start + pasted.length)
                }
            }
            else -> return super.onTextContextMenuItem(id)
        }
        return true
    }

    private fun noteCopy(start: Int, end: Int) = (text.subSequence(start, end) as android.text.Spanned).toMarkdown()

    private companion object {
        const val PAUSE = 1_000L // What is written without stopping is undone at once.
        const val MOST = 100
    }
}
