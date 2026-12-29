package io.github.mateotomas2.numinos.launcher

import io.github.mateotomas2.numinos.launcher.ReplyBuilder.Companion.LOCAL
import org.json.JSONObject

/** What the chat shows, one after another. */
sealed interface ChatItem {
    data class Mine(val text: String, val media: List<String>) : ChatItem
    data class Thinking(val text: String, val seconds: Int, val isRunning: Boolean) : ChatItem
    data class Reply(val markdown: String, val wasStopped: Boolean) : ChatItem

    /** [title] is null while the model is still writing the call. */
    data class Step(val tool: String, val title: String?, val lines: List<String>, val failed: Boolean) : ChatItem

    /** Apps that the model points out. */
    data class Cards(val apps: List<AppCard>) : ChatItem

    /** Photos or a video that a model made. */
    data class Made(val media: List<String>) : ChatItem
    data class Making(val kind: Model.Kind) : ChatItem

    /** [apps] is how many changed, 0 if only the order of their categories did, or null if nothing about them. */
    data class Changed(val apps: Int?, val sections: List<Section>, val wasUndone: Boolean, val isPartly: Boolean, val isLast: Boolean) : ChatItem
    data object Waiting : ChatItem

    /** It waits for you to let it use something. */
    data class Ask(val access: Access) : ChatItem
}

/** [key] is the app's, whose name stays here in case you uninstall it. */
data class AppCard(val key: String, val name: String, val note: String)

/** Builds the list from the stored messages plus the [partial] one that is arriving. While it is [asking] for something, that goes instead of the steps that wait for it. */
fun chatItems(messages: List<JSONObject>, partial: JSONObject?, making: Model.Kind?, isWorking: Boolean, asking: Access? = null): List<ChatItem> = buildList {
    val results = messages.filter { it.text("role") == "tool" }.associateBy { it.text("tool_call_id") }
    val lastChange = messages.indexOfLast { it.optJSONObject(LOCAL)?.has("changed") == true }

    fun addAnswer(message: JSONObject, isArriving: Boolean) {
        val local = message.optJSONObject(LOCAL)
        val words = message.text("content")
        val calls = message.optJSONArray("tool_calls")?.objects().orEmpty()
        val thoughts = message.text("reasoning")
        if (local?.has("thinking_ms") == true) {
            val isThinking = isArriving && words.isEmpty() && calls.isEmpty()
            add(ChatItem.Thinking(thoughts.trim(), (local.getLong("thinking_ms") / 1000).toInt(), isThinking))
        }
        if (words.isNotBlank()) add(ChatItem.Reply(words, local?.optBoolean("stopped") == true))
        if (message.media.isNotEmpty()) add(ChatItem.Made(message.media))
        for (call in calls) {
            val shown = results[call.text("id")]?.optJSONObject(LOCAL)
            if (shown == null && asking != null) continue
            val cards = shown?.optJSONArray("cards")?.objects()?.map { AppCard(it.getString("key"), it.getString("name"), it.text("note")) }
            if (!cards.isNullOrEmpty()) {
                add(ChatItem.Cards(cards))
                continue
            }
            val lines = shown?.optJSONArray("lines")
            add(
                ChatItem.Step(
                    call.getJSONObject("function").text("name"),
                    shown?.text("title"),
                    lines?.let { all -> List(all.length()) { all.getString(it) } }.orEmpty(),
                    shown?.optBoolean("failed") == true,
                ),
            )
        }
    }

    messages.forEachIndexed { i, message ->
        when (message.text("role")) {
            "user" -> add(ChatItem.Mine(message.text("content"), message.media))
            "assistant" -> addAnswer(message, isArriving = false)
        }
        val local = message.optJSONObject(LOCAL)
        if (local?.has("changed") == true) {
            val sections = local.optJSONArray("changed_sections")?.let { keys -> Section.entries.filter { it.key in List(keys.length(), keys::getString) } }.orEmpty()
            val apps = local.getInt("changed").takeIf { local.optBoolean("changed_apps", true) } // Older chats only have apps.
            add(ChatItem.Changed(apps, sections, local.optBoolean("undone"), local.optBoolean("undone_partly"), i == lastChange))
        }
    }
    val before = size
    if (partial != null) addAnswer(partial, isArriving = true)
    if (asking != null) add(ChatItem.Ask(asking)) else if (isWorking && size == before) add(making?.let(ChatItem::Making) ?: ChatItem.Waiting)
}

/** The names of the photos and videos in a message. */
val JSONObject.media: List<String>
    get() = optJSONObject(LOCAL)?.optJSONArray("media")?.let { all -> List(all.length()) { all.getString(it) } }.orEmpty()

/** What was spent, added up from the messages. */
data class Spent(val dollars: Double, val sent: Long, val received: Long, val thinking: Long, val cached: Long)

fun spentIn(messages: List<JSONObject>): Spent {
    val usages = messages.mapNotNull { it.optJSONObject(LOCAL)?.optJSONObject("usage") }
    return Spent(
        usages.sumOf { it.optDouble("cost", 0.0) },
        usages.sumOf { it.optLong("prompt_tokens") },
        usages.sumOf { it.optLong("completion_tokens") },
        usages.sumOf { it.optJSONObject("completion_tokens_details")?.optLong("reasoning_tokens") ?: 0 },
        usages.sumOf { it.optJSONObject("prompt_tokens_details")?.optLong("cached_tokens") ?: 0 },
    )
}
