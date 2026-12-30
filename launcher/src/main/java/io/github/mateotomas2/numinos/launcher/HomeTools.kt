package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.os.Build
import io.github.mateotomas2.numinos.launcher.Look.Amount
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** The home screen for the model, which designs it: phrases, backgrounds that it paints, letters, spaces and panels. */
class HomeTools(context: Context) : SectionTools(context, Section.HOME) {
    private val settings = HomeSettings(context.getSharedPreferences("launcher", Context.MODE_PRIVATE))
    private val wallpapers = Wallpapers(context)
    private val panels = Panels(context)
    private val look = Look(context)
    private val styles = HomeStyles(context)

    /** For the next [PICTURE], or null if it couldn't be taken. */
    var picture: File? = null

    override val rules = "Home screen: a clock with the date, sometimes a phrase that changes each day, a short list of apps and behind everything a living " +
        "background. You design it, all of it: the background, which can also paint the clock, the apps, the buttons and the menus as you want, where each thing goes, the letters, the spaces and the panels behind the apps. " +
        "Prefer to do it in the code of the background and with places, with few controls for the person. Change it only when the person asks for it, and only what they ask. " +
        "First call read_home_look, which has how it is now and how to write a background or a panel. If the code fails, correct it and try again, three times at most. " +
        "If you can see pictures, call $PICTURE after you change how it looks, and correct what looks bad or can't be read, twice at most. " +
        "When they want something new or a big change, first save how it is with save_home_style, unless it is already saved."

    override val tools = listOf(
        Tool("read_home_look", "How the home screen is: phrases, backgrounds, controls, design and saved styles, and how to write a new background or panel.", changes = false) { read() },
        Tool(PICTURE, "A picture of how the home screen looks now, with made-up apps.", """"menu":{"type":"boolean","description":"With a menu open from the bottom"}""", setOf("menu"), changes = false) { showPicture() },
        Tool(
            "set_home_phrases", "Replaces all the phrases of the home screen. Keep those that the person doesn't want to change. None leaves it without phrase.",
            """"phrases":{"type":"array","items":{"type":"string"},"description":"Short, without quotation marks"},"size":{"type":"integer","description":"Of the letters, from ${HomeSettings.SMALLEST} to ${HomeSettings.LARGEST}"}""",
            setOf("size"), run = ::setPhrases,
        ),
        Tool("set_home_design", "Changes the letters, the spaces and the shape of the panels. Say only what changes.", DESIGN, DESIGN_WORDS, run = ::setDesign),
        Tool(
            "make_home_wallpaper", "Saves a background, or a panel, and shows it. With the name of one that you made before, it replaces it.",
            """$WHAT"name":{"type":"string","description":"One or two words in the person's language"},"code":{"type":"string","description":"AGSL"},"controls":{"type":"array","description":"What the person can adjust",
            "items":{"type":"object","properties":{"key":{"type":"string","description":"Its name in the code"},"label":{"type":"string","description":"One or two words in the person's language"},
            "value":{"description":"To begin with: a number, or a color like #2A6F7F"},"min":{"type":"number"},"max":{"type":"number"}},"required":["key","label","value"]}}""",
            setOf("what", "controls"), run = ::make,
        ),
        Tool(
            "choose_home_wallpaper", "Shows one of the backgrounds, or of the panels, there are.",
            """$WHAT"name":{"type":"string","description":"Empty for the usual one"}""", setOf("what"), run = ::choose,
        ),
        Tool(
            "set_home_controls", "Moves the controls of the background, or of the panel, that shows.",
            """$WHAT"values":{"type":"object","description":"The key of each control that changes, with its number or its color like #2A6F7F"}""", setOf("what"), run = ::setControls,
        ),
        Tool(
            "set_home_places", "Puts things of the home screen anywhere, also turned or in another size. Touches follow them. Say all that is not in its usual place: what you leave out goes back to it, and with nothing everything does.",
            """"clock":{$SPOT},"settings":{$SPOT},"chat":{$SPOT},"apps":{"type":"array","description":"One for each app, in their order. With none they are in their list",
            "items":{"type":"object","properties":{$SPOT_WORDS,"width":{"type":"number","description":"Percent of the screen, from 15 to 100, usually 42"},"align":{"type":"string","enum":["left","center","right"]},
            "time":{"type":"boolean","description":"If the time you used it shows at its right"}},"required":["x","y"]}}""",
            setOf("clock", "settings", "chat", "apps"), run = ::setPlaces,
        ),
        Tool("remove_home_wallpaper", "Deletes a background, or a panel, that you made.", """$WHAT"name":{"type":"string"}""", setOf("what"), run = ::remove),
        Tool("save_home_style", "Saves how everything looks now under a name, to come back to it. The same name replaces it.", """"name":{"type":"string","description":"One or two words in the person's language"}""") { saveStyle(it.getString("name")) },
        Tool("use_home_style", "Makes everything look as in a saved style.", """"name":{"type":"string"}""") { useStyle(it.getString("name")) },
    )

