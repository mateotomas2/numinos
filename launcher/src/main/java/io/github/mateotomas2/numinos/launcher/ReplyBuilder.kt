package io.github.mateotomas2.numinos.launcher

import org.json.JSONArray
import org.json.JSONObject

/**
 * Puts a streamed answer back together: words, reasoning and tool calls. What only this app needs goes under [LOCAL],
 * which is never sent. One thread adds pieces while others may take a [snapshot].
 */
class ReplyBuilder(private val model: String, private val now: () -> Long = System::currentTimeMillis) {

    private val words = StringBuilder()
    private val reasoning = StringBuilder()
    private val details = mutableListOf<JSONObject>()
    private val calls = sortedMapOf<Int, JSONObject>()
    private var thinkingSince = 0L
    private var thinkingMillis = 0L
    private var usage: JSONObject? = null

    var isComplete = false
        private set

    @Synchronized
    fun add(piece: JSONObject) {
        piece.optJSONObject("usage")?.let { usage = it }
        val choice = piece.optJSONArray("choices")?.optJSONObject(0) ?: return
        if (choice.text("finish_reason").isNotEmpty()) isComplete = true
        val delta = choice.optJSONObject("delta") ?: return

        val newDetails = delta.optJSONArray("reasoning_details")?.objects().orEmpty()
        val thought = delta.text("reasoning").ifEmpty { newDetails.joinToString("") { it.text("text") + it.text("summary") } }
        if (thought.isNotEmpty() || newDetails.isNotEmpty()) {
            if (thinkingSince == 0L) thinkingSince = now()
            thinkingMillis = now() - thinkingSince
        }
        reasoning.append(thought)
        newDetails.forEach(::addDetail)
        words.append(delta.text("content"))
        delta.optJSONArray("tool_calls")?.objects()?.forEach(::addCall)
    }

    /** Pieces of the same block share an index. Models need them back whole, signature included. */
    private fun addDetail(piece: JSONObject) {
        val last = details.lastOrNull()
        if (last == null || !piece.has("index") || last.opt("index") != piece.opt("index") || last.text("type") != piece.text("type")) {
            details += JSONObject(piece.toString())
            return
        }
        for (name in piece.keys()) {
            if (piece.isNull(name)) continue
            if (name in setOf("text", "summary", "data")) last.put(name, last.text(name) + piece.text(name)) else last.put(name, piece.get(name))
        }
    }

    /** The name comes first and the arguments follow in pieces. */
    private fun addCall(piece: JSONObject) {
        val call = calls.getOrPut(piece.optInt("index")) {
            JSONObject().put("id", "").put("type", "function").put("function", JSONObject().put("name", "").put("arguments", ""))
        }
        if (piece.text("id").isNotEmpty()) call.put("id", piece.text("id"))
        val function = call.getJSONObject("function")
        val added = piece.optJSONObject("function") ?: return
        if (added.text("name").isNotEmpty()) function.put("name", added.text("name"))
        function.put("arguments", function.getString("arguments") + added.text("arguments"))
    }

    /** The message so far, in the shape the API uses. */
    @Synchronized
    fun snapshot(): JSONObject {
        val message = JSONObject().put("role", "assistant").put("content", words.toString())
        if (reasoning.isNotEmpty()) message.put("reasoning", reasoning.toString())
        if (details.isNotEmpty()) message.put("reasoning_details", JSONArray(details.map { JSONObject(it.toString()) }))
        if (calls.isNotEmpty()) message.put("tool_calls", JSONArray(calls.values.map { JSONObject(it.toString()) }))
        val local = JSONObject().put("model", model)
        if (thinkingSince != 0L) local.put("thinking_ms", thinkingMillis)
        usage?.let { local.put("usage", it) }
        return message.put(LOCAL, local)
    }

    /** What to keep of an answer that was cut short. Half a tool call or half a thought can't be sent back. */
    fun salvage(): JSONObject? = snapshot().takeIf { it.text("content").isNotBlank() }?.apply {
        remove("tool_calls")
        remove("reasoning_details")
        getJSONObject(LOCAL).put("stopped", true)
    }

    companion object {
        const val LOCAL = "_local"
    }
}
