package io.github.mateotomas2.numinos.launcher

import android.app.Application
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.mateotomas2.numinos.launcher.ReplyBuilder.Companion.LOCAL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

/** One chat, which goes on by itself even if you look at another. Messages are kept as the API sent them, so nothing is lost. */
class Conversation(private val shared: ChatViewModel, val id: String) {

    private val app = shared.getApplication<Application>()
    private val tools = ChatTools(app, id)
    private val usage = Usage(app)
    private var model = Model.DEFAULT
    private var effort: String? = null

    private var job: Job? = null
    private var call: OpenRouter.Call? = null
    private var arriving: ReplyBuilder? = null
    private var isDiscarded = false

    /** Never change one of these objects: replace it, or the screen won't notice. */
    val messages = mutableStateListOf<JSONObject>()

    /** The answer that is arriving. */
    var partial by mutableStateOf<JSONObject?>(null)
        private set

    /** The kind of thing that a model is making, which arrives all at once. */
    var making by mutableStateOf<Model.Kind?>(null)
        private set
    var isWorking by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** What the model wants to use and waits for you to [decide]. */
    var asking by mutableStateOf<Access?>(null)
        private set
    private var decision: CompletableDeferred<Boolean>? = null

    /** You said no since your last message. It can ask again after the next one. */
    private val refused = mutableSetOf<Access>()

    fun load() {
        // A chat that can't be read back is not worth failing to open for.
        runCatching { shared.store.read(id) }.onSuccess { messages += it }
        closeCalls() // Android may have closed the app while it waited for you.
        when {
            messages.pendingVideo() != null -> answer()
            isLeftWaiting() -> error = shared.string(R.string.error_interrupted)
        }
    }

    fun media(name: String) = Media(File(shared.store.mediaOf(id), name))

    @Throws(IOException::class)
    fun send(text: String, media: List<String>) {
        val message = JSONObject().put("role", "user").put("content", text)
        if (media.isNotEmpty()) message.put(LOCAL, JSONObject().put("media", JSONArray(media)))
        messages += message
        if (!save()) {
            messages.removeAt(messages.lastIndex)
            throw IOException("It could not be saved")
        }
        tools.startTurn()
        refused.clear()
        answer()
    }

    fun retry() {
        if (!isWorking) answer()
    }

    fun stop() {
        val current = call
        thread { current?.close() } // Closing a connection counts as network use.
        job?.cancel()
    }

    fun decide(access: Access, isAllowed: Boolean) {
        if (access == asking) decision?.complete(isAllowed)
    }

    /** Asks you the first time in this chat. */
    private suspend fun mayUse(access: Access): Boolean {
        if (access in shared.never || access in refused) return false
        if (access in shared.allowedIn(id)) return true
        val answer = CompletableDeferred<Boolean>().also { decision = it }
        asking = access
        shared.onAsking(this)
        val isAllowed = try {
            answer.await()
        } finally {
            asking = null
            decision = null
        }
        if (isAllowed) shared.allow(id, access) else refused += access
        return access in shared.allowedIn(id) // You may have chosen never while it waited.
    }

    fun undo() {
        val isWhole = tools.undo.undo()
        shared.changedBy = null
        val last = messages.indexOfLast { it.optJSONObject(LOCAL)?.has("changed") == true }
        if (last >= 0) messages[last] = messages[last].withLocal("undone", true).withLocal("undone_partly", !isWhole)
        // Those of that turn, so that the model knows it too.
        for (i in last downTo messages.take(last + 1).indexOfLast { it.text("role") == "user" } + 1) {
            if (messages[i].optJSONObject(LOCAL)?.has("isChange") == true) messages[i] = messages[i].withLocal("undone", true)
        }
        save()
    }

    /** Goes on waiting for a video after losing the connection. */
    fun resume() {
        if (!isWorking && error != null && messages.pendingVideo() != null) answer()
    }

    /** Keeps what has arrived, when there is no time for more. */
    fun keepAndStop() {
        if (isWorking) arriving?.salvage()?.let(::add)
        discard() // Or it would be saved again when the connection closes.
    }

    /** Stops without saving anything else. */
    fun discard() {
        isDiscarded = true
        stop()
    }