    private fun read(): Outcome {
        val chosen = wallpapers.chosen
        val answer = JSONObject().put("phrases", JSONArray(phrases())).put("phrase_size", settings.phraseSize).put("design", design()).put("places", JSONObject(look.places.toString()))
            .put("apps_shown", if (settings.shown == HomeSettings.Shown.NONE) 0 else settings.count).put("screen_in_dp", "${screen.first.roundToInt()} x ${screen.second.roundToInt()}").put("styles", JSONArray(styles.ours.keys + styles.own.keys))
        if (Wallpapers.IS_POSSIBLE) {
            answer.put("backgrounds", JSONArray(wallpapers.all.map { it.nameIn(context) })).put("made_by_you", JSONArray(wallpapers.own.map { it.name }))
                .put("showing", chosen?.nameIn(context) ?: "the plain one").put("code", chosen?.code)
            if (chosen != null) {
                answer.put("controls", JSONArray(chosen.controls.map { it.toJson().put("label", it.nameIn(context)).put("value", it.say(wallpapers.valueOf(chosen, it))) }))
            }
            val panel = panels.current
            answer.put("how_to_write_one", Wallpapers.GUIDE.trim()).put("panels", JSONArray(panels.all.map { it.nameIn(context) })).put("panels_made_by_you", JSONArray(panels.own.map { it.name }))
                .put("panel", panel.nameIn(context)).put("panel_code", panel.code).put("how_to_write_a_panel", Panels.GUIDE.trim())
                .put("panel_controls", JSONArray(panel.controls.map { it.toJson().put("label", it.nameIn(context)).put("value", it.say(panels.valueOf(panel, it))) }))
        } else {
            answer.put("backgrounds", OLD)
        }
        return done(answer.toString(), context.getString(R.string.tool_home_looked))
    }

    private fun showPicture(): Outcome {
        val taken = picture ?: return failure("you can't see pictures, or the phone couldn't take it. Go on without it and ask the person how it looks")
        picture = null
        return Outcome("The picture comes next.", context.getString(R.string.tool_home_picture), emptyList(), false, picture = taken)
    }

    private fun design() = JSONObject().apply {
        for (amount in Amount.entries) put(amount.word, look[amount])
        put("clock_letter", look.clockLetter.title).put("letter", look.letter.title).put("letter_thickness", look.weight)
        put("letter_size", (LetterSize.of(context) * 100).roundToInt()).put("panel_on_apps", look.isPanelOnApps).put("panel_on_clock", look.isPanelOnClock)
            .put("panel_on_buttons", look.isPanelOnButtons).put("one_panel_per_app", look.isPanelSplit).put("panel_border", look.hasPanelBorder).put("glass_numbers", look.areNumbersGlass)
    }

    private val screen = context.resources.displayMetrics.run { widthPixels / density to heightPixels / density }

