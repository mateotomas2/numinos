package io.github.mateotomas2.numinos.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ScrollView
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Cards of the same size, in columns inside [scroll]. Tap one to open it, hold it and move it to another place, or hold it and
 * let go for its menu. There are only views for those in sight, as there may be many.
 */
@SuppressLint("ViewConstructor") // Only made in code.
class Board<T : Any>(
    private val scroll: ScrollView,
    private val card: Int,
    private val keyOf: (T) -> String,
    /** Also gets views that had another one. */
    private val fill: (View, T) -> Unit,
    private val onTap: (T) -> Unit,
    private val onHold: (T) -> Unit,
    /** Gets the keys in their new order. */
    private val onOrder: (List<String>) -> Unit,
) : ViewGroup(scroll.context) {

    private class Shown<T>(val view: View, var item: T)

    /** In the order on screen. */
    var items = emptyList<T>()
        private set

    private val shown = mutableMapOf<String, Shown<T>>()
    private val spare = ArrayDeque<View>()
    private val density = resources.displayMetrics.density
    private var columns = 2
    private var cellWidth = 0
    private var cellHeight = 0
    private var isMoving = false // Those already on screen go to their new places little by little.

    // The card being moved, and the finger from the corner of what is in sight.
    private var held: Shown<T>? = null
    private var wasMoved = false
    private var isCancelled = false // The card no longer hears the touch.
    private var before = emptyList<T>()
    private var next: List<T>? = null // Arrived while moving.
    private var fingerX = 0f
    private var fingerY = 0f
    private var startX = 0f
    private var startY = 0f
    private var grabX = 0f
    private var grabY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        val side = (14 * density).toInt()
        setPadding(side, 0, side, side)
        scroll.addView(this)
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> arrange(false) }
    }

    fun show(items: List<T>) {
        if (held != null) {
            next = items
            return
        }
        this.items = items
        for (item in items) shown[keyOf(item)]?.takeIf { it.item != item }?.let {
            it.item = item
            fill(it.view, item)
        }
        isMoving = true
        requestLayout()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val inside = width - paddingLeft - paddingRight
        columns = maxOf(2, (inside / density / WIDEST).toInt())
        cellWidth = inside / columns
        // All are as tall as an empty one.
        val one = shown.values.firstOrNull()?.view ?: spare.firstOrNull() ?: inflate().also(spare::add)
        one.measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
        cellHeight = one.measuredHeight
        val rows = (items.size + columns - 1) / columns
        setMeasuredDimension(width, paddingTop + rows * cellHeight + paddingBottom)
    }

    private fun inflate() = LayoutInflater.from(context).inflate(card, this, false)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        arrange(isMoving)
        isMoving = false
    }

    /** Gives views to the cards in sight, and one row more on each side, and puts them in their places. */
    private fun arrange(isAnimated: Boolean) {
        if (cellHeight == 0) return
        val first = (scroll.scrollY - paddingTop).floorDiv(cellHeight) - 1
        val last = (scroll.scrollY + scroll.height - paddingTop).floorDiv(cellHeight) + 1
        val inSight = items.withIndex().filter { (i, item) -> i / columns in first..last || keyOf(item) == held?.let { keyOf(it.item) } }
        val keys = inSight.map { keyOf(it.value) }.toSet()
        for ((key, one) in shown.entries.toList()) if (key !in keys) {
            removeViewInLayout(one.view)
            one.view.run {
                animate().cancel()
                scaleX = 1f
                scaleY = 1f
                translationX = 0f
                translationY = 0f
                translationZ = 0f
            }
            shown -= key
            spare += one.view
        }
        for ((i, item) in inSight) {
            val old = shown[keyOf(item)]
            val view = (old ?: newView(item)).view
            val visibleX = view.left + view.translationX
            val visibleY = view.top + view.translationY
            val column = i % columns
            val left = paddingLeft + cellWidth * if (layoutDirection == LAYOUT_DIRECTION_RTL) columns - 1 - column else column
            val top = paddingTop + i / columns * cellHeight
            val isElsewhere = view.left != left || view.top != top
            view.measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY))
            view.layout(left, top, left + cellWidth, top + cellHeight)
            if (old == null || !isElsewhere || old === held) continue
            if (isAnimated) {
                view.translationX = visibleX - left
                view.translationY = visibleY - top
                view.animate().translationX(0f).translationY(0f).duration = 180
            } else {
                view.animate().cancel()
                view.translationX = 0f
                view.translationY = 0f
            }
        }
        if (held != null && wasMoved) follow()
        invalidate()
    }

    private fun newView(item: T): Shown<T> {
        val view = spare.removeFirstOrNull() ?: inflate()
        val one = Shown(view, item)
        shown[keyOf(item)] = one
        fill(view, item)
        view.setOnClickListener { onTap(one.item) }
        view.setOnLongClickListener {
            if (view.isPressed) pickUp(one) else onHold(one.item) // Without a finger, as TalkBack does, there is nothing to move.
            true
        }
        addViewInLayout(view, -1, view.layoutParams, true)
        return one
    }

    private fun pickUp(one: Shown<T>) {
        one.view.animate().cancel()
        held = one
        wasMoved = false
        isCancelled = false
        before = items
        startX = fingerX
        startY = fingerY
        grabX = fingerX - one.view.left - one.view.translationX
        grabY = fingerY + scroll.scrollY - one.view.top - one.view.translationY
        scroll.requestDisallowInterceptTouchEvent(true)
        one.view.animate().scaleX(1.05f).scaleY(1.05f).translationZ(8 * density).duration = 120
    }

    /** From when a card is held until the finger lifts, all of it comes here. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        fingerX = event.x
        fingerY = event.y - scroll.scrollY
        if (held == null) return super.dispatchTouchEvent(event)
        if (!isCancelled) {
            isCancelled = true
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (hypot(fingerX - startX, fingerY - startY) > slop) wasMoved = true
                if (wasMoved) {
                    follow()
                    removeCallbacks(scrolling)
                    postOnAnimation(scrolling)
                }
            }
            MotionEvent.ACTION_UP -> letGo(isTap = !wasMoved)
            MotionEvent.ACTION_CANCEL -> letGo(isTap = false)
            MotionEvent.ACTION_POINTER_UP -> if (event.actionIndex == 0) letGo(isTap = false)
        }
        return true
    }

    /** Puts the card under the finger, and the others make room for it. */
    private fun follow() {
        val one = held ?: return
        val left = fingerX - grabX
        val top = fingerY + scroll.scrollY - grabY
        val column = ((left + cellWidth / 2 - paddingLeft) / cellWidth).toInt().coerceIn(0, columns - 1)
        val row = ((top + cellHeight / 2 - paddingTop) / cellHeight).toInt().coerceAtLeast(0)
        val place = (row * columns + if (layoutDirection == LAYOUT_DIRECTION_RTL) columns - 1 - column else column).coerceAtMost(items.lastIndex)
        if (items[place] != one.item) {
            items = items.toMutableList().apply {
                remove(one.item)
                add(place, one.item)
            }
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            return arrange(true) // Which comes back here.
        }
        one.view.translationX = left - one.view.left
        one.view.translationY = top - one.view.top
    }

    /** Near the edges, from -1 to 1. The nearer, the faster. */
    private val speed: Float
        get() {
            val edge = 64 * density
            return when {
                fingerY < edge -> fingerY / edge - 1
                fingerY > scroll.height - edge -> 1 - (scroll.height - fingerY) / edge
                else -> 0f
            }.coerceIn(-1f, 1f)
        }

    private val scrolling = object : Runnable {
        override fun run() {
            if (held == null || speed == 0f || !scroll.canScrollVertically(if (speed < 0) -1 else 1)) return
            scroll.scrollBy(0, (speed * 12 * density).roundToInt()) // Then [arrange] moves the card too.
            postOnAnimation(this)
        }
    }

    private fun letGo(isTap: Boolean) {
        val one = held ?: return
        held = null
        removeCallbacks(scrolling)
        one.view.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).translationZ(0f).duration = 180
        val waiting = next
        next = null
        when {
            isTap -> onHold(one.item)
            items != before -> onOrder(items.map(keyOf))
            waiting != null -> show(waiting)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        letGo(isTap = false)
    }

    private companion object {
        const val WIDEST = 220 // In dp, more or less.
    }
}