    private fun answer() = work {
        model = shared.model // Changing it now is for the next message.
        effort = shared.currentEffort
        when {
            messages.pendingVideo() != null -> awaitVideo()
            model.kind == Model.Kind.TEXT -> converse()
            model.kind == Model.Kind.IMAGE -> makeImage()
            else -> makeVideo()
        }
    }

    /** Lets the model answer and use its tools as many times as it needs, up to a limit. */
    private suspend fun converse() {
        try {
            for (step in 1..MAX_STEPS) {
                val reply = ask()
                add(reply)
                val calls = reply.optJSONArray("tool_calls")?.objects().orEmpty()
                for (call in calls) {
                    val name = call.getJSONObject("function").text("name")
                    val access = tools.accessFor(name)
                    val isRefused = access != null && !mayUse(access)
                    refreshAccess() // You may have changed it meanwhile.
                    // Read only now, as it covers a whole year.
                    if (name == CategoryTools.USAGE && !isRefused && tools.apps.canMeasure) tools.apps.habits = withContext(Dispatchers.IO) { usage.habits() }
                    if (!isRefused) tools.lookUp(call)
                    val outcome = if (isRefused) tools.refuse(access) else tools.run(call)
                    val shown = JSONObject().put("title", outcome.title).put("lines", JSONArray(outcome.lines)).put("failed", outcome.failed)
                        .put("tool", name)
                    if (outcome.cards.isNotEmpty()) {
                        shown.put("cards", JSONArray(outcome.cards.map { JSONObject().put("key", it.key).put("name", it.name).put("note", it.note) }))
                    }
                    outcome.picture?.let { shown.put("picture", it.name) }
                    if (!outcome.failed && tools.changes(name)) shown.put("isChange", true)
                    if (isRefused || access == null) shown.put("refused", true) else when (name) { // The rest stands for something of yours.
                        CategoryTools.LIST -> shown.put("isList", true)
                        CategoryTools.USAGE -> if (!outcome.failed) shown.put("isUsage", true)
                        JournalTools.READ, JournalTools.FIND -> shown.put("isPages", true)
                    }
                    add(
                        JSONObject().put("role", "tool").put("tool_call_id", call.getString("id"))
                            .put("content", outcome.answer).put(LOCAL, shown),
                    )
                }
                if (calls.isEmpty()) break
            }
        } finally {
            closeCalls()
            if (tools.hasChanged) {
                messages[messages.lastIndex] = messages.last().withLocal("changed", tools.apps.changed.size)
                    .withLocal("changed_sections", JSONArray(tools.changed.map { it.key })).withLocal("changed_apps", tools.apps.hasChanged)
                shared.changedBy = tools.undo.changedBy
                save()
            }
        }
    }

    /** Every call needs an answer, or the model can't go on. Those that you stopped get one here. */
    private fun closeCalls() {
        val last = messages.indexOfLast { it.text("role") == "assistant" }
        val answered = messages.drop(last + 1).count { it.text("role") == "tool" } // In order. Some models repeat the ids.
        for (call in messages.getOrNull(last)?.optJSONArray("tool_calls")?.objects().orEmpty().drop(answered)) {
            val shown = JSONObject().put("title", shared.string(R.string.stopped)).put("lines", JSONArray()).put("failed", true).put("refused", true)
                .put("tool", call.getJSONObject("function").text("name"))
            add(JSONObject().put("role", "tool").put("tool_call_id", call.getString("id")).put("content", "Error: it was interrupted, so nothing was done.").put(LOCAL, shown))
        }
    }

    private suspend fun refreshAccess() {
        tools.apps.apps = shared.appsToShare()
        tools.apps.canMeasure = usage.isAllowed
        tools.allowed = shared.allowedIn(id)
        tools.never = shared.never
        tools.pictures = shared.store.mediaOf(id).takeIf { "image" in model.inputs }
    }

    private suspend fun ask(): JSONObject {
        refreshAccess()
        val list = tools.apps.list() // As it is now, and only read on this thread.
        val reply = ReplyBuilder(model.id).also { arriving = it }
        partial = reply.snapshot()
        try {
            val history = messages.toList()
            val request = withContext(Dispatchers.IO) { request(history, list) }
            perform("/api/v1/chat/completions", request) { call ->
                var shownAt = 0L
                call.stream(reply) {
                    // Drawing every single word would only make the phone work harder.
                    if (System.currentTimeMillis() - shownAt > 60) {
                        shownAt = System.currentTimeMillis()
                        partial = reply.snapshot()
                    }
                }
            }
            return reply.snapshot()
        } catch (failure: Exception) {
            reply.salvage()?.let(::add)
            throw failure
        } finally {
            partial = null
            arriving = null
        }
    }

