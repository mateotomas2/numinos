package io.github.mateotomas2.numinos.launcher

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject

/** How the whole home screen looks, under a name: its background with its controls, the letters, the spaces and the panels. Main thread only. */
class HomeStyles(private val context: Context) {
    private val prefs = context.getSharedPreferences("styles", Context.MODE_PRIVATE)
    private val look = Look(context)
    private val wallpapers = Wallpapers(context)
    private val panels = Panels(context)

    /** Yours, in the order in which you saved them. */
    val own: Map<String, String> get() = JSONObject(prefs.getString("own", "{}")!!).let { all -> all.keys().asSequence().associateWith(all::getString) }

    /** Those of NuminOS, by their names here. */
    val ours: Map<String, String> get() = OURS.entries.associate { (name, style) -> context.getString(name) to style }

    /** What there was before the last one that you chose. */
    val previous: String? get() = prefs.getString("previous", null)

    /** As it is now. */
    fun current(): String {
        val chosen = wallpapers.chosen
        val all = JSONObject().put(WALLPAPER, chosen?.name.orEmpty())
        if (chosen != null) all.put(VALUES, wallpapers.valuesOf(chosen.name))
        val panel = panels.current
        all.put(PANEL, panel.name).put(PANEL_VALUES, panels.valuesOf(panel.name))
        look.values().forEach { (key, value) -> all.put(key, value) }
        return all.toString()
    }

    fun save(name: String, style: String = current()) = write(own + (name to style))

    fun remove(name: String) = write(own - name)

    private fun write(all: Map<String, String>) = prefs.edit { putString("own", JSONObject(all).toString()) }

    /** What the style doesn't say goes back to how it came. A background that you have deleted since is left plain. */
    fun use(style: String) {
        val before = current()
        prefs.edit { putString("previous", before) }
        val all = JSONObject(style)
        val name = all.optString(WALLPAPER)
        wallpapers.chosen = wallpapers.all.find { it.name == name }
        if (wallpapers.chosen != null) wallpapers.setValues(name, all.optJSONObject(VALUES) ?: JSONObject())
        panels.chosen = panels.all.find { it.name == all.optString(PANEL) }
        panels.setValues(panels.current.name, all.optJSONObject(PANEL_VALUES) ?: JSONObject())
        look.put(look.values().mapValues { (key, _) -> if (all.has(key)) all.getString(key) else null })
    }

    private companion object {
        const val WALLPAPER = "wallpaper"
        const val VALUES = "values"
        const val PANEL = "panel"
        const val PANEL_VALUES = "panel_values"

        val OURS = mapOf(
            R.string.style_first to "{}",
            R.string.wallpaper_stars to """{"wallpaper":"stars","glass_apps":"false","glass_buttons":"false","clock_letter":"OUTFIT","letter":"OUTFIT","letter_weight":"300","look_CLOCK_SIZE":"88","look_CLOCK_WEIGHT":"150","look_LETTERS":"3",""" +
                """"places":"{\"clock\":{\"x\":50,\"y\":21},\"apps\":[{\"x\":36,\"y\":46,\"width\":56},{\"x\":66,\"y\":55,\"width\":56},{\"x\":35,\"y\":64,\"width\":56},{\"x\":68,\"y\":73,\"width\":56},{\"x\":40,\"y\":82,\"width\":56}]}"}""",
            R.string.style_paper to """{"wallpaper":"fog","values":{"tint":-3164510},"panel":"paper","clock_letter":"CORMORANT","letter":"LORA","letter_weight":"400","look_CLOCK_SIZE":"104","look_CLOCK_WEIGHT":"300","look_ROUND":"12"}""",
            R.string.style_night to """{"wallpaper":"moon","clock_letter":"OUTFIT","letter":"OUTFIT","letter_weight":"300","look_CLOCK_SIZE":"96","look_CLOCK_WEIGHT":"150","look_CLOCK_HEIGHT":"82","look_LETTERS":"4"}""",
            R.string.style_ocean to """{"wallpaper":"water","clock_letter":"COMFORTAA","letter":"NUNITO","look_CLOCK_SIZE":"92","look_CLOCK_WEIGHT":"300","look_CLOCK_HEIGHT":"30","look_ROUND":"36"}""",
            R.string.style_machine to """{"wallpaper":"","clock_letter":"JETBRAINS_MONO","letter":"SPACE_GROTESK","letter_weight":"400","look_CLOCK_SIZE":"72","look_CLOCK_WEIGHT":"200","look_ROWS":"38","look_CLOCK_HEIGHT":"60"}""",
        )
    }
}
