package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.os.Build
import android.util.AttributeSet
import android.widget.LinearLayout

/** The clock, the date and the phrase, which the background can color through [effect]. */
class FaceLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val texts = RenderNode("texts")

    /** Room around for the slanted letters, which go beyond their box. It is part of what the effect sees. */
    val room = (24 * resources.displayMetrics.density).toInt()

    /** Set again for each frame, as it keeps what it was made with. */
    var effect: RenderEffect? = null
        set(value) {
            if (field == null && value == null) return
            field = value
            if (Build.VERSION.SDK_INT >= 31) texts.setRenderEffect(value)
            invalidate()
        }

    override fun dispatchDraw(canvas: Canvas) {
        if (effect == null || !canvas.isHardwareAccelerated) return super.dispatchDraw(canvas)
        texts.setPosition(-room, -room, width + room, height + room)
        val inside = texts.beginRecording()
        inside.translate(room.toFloat(), room.toFloat())
        super.dispatchDraw(inside)
        texts.endRecording()
        canvas.drawRenderNode(texts)
    }
}
