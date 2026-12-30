package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class Side { LEFT, CENTER, RIGHT }

/** The clock of a style. Its [size] and the [gap] to the date are in hundredths of the width of the screen, and [y], where the middle of the numbers is, in hundredths of its height. */
class Clock(val letter: Letter = Letter.NUNITO, val weight: Int = 300, val size: Int = 20, val y: Int = 15, val side: Side = Side.CENTER, val isDateAbove: Boolean = false, val gap: Int = 3)

/**
 * How the home screen looks, all of it: the scene that [code] paints in AGSL, with what you can adjust of it, the clock, the letters and the side of the apps.
 * Without code there is no scene. [title] and [picture], a small one, are only for those of NuminOS.
 */
class Style(
    val name: String, val code: String = "", val controls: List<Control> = emptyList(), val title: Int = 0, val picture: Int = 0,
    val clock: Clock = Clock(), val letter: Letter = Letter.NUNITO, val weight: Int = 300, val side: Side = Side.LEFT,
    /** Also in the light theme. */
    val isDark: Boolean = false,
    /** How many times a second it is painted, if it moves. */
    val frames: Int = 30,
    val tint: Tint = Tint.WARM,
) {
    fun nameIn(context: Context): String = if (title == 0) name else context.getString(title)

    /** With what the code needs before it. */
    val whole = controls.joinToString("") { it.declaration } + code

    /** If it changes by itself. */
    val isMoving by lazy { MOVING.containsMatchIn(code) }

    /** If it has its own colors for the clock. */
    val hasInk by lazy { INK.containsMatchIn(code) }

    /** If it paints all the pieces of the home screen. */
    val hasHome by lazy { HOME.containsMatchIn(code) }

    /** If it paints what is behind the menus. */
    val hasMenu by lazy { MENU.containsMatchIn(code) }

    val hasPhoto = "photoAt" in code

    val usesTilt = "phoneTilt" in code

    /** If it does something where you touch. */
    val usesFinger = "finger" in code || "appData" in code

    /** If it does something with the shape of the texts. */
    val usesWords by lazy { WORDS.any { it in code } }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("code", code).put("controls", JSONArray(controls.map { it.toJson() })).put(
        "clock", JSONObject().put("letter", clock.letter.title).put("thickness", clock.weight).put("size", clock.size).put("y", clock.y).put("side", clock.side.word)
            .put("date_above", clock.isDateAbove).put("gap", clock.gap),
    ).put("letter", letter.title).put("thickness", weight).put("apps_side", side.word).put("always_dark", isDark).put("frames", frames).put("tint", tint.name.lowercase())

    companion object {
        private val MOVING = Regex("""\b(time|breath|phoneTilt)\b""")
        private val INK = Regex("""half4\s+inkAt\s*\(\s*float2\s+\w+\s*\)""")
        private val HOME = Regex("""half4\s+homeAt\s*\(\s*float2\s+\w+\s*\)""")
        private val MENU = Regex("""half4\s+menuAt\s*\(\s*float2\s+\w+\s*\)""")
        private val WORDS = listOf("clockAt", "clockGlow", "textsAt")

        val WEIGHTS = mapOf(300 to R.style.Weight_Light, 400 to R.style.Weight_Normal, 500 to R.style.Weight_Medium)

        /** What [json] doesn't say is as in [before]. Fails, with the reason for the model, if something makes no sense. */
        fun of(json: JSONObject, before: Style = Style("")): Style {
            fun letter(from: JSONObject, usual: Letter) = if (from.isNull("letter")) usual else {
                Letter.entries.find { it.title.equals(from.getString("letter").trim(), ignoreCase = true) } ?: throw JSONException("each letter has to be one of ${Letter.entries.map { it.title }}")
            }
            fun side(from: JSONObject, key: String, usual: Side) = if (from.isNull(key)) usual else {
                Side.entries.find { it.word == from.getString(key) } ?: throw JSONException("$key has to be one of ${Side.entries.map { it.word }}")
            }
            val clock = json.optJSONObject("clock") ?: JSONObject()
            fun number(key: String, usual: Int, least: Int, most: Int) = clock.optInt(key, usual).coerceIn(least, most)
            val old = before.clock
            return Style(
                json.getString("name"), json.optString("code", before.code), if (json.isNull("controls")) before.controls else Control.listOf(json.getJSONArray("controls")),
                clock = Clock(
                    letter(clock, old.letter), number("thickness", old.weight, 100, 900), number("size", old.size, 8, 40), number("y", old.y, 8, 50), side(clock, "side", old.side),
                    clock.optBoolean("date_above", old.isDateAbove), number("gap", old.gap, 0, 45),
                ),
                letter = letter(json, before.letter), weight = WEIGHTS.keys.minBy { kotlin.math.abs(it - json.optInt("thickness", before.weight)) }, side = side(json, "apps_side", before.side),
                isDark = json.optBoolean("always_dark", before.isDark), frames = json.optInt("frames", before.frames).coerceIn(5, 30),
                tint = Tint.entries.find { it.name.equals(json.optString("tint"), ignoreCase = true) } ?: before.tint,
            )
        }
    }
}

/** For the model. */
val Side.word get() = name.lowercase()
