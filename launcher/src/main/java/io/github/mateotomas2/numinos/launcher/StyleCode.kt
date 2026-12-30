package io.github.mateotomas2.numinos.launcher

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi

/** The code of the styles, in AGSL: what it finds declared, and each way in which it is used. */
object StyleCode {
    /** Older ones can't run this kind of code. */
    val IS_POSSIBLE = Build.VERSION.SDK_INT >= 33

    /** Fails, with the reason, if the code is wrong. */
    @RequiresApi(33)
    fun compile(one: Style) = RuntimeShader(if (one.hasHome || one.hasMenu) codeOf(one) + (if (one.hasMenu) MENU_PAPER + BACK_WITH_MENU else BACK) else SHARED + one.whole)

    /** The code of [one] as a part of another: what it paints is then `behind`. */
    private fun codeOf(one: Style, shared: String = SHARED) = shared + BEFORE_PARTS + one.whole.replace(MAIN, "half4 behind(")

    /** The same code, to paint the home screen with it. */
    @RequiresApi(33)
    fun compileHome(one: Style) = RuntimeShader(codeOf(one, SHARED.replace(NO_PIECES, PIECES)) + HOME_PAINTED)

    /** The same code, to paint a menu that has its own window. */
    @RequiresApi(33)
    fun compileMenu(one: Style) = RuntimeShader(codeOf(one) + MENU_PAPER + SHEET)

    /** Every way in which it is used. */
    @RequiresApi(33)
    fun check(one: Style) {
        compile(one)
        if (one.hasInk) compileInk(one)
        if (one.hasHome) compileHome(one)
        if (one.hasMenu) compileMenu(one)
    }

    /** The same code, to color the texts over it, so that all of it is painted at the same moment. */
    @RequiresApi(33)
    fun compileInk(one: Style) = RuntimeShader(codeOf(one) + TEXTS)

