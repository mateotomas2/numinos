package io.github.mateotomas2.numinos.launcher

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

/** Where something of the home screen goes: its center, in percent of the room, its [size] in percent and how much it is turned, in degrees. The rest is only for the apps. */
class Spot(val x: Float, val y: Float, val size: Float, val turn: Float, val width: Float, val align: String, val hasTime: Boolean) {

    fun toJson(isApp: Boolean): JSONObject = JSONObject().put("x", x.toDouble()).put("y", y.toDouble()).put("size", size.toDouble()).put("turn", turn.toDouble()).apply {
        if (isApp) put("width", width.toDouble()).put("align", align).put("time", hasTime)
    }

    /** Some of the way to [other]. */
    fun towards(other: Spot, part: Float): Spot {
        fun mix(a: Float, b: Float) = a + (b - a) * part
        return Spot(mix(x, other.x), mix(y, other.y), mix(size, other.size), mix(turn, other.turn), mix(width, other.width), if (part < 0.5f) align else other.align, hasTime)
    }

    companion object {
        val ALIGNS = listOf("left", "center", "right")

        /** Fails with a [JSONException] without a place. */
        fun of(json: JSONObject): Spot {
            fun number(key: String, usual: Double, least: Double, most: Double) = json.optDouble(key, usual).let { if (it.isFinite()) it else usual }.coerceIn(least, most).toFloat()
            if (!json.has("x") || !json.has("y")) throw JSONException("each place needs its x and its y")
            return Spot(
                number("x", 50.0, 0.0, 100.0), number("y", 50.0, 0.0, 100.0), number("size", 100.0, 60.0, 200.0), number("turn", 0.0, -90.0, 90.0),
                number("width", 42.0, 15.0, 100.0), json.optString("align").takeIf { it in ALIGNS } ?: "left", json.optBoolean("time", true),
            )
        }
    }
}

/** What doesn't go where it usually does. Without places for the apps they are in their list. */
class Spots(val clock: Spot?, val settings: Spot?, val chat: Spot?, private val apps: List<Spot>) {
    val isEmpty get() = clock == null && settings == null && chat == null && apps.isEmpty()

    /**
     * For [count] apps. With more than there are places, they share the way that goes through all of them. Null for the list, also if they
     * would be on top of each other in [width] by [height] dp, each one [row] high.
     */
    fun forApps(count: Int, width: Float, height: Float, row: Float): List<Spot>? {
        if (apps.isEmpty() || count == 0) return null
        if (count <= apps.size) return apps.take(count)
        val all = List(count) { i ->
            val at = i * (apps.size - 1f) / (count - 1)
            val before = at.toInt().coerceAtMost(apps.lastIndex)
            apps[before].towards(apps[minOf(before + 1, apps.lastIndex)], at - before)
        }
        return all.takeIf { crowded(it, width, height, row) == null }
    }

    override fun toString(): String = JSONObject().apply {
        clock?.let { put("clock", it.toJson(false)) }
        settings?.let { put("settings", it.toJson(false)) }
        chat?.let { put("chat", it.toJson(false)) }
        if (apps.isNotEmpty()) put("apps", JSONArray(apps.map { it.toJson(true) }))
    }.toString()

    companion object {
        val NONE = Spots(null, null, null, emptyList())

        /** Fails with a [JSONException] that tells the model what is wrong. */
        fun of(json: JSONObject): Spots {
            fun one(key: String) = json.optJSONObject(key)?.let(Spot::of)
            return Spots(one("clock"), one("settings"), one("chat"), (json.optJSONArray("apps") ?: JSONArray()).objects().take(HomeSettings.MOST).map(Spot::of))
        }

        /** The first two apps, from 0, that are on top of each other, or null. */
        fun crowded(all: List<Spot>, width: Float, height: Float, row: Float): Pair<Int, Int>? {
            for (i in all.indices) for (j in 0 until i) {
                val a = all[i]
                val b = all[j]
                val wide = (a.width * a.size + b.width * b.size) / 10_000 * width / 2
                val high = (a.size + b.size) / 100 * row / 2
                if (abs(a.x - b.x) / 100 * width < wide * TOUCHING && abs(a.y - b.y) / 100 * height < high * TOUCHING) return j to i
            }
            return null
        }

        private const val TOUCHING = 0.85f
    }
}
