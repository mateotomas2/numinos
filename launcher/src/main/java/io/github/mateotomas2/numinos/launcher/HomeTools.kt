package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** The home screen for the model, which designs it: phrases and styles. */
class HomeTools(context: Context) : SectionTools(context, Section.HOME) {
    private val settings = HomeSettings(context.getSharedPreferences("launcher", Context.MODE_PRIVATE))
    private val styles = Styles(context)

    /** For the next [PICTURE], or null if it couldn't be taken. */
    var picture: File? = null

    override val rules = "Home screen: a clock with the date, sometimes a phrase that changes each day, a short straight list of apps within reach of the thumb, and a style. " +
        "A style is everything about how it looks: a living scene that you paint with code, the clock in it, the letters and the side of the apps. " +
        "Change it only when the person asks for it. To change something of a style, use make_home_style with only what changes. " +
        "First call read_home_look, which has the style that shows and how to write one. If the code fails, correct it and try again, three times at most. " +
        "If you can see pictures, call $PICTURE after you change how it looks, and correct what looks bad or can't be read, twice at most."

    override val tools = listOf(
        Tool("read_home_look", "How the home screen is: phrases, styles, all of the one that shows, and how to write a new one.", changes = false) { read() },
        Tool(PICTURE, "A picture of how the home screen looks now, with made-up apps.", """"menu":{"type":"boolean","description":"With a menu open from the bottom"}""", setOf("menu"), changes = false) { showPicture() },
        Tool(
            "set_home_phrases", "Replaces all the phrases of the home screen. Keep those that the person doesn't want to change. None leaves it without phrase.",
            """"phrases":{"type":"array","items":{"type":"string"},"description":"Short, without quotation marks"},"size":{"type":"integer","description":"Of the letters, from ${HomeSettings.SMALLEST} to ${HomeSettings.LARGEST}"}""",
            setOf("size"), run = ::setPhrases,
        ),
        Tool("make_home_style", "Saves a style and shows it. With the name of one that you made it changes that one, and what you leave out stays as it was. With a new name, what you leave out is as in the one that shows.", STYLE, STYLE_WORDS, run = ::make),
        Tool("use_home_style", "Shows one of the styles there are.", """"name":{"type":"string"}""") { use(it.getString("name")) },
        Tool(
            "set_home_controls", "Moves the controls of the style that shows, or puts the apps at another side.",
            """"values":{"type":"object","description":"The key of each control that changes, with its number or its color like #2A6F7F"},"apps_side":{$SIDE}""", setOf("values", "apps_side"), run = ::setControls,
        ),
        Tool("remove_home_style", "Deletes a style that you made.", """"name":{"type":"string"}""") { remove(it.getString("name")) },
        Tool("set_home_letter_size", "The size of the letters in the whole app, for the eyes of the person.", """"percent":{"type":"integer","description":"From ${LetterSize.LEAST} to ${LetterSize.MOST}, usually 100"}""", run = ::setLetterSize),
    )

    private fun read(): Outcome {
        val now = styles.current
        val screen = context.resources.displayMetrics
        val answer = JSONObject().put("phrases", JSONArray(phrases())).put("phrase_size", settings.phraseSize).put("letter_size", (LetterSize.of(context) * 100).roundToInt())
            .put("apps_shown", if (settings.shown == HomeSettings.Shown.NONE) 0 else settings.count)
            .put("screen_in_dp", "${(screen.widthPixels / screen.density).roundToInt()} x ${(screen.heightPixels / screen.density).roundToInt()}")
            .put("styles", JSONArray(styles.all.map { it.nameIn(context) })).put("made_by_you", JSONArray(styles.own.map { it.name }))
            .put("showing", now.toJson().put("name", now.nameIn(context)).put("apps_side", styles.sideOf(now).word))
            .put("controls_now", JSONArray(now.controls.map { it.toJson().put("label", it.nameIn(context)).put("value", it.say(styles.valueOf(now, it))) }))
            .put("how_to_write_one", if (StyleCode.IS_POSSIBLE) StyleCode.GUIDE.trim() else OLD)
        return done(answer.toString(), context.getString(R.string.tool_home_looked))
    }

    private fun showPicture(): Outcome {
        val taken = picture ?: return failure("you can't see pictures, or the phone couldn't take it. Go on without it and ask the person how it looks")
        picture = null
        return Outcome("The picture comes next.", context.getString(R.string.tool_home_picture), emptyList(), false, picture = taken)
    }

