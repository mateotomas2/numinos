package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The pages of a book as a line. Drag sideways from anywhere on it to run through them, slowly near the start, to get to the
 * next pages, and faster further away, so that both ends of the book are within reach. Coming back to where you started stays on the page.
 */
class PageBar(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var total = 0
        set(value) {
            field = value
            update()
        }

    /** The one being read, from 0. */
    var page = 0
        set(value) {
            field = value
            update()
        }

    /** The page the finger is at. */
    var onMoved: (Int) -> Unit = {}

    /** The finger is gone. Null stays on the page. */
    var onChosen: (Int?) -> Unit = {}

    private var target: Int? = null // Where the finger is, while it drags.
    private var origin = 0 // The page it started from...
    private var fromX = 0f // ...and where.
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
        typeface = resources.getFont(R.font.nunito)
        textAlign = Paint.Align.CENTER
        color = context.getColor(R.color.text_quiet)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2.dp
        strokeCap = Paint.Cap.ROUND
    }

    private fun update() {
        contentDescription = if (total > 0) resources.getString(R.string.page_of, page + 1, total) else null
        invalidate()
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // Tapping it does nothing.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fromX = event.x
                return total > 1
            }
            MotionEvent.ACTION_MOVE -> {
                if (target == null) {
                    if (abs(event.x - fromX) <= slop) return true
                    origin = page
                }
                val now = pageAt(event.x)
                if (now == target) return true
                target = now
                onMoved(now)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val last = target ?: return true
                target = null
                onChosen(last.takeIf { it != origin && event.actionMasked == MotionEvent.ACTION_UP })
                invalidate()
            }
        }
        return true
    }

    private fun pageAt(x: Float): Int {
        val goesOn = x > fromX
        val room = (if (goesOn) width - fromX else fromX).coerceAtMost(LONGEST.dp) * 0.9f - slop // The very edge is hard to touch.
        val pages = (if (goesOn) total - 1 - origin else origin).toFloat() // Those on that side.
        val part = ((abs(x - fromX) - slop) / room.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val near = (room / EACH.dp).coerceIn(0f, pages)
        val moved = (near * part + (pages - near) * part * part * part).roundToInt()
        return if (goesOn) origin + moved else origin - moved
    }

    override fun onDraw(canvas: Canvas) {
        if (total == 0) return
        val now = target ?: page
        val start = SIDE.dp
        val end = width - SIDE.dp
        val x = start + (end - start) * now / (total - 1).coerceAtLeast(1)
        val y = height * 0.7f
        canvas.drawText(resources.getString(R.string.page_of, now + 1, total), width / 2f, height * 0.4f, textPaint)
        linePaint.color = context.getColor(R.color.text_quiet)
        linePaint.alpha = 80
        canvas.drawLine(start, y, end, y, linePaint)
        linePaint.color = context.getColor(R.color.text)
        canvas.drawLine(start, y, x, y, linePaint)
        canvas.drawCircle(x, y, (if (target == null) 4 else 8).dp, linePaint)
    }

    private val Int.dp get() = this * resources.displayMetrics.density

    private companion object {
        const val SIDE = 24
        const val EACH = 10 // What the finger moves for each page at first.
        const val LONGEST = 260 // What a thumb moves without the hand.
    }
}
