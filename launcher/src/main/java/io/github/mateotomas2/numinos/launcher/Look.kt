package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import androidx.core.content.edit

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

    enum class Amount(val title: Int, val least: Int, val most: Int, val usual: Int) {
        CLOCK_SIZE(R.string.clock_size, 40, 160, 80),
        CLOCK_WEIGHT(R.string.clock_weight, 100, 900, 300),

        /** How low it is, in percent of the room that it has. */
        CLOCK_HEIGHT(R.string.clock_height, 0, 100, 75),
        CLOCK_GAP(R.string.clock_gap, 0, 40, 10),
        ROWS(R.string.space_rows, 32, 72, 44),
        MARGINS(R.string.space_margins, 12, 64, 32),

        /** In hundredths of the size of the letter. */
        LETTERS(R.string.space_letters, 0, 20, 0),
        BLUR(R.string.glass_blur, 0, 100, 50),
        ROUND(R.string.glass_round, 0, 40, 24),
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

    var isGlassOnApps: Boolean
        get() = prefs.getBoolean("glass_apps", true)
        set(value) = prefs.edit { putBoolean("glass_apps", value) }

    var isGlassOnClock: Boolean
        get() = prefs.getBoolean("glass_clock", false)
        set(value) = prefs.edit { putBoolean("glass_clock", value) }

    /** As they came. */
    fun reset(vararg amounts: Amount) = prefs.edit { amounts.forEach { remove("look_${it.name}") } }

    fun resetLetters() {
        reset(Amount.CLOCK_SIZE, Amount.CLOCK_WEIGHT)
        prefs.edit { listOf("clock_letter", "letter", "letter_weight", LetterSize.KEY).forEach(::remove) }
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
        val WEIGHTS = mapOf(300 to R.style.Weight_Light, 400 to R.style.Weight_Normal, 500 to R.style.Weight_Medium)
    }
}
