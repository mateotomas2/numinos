package io.github.mateotomas2.numinos.launcher

import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject

/** A model in OpenRouter's catalog, with what you need to know to choose it and to ask it for something. */
@Serializable
data class Model(
    val id: String,
    val name: String,
    val kind: Kind,
    val createdAt: Long = 0,
    /** Some provider promises not to keep what you send. */
    val isPrivate: Boolean = false,
    /** Dollars per million tokens. Null when it depends on the request. */
    val inPrice: Double? = null,
    val outPrice: Double? = null,
    /** About how many dollars an image costs. */
    val imagePrice: Double? = null,
    /** About how many dollars a second of video costs, by resolution. */
    val secondPrices: Map<String, Double> = emptyMap(),
    /** What it accepts besides words: "image", "video". */
    val inputs: Set<String> = emptySet(),
    val maxPhotos: Int = Int.MAX_VALUE,
    val needsPhoto: Boolean = false,
    val canUseTools: Boolean = false,
    /** How hard it can think, hardest first. Empty when it can't be chosen. */
    val efforts: List<String> = emptyList(),
    val defaultEffort: String? = null,
    val thinks: Boolean = false,
    val context: Int = 0,
    /** Artificial Analysis' index. */
    val intelligence: Int? = null,
    val shapes: List<String> = emptyList(),
    val resolutions: List<String> = emptyList(),
    val seconds: List<Int> = emptyList(),
    val hasSound: Boolean = false,
    /** Which photos a video can start or end with: "first_frame", "last_frame". */
    val frames: List<String> = emptyList(),
) {
    enum class Kind { TEXT, IMAGE, VIDEO }

    /** Without the company, as in "Claude Haiku 5.5". */
    val shortName get() = name.substringAfter(": ")

    /** Good enough not to spend much, unless you choose another. */
    val usualResolution get() = if (kind == Kind.VIDEO) resolutions.find { it == "720p" } ?: resolutions.firstOrNull() else null
    val usualSeconds get() = seconds.filter { it >= 5 }.minOrNull() ?: seconds.maxOrNull()

    /** To compare models of the same kind. People send about three times more text than they get back. */
    val price: Double? get() = when (kind) {
        Kind.TEXT -> if (inPrice == null || outPrice == null) null else (3 * inPrice + outPrice) / 4
        Kind.IMAGE -> imagePrice
        Kind.VIDEO -> secondPrices[usualResolution.orEmpty()]
    }
    val isFree get() = price == 0.0

    companion object {
        /** Used until you choose one: fast, cheap and good with tools and languages. */
        val DEFAULT = Model(
            "anthropic/claude-haiku-5.5", "Anthropic: Claude Haiku 5.5", Kind.TEXT, isPrivate = true, inPrice = 0.1, outPrice = 0.5,
            inputs = setOf("image"), canUseTools = true, thinks = true,
            efforts = listOf("max", "xhigh", "high", "medium", "low", "none"), defaultEffort = "medium",
        )

        private val FAMILIES = listOf(
            "anthropic/claude-haiku-[\\d.]+", "anthropic/claude-sonnet-[\\d.]+", "openai/gpt-[\\d.]+-luna", "google/gemini-[\\d.]+-flash",
            "google/gemini-nano-banana-[\\d.]+", "openai/gpt-image-[\\d.]+(-flare)?", "bytedance-seed/seedream-[\\d-]+-flash", "black-forest-labs/flux-[\\d-]+-image",
            "google/veo-[\\d.]+-lite", "bytedance/seedance-[\\d.]+-flash", "x-ai/grok-imagine-video-[\\d.]+-lite", "alibaba/happywan",
        ).map(::Regex)

        /** The newest of a few well-known families, so the short list stays current by itself. */
        fun recommended(all: List<Model>, kind: Kind) =
            FAMILIES.mapNotNull { family -> all.filter { it.kind == kind && family.matches(it.id) }.maxByOrNull { it.createdAt } }

        /** An image priced by the image is listed as if it always took this many tokens. */
        private const val TOKENS_OF_PRICED_IMAGE = 4175

        /** What Google's models use for a usual image. The rest are similar enough for "about". */
        private const val TOKENS_OF_IMAGE = 1290

        fun text(json: JSONObject, isPrivate: Boolean): Model {
            val pricing = json.getJSONObject("pricing")
            val reasoning = json.optJSONObject("reasoning")
            fun price(name: String) = pricing.optDouble(name, 0.0).takeIf { it >= 0 }?.times(1_000_000)
            return Model(
                json.getString("id"), json.getString("name"), Kind.TEXT, json.optLong("created"), isPrivate,
                inPrice = price("prompt"), outPrice = price("completion"),
                inputs = json.getJSONObject("architecture").getJSONArray("input_modalities").strings().toSet() intersect setOf("image", "video"),
                canUseTools = "tools" in json.optJSONArray("supported_parameters").strings(),
                efforts = reasoning?.optJSONArray("supported_efforts").strings(),
                defaultEffort = reasoning?.text("default_effort")?.ifEmpty { null },
                thinks = reasoning != null,
                context = json.optInt("context_length"),
                intelligence = json.optJSONObject("benchmarks")?.optJSONObject("artificial_analysis")?.optInt("intelligence_index")?.takeIf { it > 0 },
            )
        }

        /** Null for the ones that only draw vector files, which Android can't show. */
        fun image(json: JSONObject, pricing: JSONObject?, isPrivate: Boolean): Model? {
            val options = json.getJSONObject("supported_parameters")
            fun values(name: String) = options.optJSONObject(name)?.optJSONArray("values").strings()
            if (values("output_format") == listOf("svg")) return null
            val photos = options.optJSONObject("input_references")
            val tokenPrice = pricing?.optDouble("image_output", -1.0)?.takeIf { it >= 0 }
            val isPricedByImage = pricing?.optDouble("prompt", 0.0) == 0.0
            return Model(
                json.getString("id"), json.getString("name"), Kind.IMAGE, json.optLong("created"), isPrivate,
                imagePrice = tokenPrice?.times(if (isPricedByImage) TOKENS_OF_PRICED_IMAGE else TOKENS_OF_IMAGE),
                inputs = if (photos != null) setOf("image") else emptySet(),
                maxPhotos = photos?.optInt("max", 1) ?: 0,
                needsPhoto = (photos?.optInt("min") ?: 0) > 0,
                shapes = values("aspect_ratio") - "auto",
                resolutions = values("resolution"),
            )
        }

        /** Null for the ones that need a video or a voice to work on, because they only take them from a public web address. */
        fun video(json: JSONObject, isPrivate: Boolean): Model? {
            val needed = json.optJSONArray("required_input_modalities").strings()
            if ("video" in needed || "audio" in needed) return null
            val resolutions = json.optJSONArray("supported_resolutions").strings()
            val frames = json.optJSONArray("supported_frame_images").strings()
            val hasSound = json.optBoolean("generate_audio")
            val rates = json.optJSONObject("pricing_skus") ?: JSONObject()
            val takesPhotos = json.optJSONArray("input_modalities")?.objects().orEmpty().any { it.text("type") == "image" }
            return Model(
                json.getString("id"), json.getString("name"), Kind.VIDEO, json.optLong("created"), isPrivate,
                secondPrices = resolutions.ifEmpty { listOf("") }
                    .mapNotNull { size -> secondPrice(rates, size.lowercase(), hasSound)?.let { size to it } }.toMap(),
                inputs = if (takesPhotos || frames.isNotEmpty()) setOf("image") else emptySet(),
                maxPhotos = frames.size.coerceAtLeast(1),
                needsPhoto = "image" in needed,
                shapes = json.optJSONArray("supported_aspect_ratios").strings(),
                resolutions = resolutions,
                seconds = json.optJSONArray("supported_durations")?.let { all -> List(all.length()) { all.getInt(it) } }.orEmpty().filter { it > 0 },
                hasSound = hasSound,
                frames = frames,
            )
        }

        /** Each company names its rates in its own way. Null when none is known, rather than a wrong guess. */
        private fun secondPrice(rates: JSONObject, size: String, hasSound: Boolean): Double? {
            val perSecond = listOfNotNull(
                "duration_seconds_with_audio".takeIf { hasSound }, "duration_seconds", "duration_seconds_without_audio", "video_output_seconds",
                "cents_per_video_output_second", "cents_per_second_output", "cents_per_second_output_high",
            )
            val name = perSecond.map { "${it}_$size" }.find(rates::has) ?: perSecond.find(rates::has)
            if (name != null) return rates.getString(name).toDouble() / if (name.startsWith("cents")) 100 else 1
            val token = listOf("video_tokens_$size", "video_tokens").find(rates::has) ?: return null
            val height = when (size) { "4k" -> 2160; "2k" -> 1440; else -> size.removeSuffix("p").toIntOrNull() ?: return null }
            return rates.getString(token).toDouble() * height * height * 16 / 9 * 24 / 1024 // 24 images per second, 1024 pixels per token.
        }

        private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }
    }
}