    private fun make(input: JSONObject): Outcome {
        val name = input.getString("name").trim().take(30)
        if (name.isEmpty()) return failure("the name is empty")
        val found = styles.find(name)
        if (found != null && found.title != 0) return failure("$name is one of those of the app. Use another name.")
        if (!input.isNull("code")) {
            if (Build.VERSION.SDK_INT < 33) return failure(OLD)
            val code = input.getString("code").trim().removePrefix("```agsl").removePrefix("```glsl").removePrefix("```").removeSuffix("```").trim()
            if (code.length > LONGEST) return failure("the code is too long. Make it simpler.")
            input.put("code", code)
        }
        val before = found ?: styles.current
        val one = try {
            Style.of(input.put("name", found?.name ?: name), before)
        } catch (error: IllegalArgumentException) {
            return failure("${error.message}. Nothing changed.")
        } catch (error: JSONException) {
            return failure("${error.message}. Nothing changed.")
        }
        if (Build.VERSION.SDK_INT >= 33 && one.code.isNotEmpty()) try {
            StyleCode.check(one)
        } catch (error: IllegalArgumentException) {
            return failure("the code doesn't compile, and nothing changed. The line numbers count ${StyleCode.linesBefore(one) + one.controls.size} lines before yours. ${error.message?.take(1_500)}")
        }
        // What they had moved stays, if it is still there.
        val moved = styles.valuesOf(before.name)
        val values = JSONObject()
        if (input.isNull("controls")) for (key in moved.keys()) values.put(key, moved.get(key))
        if (!input.isNull("apps_side")) values.remove(Styles.SIDE)
        if (found == null && one.hasPhoto && styles.photoOf(before).exists()) styles.photoOf(before).copyTo(styles.photoOf(one), overwrite = true)
        styles.add(one)
        styles.setValues(one.name, values)
        styles.current = one
        val lines = if (input.isNull("controls")) emptyList() else one.controls.map { it.nameIn(context) }
        return done("Done. It shows now on the home screen. If you can see pictures, call $PICTURE to check it. If not, ask the person how it looks.", context.getString(if (found == null) R.string.tool_home_style_made else R.string.tool_home_style_changed, one.name), lines)
    }

    private fun use(name: String): Outcome {
        val found = styles.find(name) ?: return failure("there is no style called $name. They are: ${styles.all.map { it.nameIn(context) }}")
        styles.current = found
        return done("Done", context.getString(R.string.tool_home_style_used, found.nameIn(context)))
    }

