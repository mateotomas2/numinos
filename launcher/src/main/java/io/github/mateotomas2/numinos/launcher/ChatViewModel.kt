package io.github.mateotomas2.numinos.launcher

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.mateotomas2.numinos.launcher.ReplyBuilder.Companion.LOCAL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

/** Keeps the chat going while its screen comes and goes. Messages are kept as the API sent them, so nothing is lost. */
class ChatViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {

    /** What the key has spent and what it may still spend, in dollars. No limit when [left] is null. */
    data class Account(val spent: Double, val left: Double?)

    private val prefs = app.getSharedPreferences("launcher", Application.MODE_PRIVATE)
    private val secret = SecretStore(prefs)
    private val organizer = Organizer.of(app)
    private val tools = CategoryTools(app)
    private val store = ChatStore(File(app.filesDir, "chats"))
    private val draftFolder = File(app.cacheDir, "drafts")
    private val catalogFile = File(app.cacheDir, "models_2.json")

    private var job: Job? = null
    private var call: OpenRouter.Call? = null
    private var arriving: ReplyBuilder? = null
    private var isVisible = false
    private var endedUnseen = false

    var chatId by mutableStateOf(newId())
        private set
    var chats by mutableStateOf(emptyList<ChatStore.Summary>())
        private set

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
    var canUndo by mutableStateOf(organizer.canUndo)
        private set

    /** Photos and videos to send with the next message. */
    val drafts = mutableStateListOf<Media>()
    var isAttaching by mutableStateOf(false)
        private set
    var attachError by mutableStateOf<String?>(null)
        private set

    var isConnected by mutableStateOf(secret.read() != null)
        private set
    var isWaitingForCode by mutableStateOf(prefs.contains("openrouter_verifier"))
        private set
    var account by mutableStateOf<Account?>(null)
        private set

    var catalog by mutableStateOf(emptyList<Model>())
        private set
    var catalogError by mutableStateOf<String?>(null)
        private set
    var model by mutableStateOf(savedModel())
        private set
    var effort by mutableStateOf(prefs.getString("ai_effort", null))
        private set

    /** What you chose for each kind of image or video, such as "VIDEO_seconds". */
    private var options by mutableStateOf(prefs.all.filterKeys { it.startsWith(OPTION) }.mapValues { it.value.toString() })

    var apps by mutableStateOf(Apps(emptyList(), null, false))
        private set
    var onlyPrivate by mutableStateOf(prefs.getBoolean("ai_private", true))
        private set
    var includeWork by mutableStateOf(prefs.getBoolean("ai_work", false))
        private set
    var excluded by mutableStateOf(prefs.getStringSet("ai_excluded", null).orEmpty())
        private set

    /** The apps you could share, before leaving out the [excluded] ones. */
    val candidates get() = apps.all.filter { includeWork || !it.isWork }

    /** The chosen effort if this model has it, or else the model's own. */
    val currentEffort get() = effort?.takeIf { it in model.efforts } ?: model.defaultEffort

    // The same for images and videos. Null leaves it to the model.
    val shape get() = option("shape")?.takeIf { it in model.shapes }
    val resolution get() = option("resolution")?.takeIf { it in model.resolutions } ?: model.usualResolution
    val seconds get() = option("seconds")?.toInt()?.takeIf { it in model.seconds } ?: model.usualSeconds
    val withSound get() = model.hasSound && option("sound") != "false"

    /** About how many dollars the next image or video will cost. */
    val estimate: Double? get() = when (model.kind) {
        Model.Kind.TEXT -> null
        Model.Kind.IMAGE -> model.imagePrice
        Model.Kind.VIDEO -> model.secondPrices[resolution.orEmpty()]?.let { price -> seconds?.let { it * price } }
    }

