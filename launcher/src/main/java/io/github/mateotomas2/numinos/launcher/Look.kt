package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import androidx.core.content.edit
import org.json.JSONObject

/** A kind of letter. [file] has every weight from [lightest] to [boldest], and [family] some of them. */
enum class Letter(val title: String, val file: Int, val family: Int, val style: Int, val lightest: Int, val boldest: Int) {
    NUNITO("Nunito", R.font.nunito_variable, R.font.nunito, R.style.Letter_Nunito, 200, 900),
    OUTFIT("Outfit", R.font.outfit_variable, R.font.outfit, R.style.Letter_Outfit, 100, 900),
    COMFORTAA("Comfortaa", R.font.comfortaa_variable, R.font.comfortaa, R.style.Letter_Comfortaa, 300, 700),
    SPACE_GROTESK("Space Grotesk", R.font.space_grotesk_variable, R.font.space_grotesk, R.style.Letter_SpaceGrotesk, 300, 700),
    JETBRAINS_MONO("JetBrains Mono", R.font.jetbrains_mono_variable, R.font.jetbrains_mono, R.style.Letter_JetBrainsMono, 100, 800),
    CORMORANT("Cormorant", R.font.cormorant_variable, R.font.cormorant, R.style.Letter_Cormorant, 300, 700),
    LORA("Lora", R.font.lora_variable, R.font.lora, R.style.Letter_Lora, 400, 700),
    CAVEAT("Caveat", R.font.caveat_variable, R.font.caveat, R.style.Letter_Caveat, 400, 700);

    /** Drawn with exactly that weight. What it doesn't have comes from Android's. */
    fun at(weight: Int, resources: Resources): Typeface {
        val font = Font.Builder(resources, file).setFontVariationSettings("'wght' ${weight.coerceIn(lightest, boldest)}").build()
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setSystemFallback("sans-serif").build()
    }
}