    private suspend fun makeImage() {
        making = Model.Kind.IMAGE
        val asked = messages.last { it.text("role") == "user" }
        val photos = asked.media.map(::media)
        val folder = shared.store.mediaOf(id)
        val request = newRequest().put("prompt", asked.text("content"))
        shared.shape?.let { request.put("aspect_ratio", it) }
        shared.resolution?.let { request.put("resolution", it) }
        val (names, usage) = perform("/api/v1/images", request, prepare = {
            if (photos.isNotEmpty()) request.put("input_references", JSONArray(photos.map(::part)))
        }) { call ->
            val answer = call.json()
            answer.getJSONArray("data").objects().map { image ->
                val file = Media.newFile(folder, extensionOf(image.text("media_type")))
                file.writeBytes(Base64.decode(image.getString("b64_json"), Base64.DEFAULT))
                file.name
            } to answer.optJSONObject("usage")
        }
        add(madeMessage(asked).withLocal("media", JSONArray(names)).withLocal("usage", usage ?: JSONObject()))
    }

    private suspend fun makeVideo() {
        making = Model.Kind.VIDEO
        val asked = messages.last { it.text("role") == "user" }
        val photos = asked.media.map(::media)
        val frames = model.frames
        val request = newRequest()
        if (asked.text("content").isNotEmpty()) request.put("prompt", asked.text("content"))
        shared.shape?.let { request.put("aspect_ratio", it) }
        shared.resolution?.let { request.put("resolution", it) }
        shared.seconds?.let { request.put("duration", it) }
        if (model.hasSound) request.put("generate_audio", shared.withSound)
        val started = perform("/api/v1/videos", request, prepare = {
            if (photos.isNotEmpty() && frames.isEmpty()) request.put("input_references", JSONArray(photos.map(::part)))
            if (photos.isNotEmpty() && frames.isNotEmpty()) {
                request.put("frame_images", JSONArray(photos.zip(frames) { photo, frame -> part(photo).put("frame_type", frame) }))
            }
        }) { it.json() }
        // Saved at once: it is already being paid for, so it must not get lost.
        add(madeMessage(asked).withLocal("job", started.getString("polling_url")))
        awaitVideo()
    }

    private suspend fun awaitVideo() {
        making = Model.Kind.VIDEO
        val url = messages.pendingVideo() ?: return
        val folder = shared.store.mediaOf(id)
        var failures = 0
        while (true) {
            val state = try {
                perform(OpenRouter.pathOf(url)) { it.json() }.also { failures = 0 }
            } catch (failure: IOException) {
                if (++failures == 5) throw failure
                null
            }
            when (state?.text("status")) {
                "completed" -> {
                    val file = Media.newFile(folder, "mp4")
                    perform(OpenRouter.pathOf(state.getJSONArray("unsigned_urls").getString(0))) { it.download(file) }
                    val done = messages.last().withLocal("job", null).withLocal("media", JSONArray(listOf(file.name)))
                    messages[messages.lastIndex] = done.withLocal("usage", state.optJSONObject("usage") ?: JSONObject())
                    save()
                    return
                }
                "failed", "cancelled", "expired" -> {
                    messages.removeAt(messages.lastIndex) // So that trying again starts another one.
                    save()
                    throw OpenRouter.Failure(0, state.text("error"))
                }
            }
            delay(10_000)
        }
    }

    private fun madeMessage(asked: JSONObject) = JSONObject().put("role", "assistant").put("content", "")
        .put(LOCAL, JSONObject().put("model", model.id).put("prompt", asked.text("content")))

    /** Runs a request off the main thread, where [stop] can reach it. [prepare] is for slow parts of the body. */
    private suspend fun <T> perform(path: String, body: JSONObject? = null, prepare: () -> Unit = {}, use: (OpenRouter.Call) -> T): T {
        val key = shared.secret.read() ?: throw OpenRouter.Failure(401, "")
        val current = OpenRouter.Call(key, path, body).also { call = it }
        try {
            return withContext(Dispatchers.IO) {
                prepare()
                use(current)
            }
        } finally {
            if (call == current) call = null
        }
    }

