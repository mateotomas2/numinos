package io.github.mateotomas2.numinos.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** What there was until 0.33.0, when the background, the letters, the spaces and the panels were chosen apart, as styles. It is only read once. */
class OldLook(private val context: Context) {
    private val backgrounds = context.getSharedPreferences("wallpaper", Context.MODE_PRIVATE)
    private val look = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val saved = JSONObject(context.getSharedPreferences("styles", Context.MODE_PRIVATE).getString("own", "{}")!!)
    private val own = JSONArray(backgrounds.getString("own", "[]")).objects()
    private val values = JSONObject(backgrounds.getString("values", "{}")!!)
    private val shown = backgrounds.getString("chosen", null)
    private val now = look.all.filterKeys { it in LETTERS || it.startsWith("look_") }.mapValues { "${it.value}" }
    private val mine = context.getString(R.string.style_mine)

    /** The one that shows, if anything was changed. */
    val chosen = mine.takeIf { shown != null || now.isNotEmpty() }

    val styles: List<Style> = buildList {
        // One that can't be read is no reason to be left without home screen.
        fun put(name: String, background: String?, values: JSONObject?, letters: Map<String, String>) {
            val free = if (OurStyles.ALL.any { it.name == name }) "$name 2" else name // Or those of the app would hide it.
            if (none { it.name == free }) runCatching { make(free, background, values, letters) }.getOrNull()?.let(::add)
        }
        if (chosen != null) put(mine, shown, null, now)
        for (name in saved.keys()) {
            val style = runCatching { JSONObject(saved.getString(name)) }.getOrNull() ?: continue
            put(name, style.optString("wallpaper"), style.optJSONObject("values"), style.keys().asSequence().associateWith { style.optString(it) })
        }
        for (one in own) if (one.getString("name") != shown) put(one.getString("name"), one.getString("name"), null, now)
    }

    /** With the controls as they were left. */
    private fun make(name: String, background: String?, values: JSONObject?, letters: Map<String, String>): Style {
        val old = (own + OURS).find { it.getString("name") == background }
        val moved = values ?: this.values.optJSONObject(background.orEmpty()) ?: JSONObject()
        val controls = Control.listOf(old?.optJSONArray("controls") ?: JSONArray()).map {
            JSONObject("${it.toJson()}").put("value", it.say(moved.optDouble(it.key, it.usual)))
        }
        fun number(key: String, usual: Int) = letters["look_$key"]?.toIntOrNull() ?: usual
        fun letter(key: String) = Letter.entries.find { it.name == letters[key] } ?: Letter.NUNITO
        val screen = context.resources.displayMetrics
        val wide = screen.widthPixels / screen.density
        val high = screen.heightPixels / screen.density
        val size = number("CLOCK_SIZE", 80)
        val apps = HomeSettings(look).run { if (shown == HomeSettings.Shown.NONE) 0 else count } * number("ROWS", 44)
        val free = (high - apps - size - 180).coerceAtLeast(0f) // What the clock could go down.
        val clock = JSONObject().put("letter", letter("clock_letter").title).put("thickness", number("CLOCK_WEIGHT", 300)).put("size", (size / wide * 100).toInt())
            .put("y", ((60 + size * 0.4f + free * number("CLOCK_HEIGHT", 75) / 100) / high * 100).toInt())
        return Style.of(
            JSONObject().put("name", name).put("code", old?.getString("code").orEmpty()).put("controls", JSONArray(controls)).put("clock", clock)
                .put("letter", letter("letter").title).put("thickness", letters["letter_weight"]?.toIntOrNull() ?: 300),
        )
    }

    private val OURS get() = JSONArray(context.resources.openRawResource(R.raw.before).bufferedReader().use { it.readText() }).objects()

    private companion object {
        val LETTERS = setOf("clock_letter", "letter", "letter_weight")
    }
}