    /** [faceTexts] has the texts in one color, maybe with a halo around. [faceTurn] leads to the pixels of the screen. */
    private const val TEXTS = """
uniform shader faceTexts;
uniform float3x3 faceTurn;
half4 main(float2 at) {
    half4 text = faceTexts.eval(at);
    if (text.a <= 0.0) return half4(0.0);
    float2 p = (faceTurn * float3(at, 1.0)).xy / 2.0;
    half4 color = inkAt(p);
    return half4(color.rgb, 1.0) * color.a * text.a;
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

    private val MAIN = Regex("""half4\s+main\s*\(""")

    /**
     * It only counts with whole numbers that a float holds exactly: phones round the rest differently on each side of a square,
     * and the squares showed.
     */
    private const val NOISE = """float turn(float x) { return mod((x * 34.0 + 1.0) * x, 289.0); }
float hash(float2 p) { p = mod(p, 289.0); return fract((turn(turn(p.x) + p.y) + 0.5) / 289.0); }
float corner(float2 p) { return hash(floor(p + 0.5)); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = p - i; f = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    return mix(mix(corner(i), corner(i + float2(1, 0)), f.x), mix(corner(i + float2(0, 1)), corner(i + float2(1, 1)), f.x), f.y);
}
float fbm(float2 p) { float v = 0.0; float a = 0.5; for (int i = 0; i < 4; i++) { v += a * noise(p); p = p * 2.03 + 17.0; a *= 0.5; } return v; }
"""

    /** What every style has at hand. The names must be those that [WallpaperView] fills. */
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
uniform shader photo;
uniform float3 photoSize;
half3 photoAt(float2 t) { return photo.eval(t * photoSize.xy).rgb; }
float clockAt(float2 p) { return homeWords.eval(p).r * (1.0 - homeHidden); }
float clockGlow(float2 p) { return homeWords.eval(p).g * (1.0 - homeHidden); }
float textsAt(float2 p) { return homeWords.eval(p).b * (1.0 - homeHidden); }
float boxEdge(float2 p, float4 box, float corner) { float2 d = abs(p - 0.5 * (box.xy + box.zw)) - 0.5 * (box.zw - box.xy) + corner; return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - corner; }
$NO_PIECES
""" + NOISE

    /** What the compiler counts before the first line of the code. */
    fun linesBefore(one: Style) = SHARED.count { it == '\n' } + if (one.hasHome || one.hasMenu) 1 else 0

    /** For the AI, which has to know the same. */
    const val GUIDE = """
A style is a place, not a pattern: a sky or a depth, one source of light, something near and dark. The upper half holds the scene and the clock belongs to it: behind a summit, inside the moon, over a horizon. From 55% of the height down it gets dark and calm, because the list of apps goes there without any panel behind. Use real light and color: glow around lights, haze with distance, layers, texture with fbm. No bands, no flat circles, no neon grids.
The code is AGSL (Android's shading language, like GLSL). Write helper functions if needed and `half4 main(float2 p)`, where p is the pixel, from (0,0) at the top left to size. Return an opaque color (alpha 1).
These are already declared; don't declare them again:
float2 size; float time (seconds); float day (0 to 1, 0.5 is noon); float year (0 to 1); float moon (0 new, 0.5 full); float breath (0 to 1, a slow breath); float screenTime (0 to 1, how much the phone was used today); float battery (0 to 1); float dark (1 in the dark theme, 0 in the light one); float weekday (0 Monday to 6); float charging (1 while it charges); float dpSize (how many of these pixels a dp has); float2 phoneTilt (x from -1 to 1 to a side, y from 1 upright to 0 lying flat; it uses the motion sensor, so only if it is worth it); float3 finger (x and y in pixels, z from 0 to 1 while it touches); half4 paper and half4 ink (the colors of the background and the letters); float4 clockBox (the left, top, right and bottom of the numbers of the clock, to build the scene around them).
Functions already there: float hash(float2) (for whole numbers, such as those of a cell), float noise(float2), float fbm(float2), all from 0 to 1.
A photo: half3 photoAt(float2 t), with t from 0 to 1 at each side, and float3 photoSize (its width and height). A style whose code uses photoAt has a button for the person to choose the photo. You don't see it.
Menus: float menu (0 to 1 while one opens), for the scene to react, such as coming nearer; float menuKind (0 none, 1 the pinned apps, 2 the categories, 3 the notes, books and videos, 4 one that comes from the bottom, such as the settings); float4 menuBox (its left, top, right and bottom). To paint what is behind their words, also write `half4 menuAt(float2 p)`, opaque and cheap. Without it they have a plain color and let the scene show through a little.
The clock and the date are written on top in the color of ink with a soft halo of the color of paper. With `half4 inkAt(float2 p)` they get the color of each pixel and no halo, so it needs strong contrast there: dark where the scene is light. With alpha below 1 they are hidden, so something of the scene can cover a part of the numbers; never so much that they can't be read. float clockAt(float2 p) is 1 inside the numbers, also useful for a reflection or a shadow elsewhere, and float clockGlow(float2 p) fades to 0 around them.
Rarely needed: `half4 homeAt(float2 p)` paints all the pieces of the home screen. half4 drawn(float2 p) is all of them as the app has drawn them, premultiplied by its alpha; return a color premultiplied by its alpha. half4 behind(float2 p) is your own main. (only in code with homeAt or menuAt). It runs for every pixel, so make it cheap, and move nothing more than about 12 dp, as touches go to where the app has each thing. float appCount; float4 appBox[15] (the box of each app); float2 appData[15] (x from 0 to 1, how much it was used today, y 1 while it is touched); go through them with `for (int i = 0; i < 15; i++) { if (float(i) >= appCount) break; ... }`. float boxEdge(float2 p, float4 box, float corner): the distance to a box with round corners.
These names are taken too: textsAt, homeWords, homeHidden, chatButton, settingsButton, turn, corner, menuPaper, drawn.
Controls: at most three things that the person may want to adjust, such as a color, the fog or the speed. They get a slider for each. Each key is already declared for the code, a number as `uniform float` and a color as `uniform half4`, so don't declare it. For a speed, multiply time by it.
Rules: calm and slow. No pow of what can be negative: many phones paint garbage. No arrays with a variable index, loops only with constant limits and at most about 30 turns in total. Say with "frames" how many times a second it is painted: 10 is enough for what hardly moves, 30 only for water and the like, as it spends battery. Without time, breath or phoneTilt it is only painted when something changes.
"""
}
