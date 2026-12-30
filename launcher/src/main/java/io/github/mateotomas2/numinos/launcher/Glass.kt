package io.github.mateotomas2.numinos.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.RequiresApi

/**
 * A pane of clear glass behind [view]: the living background goes on inside it, bent at the edges as by a thick lens, with the light
 * on its rim and only as light or dark as the letters allow. From 0 to 1, [frost] blurs it. It has to be the background of [view].
 */
@RequiresApi(33)
class Glass(private val view: View, private val wallpaper: WallpaperView, private val frost: Float, private val radius: Float) : Drawable() {
    private val density = view.resources.displayMetrics.density
    private val behind = RenderNode("behind the glass") // As small as the background is painted.
    private val pane = RenderNode("glass")
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (view.context.getColor(R.color.background_raised) and 0xFFFFFF) or (0xCC shl 24) }
    private var shader: RuntimeShader? = null
    private var touched = 0f

    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        val context = view.context
        behind.setPosition(0, 0, bounds.width() / SMALLER + 1, bounds.height() / SMALLER + 1)
        val blur = frost * 32 * density / SMALLER
        behind.setRenderEffect(if (blur < 0.5f) null else RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        pane.setPosition(0, 0, bounds.width(), bounds.height())
        shader = RuntimeShader(CODE).apply {
            setFloatUniform("size", bounds.width().toFloat(), bounds.height().toFloat())
            setFloatUniform("radius", radius.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f))
            setFloatUniform("dp", density)
            setFloatUniform("frost", frost)
            setFloatUniform("dark", if (context.resources.configuration.isNightModeActive) 1f else 0f)
            setFloatUniform("finger", 0f, 0f, 0f)
            setColorUniform("paper", context.getColor(R.color.background))
            pane.setRenderEffect(RenderEffect.createRuntimeShaderEffect(this, "content"))
        }
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        if (!canvas.isHardwareAccelerated) {
            canvas.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), radius, radius, fallback)
            return
        }
        val (x, y) = view.placeOver(wallpaper)
        val (fingerX, fingerY, pressed) = wallpaper.finger
        if (pressed > 0 || touched > 0) shader?.run { // The effect keeps what it was made with.
            touched = pressed
            setFloatUniform("finger", fingerX - x, fingerY - y, pressed)
            pane.setRenderEffect(RenderEffect.createRuntimeShaderEffect(this, "content"))
        }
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

    /** So that the touched rows don't stick out of the corners. */
    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius)

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private const val SMALLER = 2

        /** [content] is what there is behind. The rim is a quarter of a circle seen from above, so it bends more the nearer to the edge. */
        internal const val CODE = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float dp;
uniform float frost;
uniform float dark;
uniform float3 finger;
layout(color) uniform half4 paper;
float edge(float2 q) {
    float2 d = abs(q) - size * 0.5 + radius;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}
float3 seen(float2 p) { return float3(content.eval(clamp(p, float2(1.0), size - 1.0)).rgb); }
half4 main(float2 p) {
    float2 q = p - size * 0.5;
    float d = edge(q);
    if (d > 1.0) return half4(0.0);
    float2 out_ = float2(edge(q + float2(1.0, 0.0)) - edge(q - float2(1.0, 0.0)), edge(q + float2(0.0, 1.0)) - edge(q - float2(0.0, 1.0)));
    out_ /= max(length(out_), 0.001);
    float wide = min(22.0 * dp, min(size.x, size.y) * 0.36);
    float near = 1.0 - clamp(-d / wide, 0.0, 1.0);
    float bend = 1.0 - sqrt(max(1.0 - near * near, 0.0));
    float2 touch = p - finger.xy;
    float press = exp(-dot(touch, touch) / (3600.0 * dp * dp)) * finger.z;
    float2 from = p - out_ * bend * wide * 2.2 - touch * press * 0.22;
    float2 apart = out_ * bend * 5.0 * dp;
    float3 c = float3(seen(from - apart).r, seen(from).g, seen(from + apart).b);
    float3 luma = float3(0.299, 0.587, 0.114);
    c = max(mix(float3(dot(c, luma)), c, 1.3), 0.0);
    c = mix(c, float3(1.0), mix(0.12 + 0.20 * frost, 0.03 + 0.03 * frost, dark));
    float far = abs(dot(c, luma) - dot(float3(paper.rgb), luma));
    float allowed = mix(mix(0.26, 0.16, frost), mix(0.34, 0.20, frost), dark);
    float much = far / allowed;
    c = mix(float3(paper.rgb), c, 1.0 / sqrt(sqrt(1.0 + much * much * much * much))); // As it is, unless it goes too far.
    float light = dot(out_, float2(-0.55, -0.83));
    float line = (d + 1.0 * dp) / (0.8 * dp);
    float rim = exp(-line * line);
    float facing = max(light, 0.0);
    float across = max(-light, 0.0);
    c += rim * (0.10 + 0.62 * facing * facing + 0.34 * across * across) * mix(1.3, 1.0, dark);
    c += bend * (0.16 * facing + 0.07 * across);
    c -= (1.0 - rim) * near * near * 0.05 * (1.0 - facing);
    c += press * mix(0.10, 0.14, dark);
    float cover = clamp(0.5 - d, 0.0, 1.0);
    return half4(half3(clamp(c, 0.0, 1.0) * cover), half(cover));
}
"""
    }
}
