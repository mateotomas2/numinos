package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The journal, a page for each day. It saves itself, and asks for your fingerprint to open. */
class JournalActivity : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    private val journal by lazy { Journal(this) }
    private val copies by lazy {
        FileCopies(this, EXPORT, "NuminOS ${getString(R.string.journal)}", R.plurals.journal_exported, R.string.journal_not_exported) {
            journal.days.sorted().map { Journal.fileNameOf(it) to journal.read(it) }
        }
    }
    private lateinit var editor: NoteEditor
    private var sheet: Sheet? = null

    private var day = LocalDate.now()
    private var isLoaded = false // Its page is in the field...
    private var saved = "" // ...and this is how it is in the file.

    private var isUnlocked = false
    private var leftAt = 0L
    private var wasToday = true // The page on screen when you left. The next day it gives way to the new one.
    private var shouldAsk = true // Only once each time you come, or cancelling would never end.
    private var asking: CancellationSignal? = null
    private var afterUnlocking: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.journal)
        findViewById<View>(R.id.root).keepClearOfSystemBars()
        // The recent apps don't show what you wrote.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        editor = NoteEditor(this) { save() }
        editor.field.imeOptions = editor.field.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING // Asks the keyboard not to learn from it.
        findViewById<View>(R.id.unlock).setOnClickListener { ask() }
        findViewById<View>(R.id.see_days).setOnClickListener { showDays() }
        findViewById<View>(R.id.add_question).setOnClickListener { showQuestions() }
        savedInstanceState?.getString(DAY)?.let { day = LocalDate.parse(it) }
        val left = lastNonConfigurationInstance as? Long // It was open, and Android only made it again, as when the night colors come.
        if (left != null) {
            unlock(savedInstanceState?.getInt(CURSOR))
            leftAt = left
        }
    }

    override fun onStart() {
        super.onStart()
        if (isUnlocked && SystemClock.elapsedRealtime() - leftAt > AWAY) lock()
    }

    /** From the home screen, always today's page. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sheet?.dismiss()
        shouldAsk = true
        if (day != LocalDate.now()) turnTo(LocalDate.now())
    }

    override fun onResume() {
        super.onResume()
        if (isUnlocked) showDate() else if (shouldAsk) ask()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    override fun onStop() {
        super.onStop()
        leftAt = SystemClock.elapsedRealtime()
        wasToday = day == LocalDate.now()
    }

    override fun onDestroy() {
        super.onDestroy()
        asking?.cancel()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any? = if (isUnlocked) leftAt else null

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        if (day != LocalDate.now()) state.putString(DAY, day.toString())
        state.putInt(CURSOR, editor.field.selectionEnd)
    }

    /** If the lock came while you chose the folder, the copies wait until you open it. */
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (isUnlocked) copies.onResult(requestCode, data) else afterUnlocking = { copies.onResult(requestCode, data) }
    }

    /** Android asks for the fingerprint, or for the PIN, pattern or password of the phone. */
    private fun ask() {
        if (asking != null) return
        shouldAsk = false
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            say(getString(R.string.journal_unprotected))
            return unlock()
        }
        val prompt = BiometricPrompt.Builder(this).setTitle(getString(R.string.journal)).setConfirmationRequired(false)
        if (Build.VERSION.SDK_INT >= 30) {
            prompt.setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            prompt.setDeviceCredentialAllowed(true)
        }
        val cancel = CancellationSignal()
        asking = cancel
        prompt.build().authenticate(cancel, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                asking = null
                if (!isDestroyed) unlock()
            }

            override fun onAuthenticationError(code: Int, message: CharSequence?) {
                asking = null
                val isCancelled = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                if (!isCancelled && !isDestroyed && message != null) say(message.toString())
            }
        })
    }

    private fun unlock(cursor: Int? = null) {
        isUnlocked = true
        leftAt = SystemClock.elapsedRealtime()
        showLock()
        if (!isLoaded) load(cursor)
        afterUnlocking?.invoke()
        afterUnlocking = null
    }

    private fun lock() {
        sheet?.dismiss()
        editor.hideKeyboard()
        if (save()) {
            isLoaded = false
            editor.field.open("")
            if (wasToday) day = LocalDate.now()
        }
        isUnlocked = false
        shouldAsk = true
        showLock()
    }

    private fun showLock() {
        findViewById<View>(R.id.page).visibility = visibleIf(isUnlocked)
        findViewById<View>(R.id.locked).visibility = visibleIf(!isUnlocked)
    }

    private fun turnTo(next: LocalDate) {
        if (!save()) return
        day = next
        isLoaded = false
        if (isUnlocked) load()
    }

    /** Today's page is to go on writing, and the others to read. */
    private fun load(cursor: Int? = null) {
        val markdown = journal.read(day)
        val isToday = day == LocalDate.now()
        editor.field.open(markdown, cursor ?: if (isToday) Int.MAX_VALUE else 0)
        saved = editor.field.text.toMarkdown()
        isLoaded = true
        showDate()
        if (isToday) return editor.startWriting()
        editor.hideKeyboard()
        findViewById<ScrollView>(R.id.scroll).scrollTo(0, 0)
    }

    private fun showDate() {
        val today = LocalDate.now()
        val locale = resources.configuration.locales[0]
        val pattern = DateFormat.getBestDateTimePattern(locale, if (day.year == today.year) "EEEEdMMMM" else "EEEEdMMMMy")
        val name = day.format(DateTimeFormatter.ofPattern(pattern, locale))
        findViewById<TextView>(R.id.day).text = if (day == today) getString(R.string.journal_today, name) else name.replaceFirstChar { it.uppercase(locale) }
    }

    /** False if it could not, and then the page has to stay. */
    private fun save(): Boolean {
        editor.stopWaiting()
        if (!isLoaded) return true
        val markdown = editor.field.text.toMarkdown()
        if (markdown == saved) return true
        try {
            journal.save(day, markdown)
        } catch (_: IOException) {
            say(getString(R.string.journal_not_saved))
            return false
        }
        saved = markdown
        return true
    }

    private fun show(next: Sheet, fill: Sheet.() -> Unit) {
        sheet?.dismiss()
        sheet = next
        next.fill()
        next.show()
    }

    private fun showDays() {
        save() // Its dot comes or goes.
        show(JournalDays(this, journal.days, day) { if (it != day) turnTo(it) }) {
            if (journal.days.isNotEmpty()) action(getString(R.string.notes_export), ::offerCopies)
        }
    }

    private fun offerCopies() = show(Sheet(this, getString(R.string.journal_copies))) {
        text(getString(R.string.journal_copies_about))
        button(getString(R.string.journal_choose_folder), copies::chooseFolder)
    }

    private fun showQuestions(): Unit = show(Sheet(this, getString(R.string.journal_add_question))) {
        for (question in journal.questions) action(question) {
            editor.field.addQuote(question)
            editor.startWriting()
        }
        heading(getString(R.string.journal_your_questions))
        action(getString(R.string.journal_edit_questions), ::editQuestions)
        action(getString(R.string.journal_ask_ideas)) { startActivity(Intent(this@JournalActivity, ChatActivity::class.java)) }
    }

    private fun editQuestions() = show(Sheet(this, getString(R.string.journal_your_questions))) {
        text(getString(R.string.journal_questions_about))
        val field = add<EditText>(R.layout.sheet_phrases)
        field.setHint(R.string.journal_question_hint)
        field.setText(journal.questions.joinToString("\n"))
        button(getString(R.string.save)) {
            journal.questions = field.text.lines()
            showQuestions()
        }
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun say(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val DAY = "day"
        const val CURSOR = "cursor"
        const val EXPORT = 1
        const val AWAY = 60_000L // Out of here for longer, it locks.
    }
}
