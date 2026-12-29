package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** A living background: the AGSL code that paints it. [title] is only for those of NuminOS. */
class Wallpaper(val name: String, val code: String, val title: Int = 0) {
    fun nameIn(context: Context): String = if (title == 0) name else context.getString(title)
}

/** The background of the home screen, and those that the AI made for you. Main thread only. */
class Wallpapers(context: Context) {
    private val prefs = context.getSharedPreferences("wallpaper", Context.MODE_PRIVATE)

    val own: List<Wallpaper> get() = JSONArray(prefs.getString("own", "[]")).objects().map { Wallpaper(it.getString("name"), it.getString("code")) }

    val all get() = OURS + own

    /** Null for the plain one. */
    var chosen: Wallpaper?
        get() = if (IS_POSSIBLE) prefs.getString("chosen", null)?.let { name -> all.find { it.name == name } } else null
        set(value) = prefs.edit {
            putString("chosen", value?.name)
            remove("trying")
        }

    /** Replaces the one with the same name. */
    fun add(one: Wallpaper) = saveOwn(own.filter { it.name != one.name } + one)

    fun remove(name: String) {
        if (chosen?.name == name) chosen = null
        saveOwn(own.filter { it.name != name })
    }

    private fun saveOwn(all: List<Wallpaper>) = prefs.edit {
        putString("own", JSONArray(all.map { JSONObject().put("name", it.name).put("code", it.code) }).toString())
    }

    /**
     * Before the first frame: one that hangs the phone's graphics takes the home screen down with it, so it is written down
     * until it [worked]. The second time in a row it goes away, and this is false.
     */
    fun startTrying(): Boolean {
        val times = prefs.getInt("trying", 0)
        if (times >= 2) {
            chosen = null
            return false
        }
        prefs.edit(commit = true) { putInt("trying", times + 1) }
        return true
    }

    fun worked() = prefs.edit { remove("trying") }

