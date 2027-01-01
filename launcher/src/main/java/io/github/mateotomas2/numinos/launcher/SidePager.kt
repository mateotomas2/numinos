package io.github.mateotomas2.numinos.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.sign

/** Its first child follows the finger to a side, with the second one beside it: what comes next or before. Up and down are left for them. */
class SidePager(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    /** Fills the second child with what comes next, for 1, or before, for -1. False if there is nothing. */
    var onPeek: (Int) -> Boolean = { false }

    /** The first child has to show now what the second one did. */
    var onTurned: (Int) -> Unit = {}

    private val page get() = getChildAt(0)
    private val beside get() = getChildAt(1)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val fling = 400 * resources.displayMetrics.density
    private var startX = 0f
    private var startY = 0f
    private var isDragging = false
    private var isRefused = false // The finger went up or down first.
    private var side = 0 // What is in the second child.
    private var hasMore = false
    private var speed: VelocityTracker? = null
    private var turning: Runnable? = null // What is left to do of the last turn, while it moves.

    /** A menu came up with the finger still down, which now moves nothing here. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) isRefused = true
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return isDragging
    }

    @SuppressLint("ClickableViewAccessibility") // It has no click of its own, and the categories above do the same.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return true
    }

    private fun track(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finish()
                startX = event.x
                startY = event.y
                isDragging = false
                isRefused = false
                speed = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> {
                val x = event.x - startX
                val y = event.y - startY
                if (!isDragging && !isRefused) {
                    if (abs(x) > slop && abs(x) > abs(y) * 1.3f) {
                        isDragging = true
                        startX += slop * sign(x) // So that it doesn't jump.
                    } else if (abs(y) > slop) {
                        isRefused = true
                    }
                }
                if (isDragging) follow(event.x - startX)
            }
        }
        speed?.addMovement(event)
        if (event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL) return
        val velocity = speed?.run { computeCurrentVelocity(1000); xVelocity } ?: 0f
        speed?.recycle()
        speed = null
        if (isDragging) leave(velocity, event.actionMasked == MotionEvent.ACTION_CANCEL)
        isDragging = false
    }

    private fun follow(x: Float) {
        val wanted = if (x < 0) 1 else -1
        if (wanted != side) {
            side = wanted
            hasMore = onPeek(side)
            beside.visibility = visibleIf(hasMore)
        }
        place(if (hasMore) x else x / 4) // It gives a little, to show that there is nothing more.
    }

    private fun place(x: Float) {
        page.translationX = x
        beside.translationX = x + side * width
    }

    private fun leave(velocity: Float, isCancelled: Boolean) {
        val x = page.translationX
        val goesOn = if (abs(velocity) > fling) velocity.sign == -side.toFloat() else abs(x) > width / 3f
        val turns = hasMore && goesOn && !isCancelled
        val to = if (turns) -side * width.toFloat() else 0f
        val turned = side
        val end = Runnable {
            turning = null
            if (turns) onTurned(turned)
            page.translationX = 0f
            beside.visibility = View.GONE
            side = 0
        }
        turning = end
        page.animate().translationX(to).setDuration(TIME).setInterpolator(DecelerateInterpolator())
            .setUpdateListener { beside.translationX = page.translationX + turned * width }.withEndAction { if (turning == end) end.run() }
    }

    /** Leaves nothing halfway. */
    private fun finish() {
        val end = turning ?: return
        page.animate().cancel()
        end.run()
    }

    private companion object {
        const val TIME = 200L
    }
}
