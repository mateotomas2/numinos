package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/** The phrase and the background of the home screen for the model, which can paint new ones. */
class HomeTools(context: Context) : SectionTools(context, Section.HOME) {
    private val settings = HomeSettings(context.getSharedPreferences("launcher", Context.MODE_PRIVATE))
    private val wallpapers = Wallpapers(context)

    override val rules = "Home screen: under the date it can show a phrase, a different one each day if there are several, and behind everything a living " +
        "background. Change them only when the person asks for it. To make or change a background, first call read_home_look, which says how to write one. " +
        "If its code fails, correct it and try again, three times at most. You can't change anything else of the home screen."

    override val tools = listOf(
        Tool("read_home_look", "The phrases and the backgrounds there are, which one shows, its code, and how to write a new one.", changes = false) { read() },
        Tool(
            "set_home_phrases", "Replaces all the phrases of the home screen. Keep those that the person doesn't want to change. None leaves it without phrase.",
            """"phrases":{"type":"array","items":{"type":"string"},"description":"Short, without quotation marks"},"size":{"type":"integer","description":"Of the letters, from ${HomeSettings.SMALLEST} to ${HomeSettings.LARGEST}"}""",
            setOf("size"), run = ::setPhrases,
        ),
        Tool(
            "make_home_wallpaper", "Saves a background and shows it. With the name of one that you made before, it replaces it.",
            """"name":{"type":"string","description":"One or two words in the person's language"},"code":{"type":"string","description":"AGSL"}""", run = ::make,
        ),
        Tool(
            "choose_home_wallpaper", "Shows one of the backgrounds there are, or changes how strong it is.",
            """"name":{"type":"string","description":"Empty for the plain one"},"strength":{"type":"number","description":"From 0.2, almost plain, to 1"}""",
            setOf("name", "strength"), run = ::choose,
        ),
        Tool("remove_home_wallpaper", "Deletes a background that you made.", """"name":{"type":"string"}""") { remove(it.getString("name")) },
    )

    private fun read(): Outcome {
        val chosen = wallpapers.chosen
        val answer = JSONObject().put("phrases", JSONArray(phrases())).put("phrase_size", settings.phraseSize)
        if (Wallpapers.IS_POSSIBLE) {
            answer.put("backgrounds", JSONArray(wallpapers.all.map { it.nameIn(context) })).put("made_by_you", JSONArray(wallpapers.own.map { it.name }))
                .put("showing", chosen?.nameIn(context) ?: "the plain one").put("strength", wallpapers.strength.toString()).put("code", chosen?.code)
                .put("how_to_write_one", Wallpapers.GUIDE.trim())
        } else {
            answer.put("backgrounds", OLD)
        }
        return done(answer.toString(), context.getString(R.string.tool_home_looked))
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
        val name = input.getString("name").trim().take(30)
        if (name.isEmpty()) return failure("the name is empty")
        if (find(name)?.title.let { it != null && it != 0 }) return failure("$name is one of those of the app. Use another name.")
        val code = input.getString("code").trim().removePrefix("```agsl").removePrefix("```glsl").removePrefix("```").removeSuffix("```").trim()
        if (code.length > LONGEST) return failure("the code is too long. Make it simpler.")
        try {
            Wallpapers.compile(code)
        } catch (error: IllegalArgumentException) {
            return failure("the code doesn't compile, and nothing changed. The line numbers count ${Wallpapers.LINES_BEFORE} lines before yours. ${error.message?.take(1_500)}")
        }
        val one = Wallpaper(find(name)?.name ?: name, code)
        wallpapers.add(one)
        wallpapers.chosen = one
        return done("Done. It shows now on the home screen. You can't see it, so ask the person how it looks.", context.getString(R.string.tool_home_made, one.name))
    }

    private fun choose(input: JSONObject): Outcome {
        if (!Wallpapers.IS_POSSIBLE) return failure(OLD)
        if (!input.isNull("name")) {
            val name = input.getString("name").trim()
            val one = find(name)
            if (one == null && name.isNotEmpty()) return failure("there is no background called $name. They are: ${wallpapers.all.map { it.nameIn(context) }}")
            wallpapers.chosen = one
        } else if (input.isNull("strength")) {
            return failure("say a name or a strength")
        }
        if (!input.isNull("strength")) wallpapers.strength = input.getDouble("strength").toFloat().coerceIn(0.2f, 1f)
        val shown = wallpapers.chosen?.nameIn(context) ?: context.getString(R.string.wallpaper_plain)
        return done("Done. It shows $shown.", context.getString(R.string.tool_home_chosen, shown))
    }

    private fun remove(name: String): Outcome {
        val one = wallpapers.own.find { it.name.equals(name.trim(), ignoreCase = true) } ?: return failure("you didn't make any called $name. You made: ${wallpapers.own.map { it.name }}")
        wallpapers.remove(one.name)
        return done("Done", context.getString(R.string.tool_home_removed, one.name))
    }

    private fun phrases() = settings.phrases.lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun find(name: String) = wallpapers.all.find { it.nameIn(context).equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }

    override fun state() = wallpapers.own.associate { OWN + it.name to it.code } + mapOf(
        PHRASES to settings.phrases, SIZE to settings.phraseSize.toString(), STRENGTH to wallpapers.strength.toString(), CHOSEN to wallpapers.chosen?.name.orEmpty(),
    )

    override fun putBack(values: Map<String, String?>): Boolean {
        for ((name, value) in values) if (name.startsWith(OWN)) {
            val own = name.removePrefix(OWN)
            if (value == null) wallpapers.remove(own) else wallpapers.add(Wallpaper(own, value))
        }
        values[PHRASES]?.let { settings.phrases = it }
        values[SIZE]?.let { settings.phraseSize = it.toInt() }
        values[STRENGTH]?.let { wallpapers.strength = it.toFloat() }
        values[CHOSEN]?.let { name -> wallpapers.chosen = wallpapers.all.find { it.name == name } }
        return true
    }

    private companion object {
        const val OLD = "the living backgrounds need Android 13 or newer, and this phone has an older one"
        const val LONGEST = 8_000
        const val OWN = "own:"
        const val PHRASES = "phrases"
        const val SIZE = "size"
        const val STRENGTH = "strength"
        const val CHOSEN = "chosen"
    }
}
