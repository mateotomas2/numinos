package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Notices a downward drag anywhere on it, even one that starts on something you can tap. */
class SwipeDownLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    var onSwipeDown: () -> Unit = {}

    /** Asked when a touch starts. While the content is scrolled, dragging down only scrolls it back. */
    var canSwipe: () -> Boolean = { true }

    private val distance = ViewConfiguration.get(context).scaledTouchSlop * 3
    private var startX = 0f
    private var startY = 0f
    private var allowed = false
    private var fired = false

    /** Scrolling content asks for this as soon as it moves, which would hide the swipe from us. */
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
                allowed = canSwipe()
                fired = false
            }
            MotionEvent.ACTION_MOVE -> {
                val down = event.y - startY
                if (allowed && !fired && down > distance && down > abs(event.x - startX)) {
                    fired = true
                    onSwipeDown()
                }
            }
        }
        return fired
    }
}
