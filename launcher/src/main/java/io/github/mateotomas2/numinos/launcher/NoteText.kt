package io.github.mateotomas2.numinos.launcher

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.UpdateLayout

/** Tells the bold and italic of a note from those that the keyboard may add. */
class Bold : StyleSpan(Typeface.BOLD)
class Italic : StyleSpan(Typeface.ITALIC)

/**
 * Goes on a tab that nobody sees, at the start of each line with a [mark]. Android ignores the styles of an empty last line, so
 * this keeps it from being empty, and the delete key can take the mark away like any letter. After a tab, keyboards still start with a capital.
 */
class MarkSpan(val mark: Mark) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?): Int {
        if (metrics != null) paint.getFontMetricsInt(metrics)
        return 0
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
}

/** How a whole line with a [mark] looks: the size of the titles, and the margin with the bullet, the [number], the box or the bar. [size] is that of the text. */
class LineSpan(val mark: Mark, val number: Int, private val size: Float, private val quiet: Int) : MetricAffectingSpan(), LeadingMarginSpan, UpdateLayout {
    private val kind = mark.kind
    private val margin = (size * (if (kind == Kind.QUOTE) 1f else 1.7f)).toInt()
    private val before = (size * 0.45f * mark.indent.sumOf { if (it == '\t') 4L else 1L }).toInt()

    override fun updateMeasureState(paint: TextPaint) {
        if (kind != Kind.TITLE && kind != Kind.SUBTITLE) return
        paint.textSize *= if (kind == Kind.TITLE) 1.5f else 1.2f
        paint.typeface = Typeface.create(paint.typeface, if (paint.typeface?.isItalic == true) Typeface.BOLD_ITALIC else Typeface.BOLD)
    }

    override fun updateDrawState(paint: TextPaint) {
        updateMeasureState(paint)
        if (kind == Kind.DONE || kind == Kind.QUOTE) paint.color = quiet
    }

    override fun getLeadingMargin(first: Boolean) = if (kind == Kind.TITLE || kind == Kind.SUBTITLE) 0 else before + margin

    override fun drawLeadingMargin(
        canvas: Canvas, paint: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int,
        text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?,
    ) {
        if (getLeadingMargin(first) == 0 || !first && kind != Kind.QUOTE) return
        val pen = Paint(paint).apply { color = quiet }
        val left = x + dir * before.toFloat()
        val middle = baseline - size * 0.33f
        when (kind) {
            Kind.QUOTE -> canvas.drawRect(minOf(left, left + dir * size * 0.12f), top.toFloat(), maxOf(left, left + dir * size * 0.12f), bottom.toFloat(), pen)
            Kind.BULLET -> canvas.drawCircle(left + dir * size * 0.6f, middle, size * 0.15f, pen)
            Kind.NUMBER -> {
                pen.textAlign = if (dir > 0) Paint.Align.RIGHT else Paint.Align.LEFT
                canvas.drawText("$number.", left + dir * size * 1.35f, baseline.toFloat(), pen)
            }
            else -> {
                val half = size * 0.45f
                val center = left + dir * size * 0.55f
                pen.style = Paint.Style.STROKE
                pen.strokeWidth = size * 0.09f
                canvas.drawRoundRect(center - half, middle - half, center + half, middle + half, size * 0.15f, size * 0.15f, pen)
                if (kind == Kind.DONE) canvas.drawLines(
                    floatArrayOf(
                        center - half * 0.5f, middle, center - half * 0.1f, middle + half * 0.45f,
                        center - half * 0.1f, middle + half * 0.45f, center + half * 0.55f, middle - half * 0.4f,
                    ), pen,
                )
            }
        }
    }
}

/** A note ready to be written on. [arrange] then gives its lines their looks. */
fun noteText(markdown: String) = SpannableStringBuilder().apply {
    Markdown.parse(markdown).forEachIndexed { i, line ->
        if (i > 0) append('\n')
        if (line.mark != null) addMark(length, line.mark)
        val start = length
        append(line.text)
        setStyles(start, line.styles)
    }
}

