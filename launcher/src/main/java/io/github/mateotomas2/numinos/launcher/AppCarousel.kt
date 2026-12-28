package io.github.mateotomas2.numinos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.sign

/**
 * Apps in a column that lives as long as the finger is down. The column stays still: each app has its own height, between
 * the middle of the screen and the bottom, where a thumb gets to while it holds the phone. The finger moves a lens over
 * it, and lifting the finger opens the app under the lens. Moving the finger straight to the right closes it.
 */
class AppCarousel(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** [category] is only set on the first app of each. [strength] is how visible the name is, up to 1. */
    class Item(val app: App, val name: String, val category: String?, val time: String?, val strength: Float)

    var items = emptyList<Item>()
        set(value) {
            field = value
            var place = 0f
            places = FloatArray(value.size) { i ->
                if (i > 0) place += if (value[i].category != null) 1 + TITLE_ROOM else 1f
                place
            }
            if (isOpen) arrange()
            invalidate()
        }

    /** Asked before it opens. False stays closed. */
    var onOpening: () -> Boolean = { true }

    /** The app to open. */
    var onChosen: (App) -> Unit = {}

    /** From 0, closed, to 1, open. */
    var onShown: (Float) -> Unit = {}

    private var places = FloatArray(0) // Where each app is in the column, in steps.
    private var top = 0f // The height of the first app...
    private var step = 0f // ...and how far the finger moves to get to the next.
    private var chosen = 0
    private var focus = 0f // The place under the lens, which rests on an app and hurries between two.

    private var isOpen = false
    private var openedAt = 0L
    private var downTime = 0L
    private var fromX = 0f // Sideways moves are measured from here.
    private var fromY = 0f
    private var fingerY = 0f
    private var shown = 0f
    private var animator: ValueAnimator? = null

    private fun paint(size: Float, color: Int) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = size.sp
        typeface = resources.getFont(R.font.nunito)
        this.color = context.getColor(color)
    }

    private val namePaint = paint(SIZES[0], R.color.text)
    private val quietPaint = paint(16f, R.color.text_quiet)
    private val titlePaint = paint(TITLE, R.color.text_quiet)

    init {
        alpha = 0f
    }

    /** [startX] is where the finger came down. */
    fun follow(event: MotionEvent, startX: Float) {
        if (event.downTime != downTime) {
            downTime = event.downTime
            fromX = startX
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                fingerY = event.y
                if (isOpen) {
                    // A thumb going up also goes to the right, in an arc. Only a sideways move closes.
                    if (abs(event.y - fromY) > STRAIGHT.dp || event.x < fromX) from(event)
                    if (event.x - fromX > CLOSE_AFTER.dp) {
                        from(event)
                        close()
                    } else {
                        update()
                    }
                } else {
                    fromX = maxOf(fromX, event.x)
                    if (fromX - event.x > OPEN_AFTER.dp) open(event)
                }
            }
            MotionEvent.ACTION_UP -> {
                val item = items.getOrNull(chosen)
                // A quick flick had no time to choose anything.
                if (isOpen && item != null && event.eventTime - openedAt > FLICK) onChosen(item.app) else close()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> close()
        }
    }

    fun close(animate: Boolean = true) {
        isOpen = false
        show(0f, animate)
    }

    private fun from(event: MotionEvent) {
        fromX = event.x
        fromY = event.y
    }

    private fun open(event: MotionEvent) {
        if (!onOpening()) return
        isOpen = true
        openedAt = event.eventTime
        from(event)
        arrange()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        show(1f, true)
    }

    /** Gives the apps their heights, which only depend on the list, so your thumb can learn them. */
    private fun arrange() {
        val inWindow = IntArray(2).also(::getLocationInWindow)
        val screen = rootView.height // Not this view's own height, which the keyboard may be cutting.
        val reach = screen * (REACH_BOTTOM - REACH_TOP)
        val steps = (places.lastOrNull() ?: 0f).coerceAtLeast(1f)
        step = minOf(reach / steps, LONGEST_STEP.dp)
        top = screen * REACH_TOP - inWindow[1] + (reach - step * steps) / 2
        focusOnFinger()
    }

    private fun update() {
        val before = chosen
        focusOnFinger()
        if (chosen != before) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun focusOnFinger() {
        if (items.isEmpty()) return
        val exact = ((fingerY - top) / step).coerceIn(0f, places.last())
        chosen = places.indices.minBy { abs(places[it] - exact) }
        val away = exact - places[chosen]
        val neighbour = places.getOrElse(chosen + sign(away).toInt()) { places[chosen] + 1 }
        val half = abs(neighbour - places[chosen]) / 2
        val part = if (half == 0f) 0f else away / half
        focus = places[chosen] + half * part * part * part * part * part
    }

    private fun show(target: Float, animate: Boolean) {
        animator?.cancel()
        fun set(value: Float) {
            shown = value
            alpha = value
            translationX = (1 - value) * SLIDE.dp
            onShown(value)
        }
        if (!animate) return set(target)
        if (shown == target) return
        animator = ValueAnimator.ofFloat(shown, target).apply {
            duration = 160
            addUpdateListener { set(it.animatedValue as Float) }
            start()
        }
    }

    /** How far from the center of the lens it draws what is [steps] away. The lens pushes the rest of the column aside. */
    private fun spread(steps: Float): Float {
        var left = abs(steps)
        var distance = 0f
        for (gap in GAPS) {
            distance += minOf(left, 1f) * maxOf(gap.dp, step)
            left -= 1
            if (left <= 0) return distance * sign(steps)
        }
        return (distance + left * step) * sign(steps)
    }

    /** The size of a name this far from the lens. */
    private fun sizeAt(steps: Float): Float {
        val i = steps.toInt()
        val far = (step * 0.85f).coerceAtMost(SIZES.last().sp)
        if (i >= SIZES.lastIndex) return far
        val near = SIZES[i] + (SIZES[i + 1] - SIZES[i]) * (steps - i)
        // The last steps lead to the size of the rest.
        return maxOf(near.sp - (SIZES.last().sp - far) * (steps / SIZES.lastIndex).coerceAtMost(1f), far)
    }

    override fun onDraw(canvas: Canvas) {
        val x = SIDE.dp
        if (items.isEmpty()) {
            val lines = resources.getString(R.string.nothing_pinned).lines()
            lines.forEachIndexed { i, line -> canvas.drawText(line, x, height / 2f + i * quietPaint.fontSpacing, quietPaint) }
            return
        }
        val center = top + focus * step
        // What the lens pushes down must still fit above the end of the screen.
        val below = spread(places.last() - focus)
        val squeeze = if (below > 0) ((height - BOTTOM.dp - center) / below).coerceIn(0.3f, 1f) else 1f
        fun heightOf(place: Float) = center + spread(place - focus).let { if (it > 0) it * squeeze else it }

        val showsAll = step >= READABLE.dp // Otherwise the names only fit under the lens, and initials show the way.
        val hasCategories = items.any { it.category != null }
        var lastSign = -Float.MAX_VALUE
        fun drawSign(text: String, place: Float) {
            val y = heightOf(place)
            if (y - lastSign < titlePaint.textSize) return
            lastSign = y
            canvas.drawText(text, x, y - (titlePaint.ascent() + titlePaint.descent()) / 2, titlePaint)
        }
        items.forEachIndexed { i, item ->
            val distance = abs(places[i] - focus)
            if (item.category != null) drawSign(item.category, places[i] - TITLE_PLACE)
            val lens = (GAPS.size - distance).coerceIn(0f, 1f) // Gone just outside it.
            if (!showsAll && !hasCategories && lens == 0f && item.initial != items.getOrNull(i - 1)?.initial) drawSign(item.initial, places[i])
            if (showsAll || lens > 0) drawName(canvas, item, x, heightOf(places[i]), distance, if (showsAll) 1f else lens)
        }
    }

    private fun drawName(canvas: Canvas, item: Item, x: Float, y: Float, distance: Float, visible: Float) {
        val near = (1 - distance).coerceAtLeast(0f)
        val scale = sizeAt(distance) / namePaint.textSize
        canvas.save()
        canvas.scale(scale, scale, x, y)
        val timeRoom = if (item.time == null) 0f else quietPaint.measureText(item.time) + TIME_GAP.dp
        val name = TextUtils.ellipsize(item.name, namePaint, width - 2 * x - timeRoom, TextUtils.TruncateAt.END).toString()
        val strength = item.strength + (1 - item.strength) * near
        namePaint.alpha = (255 * visible * strength * (FAINT + (1 - FAINT) * (1 - distance / GAPS.size).coerceAtLeast(0f))).toInt()
        val baseline = y - (namePaint.ascent() + namePaint.descent()) / 2
        canvas.drawText(name, x, baseline, namePaint)
        if (item.time != null && near > 0) {
            quietPaint.alpha = (255 * near).toInt()
            canvas.drawText(item.time, x + namePaint.measureText(name) + TIME_GAP.dp, baseline, quietPaint)
            quietPaint.alpha = 255
        }
        canvas.restore()
    }

    private val Item.initial get() = app.searchable.take(1).uppercase()

    private val Int.dp get() = this * resources.displayMetrics.density
    private val Float.sp get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, this, resources.displayMetrics)

    private companion object {
        const val OPEN_AFTER = 40
        const val CLOSE_AFTER = 56 // To the right...
        const val STRAIGHT = 16 // ...without going up or down more than this.
        const val FLICK = 200L

        const val REACH_TOP = 0.52f // Of the screen.
        const val REACH_BOTTOM = 0.9f
        const val LONGEST_STEP = 72
        const val READABLE = 11
        const val TITLE_ROOM = 0.8f // In steps.
        const val TITLE_PLACE = 0.85f

        val GAPS = intArrayOf(42, 30, 24, 20) // Between the names under the lens, from its center.
        val SIZES = floatArrayOf(36f, 24f, 20f, 18f, 17f)
        const val TITLE = 12f
        const val FAINT = 0.8f
        const val TIME_GAP = 12
        const val SIDE = 32
        const val BOTTOM = 12
        const val SLIDE = 72
    }
}
