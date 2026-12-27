package io.github.mateotomas2.numinos.launcher

import org.json.JSONArray
import org.json.JSONObject

/** [efforts] is how hard the model can think, hardest first. Empty when it can't be chosen. Prices are dollars per million tokens. */
data class Model(
    val id: String,
    val name: String,
    val inPrice: Double,
    val outPrice: Double,
    val efforts: List<String>,
    val defaultEffort: String?,
    val isPrivate: Boolean,
) {
    val isFree get() = inPrice == 0.0 && outPrice == 0.0

    /** Without the company, as in "Claude Haiku 5.5". */
    val shortName get() = name.substringAfter(": ")

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("in", inPrice).put("out", outPrice)
        .put("efforts", JSONArray(efforts)).put("effort", defaultEffort).put("private", isPrivate)

    companion object {
        /** Used until you choose one: fast, cheap and good with tools and languages. */
        val DEFAULT = Model(
            "anthropic/claude-haiku-5.5", "Anthropic: Claude Haiku 5.5", 0.1, 0.5,
            listOf("max", "xhigh", "high", "medium", "low", "none"), "medium", true,
        )

        private val FAMILIES = listOf(
            Regex("anthropic/claude-haiku-[\\d.]+"),
            Regex("anthropic/claude-sonnet-[\\d.]+"),
            Regex("openai/gpt-[\\d.]+-luna"),
            Regex("google/gemini-[\\d.]+-flash"),
        )

        /** The newest of a few well-known families, so the short list stays current by itself. [all] is newest first. */
        fun recommended(all: List<Model>) = FAMILIES.mapNotNull { family -> all.find { family.matches(it.id) } }

        fun fromJson(json: JSONObject) = Model(
            json.getString("id"), json.getString("name"), json.getDouble("in"), json.getDouble("out"),
            json.getJSONArray("efforts").strings(), json.text("effort").ifEmpty { null }, json.getBoolean("private"),
        )

        fun fromCatalog(json: JSONObject, isPrivate: Boolean): Model {
            val pricing = json.getJSONObject("pricing")
            val reasoning = json.optJSONObject("reasoning")
            return Model(
                json.getString("id"), json.getString("name"),
                pricing.optDouble("prompt", 0.0) * 1_000_000, pricing.optDouble("completion", 0.0) * 1_000_000,
                reasoning?.optJSONArray("supported_efforts")?.strings().orEmpty(),
                reasoning?.text("default_effort")?.ifEmpty { null }, isPrivate,
            )
        }

        private fun JSONArray.strings() = List(length()) { getString(it) }
    }
}
