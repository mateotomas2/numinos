package io.github.mateotomas2.numinos.launcher

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.mateotomas2.numinos.launcher.ReplyBuilder.Companion.LOCAL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

/** Keeps the chat going while its screen comes and goes. Messages are kept as the API sent them, so nothing is lost. */
class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("launcher", Application.MODE_PRIVATE)
    private val secret = SecretStore(prefs)
    private val organizer = Organizer.of(app)
    private val tools = CategoryTools(app)
    private val chatFile = File(app.filesDir, "chat.json")
    private val catalogFile = File(app.cacheDir, "models.json")

    private var job: Job? = null
    private var stream: OpenRouter.Stream? = null
    private var chatNumber = 0 // Tells an answer that ends late that its chat is gone.

    /** Never change one of these objects: replace it, or the screen won't notice. */
    val messages = mutableStateListOf<JSONObject>()

    /** The answer that is arriving. */
    var partial by mutableStateOf<JSONObject?>(null)
        private set
    var isWorking by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var canUndo by mutableStateOf(organizer.canUndo)
        private set

    var isConnected by mutableStateOf(secret.read() != null)
        private set
    var isWaitingForCode by mutableStateOf(prefs.contains("openrouter_verifier"))
        private set

    var catalog by mutableStateOf(emptyList<Model>())
        private set
    var catalogError by mutableStateOf<String?>(null)
        private set
    var model by mutableStateOf(savedModel())
        private set
    var effort by mutableStateOf(prefs.getString("ai_effort", null))
        private set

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

    val cost get() = messages.sumOf { it.optJSONObject(LOCAL)?.optJSONObject("usage")?.optDouble("cost", 0.0) ?: 0.0 }

    init {
        // A chat that can't be read back is not worth failing to open for.
        runCatching { JSONArray(chatFile.readText()).objects() }.onSuccess { messages += it }
        runCatching { JSONArray(catalogFile.readText()).objects().map(Model::fromJson) }.onSuccess { catalog = it }
        if (messages.lastOrNull()?.text("role") in listOf("user", "tool")) error = string(R.string.error_interrupted)
    }

    fun refreshApps() {
        viewModelScope.launch { apps = withContext(Dispatchers.IO) { loadApps(getApplication()) } }
        canUndo = organizer.canUndo
    }

    // Connecting

    /** The verifier is saved because Android may close the app while you are in the browser. */
    fun startSignIn(): android.net.Uri {
        val verifier = OpenRouter.newVerifier()
        prefs.edit().putString("openrouter_verifier", verifier).apply()
        isWaitingForCode = true
        error = null
        return OpenRouter.signInPage(verifier)
    }

    fun useCode(code: String) {
        val verifier = prefs.getString("openrouter_verifier", null) ?: return
        if (code.isBlank() || isWorking) return
        work {
            secret.save(withContext(Dispatchers.IO) { OpenRouter.exchangeCode(code.trim(), verifier) })
            prefs.edit().remove("openrouter_verifier").apply()
            isWaitingForCode = false
            isConnected = true
        }
    }

    fun disconnect() {
        newChat()
        secret.clear()
        isConnected = false
    }

    // Settings

    fun refreshCatalog() {
        catalogError = null
        viewModelScope.launch {
            try {
                catalog = withContext(Dispatchers.IO) {
                    OpenRouter.models().also { all -> catalogFile.writeText(JSONArray(all.map { it.toJson() }).toString()) }
                }
                catalog.find { it.id == model.id }?.let(::choose)
            } catch (failure: Exception) {
                catalogError = explain(failure)
            }
        }
    }

    fun choose(chosen: Model) {
        model = chosen
        prefs.edit().putString("ai_model_details", chosen.toJson().toString()).apply()
    }

    fun chooseEffort(chosen: String) {
        effort = chosen
        prefs.edit().putString("ai_effort", chosen).apply()
    }

    fun shareOnlyPrivately(on: Boolean) {
        onlyPrivate = on
        prefs.edit().putBoolean("ai_private", on).apply()
    }

    fun shareWork(on: Boolean) {
        includeWork = on
        prefs.edit().putBoolean("ai_work", on).apply()
    }

    fun share(app: App, on: Boolean) {
        excluded = if (on) excluded - app.key else excluded + app.key
        prefs.edit().putStringSet("ai_excluded", excluded).apply()
    }

    private fun savedModel(): Model {
        val saved = prefs.getString("ai_model_details", null) ?: return Model.DEFAULT
        return Model.fromJson(JSONObject(saved))
    }

    // Talking

    fun send(text: String) {
        if (isWorking || text.isBlank()) return
        add(JSONObject().put("role", "user").put("content", text.trim()))
        tools.startTurn()
        answer()
    }

    fun retry() {
        if (!isWorking) answer()
    }

    fun stop() {
        val current = stream
        thread { current?.close() } // Closing a connection counts as network use.
        job?.cancel()
    }

    fun newChat() {
        stop()
        chatNumber++
        messages.clear()
        error = null
        save()
    }

    fun undo() {
        organizer.undo()
        canUndo = false
        val last = messages.indexOfLast { it.optJSONObject(LOCAL)?.has("changed") == true }
        if (last >= 0) messages[last] = messages[last].withLocal("undone", true)
        save()
    }

    /** Lets the model answer and use its tools as many times as it needs, up to a limit. */
    private fun answer() = work {
        val chat = chatNumber
        try {
            for (step in 1..MAX_STEPS) {
                val reply = ask()
                add(reply)
                val calls = reply.optJSONArray("tool_calls")?.objects().orEmpty()
                for (call in calls) {
                    val outcome = tools.run(call)
                    val shown = JSONObject().put("title", outcome.title).put("lines", JSONArray(outcome.lines)).put("failed", outcome.failed)
                    add(
                        JSONObject().put("role", "tool").put("tool_call_id", call.getString("id"))
                            .put("content", outcome.answer).put(LOCAL, shown),
                    )
                }
                if (calls.isEmpty()) break
            }
        } finally {
            if (tools.changed.isNotEmpty() && chat == chatNumber) {
                messages[messages.lastIndex] = messages.last().withLocal("changed", tools.changed.size)
                canUndo = organizer.canUndo
                save()
            }
        }
    }

    private suspend fun ask(): JSONObject {
        val key = secret.read() ?: throw OpenRouter.Failure(401, "")
        if (apps.all.isEmpty()) apps = withContext(Dispatchers.IO) { loadApps(getApplication()) }
        tools.apps = candidates.filter { it.key !in excluded }
        val chat = chatNumber
        val reply = ReplyBuilder(model.id)
        val current = OpenRouter.Stream(key, request()).also { stream = it }
        partial = reply.snapshot()
        try {
            withContext(Dispatchers.IO) {
                var shownAt = 0L
                current.read(reply) {
                    // Drawing every single word would only make the phone work harder.
                    if (System.currentTimeMillis() - shownAt > 60) {
                        shownAt = System.currentTimeMillis()
                        partial = reply.snapshot()
                    }
                }
            }
            return reply.snapshot()
        } catch (failure: Exception) {
            if (chat == chatNumber) reply.salvage()?.let(::add)
            throw failure
        } finally {
            partial = null
            stream = null
        }
    }

    private fun request(): JSONObject {
        val language = getApplication<Application>().resources.configuration.locales[0].getDisplayLanguage(Locale.ENGLISH)
        val system = JSONObject().put("role", "system").put("content", tools.instructions(language))
        val provider = JSONObject().put("require_parameters", true)
        if (onlyPrivate) provider.put("zdr", true).put("data_collection", "deny")
        val request = JSONObject()
            .put("model", model.id)
            .put("stream", true)
            .put("provider", provider)
            .put("messages", JSONArray(listOf(system) + messages.map(::forModel)))
            .put("tools", CategoryTools.DEFINITIONS)
        if (model.efforts.isNotEmpty()) currentEffort?.let { request.put("reasoning", JSONObject().put("effort", it)) }
        return request
    }

    /** Reasoning only makes sense to the model that wrote it. */
    private fun forModel(message: JSONObject): JSONObject {
        val copy = JSONObject(message.toString())
        val local = copy.remove(LOCAL) as JSONObject?
        if (copy.has("reasoning_details") || local?.has("stopped") == true) copy.remove("reasoning")
        if (local?.text("model") != model.id) {
            copy.remove("reasoning")
            copy.remove("reasoning_details")
        }
        return copy
    }

    private fun work(task: suspend () -> Unit) {
        error = null
        isWorking = true
        val previous = job
        job = viewModelScope.launch {
            previous?.join()
            isWorking = true
            try {
                task()
            } catch (failure: Exception) {
                // Stopping closes the connection, which can look like any other failure.
                val wasLeftWaiting = messages.lastOrNull()?.text("role") in listOf("user", "tool")
                error = if (isActive) explain(failure) else string(R.string.stopped).takeIf { wasLeftWaiting }
            } finally {
                isWorking = false
            }
        }
    }

    private fun add(message: JSONObject) {
        messages += message
        save()
    }

    private fun save() = chatFile.writeText(JSONArray(messages.toList()).toString())

    private fun JSONObject.withLocal(name: String, value: Any) = JSONObject(toString()).also { copy ->
        copy.put(LOCAL, (copy.optJSONObject(LOCAL) ?: JSONObject()).put(name, value))
    }

    private fun explain(failure: Exception) = when (failure) {
        is OpenRouter.Failure -> when (failure.status) {
            401 -> string(R.string.error_key)
            402 -> string(R.string.error_credit)
            404, 503 -> string(R.string.error_no_provider)
            429 -> string(R.string.error_limit)
            else -> string(R.string.error_openrouter, failure.status, failure.message.orEmpty())
        }
        is IOException -> string(R.string.error_connection)
        is JSONException -> string(R.string.error_answer)
        else -> throw failure
    }

    private fun string(id: Int, vararg values: Any) = getApplication<Application>().getString(id, *values)

    override fun onCleared() = stop()

    private companion object {
        const val MAX_STEPS = 8
    }
}
