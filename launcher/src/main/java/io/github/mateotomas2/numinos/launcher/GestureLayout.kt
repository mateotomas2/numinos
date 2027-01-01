package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot

/** Notices drags anywhere on it, even those that start on something you can tap: one left that [carousel] follows, one down that [browser] follows or one up that [things] follows. */
class GestureLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    /** Asked when a touch starts. While the content is scrolled, dragging down only scrolls it back. */
    var canSwipeDown: () -> Boolean = { true }

    /** The same for dragging up, which first scrolls to the end. */
    var canSwipeUp: () -> Boolean = { true }

    lateinit var carousel: AppCarousel

    /** Without one, dragging down does nothing. */
    var browser: AppCarousel? = null

    /** Without one, dragging up does nothing. */
    var things: AppCarousel? = null

    private enum class Drag { NONE, DOWN, UP, LEFT }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val distance = slop * 3
    private var startX = 0f
    private var startY = 0f
    private var allowsDown = false
    private var allowsUp = false
    private var drag = Drag.NONE
    private var isOver = false // Something else came up with this touch, which does nothing more.

    /** The finger has moved, so it is not holding anything, even if it is still too early to know where it goes. */
    var isMoving = false
        private set

    /** Scrolling content asks for this as soon as it moves, which would hide the drags from us. */
    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) = Unit

    /** A menu came up over this, perhaps with the finger still down. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) letGo()
    }

    /** Whatever the finger does until it is lifted, no drag follows it. */
    fun letGo() {
        isOver = true
        when (drag) {
            Drag.NONE -> Unit
            Drag.LEFT -> carousel.close()
            Drag.DOWN -> browser?.close()
            Drag.UP -> things?.close()
        }
        drag = Drag.NONE
    }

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
                drag = Drag.NONE
                isOver = false
                isMoving = false
            }
            MotionEvent.ACTION_MOVE -> if (drag == Drag.NONE && !isOver) {
                val down = event.y - startY
                val left = startX - event.x
                if (hypot(left, down) > slop) isMoving = true
                if (left > distance && left > abs(down)) {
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
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) letGo() // What was under the first finger forgets it too.
        return isOver || drag != Drag.NONE
    }
}