    /** Why this model can't take the next message as it is, if so. */
    val obstacle: Int? get() {
        val photos = drafts.count { !it.isVideo }
        return when {
            photos < drafts.size && "video" !in model.inputs -> R.string.takes_no_videos
            photos > 0 && "image" !in model.inputs -> R.string.takes_no_photos
            photos > model.maxPhotos -> R.string.too_many_photos
            photos == 0 && model.needsPhoto -> R.string.needs_photo
            else -> null
        }
    }

    init {
        moveOldChat()
        // A chat that can't be read back is not worth failing to open for.
        runCatching { catalogFile.readText() }.mapCatching { Json.decodeFromString<List<Model>>(it) }.onSuccess { catalog = it }
        val last = saved.get<String>("chat") ?: store.list().firstOrNull()?.id?.takeIf { id -> runCatching { pendingVideo(store.read(id)) }.getOrNull() != null }
        if (last != null) open(last) else saved["chat"] = chatId
    }

    /** Before 0.7 there was only one chat. */
    private fun moveOldChat() {
        val old = File(getApplication<Application>().filesDir, "chat.json")
        if (!old.exists()) return
        runCatching { JSONArray(old.readText()).objects() }.onSuccess { if (it.isNotEmpty()) store.write(newId(), titleOf(it), it) }
        old.delete()
    }

    fun refreshApps() {
        viewModelScope.launch { apps = withContext(Dispatchers.IO) { loadApps(getApplication()) } }
        canUndo = organizer.canUndo
    }

    // Moving between chats

    fun onShown() {
        isVisible = true
        refreshApps()
        // Android may cut the connection while you are away, but the video goes on.
        if (!isWorking && error != null && pendingVideo(messages) != null) answer()
    }

    fun onHidden() {
        isVisible = false
        endedUnseen = false
    }

    /** You came from the home screen: a new chat, unless this one is working or has just ended without you seeing it. */
    fun enter() {
        if (!isWorking && !endedUnseen) newChat()
        endedUnseen = false
    }

    fun newChat() {
        leave()
        saved["chat"] = chatId
    }

    fun open(id: String) {
        if (id == chatId) return
        leave()
        chatId = id
        saved["chat"] = id
        runCatching { store.read(id) }.onSuccess { messages += it }
        when {
            pendingVideo(messages) != null -> answer()
            isLeftWaiting() -> error = string(R.string.error_interrupted)
        }
    }

    fun delete(id: String) {
        if (id == chatId) newChat()
        store.delete(id)
        refreshChats()
    }

    fun refreshChats() {
        viewModelScope.launch { chats = withContext(Dispatchers.IO) { store.list() } }
    }

    fun media(name: String) = Media(File(store.mediaOf(chatId), name))

    /** Leaves an empty chat, keeping in the old one what had arrived. */
    private fun leave() {
        if (isWorking) arriving?.salvage()?.let(::add)
        stop()
        chatId = newId()
        messages.clear()
        error = null
    }

    private fun newId() = UUID.randomUUID().toString()

    // Connecting

    /** The verifier is saved because Android may close the app while you are in the browser. */
    fun startSignIn(): Uri {
        val verifier = OpenRouter.newVerifier()
        prefs.edit { putString("openrouter_verifier", verifier) }
        isWaitingForCode = true
        error = null
        return OpenRouter.signInPage(verifier)
    }

    fun useCode(code: String) {
        val verifier = prefs.getString("openrouter_verifier", null) ?: return
        if (code.isBlank() || isWorking) return
        work {
            secret.save(withContext(Dispatchers.IO) { OpenRouter.exchangeCode(code.trim(), verifier) })
            prefs.edit { remove("openrouter_verifier") }
            isWaitingForCode = false
            isConnected = true
        }
    }

    fun disconnect() {
        newChat()
        secret.clear()
        isConnected = false
        account = null
    }

    fun refreshAccount() {
        val key = secret.read() ?: return
        viewModelScope.launch {
            // Without it, the sheet still shows what this chat has spent.
            runCatching { withContext(Dispatchers.IO) { OpenRouter.Call(key, "/api/v1/key").json() }.getJSONObject("data") }.onSuccess {
                account = Account(it.optDouble("usage", 0.0), if (it.isNull("limit_remaining")) null else it.getDouble("limit_remaining"))
            }
        }
    }