    private fun setDesign(input: JSONObject): Outcome {
        val before = design()
        fun letter(word: String) = if (input.isNull(word)) null else {
            Letter.entries.find { it.title.equals(input.getString(word).trim(), ignoreCase = true) } ?: throw JSONException("$word has to be one of ${Letter.entries.map { it.title }}")
        }
        val clockLetter = letter("clock_letter")
        val letter = letter("letter")
        clockLetter?.let { look.clockLetter = it }
        letter?.let { look.letter = it }
        for (amount in Amount.entries) if (!input.isNull(amount.word)) look[amount] = input.getInt(amount.word).coerceIn(amount.least, amount.most)
        if (!input.isNull("letter_thickness")) look.weight = Look.WEIGHTS.keys.minBy { abs(it - input.getInt("letter_thickness")) }
        if (!input.isNull("letter_size")) LetterSize.set(context, input.getInt("letter_size").coerceIn(LetterSize.LEAST, LetterSize.MOST) / 100f)
        if (!input.isNull("panel_on_apps")) look.isPanelOnApps = input.getBoolean("panel_on_apps")
        if (!input.isNull("panel_on_clock")) look.isPanelOnClock = input.getBoolean("panel_on_clock")
        if (!input.isNull("panel_on_buttons")) look.isPanelOnButtons = input.getBoolean("panel_on_buttons")
        if (!input.isNull("one_panel_per_app")) look.isPanelSplit = input.getBoolean("one_panel_per_app")
        if (!input.isNull("panel_border")) look.hasPanelBorder = input.getBoolean("panel_border")
        if (!input.isNull("glass_numbers")) look.areNumbersGlass = input.getBoolean("glass_numbers")
        val after = design()
        val names = Amount.entries.associate { it.word to it.title } + mapOf(
            "clock_letter" to R.string.letters_clock, "letter" to R.string.letters_rest, "letter_thickness" to R.string.letters_weight,
            "letter_size" to R.string.letters_everywhere, "panel_on_apps" to R.string.glass_apps, "panel_on_clock" to R.string.glass_clock,
            "panel_on_buttons" to R.string.panel_buttons, "one_panel_per_app" to R.string.panel_split, "panel_border" to R.string.panel_border, "glass_numbers" to R.string.glass_numbers,
        )
        val lines = after.keys().asSequence().filter { after.get(it) != before.get(it) }.map { word ->
            val value = after.get(word)
            "${context.getString(names.getValue(word))}: ${if (value is Boolean) context.getString(if (value) R.string.yes else R.string.no) else value}"
        }.toList()
        return done("Done. Now it is $after", context.getString(R.string.tool_home_design), lines)
    }

