package io.github.mateotomas2.numinos.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.widget.FrameLayout
import android.widget.TextView

/** The part of a card that always has the same shape, and hides what goes over its round corners. */
class Frame(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val ratio: Float

    init {
        val values = context.obtainStyledAttributes(attrs, R.styleable.Frame)
        ratio = values.getFloat(R.styleable.Frame_ratio, 1f)
        values.recycle()
        clipToOutline = true
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val height = (MeasureSpec.getSize(widthSpec) / ratio).toInt()
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }
}

/** Shows as many whole lines as fit. */
@SuppressLint("AppCompatCustomView") // The launcher doesn't use AppCompat.
class LinesView(context: Context, attrs: AttributeSet?) : TextView(context, attrs) {
    override fun onDraw(canvas: Canvas) {
        val layout = layout
        val last = (0 until (layout?.lineCount ?: 0)).lastOrNull { totalPaddingTop + layout.getLineBottom(it) <= height }
        if (last != null) canvas.clipRect(0, 0, width, totalPaddingTop + layout.getLineBottom(last))
        super.onDraw(canvas)
    }
}
