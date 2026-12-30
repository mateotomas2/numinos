package io.github.mateotomas2.numinos.launcher

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** Keeps the chats going while the screen comes and goes, and holds what they share: the settings, the models and the drafts. */
class ChatViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {

    /** What the key has spent and what it may still spend, in dollars. No limit when [left] is null. */
    data class Account(val spent: Double, val left: Double?)

    private val prefs = app.getSharedPreferences("launcher", Application.MODE_PRIVATE)
    val secret = SecretStore(prefs)
    private val undo = ToolUndo(app)
    val store = ChatStore(File(app.filesDir, "chats"))
    private val draftFolder = File(app.cacheDir, "drafts")
    private val catalogFile = File(app.cacheDir, "models_2.json")

    /** The chats that are working or on screen. The others are only in the [store]. */
    private val open = mutableMapOf<String, Conversation>()
    private var isVisible = false
    private var hiddenAt = 0L

    private var current by mutableStateOf(Conversation(this, UUID.randomUUID().toString()))
    var chats by mutableStateOf(emptyList<ChatStore.Summary>())
        private set

    /** Chats that ended while you weren't looking. */
    var unseen by mutableStateOf(emptySet<String>())
        private set

    val chatId get() = current.id
    val messages: List<JSONObject> get() = current.messages
    val partial get() = current.partial
    val making get() = current.making
    val isWorking get() = current.isWorking || isConnecting
    val asking get() = current.asking
    val error get() = connectionError ?: current.error

    /** What can be undone is only the last change, whichever chat made it. */
    var changedBy by mutableStateOf(undo.changedBy)
    val canUndo get() = changedBy == chatId

    fun isAsking(id: String) = open[id]?.asking != null
    fun isWorking(id: String) = open[id]?.isWorking == true

    /** Photos and videos to send with the next message. */
    val drafts = mutableStateListOf<Media>()

    /** What another screen has started to write for you. */
    var start by mutableStateOf<String?>(null)
    var isAttaching by mutableStateOf(false)
        private set
    var attachError by mutableStateOf<String?>(null)
        private set

    var isConnected by mutableStateOf(secret.read() != null)
        private set
    private var isConnecting by mutableStateOf(false)
    private var connectionError by mutableStateOf<String?>(null)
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

    /** What the model may not even ask for. */
    val never get() = if (Access.APPS in chosenNever) chosenNever + Access.USAGE else chosenNever // The times come with the names of the apps.
    private var chosenNever by mutableStateOf(prefs.getStringSet("ai_never", null).orEmpty().mapNotNull { name -> Access.entries.find { it.name == name } }.toSet())

    /** What you have allowed in each chat, until Android closes the app. */
    private val allowed = mutableMapOf<String, Set<Access>>()
    var excluded by mutableStateOf(prefs.getStringSet("ai_excluded", null).orEmpty())
        private set

    /** The apps you could share, before leaving out the [excluded] ones. */
    val candidates get() = apps.all.filter { includeWork || !it.isWork }

