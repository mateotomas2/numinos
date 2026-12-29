package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Notices drags anywhere on it, even those that start on something you can tap: one left that [carousel] follows, one down that [browser] follows or one up that [things] follows. */
class GestureLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    /** Asked when a touch starts. While the content is scrolled, dragging down only scrolls it back. */
    var canSwipeDown: () -> Boolean = { true }

    /** The same for dragging up, which first scrolls to the end. */
    var canSwipeUp: () -> Boolean = { true }

    /** Asked with the height where a touch starts. */
    var canDragLeft: (Float) -> Boolean = { true }

    lateinit var carousel: AppCarousel

    /** Without one, dragging down does nothing. */
    var browser: AppCarousel? = null

    /** Without one, dragging up does nothing. */
    var things: AppCarousel? = null

    private enum class Drag { NONE, DOWN, UP, LEFT }

    private val distance = ViewConfiguration.get(context).scaledTouchSlop * 3
    private var startX = 0f
    private var startY = 0f
    private var allowsDown = false
    private var allowsUp = false
    private var allowsLeft = false
    private var drag = Drag.NONE

    /** Scrolling content asks for this as soon as it moves, which would hide the drags from us. */
    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) = Unit

    override fun onInterceptTouchEvent(event: MotionEvent) = track(event)

    @android.annotation.SuppressLint("ClickableViewAccessibility") // It has no click of its own.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return true
    }

    private fun track(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                allowsDown = browser != null && canSwipeDown()
                allowsUp = things != null && canSwipeUp()
                allowsLeft = canDragLeft(event.y)
                drag = Drag.NONE
            }
            MotionEvent.ACTION_MOVE -> if (drag == Drag.NONE) {
                val down = event.y - startY
                val left = startX - event.x
                if (allowsLeft && left > distance && left > abs(down)) {
                    drag = Drag.LEFT
                } else if (allowsDown && down > distance && down > abs(left)) {
                    drag = Drag.DOWN
                    browser?.start(event)
                } else if (allowsUp && -down > distance && -down > abs(left)) {
                    drag = Drag.UP
                    things?.start(event)
                }
            }
        }
        if (drag == Drag.LEFT) carousel.follow(event, startX)
        if (drag == Drag.DOWN) browser?.follow(event, startX)
        if (drag == Drag.UP) things?.follow(event, startX)
        return drag != Drag.NONE
    }
}
