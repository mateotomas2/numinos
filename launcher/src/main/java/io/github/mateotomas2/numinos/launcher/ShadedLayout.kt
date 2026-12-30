package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/** What is in it passes through [effect], with which the background paints it as it wants: the clock with the date and the phrase, or the whole home screen. */
class ShadedLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val inside = RenderNode("shaded")

    /** Room around, which is part of what the effect sees and paints. */
    val around = Rect()

    /** Set again for each frame, as it keeps what it was made with. */
    var effect: RenderEffect? = null
        set(value) {
            if (field == null && value == null) return
            field = value
            if (Build.VERSION.SDK_INT >= 31) inside.setRenderEffect(value)
            invalidate()
        }

    /** After everything has its place in it. */
    var onPlaced: () -> Unit = {}

    /** What was moved out of its parents, which don't pass it the touches there: where to touch, and who hears it. */
    var moved = emptyList<Pair<View, View>>()

    private var touched: View? = null

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        onPlaced()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touched = moved.lastOrNull { (place, _) -> place.isShown && place.holds(event) }?.second
        }
        val view = touched ?: return super.dispatchTouchEvent(event)
        val own = MotionEvent.obtain(event)
        own.transform(view.from(this))
        view.dispatchTouchEvent(own)
        own.recycle()
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) touched = null
        return true
    }

    private fun View.holds(event: MotionEvent): Boolean {
        val point = floatArrayOf(event.x, event.y)
        from(this@ShadedLayout).mapPoints(point)
        return point[0] >= 0 && point[1] >= 0 && point[0] < width && point[1] < height
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (effect == null || !canvas.isHardwareAccelerated) return super.dispatchDraw(canvas)
        inside.setPosition(-around.left, -around.top, width + around.right, height + around.bottom)
        val whole = inside.beginRecording()
        whole.translate(around.left.toFloat(), around.top.toFloat())
        super.dispatchDraw(whole)
        inside.endRecording()
        canvas.drawRenderNode(inside)
    }
}

/** From its own pixels to those of [ancestor], with every turn on the way. Also in a layout without a window. */
fun View.to(ancestor: View): Matrix {
    val all = Matrix()
    var one = this
    while (one != ancestor) {
        all.postConcat(one.matrix)
        all.postTranslate(one.left.toFloat(), one.top.toFloat())
        one = one.parent as? View ?: break
        all.postTranslate(-one.scrollX.toFloat(), -one.scrollY.toFloat())
    }
    return all
}

/** The other way round. */
fun View.from(ancestor: View) = Matrix().also { to(ancestor).invert(it) }
