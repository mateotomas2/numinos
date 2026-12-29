package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.concurrent.thread

/** Looks for what you write, by its meaning, in everything of yours at once. The journal only after your fingerprint. */
class SearchActivity : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    private val search by lazy { Search.of(this) }
    private val scope = MainScope()
    private val owner by lazy { OwnerCheck(this) }
    private val videoMenu by lazy { VideoMenu(this, allow = ::allowVideo) }
    private val actions by lazy { AppActions(this, open = { start(it) }, onOrganized = {}, onMissing = {}) }
    private lateinit var field: EditText
    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private lateinit var alsoJournal: View

    private var withJournal = false
    private var leftAt = 0L
    private var looking: Job? = null
    private var wasReading = false
    private val onChange = ::showState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.search)
        findViewById<View>(R.id.root).keepClearOfSystemBars()
        // The recent apps don't show what you found.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        field = findViewById(R.id.field)
        results = findViewById(R.id.results)
        status = findViewById(R.id.status)
        alsoJournal = findViewById(R.id.also_journal)
        alsoJournal.setOnClickListener { addJournal() }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = look(after = PAUSE)
        })
        field.setOnEditorActionListener { _, _, _ ->
            look()
            hideKeyboard()
            true
        }
        field.requestFocus()
        search.prepare()
    }

    override fun onStart() {
        super.onStart()
        if (!search.isOn) return finish()
        if (withJournal && SystemClock.elapsedRealtime() - leftAt > JournalActivity.AWAY) {
            withJournal = false
            results.removeAllViews()
        }
        search.listeners += onChange
        showState()
        look() // Something may have changed meanwhile.
    }

    override fun onStop() {
        super.onStop()
        leftAt = SystemClock.elapsedRealtime()
        search.listeners -= onChange
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        owner.cancel()
    }

    /** While it still reads, it looks again from time to time. */
    private fun showState() {
        val left = (search.state as? Search.State.On)?.left ?: return finish()
        status.text = if (left > 0) resources.getQuantityString(R.plurals.search_left, left, left) else null
        status.visibility = visibleIf(left > 0)
        val hasEnded = wasReading && left == 0
        wasReading = left > 0
        if (hasEnded || left > 0 && left % 20 == 0) look()
    }

    private fun look(after: Long = 0) {
        looking?.cancel()
        val question = field.text.toString()
        val places = if (withJournal) Place.entries.toSet() else Place.entries.toSet() - Place.JOURNAL
        alsoJournal.visibility = visibleIf(!withJournal && question.isNotBlank())
        if (question.isBlank()) return show(emptyList(), null)
        looking = scope.launch {
            delay(after)
            val hits = search.find(question, places)
            show(hits.orEmpty(), if (hits == null) R.string.search_error else if (hits.isEmpty()) R.string.nothing_found else null)
        }
    }

    private fun show(hits: List<Hit>, message: Int?) {
        results.removeAllViews()
        findViewById<ScrollView>(R.id.scroll).scrollTo(0, 0)
        findViewById<TextView>(R.id.nothing_found).run {
            visibility = visibleIf(message != null)
            if (message != null) setText(message)
        }
        for (hit in hits) {
            val row = layoutInflater.inflate(R.layout.search_row, results, false)
            row.findViewById<TextView>(R.id.place).setText(hit.place.label)
            row.findViewById<TextView>(R.id.title).text = hit.title.ifEmpty { getString(R.string.note_untitled) }
            row.findViewById<TextView>(R.id.part).run {
                val rest = hit.text.lines().filter { it != hit.title }.joinToString(" ")
                text = rest
                visibility = visibleIf(rest.isNotEmpty() && hit.place != Place.VIDEOS)
            }
            row.setOnClickListener { open(hit) }
            results.addView(row)
        }
    }

    private fun open(hit: Hit) {
        hideKeyboard()
        when (hit.place) {
            Place.NOTES -> NoteActivity.open(this, hit.key)
            Place.VIDEOS -> Videos(this).find(hit.key)?.let(videoMenu::play)
            Place.BOOKS -> Books(this).all.find { it.path == hit.key }?.let { ReaderActivity.open(this, it) }
            Place.CHATS -> ChatActivity.open(this, hit.key)
            Place.JOURNAL -> JournalActivity.open(this, LocalDate.parse(hit.key))
        }
    }

    private fun addJournal() {
        fun add() {
            withJournal = true
            look()
        }
        if (owner.isPossible) owner.ask(R.string.journal) { add() } else add()
    }

    /** Its limit counts the same from here. */
    private fun allowVideo(open: () -> Unit) {
        val name = VideoPlayer.packageOf(this)
        thread {
            val player = loadApps(applicationContext).all.find { it.packageName == name && it.isMeasured }
            runOnUiThread { if (!isDestroyed) if (player == null) open() else actions.withinLimit(player, open = open) }
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    private companion object {
        const val PAUSE = 350L // Without writing, before it looks.
    }
}
