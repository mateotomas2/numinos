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
import android.view.animation.AnimationUtils
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Apps as a vertical carousel that lives as long as the finger is down. The app next to the finger is the
 * biggest, and lifting the finger opens it. Taking the finger back to the right closes it.
 */
class AppCarousel(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** [category] is only set on the first app of each. [strength] is how visible the name is, up to 1. */
    class Item(val app: App, val name: String, val category: String?, val time: String?, val strength: Float)

    var items = emptyList<Item>()
        set(value) {
            field = value
            var y = 0f
            offsets = value.mapIndexed { i, item ->
                if (i > 0) y += GAP.dp + if (item.category != null) TITLE_ROOM.dp else 0f
                y
            }
            if (isOpen) focus = focus.coerceIn(0f, value.lastIndex.coerceAtLeast(0).toFloat())
            invalidate()
        }

    /** Asked with the finger's height before it opens: which app to start on, or null to stay closed. */
    var onOpening: (Float) -> Int? = { items.size / 2 }

    /** The app to open. */
    var onChosen: (App) -> Unit = {}

    /** From 0, closed, to 1, open. */
    var onShown: (Float) -> Unit = {}

    private var offsets = emptyList<Float>()
    private var isOpen = false
    private var focus = 0f // The position in the list, which rests on an app and hurries between two.
    private var fingerY = 0f
    private var top = 0f // Where the finger chooses the first app...
    private var step = 0f // ...and how far it moves to choose the next.
    private var fits = true
    private var reachTop = 0f
    private var reachBottom = 0f
    private var openedAt = 0L
    private var shown = 0f
    private var animator: ValueAnimator? = null

    private fun paint(size: Float, color: Int) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)
        typeface = resources.getFont(R.font.nunito)
        this.color = context.getColor(color)
    }

    private val namePaint = paint(36f, R.color.text)
    private val quietPaint = paint(16f, R.color.text_quiet)
    private val titlePaint = paint(14f, R.color.text_quiet)

    init {
        alpha = 0f
    }

    /** [startX] is where the finger came down. */
    fun follow(event: MotionEvent, startX: Float) {
        val left = startX - event.x
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!isOpen && left > OPEN_AT.dp) open(event)
                if (isOpen && left < CLOSE_AT.dp) close()
                if (isOpen) {
                    fingerY = event.y
                    update()
                    advance.start()
                }
            }
            MotionEvent.ACTION_UP -> {
                val chosen = items.getOrNull(focus.roundToInt())
                // A quick flick had no time to choose anything.
                if (isOpen && chosen != null && event.eventTime - openedAt > FLICK) onChosen(chosen.app) else close()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> close()
        }
    }

    fun close(animate: Boolean = true) {
        isOpen = false
        advance.stop()
        show(0f, animate)
    }

    private fun open(event: MotionEvent) {
        val first = onOpening(event.y) ?: return
        isOpen = true
        openedAt = event.eventTime
        fingerY = event.y
        // Holding the phone, the thumb only gets from the middle of the screen to the bottom, so the whole list goes there.
        val inWindow = IntArray(2).also(::getLocationInWindow)
        val screen = rootView.height // Not this view's own height, which the keyboard may be cutting.
        val reach = screen * (REACH_BOTTOM - REACH_TOP)
        reachTop = minOf(screen * REACH_TOP - inWindow[1], event.y)
        val gaps = items.lastIndex.coerceAtLeast(1)
        step = (reach / gaps).coerceIn(SHORTEST_STEP.dp, GAP.dp)
        top = event.y - step * first
        val spare = reach - step * gaps
        fits = spare >= 0
        reachBottom = reachTop + reach
        if (fits) {
            top = top.coerceIn(reachTop, reachTop + spare)
        } else {
            // It starts still, even from an end of the reach.
            reachTop = minOf(reachTop, event.y - EDGE.dp)
            reachBottom = maxOf(reachBottom, event.y + EDGE.dp)
        }
        focus = focusNow()
        advance.start()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        show(1f, true)
    }

    /** Moves on through a list too long for the reach of the thumb while the finger is at either end of it. */
    private val advance = object : Runnable {
        private var before = 0L
        private var isRunning = false

        fun start() {
            if (isRunning || speed() == 0f) return
            isRunning = true
            before = AnimationUtils.currentAnimationTimeMillis()
            postOnAnimation(this)
        }

        fun stop() {
            isRunning = false
            removeCallbacks(this)
        }

        override fun run() {
            val now = AnimationUtils.currentAnimationTimeMillis()
            val exact = (fingerY - top) / step
            val next = (exact + speed() * (now - before) / 1000).coerceIn(minOf(exact, 0f), maxOf(exact, items.lastIndex.toFloat()))
            before = now
            top = fingerY - next * step
            update()
            if (speed() != 0f) postOnAnimation(this) else isRunning = false
        }
    }

    /** In apps per second, faster the nearer to the end of the thumb's reach. */
    private fun speed(): Float {
        if (fits) return 0f
        val exact = (fingerY - top) / step
        val above = ((reachTop - fingerY) / EDGE.dp + 1).coerceIn(0f, 1f)
        val below = ((fingerY - reachBottom) / EDGE.dp + 1).coerceIn(0f, 1f)
        return when {
            above > 0 && exact > 0 -> -above * FASTEST
            below > 0 && exact < items.lastIndex -> below * FASTEST
            else -> 0f
        }
    }

    private fun update() {
        val before = focus.roundToInt()
        focus = focusNow()
        if (focus.roundToInt() != before) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun focusNow(): Float {
        val exact = ((fingerY - top) / step).coerceIn(0f, items.lastIndex.coerceAtLeast(0).toFloat())
        val nearest = exact.roundToInt()
        val away = exact - nearest
        return nearest + 16 * away * away * away * away * away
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

    override fun onDraw(canvas: Canvas) {
        val x = SIDE.dp
        if (items.isEmpty()) {
            val lines = resources.getString(R.string.nothing_pinned).lines()
            lines.forEachIndexed { i, line -> canvas.drawText(line, x, height / 2f + i * quietPaint.fontSpacing, quietPaint) }
            return
        }
        val before = focus.toInt()
        val after = (before + 1).coerceAtMost(items.lastIndex)
        val scrolled = offsets[before] + (offsets[after] - offsets[before]) * (focus - before)
        // The first and last apps are chosen from wherever the finger goes beyond them.
        val center = fingerY.coerceIn(MARGIN.dp, (height - MARGIN.dp).coerceAtLeast(MARGIN.dp))
        items.forEachIndexed { i, item ->
            val distance = abs(i - focus)
            val near = (1 - distance).coerceAtLeast(0f)
            val y = center + offsets[i] - scrolled
            if (y < -GAP.dp || y > height + GAP.dp) return@forEachIndexed
            val visible = (1 - distance / FAR).coerceAtLeast(FAINTEST)

            if (item.category != null) {
                titlePaint.alpha = (255 * visible).toInt()
                canvas.drawText(item.category, x, y - TITLE_ABOVE.dp - 8.dp * near, titlePaint)
            }
            val scale = (SMALL - (distance - 1).coerceAtLeast(0f) * SHRINK).coerceAtLeast(SMALLEST) + (1 - SMALL) * near
            canvas.save()
            canvas.scale(scale, scale, x, y)
            val timeRoom = if (item.time == null) 0f else quietPaint.measureText(item.time) + TIME_GAP.dp
            val name = TextUtils.ellipsize(item.name, namePaint, width - 2 * x - timeRoom, TextUtils.TruncateAt.END).toString()
            namePaint.alpha = (255 * visible * (item.strength + (1 - item.strength) * near)).toInt()
            val baseline = y - (namePaint.ascent() + namePaint.descent()) / 2
            canvas.drawText(name, x, baseline, namePaint)
            if (item.time != null && near > 0) {
                quietPaint.alpha = (255 * near).toInt()
                canvas.drawText(item.time, x + namePaint.measureText(name) + TIME_GAP.dp, baseline, quietPaint)
                quietPaint.alpha = 255
            }
            canvas.restore()
        }
    }

    private val Int.dp get() = this * resources.displayMetrics.density

    private companion object {
        const val OPEN_AT = 40
        const val CLOSE_AT = 20
        const val FLICK = 200L
        const val GAP = 52
        const val SHORTEST_STEP = 12
        const val EDGE = 48
        const val REACH_TOP = 0.52f // Of the screen.
        const val REACH_BOTTOM = 0.92f
        const val FASTEST = 25f
        const val TITLE_ROOM = 28
        const val TITLE_ABOVE = 26
        const val TIME_GAP = 12
        const val SIDE = 32
        const val MARGIN = 72
        const val SLIDE = 72

        const val SMALL = 0.62f // Of the size of the chosen one.
        const val SHRINK = 0.04f
        const val SMALLEST = 0.42f
        const val FAR = 10f
        const val FAINTEST = 0.35f
    }
}