    private fun setControls(input: JSONObject): Outcome {
        val one = styles.current
        val given = input.optJSONObject("values") ?: JSONObject()
        val lines = mutableListOf<String>()
        val values = styles.valuesOf(one.name)
        for (key in given.keys()) {
            val control = one.controls.find { it.key == key } ?: return failure("it has no control called $key. It has: ${one.controls.map { it.key }}")
            val value = control.hear(given.get(key)) ?: return failure("$key has to be ${if (control.isColor) "a color like #2A6F7F" else "a number"}")
            values.put(key, value)
            lines += "${control.nameIn(context)}: ${control.say(value)}"
        }
        if (!input.isNull(Styles.SIDE)) {
            val side = Side.entries.find { it.word == input.getString(Styles.SIDE) } ?: return failure("apps_side has to be one of ${Side.entries.map { it.word }}")
            values.put(Styles.SIDE, side.word)
        }
        styles.setValues(one.name, values)
        return done("Done", context.getString(R.string.tool_home_controls, one.nameIn(context)), lines)
    }

    private fun remove(name: String): Outcome {
        val one = styles.own.find { it.name.equals(name.trim(), ignoreCase = true) } ?: return failure("there is no style of theirs called $name. There are: ${styles.own.map { it.name }}")
        styles.remove(one.name, keepsPhoto = true) // It can be undone.
        return done("Done", context.getString(R.string.tool_home_style_removed, one.name))
    }

    private fun setLetterSize(input: JSONObject): Outcome {
        val percent = input.getInt("percent").coerceIn(LetterSize.LEAST, LetterSize.MOST)
        LetterSize.set(context, percent / 100f)
        return done("Done. Now it is $percent", context.getString(R.string.tool_letter_size, percent))
    }

    private fun setPhrases(input: JSONObject): Outcome {
        val given = input.get("phrases") as? JSONArray ?: JSONArray().put(input.get("phrases"))
        val phrases = List(given.length()) { given.getString(it).replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
        settings.phrases = phrases.joinToString("\n")
        if (!input.isNull("size")) settings.phraseSize = input.getInt("size").coerceIn(HomeSettings.SMALLEST, HomeSettings.LARGEST)
        return done("Done. Today it shows: ${settings.phrase ?: "nothing"}", context.getString(R.string.tool_home_phrases), phrases)
    }

    private fun phrases() = settings.phrases.lines().map { it.trim() }.filter { it.isNotEmpty() }

    override fun state() = styles.own.associate { OWN + it.name to it.toJson().toString() } +
        styles.all.associate { VALUES + it.name to styles.valuesOf(it.name).toString() }.filterValues { it != "{}" } +
        mapOf(PHRASES to settings.phrases, SIZE to settings.phraseSize.toString(), CHOSEN to styles.current.name, LETTER_SIZE to LetterSize.of(context).toString())

    override fun putBack(values: Map<String, String?>): Boolean {
        if (values.keys.any { it.startsWith("look:") || it.startsWith("own:") }) return false // Of before there was only the style.
        fun those(start: String) = values.filterKeys { it.startsWith(start) }.mapKeys { (name, _) -> name.removePrefix(start) }
        for ((name, value) in those(OWN)) if (value == null) styles.remove(name) else styles.add(Style.of(JSONObject(value)))
        for ((name, value) in those(VALUES)) styles.setValues(name, JSONObject(value ?: "{}"))
        values[PHRASES]?.let { settings.phrases = it }
        values[SIZE]?.let { settings.phraseSize = it.toInt() }
        values[LETTER_SIZE]?.let { LetterSize.set(context, it.toFloat()) }
        values[CHOSEN]?.let { name -> styles.all.find { it.name == name }?.let { styles.current = it } }
        return true
    }

    companion object {
        const val PICTURE = "read_home_picture"
        private const val OLD = "the living scenes need Android 13 or newer, and this phone has an older one"
        private const val LONGEST = 16_000
        private const val OWN = "style_own:"
        private const val VALUES = "style_values:"
        private const val CHOSEN = "style"
        private const val PHRASES = "phrases"
        private const val SIZE = "size"
        private const val LETTER_SIZE = "letter_size"

        private const val SIDE = """"type":"string","enum":["left","center","right"]"""
        private val LETTER = Letter.entries.joinToString(",", """"type":"string","enum":[""", "]") { "\"${it.title}\"" }
        private val STYLE = """"name":{"type":"string","description":"One or two words in the person's language"},"code":{"type":"string","description":"AGSL. Empty for a plain background"},
            "controls":{"type":"array","description":"What the person can adjust, three at most","items":{"type":"object","properties":{"key":{"type":"string","description":"Its name in the code"},
            "label":{"type":"string","description":"One or two words in the person's language"},"value":{"description":"To begin with: a number, or a color like #2A6F7F"},"min":{"type":"number"},"max":{"type":"number"}},"required":["key","label","value"]}},
            "clock":{"type":"object","properties":{"letter":{$LETTER},"thickness":{"type":"integer","description":"100 to 900"},"size":{"type":"integer","description":"Of its letter, in percent of the width of the screen, 8 to 40"},
            "y":{"type":"integer","description":"The middle of the numbers, in percent of the height of the screen, 8 to 50"},"side":{$SIDE},"date_above":{"type":"boolean"},"gap":{"type":"integer","description":"To the date, in percent of the width, usually 3"}}},
            "letter":{$LETTER,"description":"Of all but the clock, in the whole app"},"thickness":{"type":"integer","enum":[300,400,500]},"apps_side":{$SIDE},
            "always_dark":{"type":"boolean","description":"If the scene is dark also in the light theme"},"frames":{"type":"integer","description":"Times a second that it is painted, 5 to 30"},
            "tint":{"type":"string","enum":["warm","blue","green","violet","grey"],"description":"Of the dark of the rest of the app, to go with the scene"}"""
        private val STYLE_WORDS = setOf("code", "controls", "clock", "letter", "thickness", "apps_side", "always_dark", "frames", "tint")
    }
}