    /** What every request has. You accepted the model's own terms if you chose one that isn't private. */
    private fun newRequest(): JSONObject {
        val provider = JSONObject()
        if (shared.onlyPrivate) provider.put("data_collection", "deny")
        if (shared.onlyPrivate && model.isPrivate) provider.put("zdr", true)
        return JSONObject().put("model", model.id).put("provider", provider)
    }

    private fun request(messages: List<JSONObject>, list: String): JSONObject {
        val language = app.resources.configuration.locales[0].getDisplayLanguage(Locale.ENGLISH)
        val system = JSONObject().put("role", "system").put("content", tools.instructions(language, model.canUseTools))
        var room = ChatViewModel.MAX_BYTES // The newest photos and videos matter most.
        val hidden = hiddenIn(messages)
        val lastAsked = messages.indexOfLast { it.text("role") == "user" } // From there on, models need their own thoughts back.
        val seen = if ("image" in model.inputs) messages.indices.lastOrNull { it > lastAsked && it !in hidden && pictureOf(messages[it]) != null } else null // Only how it looks now.
        val afterSeen = seen?.let { from -> (from..messages.lastIndex).takeWhile { messages[it].text("role") == "tool" }.last() } // All the answers of the tools go together.
        val history = messages.withIndex().reversed().flatMap { (i, message) ->
            val fitting = message.media.map(::media).filter { file ->
                val fits = (if (file.isVideo) "video" else "image") in model.inputs && file.file.exists() && file.file.length() <= room
                if (fits) room -= file.file.length()
                fits
            }
            val sent = forModel(message, fitting, list, i in hidden, hidden.any { it > lastAsked || i < lastAsked })
            if (i != seen && i !in hidden && message.optJSONObject(LOCAL)?.has("picture") == true) sent?.put("content", "You saw it then. To see how it looks now, call the tool again.")
            listOfNotNull(if (i == afterSeen) showing(pictureOf(messages[seen])!!) else null, sent)
        }.asReversed()
        val request = newRequest().put("stream", true).put("messages", JSONArray(listOf(system) + history))
        if (model.canUseTools) {
            request.put("tools", tools.definitions())
            request.getJSONObject("provider").put("require_parameters", true)
        }
        if (model.efforts.isNotEmpty()) effort?.let { request.put("reasoning", JSONObject().put("effort", it)) }
        return request
    }

    private fun pictureOf(message: JSONObject) = message.optJSONObject(LOCAL)?.text("picture")?.ifEmpty { null }?.let(::media)?.takeIf { it.file.exists() }

    /** Not every model takes pictures from a tool, so it goes as if you had sent it. */
    private fun showing(picture: Media) = JSONObject().put("role", "user")
        .put("content", JSONArray(listOf(JSONObject().put("type", "text").put("text", "[From the app, not the person: the picture of the home screen that you asked for, with made-up apps.]"), part(picture))))

    /** The message as the API wants it, with the photos and videos in [fitting]. Reasoning only makes sense to the model that wrote it. */
    private fun forModel(message: JSONObject, fitting: List<Media>, list: String, isHidden: Boolean, isAnyHidden: Boolean): JSONObject? {
        val copy = JSONObject(message.toString())
        val local = copy.remove(LOCAL) as JSONObject? ?: JSONObject()
        if (copy.has("reasoning_details") || local.has("stopped")) copy.remove("reasoning")
        if (local.text("model") != model.id || isAnyHidden) { // It may have thought about what it can no longer see.
            copy.remove("reasoning")
            copy.remove("reasoning_details")
        }
        if (local.has("isList") && !local.has("refused")) copy.put("content", list) // Without apps you stopped sharing.
        if (local.has("isUsage")) copy.put("content", tools.apps.stillShared(copy.text("content")))
        if (local.has("isChange") && local.has("undone")) copy.put("content", copy.text("content") + "\n[The person undid this afterwards.]")
        if (isHidden) copy.put("content", "You can't see this now. If you need it, call the tool again.")
        for (call in copy.optJSONArray("tool_calls")?.objects().orEmpty()) {
            val function = call.getJSONObject("function")
            if (!tools.isAllowed(function.text("name"))) function.put("arguments", "{}")
        }
        if (!model.canUseTools) {
            copy.remove("tool_calls")
            if (copy.text("role") == "tool" || (copy.text("content").isEmpty() && message.media.isEmpty() && !local.has("prompt"))) return null
        }
        return withMedia(copy, local, message.media.size, fitting)
    }

