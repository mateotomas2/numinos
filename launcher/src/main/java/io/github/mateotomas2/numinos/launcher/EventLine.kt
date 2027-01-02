package io.github.mateotomas2.numinos.launcher

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import java.util.Date
import kotlin.concurrent.thread

/** The next event of today, in [view]. It is off until you ask for it in the settings. [openCalendar] opens it on today, that of work or yours. */
class EventLine(
    private val activity: Activity,
    private val view: TextView,
    private val prefs: SharedPreferences,
    private val actions: AppActions,
    private val apps: () -> Apps,
    private val openCalendar: (isWork: Boolean) -> Unit,
) {
    private val events = Events(activity.applicationContext)
    private val handler = Handler(Looper.getMainLooper())
    private val again = Runnable(::refresh)
    private var event: Event? = null
    private var turns = 0
    private var isStarted = false
    private var isHearing = false

    private val changes = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(again)
            handler.postDelayed(again, SETTLED) // They come in bunches.
        }
    }

    private var isWanted
        get() = prefs.getBoolean(KEY, false)
        set(value) = prefs.edit { putBoolean(KEY, value) }

    private val isOn get() = isWanted && events.isAllowed

    /** For the list of settings. */
    val state get() = activity.getString(if (isOn) R.string.event_on else R.string.search_off)

    private val hasWork get() = apps().run { workProfile != null && !isWorkPaused }

    init {
        view.setOnClickListener { event?.let(::open) }
    }

    fun start() {
        isStarted = true
        refresh()
    }

    fun stop() {
        isStarted = false
        handler.removeCallbacks(again)
        if (isHearing) activity.contentResolver.unregisterContentObserver(changes)
        isHearing = false
    }

    fun refresh() {
        handler.removeCallbacks(again)
        val turn = ++turns
        show(event.takeIf { isOn }) // That of before may be over.
        if (!isOn || !isStarted) return
        if (!isHearing) {
            isHearing = true
            for (one in listOf(CalendarContract.CONTENT_URI, Uri.parse("content://${CalendarContract.AUTHORITY}/enterprise"))) {
                runCatching { activity.contentResolver.registerContentObserver(one, true, changes) }
            }
        }
        val hasWork = hasWork
        thread {
            val next = events.next(hasWork)
            activity.runOnUiThread { if (turn == turns && isStarted) show(next) }
        }
    }

    private fun show(next: Event?) {
        handler.removeCallbacks(again)
        val now = System.currentTimeMillis()
        event = next?.takeIf { it.goneAt > now }
        val one = event
        view.visibility = visibleIf(one != null)
        if (one == null) return
        val title = one.title.ifEmpty { activity.getString(R.string.event_untitled) }
        val time = if (one.begin <= now) activity.getString(R.string.event_now) else DateFormat.getTimeFormat(activity).format(Date(one.begin))
        view.text = activity.getString(R.string.event_line, time, if (one.isWork) activity.getString(R.string.app_work, title) else title)
        if (isStarted) handler.postDelayed(again, (if (one.begin > now) one.begin else one.goneAt) - now + 50)
    }

    private fun open(one: Event) {
        if (one.isWork) return openCalendar(true) // Android only shows one event of theirs to apps that are also in that profile.
        val intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, one.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, one.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, one.end)
        runCatching { activity.startActivity(intent) }.onFailure { openCalendar(false) }
    }

    fun showSettings() = actions.show(activity.getString(R.string.event)) {
        text(activity.getString(R.string.event_about))
        if (!isOn) return@show button(activity.getString(R.string.allow), ::turnOn)
        val work = heading("")
        work.visibility = View.GONE
        fun tell(what: Int) {
            work.setText(what)
            work.visibility = View.VISIBLE
        }
        if (hasWork) thread {
            val can = events.canSeeWork()
            activity.runOnUiThread { tell(if (can) R.string.event_work else R.string.event_no_work) }
        } else if (apps().workProfile != null) tell(R.string.event_work_paused)
        action(activity.getString(R.string.dont_show)) {
            isWanted = false
            refresh()
        }
    }

    private fun turnOn() {
        isWanted = true
        if (events.isAllowed) refresh() else activity.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQUEST)
    }

    fun onPermission(request: Int) {
        if (request != REQUEST) return
        if (events.isAllowed) return refresh()
        Toast.makeText(activity, R.string.event_not_allowed, Toast.LENGTH_LONG).show()
        // Android no longer asks after two refusals.
        if (!activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) runCatching {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
        }
    }

    private companion object {
        const val KEY = "next_event"
        const val REQUEST = 41
        const val SETTLED = 500L
    }
}
