package io.github.mateotomas2.numinos.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import androidx.annotation.RequiresApi

/** A panel behind [view], painted by [panel] over what the background has there. From 0 to 1, [frost] blurs that. It has to be the background of [view]. */
@RequiresApi(33)
class Pane(
    private val view: View, private val wallpaper: WallpaperView, panel: Wallpaper, values: List<Pair<Control, Double>>,
    private val frost: Float, private val radius: Float, hasBorder: Boolean,
) : Drawable() {
    private val isMoving = panel.isMoving

    private val context = view.context
    private val density = view.resources.displayMetrics.density
    private val behind = RenderNode("behind the panel") // As small as the background is painted.
    private val pane = RenderNode("panel")
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (context.getColor(R.color.background_raised) and 0xFFFFFF) or (0xCC shl 24) }
    private var touched = 0f
    private val shader = Panels.compile(panel).apply {
        setFloatUniform("dp", density)
        setFloatUniform("frost", frost)
        setFloatUniform("border", if (hasBorder) 1f else 0f)
        setFloatUniform("dark", if (context.resources.configuration.isNightModeActive) 1f else 0f)
        setFloatUniform("finger", 0f, 0f, 0f)
        setColorUniform("paper", context.getColor(R.color.background))
        setColorUniform("ink", context.getColor(R.color.text))
        setValues(values)
    }

    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        behind.setPosition(0, 0, bounds.width() / SMALLER + 1, bounds.height() / SMALLER + 1)
        val blur = frost * 32 * density / SMALLER
        behind.setRenderEffect(if (blur < 0.5f) null else RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        pane.setPosition(0, 0, bounds.width(), bounds.height())
        shader.setFloatUniform("size", bounds.width().toFloat(), bounds.height().toFloat())
        shader.setFloatUniform("radius", radius.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f))
        update()
    }

    /** The effect keeps what it was made with, so it needs another one. */
    private fun update() {
        val now = SystemClock.uptimeMillis()
        shader.setFloatUniform("time", now % 3_600_000 / 1000f)
        shader.setFloatUniform("breath", WallpaperView.breathAt(now))
        pane.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        if (!canvas.isHardwareAccelerated) {
            canvas.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), radius, radius, fallback)
            return
        }
        val back = view.from(wallpaper.parent as View)
        val (fingerX, fingerY, pressed) = wallpaper.finger
        if (pressed > 0 || touched > 0 || isMoving) {
            touched = pressed
            val finger = floatArrayOf(fingerX, fingerY).also(back::mapPoints)
            shader.setFloatUniform("finger", finger[0], finger[1], pressed)
            update()
        }
        behind.beginRecording().run {
            scale(1f / SMALLER, 1f / SMALLER)
            concat(back)
            if (wallpaper.visibility == View.VISIBLE) wallpaper.paintOn(this) else drawColor(context.getColor(R.color.background))
        }
        behind.endRecording()
        pane.beginRecording().run {
            scale(SMALLER.toFloat(), SMALLER.toFloat())
            drawRenderNode(behind)
        }
        pane.endRecording()
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.drawRenderNode(pane)
        canvas.restore()
    }

    /** So that the touched rows don't stick out of the corners. */
    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f))

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val SMALLER = 2
    }
}
