package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/** Something of a background that you can change: a number from [least] to [most], or a color. [key] is its name in the code. [title] is only for those of NuminOS. */
class Control(val key: String, private val label: String, val usual: Double, val least: Double = 0.0, val most: Double = 1.0, val isColor: Boolean = false, private val title: Int = 0) {

    constructor(key: String, title: Int, usual: Double, least: Double, most: Double) : this(key, "", usual, least, most, title = title)

    constructor(key: String, title: Int, color: Long) : this(key, "", color.toInt().toDouble(), isColor = true, title = title)

    /** For the start of the code. */
    val declaration get() = if (isColor) "layout(color) uniform half4 $key;\n" else "uniform float $key;\n"

    fun nameIn(context: Context): String = if (title == 0) label else context.getString(title)

    /** The same in words, for the model. */
    fun say(value: Double): Any = if (isColor) hex(value.toInt()) else value

    /** What the model says, or null if it makes no sense. */
    fun hear(value: Any?): Double? = when {
        isColor -> (value as? String)?.let(::colorOf)?.toDouble()
        else -> (value as? Number ?: (value as? String)?.toDoubleOrNull())?.toDouble()?.takeIf { it.isFinite() }?.coerceIn(least, most)
    }

    fun toJson(): JSONObject = JSONObject().put("key", key).put("label", label).put("value", say(usual)).apply { if (!isColor) put("min", least).put("max", most) }

    companion object {
        private const val MOST = 8
        private val KEY = Regex("[a-z][A-Za-z0-9]{1,20}")

        private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)

        private fun colorOf(text: String) = if (Regex("#[0-9a-fA-F]{6}").matches(text.trim())) Color.parseColor(text.trim()) else null

        /** Fails with an [IllegalArgumentException] that tells the model what is wrong. */
        fun listOf(json: JSONArray): List<Control> {
            require(json.length() <= MOST) { "there can be $MOST controls at most" }
            val all = json.objects().map { one ->
                val key = one.optString("key")
                require(KEY.matches(key)) { "the key \"$key\" of a control has to be a short name in letters and numbers that starts with a small letter" }
                val label = one.optString("label").trim().take(30).ifEmpty { key }
                val value = one.opt("value")
                if (value is String && value.trim().startsWith("#")) {
                    val color = requireNotNull(colorOf(value)) { "the color of $key has to be like #2A6F7F" }
                    Control(key, label, color.toDouble(), isColor = true)
                } else {
                    val least = one.optDouble("min", 0.0)
                    val most = one.optDouble("max", 1.0)
                    require(least < most) { "the min of $key has to be less than its max" }
                    Control(key, label, one.optDouble("value", (least + most) / 2).coerceIn(least, most), least, most)
                }
            }
            require(all.map { it.key }.distinct().size == all.size) { "two controls have the same key" }
            return all
        }
    }
}
