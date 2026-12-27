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

    private val distance = ViewConfiguration.get(context).scaledTouchSlop * 3
    private var startX = 0f
    private var startY = 0f
    private var fired = false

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
                fired = false
            }
            MotionEvent.ACTION_MOVE -> {
                val down = event.y - startY
                if (!fired && down > distance && down > abs(event.x - startX)) {
                    fired = true
                    onSwipeDown()
                }
            }
        }
        return fired
    }
}