    // Settings

    fun refreshCatalog() {
        catalogError = null
        viewModelScope.launch {
            try {
                catalog = withContext(Dispatchers.IO) { OpenRouter.models().also { catalogFile.writeText(Json.encodeToString(it)) } }
                // A model that stops being private fails, instead of quietly sending your things to someone who keeps them.
                catalog.find { it.id == model.id }?.let { choose(it.copy(isPrivate = it.isPrivate || model.isPrivate)) }
            } catch (failure: Exception) {
                catalogError = explain(failure)
            }
        }
    }

    fun choose(chosen: Model) {
        model = chosen
        prefs.edit { putString("ai_chosen_model", Json.encodeToString(chosen)) }
    }

    fun chooseEffort(chosen: String) {
        effort = chosen
        prefs.edit { putString("ai_effort", chosen) }
    }

    private fun option(name: String) = options["$OPTION${model.kind}_$name"]

    /** Null goes back to the usual. */
    fun chooseOption(name: String, value: String?) {
        val key = "$OPTION${model.kind}_$name"
        options = if (value == null) options - key else options + (key to value)
        prefs.edit { putString(key, value) }
    }

    fun shareOnlyPrivately(on: Boolean) {
        onlyPrivate = on
        prefs.edit { putBoolean("ai_private", on) }
        if (on && !model.isPrivate) choose(Model.DEFAULT)
    }

    fun shareWork(on: Boolean) {
        includeWork = on
        prefs.edit { putBoolean("ai_work", on) }
    }

    fun share(app: App, on: Boolean) {
        excluded = if (on) excluded - app.key else excluded + app.key
        prefs.edit { putStringSet("ai_excluded", excluded) }
    }

    private fun savedModel() = runCatching { Json.decodeFromString<Model>(prefs.getString("ai_chosen_model", null)!!) }.getOrDefault(Model.DEFAULT)

    // Photos and videos

    fun newPhotoFile() = Media.newFile(draftFolder, "jpg")
    fun newVideoFile() = Media.newFile(draftFolder, "mp4")

    /** [taken] are the camera's own files, not needed afterwards. */
    fun attach(sources: List<Uri>, taken: File? = null) {
        attachError = null
        isAttaching = true
        viewModelScope.launch {
            try {
                for (source in sources) {
                    val isVideo = getApplication<Application>().contentResolver.getType(source)?.startsWith("video") == true
                    val media = if (isVideo) {
                        Media.importVideo(getApplication(), source, draftFolder)
                    } else {
                        withContext(Dispatchers.IO) { Media.importPhoto(getApplication(), source, draftFolder) }
                    }
                    if (media.file.length() > MAX_BYTES) {
                        media.file.delete()
                        attachError = string(R.string.error_video_long)
                    } else {
                        drafts += media
                    }
                }
            } catch (_: IOException) {
                attachError = string(R.string.error_attach)
            } catch (_: SecurityException) {
                attachError = string(R.string.error_attach)
            } finally {
                taken?.delete()
                isAttaching = false
            }
        }
    }

    fun attachCopy(media: Media) {
        drafts += media.copyTo(draftFolder)
    }

    fun detach(media: Media) {
        drafts -= media
        media.file.delete()
    }

    // Talking

