package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** A living background, or a panel: the AGSL code that paints it, and what you can change of it. [title] is only for those of NuminOS. */
class Wallpaper(val name: String, val code: String, val title: Int = 0, val controls: List<Control> = emptyList()) {
    fun nameIn(context: Context): String = if (title == 0) name else context.getString(title)

    /** With what the code needs before it. */
    val whole get() = controls.joinToString("") { it.declaration } + code

    /** If it changes by itself. */
    val isMoving get() = MOVING.containsMatchIn(code)

    /** If it has its own colors for the texts. */
    val hasInk get() = INK.containsMatchIn(code)

    /** If it paints the whole home screen, with the clock, the apps and the buttons in it. */
    val hasHome get() = HOME.containsMatchIn(code)

    /** If it paints what is behind the menus. */
    val hasMenu get() = MENU.containsMatchIn(code)

    /** If it does something else while a menu is open. */
    val knowsMenus get() = hasMenu || "menuBox" in code || "menuKind" in code

    val usesTilt get() = "phoneTilt" in code

    /** If it does something with the shape of the texts. */
    val usesWords get() = WORDS.any { it in code }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("code", code).put("controls", JSONArray(controls.map { it.toJson() }))

    companion object {
        private val MOVING = Regex("""\b(time|breath|phoneTilt)\b""")
        private val INK = Regex("""half4\s+inkAt\s*\(\s*float2\s+\w+\s*\)""")
        private val HOME = Regex("""half4\s+homeAt\s*\(\s*float2\s+\w+\s*\)""")
        private val MENU = Regex("""half4\s+menuAt\s*\(\s*float2\s+\w+\s*\)""")
        private val WORDS = listOf("clockAt", "clockGlow", "textsAt")

        fun of(json: JSONObject) = Wallpaper(json.getString("name"), json.getString("code"), controls = Control.listOf(json.optJSONArray("controls") ?: JSONArray()))
    }
}

/** Those of NuminOS and those that the AI made for you, which one shows and how you adjusted them. They are kept in [file]. Main thread only. */
abstract class Shaders(context: Context, file: String, private val ours: List<Wallpaper>) {
    private val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    val own: List<Wallpaper> get() = JSONArray(prefs.getString("own", "[]")).objects().map(Wallpaper::of)

    val all get() = ours + own

    /** Null for the usual one. */
    var chosen: Wallpaper?
        get() = if (Wallpapers.IS_POSSIBLE) prefs.getString("chosen", null)?.let { name -> all.find { it.name == name } } else null
        set(value) = prefs.edit {
            putString("chosen", value?.name)
            remove("trying")
        }

    /** Replaces the one with the same name. */
    fun add(one: Wallpaper) = saveOwn(own.filter { it.name != one.name } + one)

    fun remove(name: String) {
        if (chosen?.name == name) chosen = null
        saveOwn(own.filter { it.name != name })
        setValues(name, JSONObject())
    }

    private fun saveOwn(all: List<Wallpaper>) = prefs.edit {
        putString("own", JSONArray(all.map { it.toJson() }).toString())
    }

    /** What you have moved of the background with this name, by the key of each control. */
    fun valuesOf(name: String): JSONObject = allValues().optJSONObject(name) ?: JSONObject()

    fun setValues(name: String, values: JSONObject) = prefs.edit {
        putString("values", allValues().apply { if (values.length() == 0) remove(name) else put(name, values) }.toString())
    }

    private fun allValues() = JSONObject(prefs.getString("values", "{}")!!)

    fun valueOf(one: Wallpaper, control: Control) = valuesOf(one.name).optDouble(control.key, control.usual)

    fun valuesFor(one: Wallpaper) = one.controls.map { it to valueOf(one, it) }

    fun setValue(one: Wallpaper, control: Control, value: Double) = setValues(one.name, valuesOf(one.name).put(control.key, value))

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
}

@RequiresApi(33)
fun RuntimeShader.setValues(values: List<Pair<Control, Double>>) {
    for ((control, value) in values) if (control.isColor) setColorUniform(control.key, value.toInt()) else setFloatUniform(control.key, value.toFloat())
}

