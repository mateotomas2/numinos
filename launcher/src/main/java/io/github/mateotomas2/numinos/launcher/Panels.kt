package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi

/** What is behind the apps, the clock and the buttons: glass, a color or what the AI made for you. Main thread only. */
class Panels(context: Context) : Shaders(context, "panels", OURS) {
    val current get() = chosen ?: OURS.first()

    companion object {
        const val GLASS = "glass"

        /** Fails, with the reason, if the code is wrong. */
        @RequiresApi(33)
        fun compile(one: Wallpaper) = RuntimeShader(SHARED + one.whole.replace(Wallpapers.MAIN, "half4 panelAt(") + FINISH)

        private const val SHARED = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float dp;
uniform float frost;
uniform float border;
uniform float dark;
uniform float time;
uniform float breath;
uniform float3 finger;
layout(color) uniform half4 paper;
layout(color) uniform half4 ink;
float edge(float2 p) {
    float2 d = abs(p - size * 0.5) - size * 0.5 + radius;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}
float2 outwards(float2 p) {
    float2 o = float2(edge(p + float2(1.0, 0.0)) - edge(p - float2(1.0, 0.0)), edge(p + float2(0.0, 1.0)) - edge(p - float2(0.0, 1.0)));
    return o / max(length(o), 0.001);
}
half4 behind(float2 p) { return half4(content.eval(clamp(p, float2(1.0), size - 1.0)).rgb, 1.0); }
""" + Wallpapers.NOISE

        /** What the compiler counts before the first line of the code. */
        val LINES_BEFORE = SHARED.count { it == '\n' }

        /** The same for all: nothing so light or dark that the letters get lost, except at the very edge, then the border and the corners. */
        private const val FINISH = """
half4 main(float2 p) {
    float d = edge(p);
    if (d > 1.0) return half4(0.0);
    half4 own = panelAt(p);
    float3 c = mix(float3(behind(p).rgb), float3(own.rgb), clamp(float(own.a), 0.0, 1.0));
    float2 touch = p - finger.xy;
    float press = exp(-dot(touch, touch) / (3600.0 * dp * dp)) * finger.z;
    float3 luma = float3(0.299, 0.587, 0.114);
    float far = abs(dot(c, luma) - dot(float3(paper.rgb), luma));
    float allowed = mix(mix(0.26, 0.16, frost), mix(0.34, 0.20, frost), dark) * (1.0 + 2.0 * smoothstep(-9.0 * dp, -2.0 * dp, d));
    float much = far / allowed;
    c = mix(float3(paper.rgb), c, 1.0 / sqrt(sqrt(1.0 + much * much * much * much)));
    float light = dot(outwards(p), float2(-0.55, -0.83));
    float line = (d + 1.0 * dp) / (0.8 * dp);
    float rim = exp(-line * line) * border;
    float facing = max(light, 0.0);
    float across = max(-light, 0.0);
    c += rim * (0.10 + 0.62 * facing * facing + 0.34 * across * across) * mix(1.3, 1.0, dark);
    c += press * mix(0.10, 0.14, dark);
    float cover = clamp(0.5 - d, 0.0, 1.0);
    return half4(half3(clamp(c, 0.0, 1.0) * cover), half(cover));
}
"""

        /** For the AI. */
        const val GUIDE = """
A panel is what goes behind the list of apps, or behind each one, and behind the round buttons and the clock if the person wants. So it has to look good in any size, from 48 to 400 dp wide.
The code is AGSL too, with `half4 main(float2 p)`, where p is the pixel of the panel, from (0,0) at the top left to size. Return its color, not premultiplied, and in alpha how much it covers what is behind it.
Already declared, don't declare them again: float2 size; float radius (of the corners); float dp (how many pixels a dp has: multiply every measure by it); float time (seconds); float breath (0 to 1, a slow breath); float dark (1 in the dark theme); float frost (0 to 1, how blurred it sees what is behind); float3 finger (x and y in pixels of the panel, z from 0 to 1 while it touches); half4 paper and half4 ink (the colors of the background and the letters).
Functions already there: half4 behind(float2 p) (what is behind the panel at that pixel, to bend it or color it), float edge(float2 p) (pixels to the border, negative inside), float2 outwards(float2 p) (the direction to the nearest border), and float hash(float2), float noise(float2) and float fbm(float2), all from 0 to 1.
The app does the rest: it cuts the corners, paints a thin border if the person wants it and brings the colors near to paper so that the letters can be read, except in the last 8 dp from the border, where it can shine. The corners, the border, the frost and if there is one panel or one for each app are in set_home_design, not in the code.
Controls and the rest of the rules are as for a background. It is painted up to ten times in each frame, so make it cheaper still, and use time or breath only if it has to move.
"""

        private val OURS = listOf(
            // The edge is a quarter of a circle seen from above, so it bends more the nearer to the border.
            Wallpaper(GLASS, """
half4 main(float2 p) {
    float2 out_ = outwards(p);
    float wide = min(22.0 * dp, min(size.x, size.y) * 0.36);
    float near = 1.0 - clamp(-edge(p) / wide, 0.0, 1.0);
    float bend = 1.0 - sqrt(max(1.0 - near * near, 0.0));
    float2 touch = p - finger.xy;
    float press = exp(-dot(touch, touch) / (3600.0 * dp * dp)) * finger.z;
    float2 from = p - out_ * bend * wide * 2.2 - touch * press * 0.22;
    float2 apart = out_ * bend * 5.0 * dp;
    float3 c = float3(behind(from - apart).r, behind(from).g, behind(from + apart).b);
    c = max(mix(float3(dot(c, float3(0.299, 0.587, 0.114))), c, 1.3), 0.0);
    c = mix(c, float3(1.0), mix(0.12 + 0.20 * frost, 0.03 + 0.03 * frost, dark));
    float light = dot(out_, float2(-0.55, -0.83));
    c += bend * (0.16 * max(light, 0.0) + 0.07 * max(-light, 0.0));
    c -= near * near * 0.05 * (1.0 - max(light, 0.0));
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}""", R.string.glass),
            Wallpaper("plain", """
half4 main(float2 p) { return half4(tint.rgb, half(amount)); }""", R.string.wallpaper_plain, listOf(Wallpapers.tint(0xFF7F8C99), opacity(0.4))),
            Wallpaper("paper", """
half4 main(float2 p) {
    float2 q = p / dp;
    float v = 0.80 + 0.22 * fbm(q * 0.05) + 0.12 * noise(q * float2(0.35, 1.7)) + 0.08 * noise(q * 2.3);
    return half4(tint.rgb * half(v * mix(1.0, 0.28, dark)), half(amount));
}""", R.string.style_paper, listOf(Wallpapers.tint(0xFFF2E6D0), opacity(0.95))),
            Wallpaper("metal", """
half4 main(float2 p) {
    float2 q = p / dp;
    float brushed = 0.6 * noise(float2(q.x * 0.03, q.y * 2.1)) + 0.4 * noise(float2(q.x * 0.08 + 40.0, q.y * 4.3));
    float band = sin(q.x * 0.013 + q.y * 0.02 + time * speed * 0.25);
    float v = 0.62 + 0.22 * brushed + 0.16 * band * band * band;
    return half4(tint.rgb * half(v * mix(1.15, 0.42, dark)), half(amount));
}""", R.string.panel_metal, listOf(Wallpapers.tint(0xFFC3CAD2), opacity(0.9), Wallpapers.speed())),
            Wallpaper("neon", """
half4 main(float2 p) {
    float d = -edge(p) / (dp * scale);
    float beat = mix(1.0, 0.55 + 0.45 * breath, pulse);
    float glow = exp(-abs(d - 2.0) * 0.9) + 0.35 * exp(-d * 0.10);
    return half4(mix(tint.rgb, half3(1.0), half(0.5 * exp(-abs(d - 2.0) * 1.8) * dark)), half(clamp(glow * beat, 0.0, 1.0)));
}""", R.string.panel_neon, listOf(Wallpapers.tint(0xFF2FE0C4), Control("scale", R.string.control_size, 1.0, 0.5, 2.5), Control("pulse", R.string.control_pulse, 0.6, 0.0, 1.0))),
        )

        private fun opacity(usual: Double) = Control("amount", R.string.control_opacity, usual, 0.0, 1.0)
    }
}