    companion object {
        /** Older ones can't run this kind of code. */
        val IS_POSSIBLE = Build.VERSION.SDK_INT >= 33

        /** Fails, with the reason, if the code is wrong. */
        @RequiresApi(33)
        fun compile(code: String) = RuntimeShader(SHARED + code)

        /**
         * What every background has at hand. The names must be those that [WallpaperView] fills. The noise only counts with whole
         * numbers that a float holds exactly: phones round the rest differently on each side of a square, and the squares showed.
         */
        private const val SHARED = """
uniform float2 size;
uniform float time;
uniform float day;
uniform float year;
uniform float moon;
uniform float breath;
uniform float screenTime;
uniform float battery;
uniform float dark;
uniform float menu;
uniform float3 finger;
layout(color) uniform half4 paper;
layout(color) uniform half4 ink;
float turn(float x) { return mod((x * 34.0 + 1.0) * x, 289.0); }
float hash(float2 p) { p = mod(p, 289.0); return fract((turn(turn(p.x) + p.y) + 0.5) / 289.0); }
float corner(float2 p) { return hash(floor(p + 0.5)); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = p - i; f = f * f * (3.0 - 2.0 * f);
    return mix(mix(corner(i), corner(i + float2(1, 0)), f.x), mix(corner(i + float2(0, 1)), corner(i + float2(1, 1)), f.x), f.y);
}
float fbm(float2 p) { float v = 0.0; float a = 0.5; for (int i = 0; i < 4; i++) { v += a * noise(p); p = p * 2.03 + 17.0; a *= 0.5; } return v; }
"""

        /** What the compiler counts before the first line of the code. */
        val LINES_BEFORE = SHARED.count { it == '\n' }

        /** For the AI, which has to know the same. */
        const val GUIDE = """
The code is AGSL (Android's shading language, like GLSL). Write helper functions if needed and `half4 main(float2 p)`, where p is the pixel, from (0,0) at the top left to size. Return an opaque color (alpha 1).
These are already declared; don't declare them again:
float2 size; float time (seconds); float day (0 to 1, 0.5 is noon); float year (0 to 1); float moon (0 new, 0.5 full); float breath (0 to 1, a slow breath); float screenTime (0 to 1, how much the phone was used today); float battery (0 to 1); float dark (1 in the dark theme, 0 in the light one); float menu (0 to 1 while a menu opens); float3 finger (x and y in pixels, z from 0 to 1 while it touches); half4 paper and half4 ink (the colors of the background and the letters).
Functions already there: float hash(float2) (for whole numbers, such as those of a cell), float noise(float2), float fbm(float2), all from 0 to 1.
It shows at full strength. The clock, in the color of ink, sits directly on it, and the list of apps below has frosted glass behind.
Rules: calm and slow, but with color and contrast of its own, not a faint shade of paper. Keep every part clearly on the side of paper in lightness, so that ink can be read: in the dark theme no large area lighter than about 0.45, in the light one none darker than about 0.6. No pow of what can be negative: many phones paint garbage. No textures, no arrays with a variable index, loops only with constant limits and at most about 20 turns in total. Make it cheap: it runs 30 times a second.
"""

        private val OURS = listOf(
            Wallpaper("fog", """
half4 main(float2 p) {
    float2 q = p / size.x * 2.2;
    float bend = fbm(q + float2(time * 0.02, 0.0));
    float fog = fbm(q + bend * 1.6 - float2(time * 0.012, time * 0.02));
    float amount = smoothstep(0.25, 0.8, fog) * (0.45 + 0.55 * screenTime);
    half3 color = mix(half3(0.55, 0.63, 0.70), half3(0.30, 0.37, 0.45), half(dark));
    return half4(mix(paper.rgb, color, half(amount)), 1.0);
}""", R.string.wallpaper_fog),
            Wallpaper("sky", """
half3 at(half3 night, half3 dawn, half3 noon, half3 dusk) {
    float d = day * 24.0;
    half3 c = mix(night, dawn, half(smoothstep(5.0, 7.5, d)));
    c = mix(c, noon, half(smoothstep(8.0, 11.0, d)));
    c = mix(c, dusk, half(smoothstep(17.0, 19.5, d)));
    return mix(c, night, half(smoothstep(20.0, 22.5, d)));
}
half4 main(float2 p) {
    float h = p.y / size.y;
    half3 high = at(half3(0.10, 0.13, 0.28), half3(0.55, 0.62, 0.80), half3(0.50, 0.70, 0.88), half3(0.42, 0.40, 0.62));
    half3 low = at(half3(0.22, 0.22, 0.36), half3(0.98, 0.78, 0.62), half3(0.86, 0.92, 0.95), half3(0.97, 0.66, 0.48));
    float clouds = fbm(float2(p.x / size.x * 2.0 + time * 0.01, h * 7.0));
    half3 c = mix(high, low, half(clamp(h + (clouds - 0.5) * 0.35, 0.0, 1.0)));
    c = mix(mix(c, half3(1.0), 0.35), c * 0.45, half(dark));
    return half4(c, 1.0);
}""", R.string.wallpaper_sky),
            Wallpaper("water", """
half4 main(float2 p) {
    float2 q = p / size.x;
    float w = sin(q.y * 26.0 + fbm(q * 3.0 + time * 0.05) * 7.0 + time * 0.35);
    float d = distance(p, finger.xy) / size.x;
    w += sin(d * 45.0 - time * 6.0) * exp(-d * 4.0) * finger.z * 2.0;
    half3 deep = mix(half3(0.62, 0.78, 0.80), half3(0.05, 0.16, 0.20), half(dark));
    half3 light = mix(half3(0.90, 0.95, 0.94), half3(0.14, 0.32, 0.36), half(dark));
    return half4(mix(deep, light, half(0.5 + 0.22 * w)), 1.0);
}""", R.string.wallpaper_water),
            Wallpaper("moon", """
half4 main(float2 p) {
    float2 q = p / size.x;
    half3 c = mix(mix(half3(0.80, 0.83, 0.90), half3(0.04, 0.05, 0.10), half(dark)), mix(half3(0.95, 0.94, 0.93), half3(0.10, 0.11, 0.18), half(dark)), half(p.y / size.y));
    float2 cell = floor(q * 26.0);
    float2 star = fract(q * 26.0) - 0.2 - 0.6 * float2(hash(cell), hash(cell + 9.0));
    float glow = (1.0 - smoothstep(0.0, 0.07, length(star))) * step(0.86, hash(cell + 3.0)) * (0.6 + 0.4 * sin(time * 0.8 + hash(cell) * 40.0));
    c += half3(half(glow * (0.25 + 0.55 * dark)));
    float2 m = (q - float2(0.72, 0.30)) / 0.13;
    float r = length(m);
    float lit = 0.0;
    if (r < 1.0) {
        float angle = moon * 6.2831853;
        lit = smoothstep(-0.08, 0.08, dot(float3(m.x, m.y, sqrt(1.0 - r * r)), float3(sin(angle), 0.0, -cos(angle))));
        lit = (0.08 + 0.92 * lit) * (1.0 - smoothstep(0.96, 1.0, r)) * (0.85 + 0.15 * fbm(m * 2.5));
    }
    c = mix(c, mix(half3(1.0, 0.99, 0.95), half3(0.92, 0.89, 0.80), half(dark)), half(lit));
    c += half3(half(0.10 * exp(-max(r - 1.0, 0.0) * 2.0) * (0.5 - 0.5 * cos(moon * 6.2831853))));
    return half4(c, 1.0);
}""", R.string.wallpaper_moon),
            Wallpaper("breath", """
half4 main(float2 p) {
    float d = distance(p, float2(0.5 * size.x, 0.42 * size.y)) / size.x;
    float r = 0.22 + 0.24 * breath;
    float halo = (1.0 - smoothstep(r - 0.15, r + 0.25, d)) * (1.0 - 0.6 * menu);
    float line = (d - r) * 16.0;
    float ring = exp(-line * line) * (1.0 - menu);
    half3 color = mix(half3(0.93, 0.76, 0.62), half3(0.48, 0.32, 0.24), half(dark));
    return half4(mix(paper.rgb, color, half(clamp(halo * 0.7 + ring * 0.25, 0.0, 1.0))), 1.0);
}""", R.string.wallpaper_breath),
        )
    }
}