    private fun setControls(input: JSONObject): Outcome {
        val kind = kindOf(input)
        val one = (if (kind is Panels) kind.current else kind.chosen) ?: return failure("the plain background has no controls")
        val given = input.getJSONObject("values")
        val lines = mutableListOf<String>()
        val values = kind.valuesOf(one.name)
        for (key in given.keys()) {
            val control = one.controls.find { it.key == key } ?: return failure("it has no control called $key. It has: ${one.controls.map { it.key }}")
            val value = control.hear(given.get(key)) ?: return failure("$key has to be ${if (control.isColor) "a color like #2A6F7F" else "a number"}")
            values.put(key, value)
            lines += "${control.nameIn(context)}: ${control.say(value)}"
        }
        kind.setValues(one.name, values)
        return done("Done", context.getString(if (kind is Panels) R.string.tool_home_panel_controls else R.string.tool_home_controls, one.nameIn(context)), lines)
    }

    private fun setPlaces(input: JSONObject): Outcome {
        val places = Spots.of(input)
        val apps = (input.optJSONArray("apps") ?: JSONArray()).objects().map(Spot::of)
        Spots.crowded(apps, screen.first, screen.second, look[Amount.ROWS].toFloat())?.let { (one, other) ->
            return failure("the apps ${one + 1} and ${other + 1} would be on top of each other, and nothing changed. Each one is ${look[Amount.ROWS]} dp high by its size")
        }
        val shown = settings.count
        if (apps.isNotEmpty() && settings.shown != HomeSettings.Shown.NONE && places.forApps(shown, screen.first, screen.second, look[Amount.ROWS].toFloat()) == null) {
            return failure("the home screen shows $shown apps, which don't fit in the way of those ${apps.size} places, and nothing changed. Give $shown places")
        }
        look.places = places
        return done("Done. If you can see pictures, call $PICTURE to check it.", context.getString(R.string.tool_home_places))
    }

    private fun saveStyle(given: String): Outcome {
        val name = given.trim().take(30)
        if (name.isEmpty()) return failure("the name is empty")
        if (styles.ours.keys.any { it.equals(name, ignoreCase = true) }) return failure("$name is one of those of the app. Use another name.")
        styles.save(styles.own.keys.find { it.equals(name, ignoreCase = true) } ?: name)
        return done("Done", context.getString(R.string.tool_home_style_saved, name))
    }

    private fun useStyle(name: String): Outcome {
        val all = styles.ours + styles.own
        val found = all.keys.find { it.equals(name.trim(), ignoreCase = true) } ?: return failure("there is no style called $name. They are: ${all.keys}")
        styles.use(all.getValue(found))
        return done("Done", context.getString(R.string.tool_home_style_used, found))
    }

    private fun setPhrases(input: JSONObject): Outcome {
        val given = input.get("phrases") as? JSONArray ?: JSONArray().put(input.get("phrases"))
        val phrases = List(given.length()) { given.getString(it).replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
        settings.phrases = phrases.joinToString("\n")
        if (!input.isNull("size")) settings.phraseSize = input.getInt("size").coerceIn(HomeSettings.SMALLEST, HomeSettings.LARGEST)
        return done("Done. Today it shows: ${settings.phrase ?: "nothing"}", context.getString(R.string.tool_home_phrases), phrases)
    }

    private fun make(input: JSONObject): Outcome {
        if (Build.VERSION.SDK_INT < 33) return failure(OLD)
        val kind = kindOf(input)
        val name = input.getString("name").trim().take(30)
        if (name.isEmpty()) return failure("the name is empty")
        if (kind.find(name)?.title.let { it != null && it != 0 }) return failure("$name is one of those of the app. Use another name.")
        val code = input.getString("code").trim().removePrefix("```agsl").removePrefix("```glsl").removePrefix("```").removeSuffix("```").trim()
        if (code.length > LONGEST) return failure("the code is too long. Make it simpler.")
        val controls = try {
            Control.listOf(input.optJSONArray("controls") ?: JSONArray())
        } catch (error: IllegalArgumentException) {
            return failure("${error.message}. Nothing changed.")
        }
        val one = Wallpaper(kind.find(name)?.name ?: name, code, controls = controls)
        try {
            if (kind is Panels) Panels.compile(one) else Wallpapers.check(one)
        } catch (error: IllegalArgumentException) {
            return failure("the code doesn't compile, and nothing changed. The line numbers count ${(if (kind is Panels) Panels.LINES_BEFORE else Wallpapers.linesBefore(one)) + controls.size} lines before yours. ${error.message?.take(1_500)}")
        }
        kind.add(one)
        kind.setValues(one.name, JSONObject()) // What they had moved was of the one before.
        kind.chosen = one
        if (kind is Panels && !look.isPanelOnApps && !look.isPanelOnClock) look.isPanelOnApps = true // Or nobody would see it.
        return done("Done. It shows now on the home screen. If you can see pictures, call $PICTURE to check it. If not, ask the person how it looks.", context.getString(if (kind is Panels) R.string.tool_home_panel_made else R.string.tool_home_made, one.name), controls.map { it.nameIn(context) })
    }

    private fun choose(input: JSONObject): Outcome {
        if (!Wallpapers.IS_POSSIBLE) return failure(OLD)
        val kind = kindOf(input)
        val name = input.getString("name").trim()
        val one = kind.find(name)
        if (one == null && name.isNotEmpty()) return failure("there is none called $name. They are: ${kind.all.map { it.nameIn(context) }}")
        kind.chosen = one
        val shown = (if (kind is Panels) kind.current else kind.chosen)?.nameIn(context) ?: context.getString(R.string.wallpaper_plain)
        return done("Done. It shows $shown.", context.getString(if (kind is Panels) R.string.tool_home_panel_chosen else R.string.tool_home_chosen, shown))
    }

    private fun remove(input: JSONObject): Outcome {
        val kind = kindOf(input)
        val name = input.getString("name")
        val one = kind.own.find { it.name.equals(name.trim(), ignoreCase = true) } ?: return failure("you didn't make any called $name. You made: ${kind.own.map { it.name }}")
        kind.remove(one.name)
        return done("Done", context.getString(if (kind is Panels) R.string.tool_home_panel_removed else R.string.tool_home_removed, one.name))
    }

    private fun phrases() = settings.phrases.lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun kindOf(input: JSONObject): Shaders = if (input.optString("what") == "panel") panels else wallpapers

    private fun Shaders.find(name: String) = all.find { it.nameIn(context).equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }

    override fun state() = panels.own.associate { PANEL_OWN + it.name to it.toJson().toString() } +
        panels.all.associate { PANEL_VALUES + it.name to panels.valuesOf(it.name).toString() }.filterValues { it != "{}" } + (PANEL to panels.current.name) + wallpapers.own.associate { OWN + it.name to it.toJson().toString() } +
        wallpapers.all.associate { VALUES + it.name to wallpapers.valuesOf(it.name).toString() }.filterValues { it != "{}" } +
        look.values().mapKeys { (key, _) -> LOOK + key } + styles.own.mapKeys { (name, _) -> STYLE + name } + mapOf(
            PHRASES to settings.phrases, SIZE to settings.phraseSize.toString(), CHOSEN to wallpapers.chosen?.name.orEmpty(), LETTER_SIZE to LetterSize.of(context).toString(),
        )

    override fun putBack(values: Map<String, String?>): Boolean {
        fun those(start: String) = values.filterKeys { it.startsWith(start) }.mapKeys { (name, _) -> name.removePrefix(start) }
        for ((name, value) in those(OWN)) when {
            value == null -> wallpapers.remove(name)
            value.startsWith("{") -> wallpapers.add(Wallpaper.of(JSONObject(value)))
            else -> wallpapers.add(Wallpaper(name, value)) // Until 0.28.0 it was only the code.
        }
        for ((name, value) in those(VALUES)) wallpapers.setValues(name, JSONObject(value ?: "{}"))
        for ((name, value) in those(PANEL_OWN)) if (value == null) panels.remove(name) else panels.add(Wallpaper.of(JSONObject(value)))
        for ((name, value) in those(PANEL_VALUES)) panels.setValues(name, JSONObject(value ?: "{}"))
        values[PANEL]?.let { name -> panels.chosen = panels.all.find { it.name == name } }
        look.put(those(LOOK))
        for ((name, value) in those(STYLE)) if (value == null) styles.remove(name) else styles.save(name, value)
        values[PHRASES]?.let { settings.phrases = it }
        values[SIZE]?.let { settings.phraseSize = it.toInt() }
        values[LETTER_SIZE]?.let { LetterSize.set(context, it.toFloat()) }
        values[CHOSEN]?.let { name -> wallpapers.chosen = wallpapers.all.find { it.name == name } }
        return true
    }

    companion object {
        const val PICTURE = "read_home_picture"
        private const val OLD = "the living backgrounds need Android 13 or newer, and this phone has an older one"
        private const val LONGEST = 16_000
        private const val OWN = "own:"
        private const val PHRASES = "phrases"
        private const val SIZE = "size"
        private const val CHOSEN = "chosen"
        private const val VALUES = "values:"
        private const val PANEL_OWN = "panel_own:"
        private const val PANEL_VALUES = "panel_values:"
        private const val PANEL = "panel"
        private const val WHAT = """"what":{"type":"string","enum":["background","panel"],"description":"A background if you don't say it"},"""
        private const val LOOK = "look:"
        private const val STYLE = "style:"
        private const val LETTER_SIZE = "letter_size"

        private const val SPOT_WORDS = """"x":{"type":"number","description":"Of its center, from 0 at the left to 100"},"y":{"type":"number","description":"Of its center, from 0 at the top to 100"},
            "size":{"type":"number","description":"Percent, from 60 to 200, usually 100"},"turn":{"type":"number","description":"Degrees, from -90 to 90"}"""
        private const val SPOT = """"type":"object","properties":{$SPOT_WORDS},"required":["x","y"]"""

        private val LETTERS = Letter.entries.joinToString(",") { "\"${it.title}\"" }
        private val HINTS = mapOf(
            Amount.CLOCK_HEIGHT to "0 at the top, 100 right over the apps", Amount.CLOCK_GAP to "between the time and the date", Amount.LETTERS to "hundredths of their size", Amount.FROST to "how blurred it is behind the panels, 0 for clear glass",
        )
        private val DESIGN = Amount.entries.joinToString(",") {
            """"${it.word}":{"type":"integer","description":"${listOfNotNull(HINTS[it], "from ${it.least} to ${it.most}", "usually ${it.usual}").joinToString(", ")}"}"""
        } + ""","clock_letter":{"type":"string","enum":[$LETTERS]},"letter":{"type":"string","enum":[$LETTERS],"description":"Of all but the clock, in the whole app"},
            "letter_thickness":{"type":"integer","enum":[300,400,500]},"letter_size":{"type":"integer","description":"Percent, from ${LetterSize.LEAST} to ${LetterSize.MOST}, in the whole app"},
            "panel_on_apps":{"type":"boolean"},"panel_on_clock":{"type":"boolean"},"panel_on_buttons":{"type":"boolean"},"one_panel_per_app":{"type":"boolean","description":"With the largest corners each one is a pill"},
            "panel_border":{"type":"boolean"},"glass_numbers":{"type":"boolean","description":"The clock made of glass. It takes the place of panel_on_clock"}"""
        private val DESIGN_WORDS = Amount.entries.map { it.word }.toSet() + setOf("clock_letter", "letter", "letter_thickness", "letter_size", "panel_on_apps", "panel_on_clock", "panel_on_buttons", "one_panel_per_app", "panel_border", "glass_numbers")
    }
}