/** The letters, the room between things and the glass. */
class Look(context: Context) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val resources = context.resources

    /** The AI knows each one by its [word]. */
    enum class Amount(val word: String, val title: Int, val least: Int, val most: Int, val usual: Int) {
        CLOCK_SIZE("clock_size", R.string.clock_size, 40, 160, 80),
        CLOCK_WEIGHT("clock_thickness", R.string.clock_weight, 100, 900, 300),

        /** How low it is, in percent of the room that it has. */
        CLOCK_HEIGHT("clock_height", R.string.clock_height, 0, 100, 75),
        CLOCK_GAP("clock_gap", R.string.clock_gap, 0, 40, 10),
        ROWS("app_height", R.string.space_rows, 32, 72, 44),
        MARGINS("side_margins", R.string.space_margins, 12, 64, 32),

        /** In hundredths of the size of the letter. */
        LETTERS("letter_spacing", R.string.space_letters, 0, 20, 0),
        FROST("panel_frost", R.string.glass_frost, 0, 100, 10),
        ROUND("panel_corners", R.string.glass_round, 0, 40, 24),
    }

    operator fun get(amount: Amount) = prefs.getInt("look_${amount.name}", amount.usual).coerceIn(amount.least, amount.most)

    operator fun set(amount: Amount, value: Int) = prefs.edit { putInt("look_${amount.name}", value) }

    var clockLetter: Letter
        get() = letter("clock_letter")
        set(value) = prefs.edit { putString("clock_letter", value.name) }

    /** Of everything but the clock. */
    var letter: Letter
        get() = letter("letter")
        set(value) = prefs.edit { putString("letter", value.name) }

    /** One of [WEIGHTS]. */
    var weight: Int
        get() = prefs.getInt("letter_weight", 300)
        set(value) = prefs.edit { putInt("letter_weight", value) }

    /** The panels of [Panels], wherever you want them. */
    var isPanelOnApps: Boolean
        get() = prefs.getBoolean("glass_apps", true)
        set(value) = prefs.edit { putBoolean("glass_apps", value) }

    var isPanelOnButtons: Boolean
        get() = prefs.getBoolean("glass_buttons", isPanelOnApps)
        set(value) = prefs.edit { putBoolean("glass_buttons", value) }

    /** One for each app, instead of one for all. */
    var isPanelSplit: Boolean
        get() = prefs.getBoolean("panel_split", false)
        set(value) = prefs.edit { putBoolean("panel_split", value) }

    var hasPanelBorder: Boolean
        get() = prefs.getBoolean("panel_border", true)
        set(value) = prefs.edit { putBoolean("panel_border", value) }

    var isPanelOnClock: Boolean
        get() = prefs.getBoolean("glass_clock", false)
        set(value) = prefs.edit {
            putBoolean("glass_clock", value)
            if (value) putBoolean("glass_numbers", false)
        }

    /** The numbers themselves, instead of a pane behind them. */
    var areNumbersGlass: Boolean
        get() = prefs.getBoolean("glass_numbers", false)
        set(value) = prefs.edit {
            putBoolean("glass_numbers", value)
            if (value) putBoolean("glass_clock", false)
        }

    /** What the AI has put somewhere else. */
    var places: Spots
        get() = prefs.getString("places", null)?.let { runCatching { Spots.of(JSONObject(it)) }.getOrNull() } ?: Spots.NONE
        set(value) = prefs.edit { if (value.isEmpty) remove("places") else putString("places", value.toString()) }

    /** As they came. */
    fun reset(vararg amounts: Amount) = prefs.edit { amounts.forEach { remove("look_${it.name}") } }

    fun resetLetters() {
        reset(Amount.CLOCK_SIZE, Amount.CLOCK_WEIGHT)
        prefs.edit { listOf("clock_letter", "letter", "letter_weight", LetterSize.KEY).forEach(::remove) }
    }

    /** All of it, except the size of the letters, which is for your eyes and not for the looks. */
    fun values(): Map<String, String> = Amount.entries.associate { "look_${it.name}" to "${this[it]}" } + mapOf(
        "clock_letter" to clockLetter.name, "letter" to letter.name, "letter_weight" to "$weight", "glass_apps" to "$isPanelOnApps", "glass_clock" to "$isPanelOnClock",
        "glass_numbers" to "$areNumbersGlass", "glass_buttons" to "$isPanelOnButtons", "panel_split" to "$isPanelSplit", "panel_border" to "$hasPanelBorder", "places" to prefs.getString("places", "")!!,
    )

    /** Those of [values] that are null, or make no sense, go back to how they came. */
    fun put(values: Map<String, String?>) = prefs.edit {
        for ((key, value) in values) {
            val amount = Amount.entries.find { "look_${it.name}" == key }
            when {
                amount != null -> value?.toIntOrNull()?.let { putInt(key, it.coerceIn(amount.least, amount.most)) } ?: remove(key)
                key == "letter_weight" -> value?.toIntOrNull()?.takeIf { it in WEIGHTS }?.let { putInt(key, it) } ?: remove(key)
                key == "clock_letter" || key == "letter" -> if (Letter.entries.any { it.name == value }) putString(key, value) else remove(key)
                key == "places" -> if (value.isNullOrEmpty()) remove(key) else putString(key, value)
                key in SWITCHES -> value?.toBooleanStrictOrNull()?.let { putBoolean(key, it) } ?: remove(key)
            }
        }
    }

    /** Changes when a screen has to be made again for them. */
    val letters get() = "$letter $weight ${prefs.getFloat(LetterSize.KEY, 1f)}"

    val clockTypeface get() = clockLetter.at(this[Amount.CLOCK_WEIGHT], resources)

    val typeface: Typeface get() = Typeface.create(resources.getFont(letter.family), weight, false)

    fun dress(theme: Resources.Theme) {
        theme.applyStyle(letter.style, true)
        theme.applyStyle(WEIGHTS.getValue(weight), true)
    }

    private fun letter(key: String) = prefs.getString(key, null).let { name -> Letter.entries.find { it.name == name } } ?: Letter.NUNITO

    companion object {
        private val SWITCHES = setOf("glass_apps", "glass_clock", "glass_numbers", "glass_buttons", "panel_split", "panel_border")
        val WEIGHTS = mapOf(300 to R.style.Weight_Light, 400 to R.style.Weight_Normal, 500 to R.style.Weight_Medium)
    }
}