/** The background of the home screen. */
class Wallpapers(context: Context) : Shaders(context, "wallpaper", OURS) {
    companion object {
        /** Older ones can't run this kind of code. */
        val IS_POSSIBLE = Build.VERSION.SDK_INT >= 33

        /** Fails, with the reason, if the code is wrong. */
        @RequiresApi(33)
        fun compile(one: Wallpaper) = RuntimeShader(if (one.hasHome || one.hasMenu) codeOf(one) + (if (one.hasMenu) MENU_PAPER + BACK_WITH_MENU else BACK) else SHARED + one.whole)

        /** The code of [one] as a part of another: what it paints is then `behind`. */
        private fun codeOf(one: Wallpaper, shared: String = SHARED) = shared + BEFORE_PARTS + one.whole.replace(MAIN, "half4 behind(")

        /** The same code, to paint the home screen with it. */
        @RequiresApi(33)
        fun compileHome(one: Wallpaper) = RuntimeShader(codeOf(one, SHARED.replace(NO_PIECES, PIECES)) + HOME_PAINTED)

        /** The same code, to paint a menu that has its own window. */
        @RequiresApi(33)
        fun compileMenu(one: Wallpaper) = RuntimeShader(codeOf(one) + MENU_PAPER + SHEET)

        /** Every way in which it is used. */
        @RequiresApi(33)
        fun check(one: Wallpaper) {
            compile(one)
            if (one.hasInk) compileInk(one)
            if (one.hasHome) compileHome(one)
            if (one.hasMenu) compileMenu(one)
        }

        /** The same code, to color the texts over it, so that all of it is painted at the same moment. */
        @RequiresApi(33)
        fun compileInk(one: Wallpaper) = RuntimeShader(codeOf(one) + (if (one.hasInk) "" else "\nhalf4 inkAt(float2 p) { return ink; }") + TEXTS)

        /**
         * [faceTexts] has the texts in one color, maybe with a halo around. [faceTurn] leads to the pixels of the screen. [faceKind] says if they get other colors, and if the numbers
         * are of glass. The slope points to the inside of the stroke, so the light from above and the left falls where it goes down and right.
         */
        private const val TEXTS = """
uniform shader faceTexts;
uniform float3x3 faceTurn;
uniform float2 faceKind;
half3 glassAt(float2 p) {
    float2 slope = float2(clockAt(p + float2(1.2, 0.0)) - clockAt(p - float2(1.2, 0.0)), clockAt(p + float2(0.0, 1.2)) - clockAt(p - float2(0.0, 1.2)));
    half3 c = mix(behind(p + slope * 16.0).rgb, inkAt(p).rgb, 0.55);
    float light = dot(slope, float2(0.55, 0.83));
    return clamp(c + half3(half(0.55 * max(light, 0.0) + 0.15 * max(-light, 0.0))), half3(0.0), half3(1.0));
}
half4 main(float2 at) {
    half4 text = faceTexts.eval(at);
    if (text.a <= 0.0) return half4(0.0);
    float2 p = (faceTurn * float3(at, 1.0)).xy / 2.0;
    bool isGlass = faceKind.y > 0.5 && p.y < clockBox.w + 2.0;
    if (faceKind.x > 0.5) return half4((isGlass ? glassAt(p) : inkAt(p).rgb) * text.a, text.a);
    if (!isGlass) return text;
    half3 luma = half3(0.299, 0.587, 0.114);
    half letter = clamp((dot(text.rgb, luma) - text.a * dot(paper.rgb, luma)) / (dot(ink.rgb, luma) - dot(paper.rgb, luma)), 0.0, text.a);
    return half4(clamp(text.rgb + (glassAt(p) - ink.rgb) * letter, half3(0.0), half3(text.a)), text.a);
}"""

        /** Its parts can call each other in any order. */
        private const val BEFORE_PARTS = "half4 behind(float2 p); half4 homeAt(float2 p); half4 menuAt(float2 p); half4 inkAt(float2 p);\n"

        private const val NO_PIECES = "half4 drawn(float2 p) { return half4(0.0); }"

        private const val PIECES = "uniform shader homePieces; uniform float2 homeStart; half4 drawn(float2 p) { return homePieces.eval(p * 2.0 - homeStart); }"

        private const val HOME_PAINTED = """
half4 main(float2 at) {
    half4 c = homeAt((at + homeStart) / 2.0);
    half a = clamp(c.a, 0.0, 1.0);
    return half4(clamp(c.rgb, half3(0.0), half3(a)), a);
}"""

        /** Never so light or dark that what is written over it gets lost. */
        private const val MENU_PAPER = """
half4 menuPaper(float2 p) {
    float3 c = float3(menuAt(p).rgb);
    float3 luma = float3(0.299, 0.587, 0.114);
    float much = abs(dot(c, luma) - dot(float3(paper.rgb), luma)) / mix(0.20, 0.24, dark);
    c = mix(float3(paper.rgb), c, 1.0 / sqrt(sqrt(1.0 + much * much * much * much)));
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}"""

        private const val BACK = "\nhalf4 main(float2 p) { return behind(p); }"

        private const val BACK_WITH_MENU = "\nhalf4 main(float2 p) { return homeHidden > 0.0 ? mix(behind(p), menuPaper(p), half(homeHidden)) : behind(p); }"

        private const val SHEET = "\nuniform float2 sheetStart;\nhalf4 main(float2 at) { return menuPaper((at + sheetStart) / 2.0); }"

        internal val MAIN = Regex("""half4\s+main\s*\(""")

        /**
         * It only counts with whole numbers that a float holds exactly: phones round the rest differently on each side of a square,
         * and the squares showed.
         */
        internal const val NOISE = """float turn(float x) { return mod((x * 34.0 + 1.0) * x, 289.0); }
float hash(float2 p) { p = mod(p, 289.0); return fract((turn(turn(p.x) + p.y) + 0.5) / 289.0); }
float corner(float2 p) { return hash(floor(p + 0.5)); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = p - i; f = f * f * (3.0 - 2.0 * f);
    return mix(mix(corner(i), corner(i + float2(1, 0)), f.x), mix(corner(i + float2(0, 1)), corner(i + float2(1, 1)), f.x), f.y);
}
float fbm(float2 p) { float v = 0.0; float a = 0.5; for (int i = 0; i < 4; i++) { v += a * noise(p); p = p * 2.03 + 17.0; a *= 0.5; } return v; }
"""

        /** What every background has at hand. The names must be those that [WallpaperView] fills. */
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
uniform float weekday;
uniform float charging;
uniform float dpSize;
uniform float menu;
uniform float menuKind;
uniform float4 menuBox;
uniform float homeHidden;
uniform float2 phoneTilt;
uniform float3 finger;
layout(color) uniform half4 paper;
layout(color) uniform half4 ink;
uniform shader homeWords;
uniform float4 clockBox;
uniform float4 chatButton;
uniform float4 settingsButton;
uniform float appCount;
uniform float4 appBox[15];
uniform float2 appData[15];
float clockAt(float2 p) { return homeWords.eval(p).r * (1.0 - homeHidden); }
float clockGlow(float2 p) { return homeWords.eval(p).g * (1.0 - homeHidden); }
float textsAt(float2 p) { return homeWords.eval(p).b * (1.0 - homeHidden); }
float boxEdge(float2 p, float4 box, float corner) { float2 d = abs(p - 0.5 * (box.xy + box.zw)) - 0.5 * (box.zw - box.xy) + corner; return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - corner; }
$NO_PIECES
""" + NOISE

        /** What the compiler counts before the first line of the code. */
        fun linesBefore(one: Wallpaper) = SHARED.count { it == '\n' } + if (one.hasHome || one.hasMenu) 1 else 0

        /** For the AI, which has to know the same. */
        const val GUIDE = """
The code is AGSL (Android's shading language, like GLSL). Write helper functions if needed and `half4 main(float2 p)`, where p is the pixel, from (0,0) at the top left to size. Return an opaque color (alpha 1).
These are already declared; don't declare them again:
float2 size; float time (seconds); float day (0 to 1, 0.5 is noon); float year (0 to 1); float moon (0 new, 0.5 full); float breath (0 to 1, a slow breath); float screenTime (0 to 1, how much the phone was used today); float battery (0 to 1); float dark (1 in the dark theme, 0 in the light one); float weekday (0 Monday to 6); float charging (1 while it charges); float dpSize (how many of these pixels a dp has: multiply measures by it); float2 phoneTilt (x from -1 to 1 to a side, y from 1 upright to 0 lying flat; it uses the motion sensor, so only if it is worth it); float3 finger (x and y in pixels, z from 0 to 1 while it touches); half4 paper and half4 ink (the colors of the background and the letters).
Functions already there: float hash(float2) (for whole numbers, such as those of a cell), float noise(float2), float fbm(float2), all from 0 to 1.
Menus: float menu (0 to 1 while one opens); float menuKind (0 none, 1 the pinned apps, 2 the categories, 3 the notes, books and videos, 4 one that comes from the bottom, such as the settings); float4 menuBox (its left, top, right and bottom; it moves as it opens). Those of kinds 1 to 3 take the whole screen and the clock and the apps leave. Those of kind 4 cover the lower part, and over them the home screen is still in sight, so the background can react there: gather, light the edge of the menu, make room.
To paint what is behind the words of the menus, also write `half4 menuAt(float2 p)`, in the same pixels as main and opaque. The app brings its lightness near to paper so that they can be read. Without it menus are plain.
It can play with the clock and the texts, which is worth doing, softly:
float4 clockBox: the left, top, right and bottom of the numbers, in pixels. float clockAt(float2 p): 1 inside the numbers and 0 outside, with their exact shape, also useful to paint them elsewhere, as a reflection or a shadow. float clockGlow(float2 p): 1 at the numbers, fading to 0 around them. float textsAt(float2 p): the same near the other texts and the names of the apps, much closer.
The numbers themselves are painted on top in the color of ink. To give them other colors, also write `half4 inkAt(float2 p)`, the color of the clock, the date and the phrase at each pixel, such as light where the background is dark and dark where it is light. Without it they get a soft halo of the color of paper. With it there is no halo, so they need strong contrast everywhere.
To paint the whole home screen, also write `half4 homeAt(float2 p)`. It takes the place of the clock, the texts, the apps, their panels and the buttons, over the background. half4 drawn(float2 p) is all of them as the app has drawn them, at any pixel, premultiplied by its alpha: return drawn(p) to leave them as they are, read it at another place to bend, split or reflect them, change its color, or paint more around. half4 behind(float2 p) is your own main. Return a color premultiplied by its alpha; what is transparent lets the background be seen. It runs for every pixel of the screen, so make it cheap: drawn once or few times, and behind only if needed.
What it knows of them: float appCount; float4 appBox[15] (the left, top, right and bottom of each app); float2 appData[15] (x from 0 to 1, how much it was used today, y 1 while it is touched); float4 chatButton and float4 settingsButton (their boxes). Go through the apps with `for (int i = 0; i < 15; i++) { if (float(i) >= appCount) break; ... appBox[i] ... }`. float boxEdge(float2 p, float4 box, float corner): the distance to the edge of a box with round corners, negative inside.
Touches go to where the app has each thing, so don't move the names or the buttons more than about 12 dp in the code: to put them elsewhere, turned or in another size, use set_home_places, and appBox follows. Everything must stay readable and easy to find, the buttons too.
It shows at full strength. The clock, in the color of ink, sits directly on it, and the list of apps below has a panel behind, usually of clear glass, which bends it at the edges.
Controls: what the person may want to adjust goes in "controls", from two to five, such as a color, the speed, the size or the amount. They get a slider for each in the settings. Each key is already declared for the code, a number as `uniform float` and a color as `uniform half4`, so don't declare it. For a speed, multiply time by it.
Rules: calm and slow, but with color and contrast of its own, not a faint shade of paper. Unless you write inkAt, keep every part clearly on the side of paper in lightness, so that ink can be read: in the dark theme no large area lighter than about 0.45, in the light one none darker than about 0.6. No pow of what can be negative: many phones paint garbage. No textures, no arrays with a variable index, loops only with constant limits and at most about 20 turns in total, or 30 if they go through the apps. Make it cheap: it runs 30 times a second. Without time, breath or phoneTilt it is only painted when something changes, which spares the battery, so leave them out of what looks good still.
"""

        private val OURS = listOf(
            Wallpaper("stars", """
half3 night(float2 p, float drift) {
    float2 q = p / size.x;
    half3 high = mix(mix(half3(1.0), tint.rgb, 0.42), tint.rgb * 0.10, half(dark));
    half3 low = mix(mix(half3(1.0), tint.rgb, 0.16), tint.rgb * 0.34, half(dark));
    half3 c = mix(high, low, half(clamp(p.y / size.y + 0.35 * (fbm(q * 2.2 + drift) - 0.5), 0.0, 1.0)));
    float2 cell = floor(q * 24.0);
    float2 far = fract(q * 24.0) - 0.2 - 0.6 * float2(hash(cell), hash(cell + 9.0));
    float one = (1.0 - smoothstep(0.0, 0.07, length(far))) * step(1.0 - 0.16 * stars, hash(cell + 3.0)) * (0.55 + 0.45 * sin(time * speed + hash(cell) * 40.0));
    return c + (tint.rgb * 0.5 + 0.5 - c) * half(one * mix(0.5, 0.7, dark));
}
half4 main(float2 p) {
    half3 c = night(p, time * speed * 0.012);
    c = mix(c, tint.rgb, half(0.16 * clockGlow(p)));
    float edge = menuKind > 3.5 ? exp(-abs(p.y - menuBox.y) / (46.0 * dpSize)) * menu : 0.0; // A dawn over the menu.
    return half4(mix(c, mix(tint.rgb, half3(1.0), 0.3), half(0.55 * edge)), 1.0);
}
half4 menuAt(float2 p) {
    float down = (p.y - menuBox.y) / size.y;
    float bands = fbm(float2(p.x / size.x * 2.0 + time * speed * 0.02, down * 5.0));
    return half4(mix(night(p, 3.0), tint.rgb, half(0.5 * bands * exp(-down * 2.5))), 1.0);
}
float2 starOf(float4 box) { return float2(box.x + 5.0 * dpSize, 0.5 * (box.y + box.w)); }
half4 homeAt(float2 p) {
    half4 c = drawn(p);
    float lit = 0.0;
    for (int i = 0; i < 15; i++) {
        if (float(i) >= appCount) break;
        float d = length(p - starOf(appBox[i])) / dpSize;
        float r = 1.8 + 2.4 * appData[i].x + 2.0 * appData[i].y;
        lit += 1.0 - smoothstep(r - 0.6, r + 0.6, d) + 0.45 * exp(-d / (4.0 + 8.0 * appData[i].x + 14.0 * appData[i].y));
    }
    float line = 0.0;
    for (int i = 0; i < 14; i++) {
        if (float(i) + 1.0 >= appCount) break;
        float2 a = starOf(appBox[i]);
        float2 way = starOf(appBox[i + 1]) - a;
        float at = clamp(dot(p - a, way) / max(dot(way, way), 1.0), 0.0, 1.0);
        float rest = min(at, 1.0 - at) * length(way) / dpSize;
        line = max(line, (1.0 - smoothstep(0.3, 1.0, length(p - a - way * at) / dpSize)) * smoothstep(7.0, 16.0, rest));
    }
    lit = clamp(max(lit, line * 0.4 * (1.0 - 0.8 * textsAt(p))), 0.0, 1.0);
    half3 color = mix(tint.rgb * 0.55, mix(tint.rgb, half3(1.0), 0.6), half(dark));
    return c + half4(color * half(lit), half(lit)) * (1.0 - c.a);
}""", R.string.wallpaper_stars, listOf(tint(0xFF6F86D6), Control("stars", R.string.control_stars, 1.0, 0.0, 3.0), speed())),
            Wallpaper("fog", """
half4 main(float2 p) {
    float2 q = p / size.x * 2.2;
    float t = time * speed;
    float bend = fbm(q + float2(t * 0.02, 0.0));
    float fog = fbm(q + bend * 1.6 - float2(t * 0.012, t * 0.02));
    float near = clockGlow(p);
    float around = smoothstep(0.03, 0.45, near) * (1.0 - smoothstep(0.55, 1.0, near));
    float shown = smoothstep(0.25, 0.8, fog + around * 0.40 * effect) * (0.45 + 0.55 * screenTime) * amount;
    shown *= 1.0 - effect * max(0.9 * smoothstep(0.6, 1.0, near), 0.4 * textsAt(p));
    half3 color = tint.rgb * half(mix(1.0, 0.62, dark));
    return half4(mix(paper.rgb, color, half(clamp(shown, 0.0, 1.0))), 1.0);
}""", R.string.wallpaper_fog, listOf(tint(0xFF8CA1B3), Control("amount", R.string.control_amount, 1.0, 0.3, 1.8), speed(), effect())),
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
    float clouds = fbm(float2(p.x / size.x * 2.0 + time * speed * 0.01, h * 7.0));
    half3 c = mix(high, low, half(clamp(h + (clouds - 0.5) * 0.35 * amount, 0.0, 1.0)));
    c = mix(mix(c, half3(1.0), 0.35), c * 0.45, half(dark));
    float2 sun = float2(clamp((12.0 - day * 24.0) / 9.0, -1.0, 1.0), 0.75) * size.x * 0.011;
    float shade = 0.0;
    float start = hash(floor(p)); // Or its steps would show.
    for (int i = 0; i < 16; i++) shade += clockAt(p - sun * (float(i) + start)) * (1.0 - float(i) / 16.0);
    float up = smoothstep(5.5, 8.0, day * 24.0) * (1.0 - smoothstep(18.5, 20.5, day * 24.0));
    shade = min(shade * 0.3, 1.0) * up * effect * (1.0 - 0.7 * textsAt(p));
    c = mix(c, mix(c * 0.72, c * 1.5 + 0.05, half(dark)), half(shade));
    return half4(c, 1.0);
}""", R.string.wallpaper_sky, listOf(Control("amount", R.string.control_clouds, 1.0, 0.0, 3.0), speed(), effect())),
            Wallpaper("water", """
half4 main(float2 p) {
    float2 q = p / size.x;
    float w = sin(q.y * 26.0 / scale + fbm(q * 3.0 / scale + time * speed * 0.05) * 7.0 + time * speed * 0.35);
    float d = distance(p, finger.xy) / size.x;
    w += sin(d * 45.0 - time * 6.0) * exp(-d * 4.0) * finger.z * 2.0;
    half3 deep = mix(mix(half3(1.0), tint.rgb, 0.50), tint.rgb * 0.24, half(dark));
    half3 light = mix(mix(half3(1.0), tint.rgb, 0.14), tint.rgb * 0.55, half(dark));
    half3 c = mix(deep, light, half(0.5 + 0.22 * w));
    float tall = max(clockBox.w - clockBox.y, 1.0);
    float down = (p.y - clockBox.w) / tall - 0.62; // Under the date.
    if (down > 0.0 && down < 1.2) {
        float2 from = float2(p.x + (sin(p.y / tall * 26.0 + time * 1.4) + 0.6 * sin(p.y / tall * 11.0 - time * 0.9)) * tall * 0.022 * (0.4 + down), clockBox.w - down * tall * 0.9);
        float mirror = clockAt(from) * (1.0 - down / 1.2) * (0.75 + 0.25 * w) * (1.0 - 0.75 * textsAt(p));
        c = mix(c, mix(half3(0.10), half3(0.92), half(dark)), half(clamp(mirror * 0.55 * effect, 0.0, 1.0)));
    }
    return half4(c, 1.0);
}""", R.string.wallpaper_water, listOf(tint(0xFF3F97A6), Control("scale", R.string.control_size, 1.0, 0.5, 3.0), speed(), effect())),
            Wallpaper("moon", """
half4 main(float2 p) {
    float2 q = p / size.x;
    half3 c = mix(mix(half3(0.80, 0.83, 0.90), half3(0.04, 0.05, 0.10), half(dark)), mix(half3(0.95, 0.94, 0.93), half3(0.10, 0.11, 0.18), half(dark)), half(p.y / size.y));
    float2 cell = floor(q * 26.0);
    float2 star = fract(q * 26.0) - 0.2 - 0.6 * float2(hash(cell), hash(cell + 9.0));
    float glow = (1.0 - smoothstep(0.0, 0.07, length(star))) * step(1.0 - 0.14 * stars, hash(cell + 3.0)) * (0.6 + 0.4 * sin(time * 0.8 + hash(cell) * 40.0));
    c += half3(half(glow * (0.25 + 0.55 * dark)));
    float2 m = (q - float2(0.72, 0.30)) / (0.13 * scale);
    float r = length(m);
    float lit = 0.0;
    if (r < 1.0) {
        float angle = moon * 6.2831853;
        lit = smoothstep(-0.08, 0.08, dot(float3(m.x, m.y, sqrt(1.0 - r * r)), float3(sin(angle), 0.0, -cos(angle))));
        lit = (0.08 + 0.92 * lit) * (1.0 - smoothstep(0.96, 1.0, r)) * (0.85 + 0.15 * fbm(m * 2.5));
    }
    c = mix(c, mix(half3(1.0, 0.99, 0.95), half3(0.92, 0.89, 0.80), half(dark)), half(lit));
    float near = clockGlow(p);
    float full = 0.5 - 0.5 * cos(moon * 6.2831853);
    c += mix(half3(0.10), half3(0.22, 0.25, 0.36), half(dark)) * half(smoothstep(0.0, 0.5, near) * (0.45 + 0.55 * full) * effect * (0.9 + 0.1 * sin(time * 0.5)));
    c += half3(half(0.10 * exp(-max(r - 1.0, 0.0) * 2.0) * (0.5 - 0.5 * cos(moon * 6.2831853))));
    return half4(c, 1.0);
}""", R.string.wallpaper_moon, listOf(Control("scale", R.string.control_moon, 1.0, 0.5, 2.5), Control("stars", R.string.control_stars, 1.0, 0.0, 3.0), effect())),
            Wallpaper("breath", """
half4 main(float2 p) {
    float d = distance(p, float2(0.5 * size.x, 0.42 * size.y)) / size.x;
    float r = (0.22 + 0.24 * breath) * scale;
    float halo = (1.0 - smoothstep(r - 0.15, r + 0.25, d)) * (1.0 - 0.6 * menu);
    float line = (d - r) * 16.0;
    float ring = exp(-line * line) * (1.0 - menu);
    half3 color = tint.rgb * half(mix(1.0, 0.52, dark));
    float light = clockGlow(p) * (0.15 + 0.85 * breath) * 0.45 * effect;
    return half4(mix(paper.rgb, color, half(clamp(max(halo * 0.7, light) + ring * 0.25, 0.0, 1.0))), 1.0);
}""", R.string.wallpaper_breath, listOf(tint(0xFFEDC09C), Control("scale", R.string.control_size, 1.0, 0.5, 1.8), effect())),
            Wallpaper("yin", """
float2 around(float2 p) {
    float2 q = (p - 0.5 * (clockBox.xy + clockBox.zw)) / (size.x * 0.43 * scale);
    float a = time * speed * 0.03;
    return float2(q.x * cos(a) - q.y * sin(a), q.x * sin(a) + q.y * cos(a));
}
float light(float2 q) {
    float soft = 0.006;
    float v = smoothstep(-soft, soft, q.x);
    v = mix(v, 1.0, 1.0 - smoothstep(0.5 - soft, 0.5 + soft, length(q - float2(0.0, 0.5))));
    v = mix(v, 0.0, 1.0 - smoothstep(0.5 - soft, 0.5 + soft, length(q + float2(0.0, 0.5))));
    v = mix(v, 0.0, 1.0 - smoothstep(0.12 - soft, 0.12 + soft, length(q - float2(0.0, 0.5))));
    v = mix(v, 1.0, 1.0 - smoothstep(0.12 - soft, 0.12 + soft, length(q + float2(0.0, 0.5))));
    return mix(dark > 0.5 ? 0.0 : 1.0, v, 1.0 - smoothstep(1.0 - soft, 1.0 + soft, length(q)));
}
half4 main(float2 p) {
    float2 q = around(p);
    float r = length(q);
    half3 deep = tint.rgb * 0.22;
    half3 pale = mix(half3(1.0), tint.rgb, 0.16);
    half3 c = mix(deep, pale, half(light(q)));
    c *= half(0.90 + 0.20 * fbm(q * 2.5 + time * speed * 0.04));
    half3 outside = mix(paper.rgb, mix(half3(1.0), tint.rgb, half(mix(0.5, 1.0, dark))), half(0.35 * exp(-max(r - 1.0, 0.0) * 5.0)));
    return half4(mix(c, outside, half(smoothstep(0.994, 1.006, r))), 1.0);
}
half4 inkAt(float2 p) {
    float2 q = around(p);
    return half4(mix(mix(half3(1.0), tint.rgb, 0.10), tint.rgb * 0.16, half(light(q))), 1.0);
}""", R.string.wallpaper_yin, listOf(tint(0xFF6E8CA8), Control("scale", R.string.control_size, 1.0, 0.6, 1.4), speed())),
        )

        /** What it does with the clock. */
        private fun effect() = Control("effect", R.string.control_effect, 0.7, 0.0, 1.0)

        internal fun tint(color: Long) = Control("tint", R.string.control_color, color)

        internal fun speed() = Control("speed", R.string.control_speed, 1.0, 0.0, 4.0)
    }
}