    /** Where the answers of the tools have something that the model may not use now, as when you open an old chat. Those that you refused never had anything. */
    private fun hiddenIn(messages: List<JSONObject>): Set<Int> {
        var names = emptyMap<String, String>() // Of the tools, in the message before. Some models repeat the ids later.
        return messages.indices.filter { i ->
            val message = messages[i]
            message.optJSONArray("tool_calls")?.objects()?.let { calls -> names = calls.associate { it.text("id") to it.getJSONObject("function").text("name") } }
            message.text("role") == "tool" && message.optJSONObject(LOCAL)?.has("refused") != true && !tools.isAllowed(message.optJSONObject(LOCAL)?.text("tool").orEmpty().ifEmpty { names[message.text("tool_call_id")].orEmpty() })
        }.toSet()
    }

    private fun withMedia(copy: JSONObject, local: JSONObject, count: Int, fitting: List<Media>): JSONObject {
        if (copy.text("role") == "assistant" && local.has("prompt")) {
            return copy.put("content", "[The app made an image or a video from the person's last message and showed it to them.]")
        }
        if (count == 0) return copy
        val missing = if (fitting.size < count) "\n[${count - fitting.size} attached photos or videos that you can't see]" else ""
        val words = JSONObject().put("type", "text").put("text", (copy.text("content") + missing).trim())
        return copy.put("content", JSONArray(listOf(words).filter { it.getString("text").isNotEmpty() } + fitting.map(::part)))
    }

    private fun part(media: Media): JSONObject {
        val type = if (media.isVideo) "video_url" else "image_url"
        return JSONObject().put("type", type).put(type, JSONObject().put("url", media.dataUrl()))
    }

    private fun work(task: suspend () -> Unit) {
        error = null
        isWorking = true
        val previous = job
        val next = shared.viewModelScope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            isWorking = true
            try {
                task()
            } catch (failure: Exception) {
                // Stopping closes the connection, which can look like any other failure.
                error = if (isActive) shared.explain(failure) else shared.string(R.string.stopped).takeIf { isLeftWaiting() }
            } finally {
                making = null
                isWorking = false
                if (job == coroutineContext[Job] && !isDiscarded) shared.onEnded(this@Conversation)
            }
        }
        job = next // Before it starts, as it could end at once.
        next.start()
    }

    private fun isLeftWaiting() = messages.lastOrNull()?.text("role") in listOf("user", "tool") || messages.pendingVideo() != null

    private fun add(message: JSONObject) {
        messages += message
        save()
    }

    /**
     * Without the pages of the journal, nor what the model thought after reading them, which are only in memory. False if it
     * couldn't, as without room on the phone. An answer goes on without it, and your next message won't.
     */
    private fun save(): Boolean {
        if (isDiscarded) return true
        val first = messages.indexOfFirst { it.optJSONObject(LOCAL)?.has("isPages") == true }
        val kept = messages.mapIndexed { i, message ->
            if (first < 0 || i < first) return@mapIndexed message
            JSONObject(message.toString()).apply {
                remove("reasoning")
                remove("reasoning_details")
                if (optJSONObject(LOCAL)?.has("isPages") == true) put("content", "This was not kept. If you need it, read it again.")
            }
        }
        return try {
            shared.store.write(id, shared.titleOf(messages), kept)
            true
        } catch (_: IOException) {
            false
        }
    }

    /** A null [value] removes it. */
    private fun JSONObject.withLocal(name: String, value: Any?) = JSONObject(toString()).also { copy ->
        copy.put(LOCAL, (copy.optJSONObject(LOCAL) ?: JSONObject()).put(name, value))
    }

    private companion object {
        const val MAX_STEPS = 14

        fun extensionOf(type: String) = when (type) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
    }
}

/** Where to ask about the video that the last message is waiting for. */
fun List<JSONObject>.pendingVideo() = lastOrNull()?.optJSONObject(LOCAL)?.text("job")?.ifEmpty { null }
