package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

/** A chat that arranges the apps into categories, with a model of your choice through your own OpenRouter account. */
class ChatActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }
    private val secret by lazy { SecretStore(prefs) }
    private val organizer by lazy { Organizer.of(this) }

    private lateinit var disconnected: View
    private lateinit var pasteCode: View
    private lateinit var code: EditText
    private lateinit var connected: View
    private lateinit var settings: View
    private lateinit var settingsToggle: TextView
    private lateinit var scroll: ScrollView
    private lateinit var chat: LinearLayout
    private lateinit var organizeAll: View
    private lateinit var message: EditText
    private lateinit var sendButton: View
    private lateinit var model: TextView
    private lateinit var onlyPrivate: CheckBox
    private lateinit var includeWork: CheckBox
    private lateinit var sending: TextView
    private lateinit var status: TextView
    private lateinit var undo: View

    private var apps = Apps(emptyList(), null, false)
    private var isBusy = false
    private var inSettings = false
    private val messages = mutableListOf<JSONObject>()
    private val tools by lazy { CategoryTools(organizer) }

    /** Apps you chose not to send. */
    private var excluded: Set<String>
        get() = prefs.getStringSet("ai_excluded", null).orEmpty()
        set(value) = prefs.edit().putStringSet("ai_excluded", value).apply()

    private val candidates get() = apps.all.filter { includeWork.isChecked || !it.isWork }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.chat)
        findViewById<View>(R.id.root).keepClearOfSystemBars()
        disconnected = findViewById(R.id.disconnected)
        pasteCode = findViewById(R.id.paste_code)
        code = findViewById(R.id.code)
        connected = findViewById(R.id.connected)
        settings = findViewById(R.id.settings)
        settingsToggle = findViewById(R.id.settings_toggle)
        settingsToggle.setOnClickListener { inSettings = !inSettings; status.text = ""; refresh() }
        scroll = findViewById(R.id.scroll)
        chat = findViewById(R.id.chat)
        organizeAll = findViewById(R.id.organize_all)
        organizeAll.setOnClickListener { send(getString(R.string.organize_all)) }
        message = findViewById(R.id.message)
        sendButton = findViewById(R.id.send)
        sendButton.setOnClickListener { send(message.text.toString()) }
        model = findViewById(R.id.model)
        onlyPrivate = findViewById(R.id.only_private)
        includeWork = findViewById(R.id.include_work)
        sending = findViewById(R.id.sending)
        status = findViewById(R.id.status)
        undo = findViewById(R.id.undo)

        findViewById<View>(R.id.connect).setOnClickListener { openSignIn() }
        findViewById<View>(R.id.use_code).setOnClickListener { useCode() }
        onlyPrivate.isChecked = prefs.getBoolean("ai_private", true)
        onlyPrivate.setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("ai_private", on).apply() }
        includeWork.isChecked = prefs.getBoolean("ai_work", false)
        includeWork.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("ai_work", on).apply()
            refresh()
        }
        model.setOnClickListener { loadModels() }
        sending.setOnClickListener { chooseApps() }
        undo.setOnClickListener {
            organizer.undo()
            status.setText(R.string.undone)
            refresh()
        }
        findViewById<View>(R.id.disconnect).setOnClickListener {
            secret.clear()
            status.setText(R.string.disconnected)
            refresh()
        }
    }

    override fun onStart() {
        super.onStart()
        refresh()
        thread {
            val loaded = loadApps(applicationContext)
            runOnUiThread {
                apps = loaded
                refresh()
            }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        if (inSettings) settingsToggle.performClick() else super.onBackPressed()
    }

    private fun refresh() {
        val isConnected = secret.read() != null
        disconnected.visibility = visibleIf(!isConnected)
        pasteCode.visibility = visibleIf(prefs.contains("openrouter_verifier"))
        if (!isConnected) inSettings = false
        settingsToggle.visibility = visibleIf(isConnected)
        settingsToggle.setText(if (inSettings) R.string.close_settings else R.string.settings)
        settings.visibility = visibleIf(isConnected && inSettings)
        connected.visibility = visibleIf(isConnected && !inSettings)
        chat.visibility = connected.visibility
        organizeAll.visibility = visibleIf(isConnected && !inSettings && messages.isEmpty())
        model.text = prefs.getString("ai_model_name", null) ?: OpenRouter.DEFAULT_MODEL
        includeWork.visibility = visibleIf(apps.workProfile != null)
        val count = candidates.count { it.key !in excluded }
        sending.text = resources.getQuantityString(R.plurals.sending, count, count)
        for (button in listOf(sendButton, organizeAll)) {
            button.isEnabled = !isBusy && count > 0
            button.alpha = if (button.isEnabled) 1f else 0.5f
        }
        undo.visibility = visibleIf(!isBusy && !inSettings && organizer.canUndo)
        status.visibility = visibleIf(status.text.isNotEmpty())
    }

    /** The verifier is saved because Android may close this screen while you are in the browser. */
    private fun openSignIn() {
        val verifier = OpenRouter.newVerifier()
        prefs.edit().putString("openrouter_verifier", verifier).apply()
        status.text = ""
        try {
            startActivity(Intent(Intent.ACTION_VIEW, OpenRouter.signInPage(verifier)))
        } catch (_: ActivityNotFoundException) {
            status.setText(R.string.no_browser)
        }
        refresh()
    }

    private fun useCode() {
        val verifier = prefs.getString("openrouter_verifier", null) ?: return
        val pasted = code.text.toString().trim()
        if (pasted.isEmpty()) return
        inBackground(R.string.connecting, { OpenRouter.exchangeCode(pasted, verifier) }) { key ->
            secret.save(key)
            prefs.edit().remove("openrouter_verifier").apply()
            code.text.clear()
            status.setText(R.string.connected)
        }
    }

    private fun loadModels() {
        val private = onlyPrivate.isChecked
        inBackground(R.string.loading_models, { OpenRouter.models(private) }) { models ->
            status.text = ""
            if (!isFinishing && !isDestroyed) chooseModel(models)
        }
    }

    private fun chooseModel(models: List<OpenRouter.Model>) {
        val content = layoutInflater.inflate(R.layout.choose_model, null)
        val adapter = ArrayAdapter<String>(this, R.layout.model_row)
        var shown = emptyList<OpenRouter.Model>()
        fun show(query: String) {
            shown = models.filter { query.trim().lowercase() in it.name.lowercase() }
            adapter.clear()
            adapter.addAll(shown.map { "${it.name}\n${price(it)}" })
        }
        show("")
        val dialog = AlertDialog.Builder(this).setTitle(R.string.model).setView(content).create()
        content.findViewById<EditText>(R.id.model_filter).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) = show(s.toString())
        })
        content.findViewById<ListView>(R.id.models).run {
            this.adapter = adapter
            setOnItemClickListener { _, _, position, _ ->
                val chosen = shown[position]
                prefs.edit().putString("ai_model", chosen.id).putString("ai_model_name", chosen.name).apply()
                messages.clear() // Another model may not accept this one's half of the chat.
                chat.removeAllViews()
                dialog.dismiss()
                refresh()
            }
        }
        dialog.show()
    }

    private fun price(model: OpenRouter.Model): String {
        if (model.promptPrice == 0.0 && model.answerPrice == 0.0) return getString(R.string.free)
        return getString(R.string.price, model.promptPrice * 1_000_000, model.answerPrice * 1_000_000)
    }

    private fun chooseApps() {
        val options = candidates
        val sent = BooleanArray(options.size) { options[it].key !in excluded }
        AlertDialog.Builder(this)
            .setTitle(R.string.apps_to_send)
            .setMultiChoiceItems(options.map { it.label }.toTypedArray(), sent) { _, which, on -> sent[which] = on }
            .setPositiveButton(R.string.save) { _, _ ->
                val left = options.filterIndexed { i, _ -> !sent[i] }.map { it.key }
                excluded = excluded - options.map { it.key }.toSet() + left
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun send(text: String) {
        if (isBusy || text.isBlank()) return
        messages += JSONObject().put("role", "user").put("content", text.trim())
        message.text.clear()
        say(text.trim(), R.layout.chat_mine)
        tools.startTurn()
        askModel(stepsLeft = 8)
    }

    /** Asks for the next message, runs the changes it wants and asks again, until it answers with words. */
    private fun askModel(stepsLeft: Int) {
        val key = secret.read() ?: return refresh()
        tools.apps = candidates.filter { it.key !in excluded }
        val language = resources.configuration.locales[0].getDisplayLanguage(Locale.ENGLISH)
        val system = JSONObject().put("role", "system").put("content", tools.instructions(language))
        val conversation = JSONArray(listOf(system) + messages)
        val modelId = prefs.getString("ai_model", null) ?: OpenRouter.DEFAULT_MODEL
        val private = onlyPrivate.isChecked
        inBackground(R.string.thinking, { OpenRouter.chat(key, modelId, private, conversation, CategoryTools.DEFINITIONS) }) { reply ->
            messages += reply // Whole, because some models need their own reasoning back.
            val calls = reply.optJSONArray("tool_calls")?.objects().orEmpty()
            for (call in calls) {
                messages += JSONObject().put("role", "tool").put("tool_call_id", call.getString("id")).put("content", tools.run(call))
            }
            if (calls.isNotEmpty() && stepsLeft > 1) {
                askModel(stepsLeft - 1)
            } else {
                val words = if (reply.isNull("content")) "" else reply.optString("content").trim()
                if (words.isNotEmpty()) say(words, R.layout.chat_reply)
                status.text = tools.changed.size.let { if (it == 0) "" else resources.getQuantityString(R.plurals.changed, it, it) }
            }
        }
    }

    private fun say(text: String, layout: Int) {
        val line = layoutInflater.inflate(layout, chat, false) as TextView
        line.text = text
        chat.addView(line)
    }

    private fun <T> inBackground(message: Int, work: () -> T, done: (T) -> Unit) {
        if (isBusy) return
        isBusy = true
        status.setText(message)
        refresh()
        thread {
            val result = runCatching(work)
            runOnUiThread {
                isBusy = false
                result.fold(done) { status.text = explain(it); takeBackUnanswered() }
                refresh()
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    /** A message that got no answer goes back to the text field, so you can send it again. */
    private fun takeBackUnanswered() {
        if (messages.lastOrNull()?.optString("role") != "user") return
        message.setText(messages.removeAt(messages.lastIndex).getString("content"))
        chat.removeViewAt(chat.childCount - 1)
    }

    private fun explain(error: Throwable) = when (error) {
        is OpenRouter.Failure -> when (error.status) {
            401 -> getString(R.string.error_key)
            402 -> getString(R.string.error_credit)
            404, 503 -> getString(R.string.error_no_provider)
            429 -> getString(R.string.error_limit)
            else -> getString(R.string.error_openrouter, error.status, error.message)
        }
        is IOException -> getString(R.string.error_connection)
        is JSONException -> getString(R.string.error_answer)
        else -> throw error
    }
}
