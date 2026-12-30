package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily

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
    fun at(weight: Int, resources: Resources): Typeface = made.getOrPut(this to weight) {
        val font = Font.Builder(resources, file).setFontVariationSettings("'wght' ${weight.coerceIn(lightest, boldest)}").build()
        Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setSystemFallback("sans-serif").build()
    }

    private companion object {
        val made = HashMap<Pair<Letter, Int>, Typeface>()
    }
}

/** The dark of the whole app in the dark theme, which goes with the scene of the style. */
enum class Tint(val style: Int) { WARM(R.style.Tint), BLUE(R.style.Tint_Blue), GREEN(R.style.Tint_Green), VIOLET(R.style.Tint_Violet), GREY(R.style.Tint_Grey) }

/** One of the colors that change with it, such as R.attr.paper. */
fun Context.tinted(attribute: Int): Int = obtainStyledAttributes(intArrayOf(attribute)).run { getColor(0, 0).also { recycle() } }

/** The letters and the tint of the style that shows, for the whole app. */
class Look(private val context: Context) {
    private val style = Styles(context).current

    val letter get() = style.letter

    val weight get() = style.weight

    /** Changes when a screen has to be made again. */
    val letters get() = "$letter $weight ${style.tint} ${LetterSize.of(context)}"

    /** The same for the home screen, which can be always dark. */
    val home get() = "$letters ${style.isDark}"

    val typeface: Typeface get() = Typeface.create(context.resources.getFont(letter.family), weight, false)

    fun dress(theme: Resources.Theme) {
        theme.applyStyle(letter.style, true)
        theme.applyStyle(Style.WEIGHTS.getValue(weight), true)
        theme.applyStyle(style.tint.style, true)
    }

    companion object {
        /** For the attachBaseContext of the home screen. */
        fun wrap(base: Context): Context {
            val sized = LetterSize.wrap(base)
            if (!Styles(base).current.isDark || base.resources.configuration.isNight()) return sized
            val now = sized.resources.configuration
            return sized.createConfigurationContext(Configuration(now).apply { uiMode = now.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES })
        }
    }
}

fun Configuration.isNight() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