fun Spanned.toMarkdown(): String {
    var start = 0
    return Markdown.write(split('\n').map { line ->
        val mark = markAt(start)
        val from = if (mark == null) start else start + 1
        val end = start + line.length
        start = end + 1
        Line(mark, substring(from, end), stylesIn(from, end))
    })
}

fun Spanned.lineStart(at: Int) = if (at == 0) 0 else lastIndexOf('\n', at - 1) + 1

/** That of the line that starts there. */
fun Spanned.markAt(lineStart: Int) = getSpans(lineStart, lineStart + 1, MarkSpan::class.java).firstOrNull { getSpanStart(it) == lineStart }?.mark

fun Editable.addMark(lineStart: Int, mark: Mark) {
    insert(lineStart, "\t")
    setSpan(MarkSpan(mark), lineStart, lineStart + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/** Changes the mark of the line that starts there, or takes it away. */
fun Editable.setMark(lineStart: Int, mark: Mark?) {
    if (markAt(lineStart) != null) delete(lineStart, lineStart + 1) // Its span goes with it.
    if (mark != null) addMark(lineStart, mark)
}

private val STYLES = listOf(Markdown.ITALIC to Italic::class.java, Markdown.BOLD to Bold::class.java)

/** The styles of each letter, as [Line] has them. */
fun Spanned.stylesIn(from: Int, to: Int): ByteArray {
    val styles = ByteArray(to - from)
    if (from < to) for ((style, type) in STYLES) for (span in getSpans(from, to, type)) {
        for (i in maxOf(from, getSpanStart(span)) until minOf(to, getSpanEnd(span))) styles[i - from] = (styles[i - from].toInt() or style).toByte()
    }
    return styles
}

fun Spannable.setStyles(from: Int, styles: ByteArray) {
    if (stylesIn(from, from + styles.size).contentEquals(styles)) return
    for ((style, _) in STYLES) {
        var i = 0
        while (i < styles.size) {
            val isOn = styles[i].toInt() and style != 0
            var end = i + 1
            while (end < styles.size && (styles[end].toInt() and style != 0) == isOn) end++
            setStyle(style, from + i, from + end, isOn)
            i = end
        }
    }
}

/** Leaves the style in as few spans as possible. */
fun Spannable.setStyle(style: Int, from: Int, to: Int, isOn: Boolean) {
    var first = from
    var last = to
    fun put(start: Int, end: Int) {
        if (start < end) setSpan(if (style == Markdown.BOLD) Bold() else Italic(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    for (span in getSpans(from, to, STYLES.first { it.first == style }.second)) {
        val start = getSpanStart(span)
        val end = getSpanEnd(span)
        removeSpan(span)
        if (isOn) {
            first = minOf(first, start)
            last = maxOf(last, end)
        } else {
            put(start, from)
            put(to, end)
        }
    }
    if (isOn) put(first, last)
}

/** After any change: takes away the marks that are no longer at the start of a line and gives each line its looks. Only touches those that changed. */
fun Editable.arrange(size: Float, quiet: Int) {
    for (span in getSpans(0, length, MarkSpan::class.java)) {
        val start = getSpanStart(span)
        val isTab = getSpanEnd(span) == start + 1 && this[start] == '\t'
        if (isTab && (start == 0 || this[start - 1] == '\n')) continue
        removeSpan(span)
        if (isTab) delete(start, start + 1)
    }
    val starts = mutableListOf(0)
    for (i in indices) if (this[i] == '\n') starts += i + 1
    val marks = starts.map(::markAt)
    val numbers = Markdown.numbers(marks)
    val old = getSpans(0, length, LineSpan::class.java).groupBy(::getSpanStart).toMutableMap()
    for ((i, mark) in marks.withIndex()) {
        if (mark == null) continue
        val start = starts[i]
        val end = starts.getOrElse(i + 1) { length }
        val same = old[start]?.singleOrNull()?.takeIf { it.mark == mark && it.number == numbers[i] && getSpanEnd(it) == end }
        if (same != null) {
            old -= start
            continue
        }
        old.remove(start)?.forEach(::removeSpan)
        setSpan(LineSpan(mark, numbers[i], size, quiet), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    old.values.flatten().forEach(::removeSpan)
}