    suspend fun appsToShare(): List<App> {
        if (apps.all.isEmpty()) apps = withContext(Dispatchers.IO) { loadApps(getApplication()) }
        return candidates.filter { it.key !in excluded }
    }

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
        val last = saved.get<String>("chat") ?: store.list().firstOrNull()?.id?.takeIf { id -> runCatching { store.read(id).pendingVideo() }.getOrNull() != null }
        if (last != null) open(last) else show(current)
    }

    /** Before 0.7 there was only one chat. */
    private fun moveOldChat() {
        val old = File(getApplication<Application>().filesDir, "chat.json")
        if (!old.exists()) return
        runCatching { JSONArray(old.readText()).objects() }.onSuccess { if (it.isNotEmpty()) store.write(UUID.randomUUID().toString(), titleOf(it), it) }
        old.delete()
    }

    fun refreshApps() {
        viewModelScope.launch { apps = withContext(Dispatchers.IO) { loadApps(getApplication()) } }
        changedBy = undo.changedBy // You may have changed the same things yourself.
    }

    // Moving between chats

    fun onShown() {
        isVisible = true
        // As the journal itself does, it asks for your fingerprint again.
        if (SystemClock.elapsedRealtime() - hiddenAt > JournalActivity.AWAY) takeBack(Access.JOURNAL)
        refreshApps()
        current.resume() // Android may have cut the connection while you were away, but a video goes on.
    }

    fun onHidden() {
        isVisible = false
        hiddenAt = SystemClock.elapsedRealtime()
        unseen = unseen - chatId
    }

    /** You came from the home screen: a new chat, unless this one is working or has just ended without you seeing it. */
    fun enter() {
        if (!isWorking && chatId !in unseen) newChat()
        unseen = unseen - chatId
    }

    fun newChat() = show(Conversation(this, UUID.randomUUID().toString()))

    fun open(id: String) {
        if (id == chatId) return
        val running = open[id]
        show(running ?: Conversation(this, id))
        if (running == null) current.load()
        unseen = unseen - id
    }

    /** The chat you leave goes on by itself if it is working. */
    private fun show(chat: Conversation) {
        if (!current.isWorking) open -= current.id
        open[chat.id] = chat
        current = chat
        connectionError = null
        saved["chat"] = chat.id
    }

    fun delete(id: String) {
        open[id]?.discard()
        if (id == chatId) newChat()
        open -= id
        unseen = unseen - id
        store.delete(id)
        allowed -= id
        undo.forget(id)
        refreshChats()
    }

    fun refreshChats() {
        viewModelScope.launch { chats = withContext(Dispatchers.IO) { store.list() } }
    }

    fun media(name: String) = current.media(name)

    // Connecting

    /** The verifier is saved because Android may close the app while you are in the browser. */
    fun startSignIn(): Uri {
        val verifier = OpenRouter.newVerifier()
        prefs.edit { putString("openrouter_verifier", verifier) }
        isWaitingForCode = true
        connectionError = null
        return OpenRouter.signInPage(verifier)
    }

    fun useCode(code: String) {
        val verifier = prefs.getString("openrouter_verifier", null) ?: return
        if (code.isBlank() || isConnecting) return
        connectionError = null
        isConnecting = true
        viewModelScope.launch {
            try {
                secret.save(withContext(Dispatchers.IO) { OpenRouter.exchangeCode(code.trim(), verifier) })
                prefs.edit { remove("openrouter_verifier") }
                isWaitingForCode = false
                isConnected = true
            } catch (failure: Exception) {
                connectionError = explain(failure)
            } finally {
                isConnecting = false
            }
        }
    }

    fun disconnect() {
        open.values.toList().forEach { it.stop() } // Each leaves the list as it ends.
        allowed.clear()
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

    /** What you allowed was for a model that forgets it. One that may keep it has to ask again, before it gets what is in the chats. */
    fun choose(chosen: Model) {
        if (model.isPrivate && !chosen.isPrivate) allowed.clear()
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
        if (!on) allowed.clear()
        prefs.edit { putBoolean("ai_private", on) }
        if (on && !model.isPrivate) choose(Model.DEFAULT)
    }

    fun shareWork(on: Boolean) {
        includeWork = on
        prefs.edit { putBoolean("ai_work", on) }
    }

    /** Turning it off also takes back what you had allowed. */
    fun letAsk(access: Access, on: Boolean) {
        chosenNever = if (on) chosenNever - access else chosenNever + access
        if (!on) takeBack(*never.toTypedArray())
        prefs.edit { putStringSet("ai_never", chosenNever.map { it.name }.toSet()) }
    }

    private fun takeBack(vararg access: Access) {
        for (id in allowed.keys.toList()) allowed[id] = allowed.getValue(id) - access.toSet()
    }

    fun allowedIn(id: String) = allowed[id].orEmpty() - never

    fun allow(id: String, access: Access) {
        if (access !in never) allowed[id] = allowed[id].orEmpty() + access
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
        attachError = null
        try {
            drafts += media.copyTo(draftFolder)
        } catch (_: IOException) {
            attachError = string(R.string.error_attach)
        }
    }

    fun detach(media: Media) {
        drafts -= media
        media.file.delete()
    }

    // Talking

    /** False if it couldn't, and then what you wrote has to stay. */
    fun send(text: String): Boolean {
        if (isWorking || isAttaching || obstacle != null || (text.isBlank() && drafts.isEmpty())) return false
        attachError = null
        // They are in the cache, which Android and the cleaners may empty.
        if (drafts.removeAll { !it.file.exists() }) {
            attachError = string(R.string.error_attach)
            return false
        }
        val copies = mutableListOf<Media>()
        try {
            for (draft in drafts) copies += draft.copyTo(store.mediaOf(chatId))
            current.send(text.trim(), copies.map { it.file.name })
        } catch (_: IOException) {
            copies.forEach { it.file.delete() }
            attachError = string(R.string.error_not_sent)
            return false
        }
        drafts.forEach { it.file.delete() }
        drafts.clear()
        return true
    }

    fun retry() = current.retry()

    fun stop() = current.stop()

    fun undo() = current.undo()

    fun decide(access: Access, isAllowed: Boolean) = current.decide(access, isAllowed)

    fun onAsking(chat: Conversation) {
        if (!isVisible || chat != current) unseen = unseen + chat.id
    }

    /** Every chat calls this when it stops working. */
    fun onEnded(chat: Conversation) {
        val isSeen = isVisible && chat == current
        if (!isSeen) unseen = unseen + chat.id
        if (chat != current) open -= chat.id // It is saved, so it can be read again.
        refreshChats()
    }

    fun explain(failure: Exception) = when (failure) {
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
        else -> string(R.string.error_unknown) // Better than closing the app.
    }

    fun string(id: Int, vararg values: Any) = getApplication<Application>().getString(id, *values)

    fun titleOf(messages: List<JSONObject>) =
        messages.firstOrNull { it.text("role") == "user" }?.text("content")?.take(80)?.ifBlank { null } ?: string(R.string.untitled)

    override fun onCleared() = open.values.forEach { it.keepAndStop() }

    companion object {
        /** For all the photos and videos in one request. */
        const val MAX_BYTES = 20_000_000L
        private const val OPTION = "ai_option_"
    }
}