/** What a model has to have to stay in the list. */
enum class Need(val isMet: (Model) -> Boolean) {
    FREE({ it.isFree }),
    PHOTOS({ "image" in it.inputs }),
    VIDEOS({ "video" in it.inputs }),
    TOOLS({ it.canUseTools }),
    THINKS({ it.thinks }),
    SOUND({ it.hasSound }),
    PRIVATE({ it.isPrivate });

    fun isFor(kind: Model.Kind) = when (this) {
        FREE, PHOTOS, PRIVATE -> true
        VIDEOS, TOOLS, THINKS -> kind == Model.Kind.TEXT
        SOUND -> kind == Model.Kind.VIDEO
    }
}

enum class Order {
    NEWEST, CHEAPEST, DEAREST, SMARTEST, LONGEST;

    fun isFor(kind: Model.Kind) = kind == Model.Kind.TEXT || this < SMARTEST
}

/** Models without the fact you order by go last, in either direction. */
fun List<Model>.matching(kind: Model.Kind, words: String, needs: Set<Need>, order: Order): List<Model> {
    val wanted = words.lowercase().split(" ").filter { it.isNotEmpty() }
    val found = filter { model ->
        val name = "${model.name} ${model.id}".lowercase()
        model.kind == kind && wanted.all { it in name } && needs.all { !it.isFor(kind) || it.isMet(model) }
    }.sortedByDescending { it.createdAt }
    return when (order) {
        Order.NEWEST -> found
        Order.CHEAPEST -> found.sortedBy { it.price ?: Double.MAX_VALUE }
        Order.DEAREST -> found.sortedByDescending { it.price ?: -1.0 }
        Order.SMARTEST -> found.sortedByDescending { it.intelligence ?: -1 }
        Order.LONGEST -> found.sortedByDescending { it.context }
    }
}
