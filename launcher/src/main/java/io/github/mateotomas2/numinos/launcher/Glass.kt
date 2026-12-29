package io.github.mateotomas2.numinos.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.RequiresApi

/**
 * A pane of glass behind [view]: the living background goes on inside it, blurred, bent at the edges and only as light or dark
 * as the letters allow. It has to be the background of [view].
 */
@RequiresApi(33)
class Glass(private val view: View, private val wallpaper: WallpaperView, private val blur: Float, private val radius: Float) : Drawable() {
    private val behind = RenderNode("behind the glass") // Small, as nobody sees the detail once it is blurred.
    private val pane = RenderNode("glass")
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (view.context.getColor(R.color.background_raised) and 0xFFFFFF) or (0xCC shl 24) }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        if (bounds.isEmpty) return
        val context = view.context
        behind.setPosition(0, 0, bounds.width() / SMALLER + 1, bounds.height() / SMALLER + 1)
        behind.setRenderEffect(RenderEffect.createBlurEffect(blur / SMALLER, blur / SMALLER, Shader.TileMode.CLAMP))
        pane.setPosition(0, 0, bounds.width(), bounds.height())
        val shader = RuntimeShader(CODE)
        shader.setFloatUniform("size", bounds.width().toFloat(), bounds.height().toFloat())
        shader.setFloatUniform("radius", radius.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f))
        shader.setFloatUniform("dp", context.resources.displayMetrics.density)
        shader.setFloatUniform("dark", if (context.resources.configuration.isNightModeActive) 1f else 0f)
        shader.setColorUniform("paper", context.getColor(R.color.background))
        pane.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        if (!canvas.isHardwareAccelerated) {
            canvas.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), radius, radius, fallback)
            return
        }
        val (x, y) = place()
        behind.beginRecording().run {
            scale(1f / SMALLER, 1f / SMALLER)
            translate(-x, -y)
            wallpaper.paintOn(this)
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

    /** Where it is over the background, also in a layout without a window. */
    private fun place(): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        var one: View? = view
        while (one != null && one != wallpaper.parent) {
            x += one.x
            y += one.y
            one = one.parent as? View
            if (one != null) {
                x -= one.scrollX
                y -= one.scrollY
            }
        }
        return x to y
    }

    /** So that the touched rows don't stick out of the corners. */
    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius)

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private const val SMALLER = 4

        /** [content] is what there is behind, already blurred. */
        internal const val CODE = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float dp;
uniform float dark;
layout(color) uniform half4 paper;
float edge(float2 q) {
    float2 d = abs(q) - size * 0.5 + radius;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}
half4 main(float2 p) {
    float2 q = p - size * 0.5;
    float d = edge(q);
    if (d > 1.0) return half4(0.0);
    float2 out_ = float2(edge(q + float2(1.0, 0.0)) - edge(q - float2(1.0, 0.0)), edge(q + float2(0.0, 1.0)) - edge(q - float2(0.0, 1.0)));
    out_ /= max(length(out_), 0.001);
    float near = 1.0 - clamp(-d / (18.0 * dp), 0.0, 1.0);
    float2 from = clamp(p - out_ * near * near * 26.0 * dp, float2(1.0), size - 1.0);
    float3 c = float3(content.eval(from).rgb);
    float3 luma = float3(0.299, 0.587, 0.114);
    c = max(mix(float3(dot(c, luma)), c, 1.25), 0.0);
    c = mix(c, float3(1.0), mix(0.30, 0.05, dark));
    float far = abs(dot(c, luma) - dot(float3(paper.rgb), luma));
    float allowed = mix(0.16, 0.20, dark);
    c = mix(float3(paper.rgb), c, min(1.0, allowed / max(far, 0.001)));
    float light = dot(out_, float2(-0.45, -0.89));
    float line = (d + 0.9 * dp) / (0.7 * dp);
    float rim = exp(-line * line);
    c += rim * (0.10 + 0.24 * max(light, 0.0) + 0.10 * max(-light, 0.0)) * mix(1.6, 1.0, dark);
    c += 0.05 * near * near * max(light, 0.0);
    float cover = clamp(0.5 - d, 0.0, 1.0);
    return half4(half3(clamp(c, 0.0, 1.0) * cover), half(cover));
}
"""
    }
}
