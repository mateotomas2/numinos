package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

/** Saves a [Backup] in a file and brings it back. The activity hands over its results. */
class BackupMenu(private val activity: Activity, private val actions: AppActions) {
    private val app = activity.applicationContext
    private val prefs = app.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val owner = OwnerCheck(activity)
    private val last get() = prefs.getLong("last", 0)

    /** That of the last copy, for the settings. */
    val lastDay: String
        get() = if (last == 0L) string(R.string.backup_never_short) else DateUtils.formatDateTime(activity, last, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)

    fun show() {
        if (work != null) return showWork(R.string.backup_saving) // Only that goes on without its sheet.
        open {
            text(string(R.string.backup_about))
            heading(if (last == 0L) string(R.string.backup_never) else activity.getString(R.string.backup_last, nameOf(last)))
            button(string(R.string.backup_save)) { check { choosePassword() } }
            action(string(R.string.backup_restore)) { check { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), RESTORE) } }
        }
    }

    /** As the journal does. */
    private fun check(onOwner: () -> Unit) = if (owner.isPossible) owner.ask(R.string.backup, R.string.backup_owner, onOwner) else onOwner()

    // Saving

    private fun choosePassword() = open {
        text(string(R.string.backup_password_about))
        val first = password(R.string.backup_password)
        val again = password(R.string.backup_password_again)
        val problem = problem()
        go(R.string.backup_choose_place) {
            val wrong = when {
                first.length() < SHORTEST -> R.string.backup_password_short
                first.text.toString() != again.text.toString() -> R.string.backup_password_differ
                else -> null
            }
            if (wrong != null) return@go problem.say(string(wrong))
            password = first.letters()
            dismiss()
            pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "NuminOS ${LocalDate.now()}.numinos"), SAVE)
        }
    }

    private fun save(place: Uri, password: CharArray) {
        val date = System.currentTimeMillis()
        begin(R.string.backup_saving, { work ->
            try {
                // One that is there already may be longer, so it is emptied first.
                (app.contentResolver.openOutputStream(place, "wt") ?: throw IOException()).use { Backup.save(app, it, password, date, work) }
            } catch (failure: Throwable) {
                forget(place)
                throw failure
            }
        }) { result, isWatched ->
            val leftOut = result.getOrNull()
            if (leftOut != null) prefs.edit { putLong("last", date) }
            val message = when {
                leftOut == null -> string(R.string.backup_not_saved)
                leftOut == 0 -> string(R.string.backup_saved)
                else -> string(R.string.backup_saved) + "\n\n" + app.resources.getQuantityString(R.plurals.backup_left_out, leftOut, leftOut)
            }
            if (result.exceptionOrNull() !is CancellationException) tell(message, isWatched)
        }
    }

    /** Half a copy is worse than none. */
    private fun forget(place: Uri) {
        runCatching { DocumentsContract.deleteDocument(app.contentResolver, place) }
    }

    // Bringing it back

    /** The [problem] is that of the last attempt. */
    private fun askPassword(place: Uri, date: Long, problem: Int? = null) = open {
        text(activity.getString(R.string.backup_from, nameOf(date)))
        text(string(R.string.backup_password_of))
        val field = password(R.string.backup_password)
        val said = problem()
        if (problem != null) said.say(string(problem))
        go(R.string.backup_check) {
            if (field.length() == 0) return@go
            val password = field.letters()
            dismiss()
            unpack(place, date, password)
        }
    }

    private fun read(place: Uri) = thread {
        val seal = runCatching { input(place).use(Seal::read) }
        activity.runOnUiThread {
            if (activity.isDestroyed) return@runOnUiThread
            seal.onSuccess { askPassword(place, it.date) }.onFailure { tell(string(reasonOf(it)), isWatched = true) }
        }
    }

    private fun unpack(place: Uri, date: Long, password: CharArray) {
        var mine: Backup.Work? = null
        val sheet = begin(R.string.backup_checking, { work -> input(place).use { Backup.unpack(app, it, password, work) } }) { result, _ ->
            val failure = result.exceptionOrNull()
            when {
                activity.isDestroyed || mine?.isCancelled == true -> Backup.discard(app)
                failure == null -> confirm(date)
                reasonOf(failure) == R.string.backup_wrong_password -> askPassword(place, date, R.string.backup_wrong_password)
                else -> tell(string(reasonOf(failure)), isWatched = true)
            }
        }
        mine = work
        sheet.setOnDismissListener { mine?.isCancelled = true }
    }

    private fun confirm(date: Long) = open {
        var isSure = false
        text(activity.getString(R.string.backup_from, nameOf(date)))
        text(string(R.string.backup_sure))
        go(R.string.backup_replace) {
            isSure = true
            runCatching { Backup.replace(activity) }.onFailure { tell(string(R.string.backup_not_restored), isWatched = true) } // From here nothing goes on.
        }
        action(string(android.R.string.cancel)) {}
        setOnDismissListener { if (!isSure) Backup.discard(app) }
    }

    private fun input(place: Uri) = app.contentResolver.openInputStream(place) ?: throw FileNotFoundException()

    private fun reasonOf(failure: Throwable) = (failure as? BackupFailure)?.reason ?: R.string.backup_not_restored

    // Both

    private fun pick(intent: Intent, request: Int) {
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
        } catch (_: ActivityNotFoundException) {
            tell(string(if (request == SAVE) R.string.backup_not_saved else R.string.backup_not_restored), isWatched = true)
        }
    }

    fun onResult(request: Int, data: Intent?) {
        if (request != SAVE && request != RESTORE) return
        val secret = password
        password = null
        val place = data?.data ?: return
        when {
            request == RESTORE -> read(place)
            secret != null -> save(place, secret)
            else -> { // Android closed NuminOS meanwhile, and the password is nowhere.
                thread { forget(place) }
                tell(string(R.string.backup_not_saved), isWatched = true)
            }
        }
    }

    /** Does the [task] apart, with its progress in a sheet, and then [onDone], which hears if somebody is still looking at it. */
    private fun <T> begin(title: Int, task: (Backup.Work) -> T, onDone: (Result<T>, Boolean) -> Unit): Sheet {
        val now = Backup.Work()
        work = now
        showWork(title)
        thread {
            val result = runCatching { task(now) }
            activity.runOnUiThread {
                work = null
                onDone(result, !activity.isDestroyed && watching?.isOpen == true)
                watching?.dismiss()
                watching = null
            }
        }
        return watching!!
    }

    private var watching: Sheet? = null

    private fun showWork(title: Int) = open {
        watching = this
        val now = work
        text(string(title))
        val bar = add<ProgressBar>(R.layout.sheet_progress)
        val look = object : Runnable {
            override fun run() {
                if (work !== now) return dismiss()
                bar.progress = now?.percent ?: 0
                bar.postDelayed(this, 100)
            }
        }
        bar.post(look)
        action(string(android.R.string.cancel)) { now?.isCancelled = true }
    }

    private fun tell(message: String, isWatched: Boolean) {
        if (isWatched) open { text(message) } else Toast.makeText(app, message, Toast.LENGTH_LONG).show()
    }

    private fun open(fill: Sheet.() -> Unit) = actions.show(string(R.string.backup), fill)

    private fun Sheet.password(hint: Int) = add<EditText>(R.layout.sheet_password).also {
        it.setHint(hint)
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun EditText.letters() = CharArray(length()) { text[it] }

    /** Room for what is wrong. */
    private fun Sheet.problem() = text("").also {
        it.visibility = View.GONE
        it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun TextView.say(problem: String) {
        text = problem
        visibility = View.VISIBLE
    }

    /** Like the button of any sheet, but this one stays open. */
    private fun Sheet.go(name: Int, onTap: () -> Unit) = add<TextView>(R.layout.sheet_button).run {
        setText(name)
        setOnClickListener { onTap() }
    }

    private fun nameOf(date: Long) = DateUtils.formatDateTime(activity, date, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)

    private fun string(id: Int) = app.getString(id)

    private companion object {
        const val SAVE = 11 // The books use 1, the notes 2 and the styles 3.
        const val RESTORE = 12
        const val SHORTEST = 8

        // They live as long as the process, as Android can make the screen again meanwhile, at night for example.
        var work: Backup.Work? = null
        var password: CharArray? = null // Only while you choose the place.
    }
}