    fun send(text: String) {
        if (isWorking || isAttaching || obstacle != null || (text.isBlank() && drafts.isEmpty())) return
        val names = drafts.map { draft -> draft.copyTo(store.mediaOf(chatId)).file.name.also { draft.file.delete() } }
        drafts.clear()
        val message = JSONObject().put("role", "user").put("content", text.trim())
        if (names.isNotEmpty()) message.put(LOCAL, JSONObject().put("media", JSONArray(names)))
        add(message)
        tools.startTurn()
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

    fun undo() {
        organizer.undo()
        canUndo = false
        val last = messages.indexOfLast { it.optJSONObject(LOCAL)?.has("changed") == true }
        if (last >= 0) messages[last] = messages[last].withLocal("undone", true)
        save()
    }

    private fun answer() = work {
        when {
            pendingVideo(messages) != null -> awaitVideo()
            model.kind == Model.Kind.TEXT -> converse()
            model.kind == Model.Kind.IMAGE -> makeImage()
            else -> makeVideo()
        }
    }

    /** Lets the model answer and use its tools as many times as it needs, up to a limit. */
    private suspend fun converse() {
        val chat = chatId
        try {
            for (step in 1..MAX_STEPS) {
                val reply = ask()
                add(reply)
                val calls = reply.optJSONArray("tool_calls")?.objects().orEmpty()
                for (call in calls) {
                    val outcome = tools.run(call)
                    val shown = JSONObject().put("title", outcome.title).put("lines", JSONArray(outcome.lines)).put("failed", outcome.failed)
                    if (call.getJSONObject("function").text("name") == CategoryTools.LIST) shown.put("isList", true)
                    add(
                        JSONObject().put("role", "tool").put("tool_call_id", call.getString("id"))
                            .put("content", outcome.answer).put(LOCAL, shown),
                    )
                }
                if (calls.isEmpty()) break
            }
        } finally {
            if (tools.changed.isNotEmpty() && chat == chatId) {
                messages[messages.lastIndex] = messages.last().withLocal("changed", tools.changed.size)
                canUndo = organizer.canUndo
                save()
            }
        }
    }

    private suspend fun ask(): JSONObject {
        if (apps.all.isEmpty()) apps = withContext(Dispatchers.IO) { loadApps(getApplication()) }
        tools.apps = candidates.filter { it.key !in excluded }
        val chat = chatId
        val reply = ReplyBuilder(model.id).also { arriving = it }
        partial = reply.snapshot()
        try {
            val request = withContext(Dispatchers.IO) { request(messages.toList()) }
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
            if (chat == chatId) reply.salvage()?.let(::add)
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
        val folder = store.mediaOf(chatId)
        val request = newRequest().put("prompt", asked.text("content"))
        shape?.let { request.put("aspect_ratio", it) }
        resolution?.let { request.put("resolution", it) }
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
        shape?.let { request.put("aspect_ratio", it) }
        resolution?.let { request.put("resolution", it) }
        seconds?.let { request.put("duration", it) }
        if (model.hasSound) request.put("generate_audio", withSound)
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
        val url = pendingVideo(messages) ?: return
        val folder = store.mediaOf(chatId)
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
                    return save()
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

    /** Where to ask about the video that the last message is waiting for. */
    private fun pendingVideo(messages: List<JSONObject>) = messages.lastOrNull()?.optJSONObject(LOCAL)?.text("job")?.ifEmpty { null }

    private fun madeMessage(asked: JSONObject) = JSONObject().put("role", "assistant").put("content", "")
        .put(LOCAL, JSONObject().put("model", model.id).put("prompt", asked.text("content")))

    /** Runs a request off the main thread, where [stop] can reach it. [prepare] is for slow parts of the body. */
    private suspend fun <T> perform(path: String, body: JSONObject? = null, prepare: () -> Unit = {}, use: (OpenRouter.Call) -> T): T {
        val key = secret.read() ?: throw OpenRouter.Failure(401, "")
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
        if (onlyPrivate) provider.put("data_collection", "deny")
        if (onlyPrivate && model.isPrivate) provider.put("zdr", true)
        return JSONObject().put("model", model.id).put("provider", provider)
    }

    private fun request(messages: List<JSONObject>): JSONObject {
        val language = getApplication<Application>().resources.configuration.locales[0].getDisplayLanguage(Locale.ENGLISH)
        val system = JSONObject().put("role", "system").put("content", CategoryTools.instructions(language, model.canUseTools))
        var room = MAX_BYTES // The newest photos and videos matter most.
        val history = messages.asReversed().mapNotNull { message ->
            val fitting = message.media.map(::media).filter { file ->
                val fits = (if (file.isVideo) "video" else "image") in model.inputs && file.file.exists() && file.file.length() <= room
                if (fits) room -= file.file.length()
                fits
            }
            forModel(message, fitting)
        }.asReversed()
        val request = newRequest().put("stream", true).put("messages", JSONArray(listOf(system) + history))
        if (model.canUseTools) {
            request.put("tools", CategoryTools.DEFINITIONS)
            request.getJSONObject("provider").put("require_parameters", true)
        }
        if (model.efforts.isNotEmpty()) currentEffort?.let { request.put("reasoning", JSONObject().put("effort", it)) }
        return request
    }

    /** The message as the API wants it, with the photos and videos in [fitting]. Reasoning only makes sense to the model that wrote it. */
    private fun forModel(message: JSONObject, fitting: List<Media>): JSONObject? {
        val copy = JSONObject(message.toString())
        val local = copy.remove(LOCAL) as JSONObject? ?: JSONObject()
        if (copy.has("reasoning_details") || local.has("stopped")) copy.remove("reasoning")
        if (local.text("model") != model.id) {
            copy.remove("reasoning")
            copy.remove("reasoning_details")
        }
        if (local.has("isList")) copy.put("content", tools.list()) // As it is now, and without apps you stopped sharing.
        if (!model.canUseTools) {
            copy.remove("tool_calls")
            if (copy.text("role") == "tool" || (copy.text("content").isEmpty() && message.media.isEmpty() && !local.has("prompt"))) return null
        }
        return withMedia(copy, local, message.media.size, fitting)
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
        val chat = chatId
        val previous = job
        job = viewModelScope.launch {
            previous?.join()
            isWorking = true
            try {
                task()
            } catch (failure: Exception) {
                // Stopping closes the connection, which can look like any other failure.
                val reason = if (isActive) explain(failure) else string(R.string.stopped).takeIf { isLeftWaiting() }
                if (chat == chatId) error = reason
            } finally {
                making = null
                isWorking = false
                if (!isVisible) endedUnseen = true
            }
        }
    }

    private fun isLeftWaiting() = messages.lastOrNull()?.text("role") in listOf("user", "tool") || pendingVideo(messages) != null

    private fun add(message: JSONObject) {
        messages += message
        save()
    }

    private fun save() = store.write(chatId, titleOf(messages), messages.toList())

    private fun titleOf(messages: List<JSONObject>) =
        messages.firstOrNull { it.text("role") == "user" }?.text("content")?.take(80)?.ifBlank { null } ?: string(R.string.untitled)

    /** A null [value] removes it. */
    private fun JSONObject.withLocal(name: String, value: Any?) = JSONObject(toString()).also { copy ->
        copy.put(LOCAL, (copy.optJSONObject(LOCAL) ?: JSONObject()).put(name, value))
    }

    private fun explain(failure: Exception) = when (failure) {
        is OpenRouter.Failure -> when (failure.status) {
            0 -> string(R.string.error_making, failure.message.orEmpty())
            401 -> string(R.string.error_key)
            402 -> string(R.string.error_credit)
            403 if "limit" in failure.message.orEmpty().lowercase() -> string(R.string.error_credit)
            404, 503 -> string(R.string.error_no_provider)
            429 -> string(R.string.error_limit)
            else -> string(R.string.error_openrouter, failure.status, failure.message.orEmpty())
        }
        is IOException -> string(R.string.error_connection)
        is JSONException -> string(R.string.error_answer)
        else -> throw failure
    }

    private fun string(id: Int, vararg values: Any) = getApplication<Application>().getString(id, *values)

    override fun onCleared() {
        if (isWorking) arriving?.salvage()?.let(::add)
        stop()
    }

    private companion object {
        const val MAX_STEPS = 8
        const val MAX_BYTES = 20_000_000L
        const val OPTION = "ai_option_"

        fun extensionOf(type: String) = when (type) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
    }
}
