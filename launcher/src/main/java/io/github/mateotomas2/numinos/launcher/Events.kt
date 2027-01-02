package io.github.mateotomas2.numinos.launcher

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import java.time.LocalDate
import java.time.ZoneId

/** Something in your calendar with an hour. */
data class Event(val id: Long, val title: String, val begin: Long, val end: Long, val isWork: Boolean) {
    /** A while after it begins, for whoever is late. */
    val goneAt get() = minOf(begin + LATE, maxOf(end, begin + 1))

    private companion object {
        const val LATE = 10 * 60_000L
    }
}

/** What is left of today in the calendars that you have in sight. Nothing of it is written down anywhere. */
class Events(private val context: Context) {
    val isAllowed get() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** The first one, or null. Those that take the whole day and those you declined don't count. Blocks. */
    fun next(hasWork: Boolean, now: Long = System.currentTimeMillis()): Event? {
        if (!isAllowed) return null
        val work = if (hasWork) read(Instances.ENTERPRISE_CONTENT_URI, true, now) else null
        return (read(Instances.CONTENT_URI, false, now).orEmpty() + work.orEmpty()).minByOrNull { it.begin }
    }

    /**
     * Whether Android lets this app see the calendar of the work profile, while that is active. For that, whoever manages the
     * profile has to allow it and to have NuminOS in it too, and it has to be on in the settings. Blocks.
     */
    fun canSeeWork() = isAllowed && read(Instances.ENTERPRISE_CONTENT_URI, true, System.currentTimeMillis()) != null

    /** Null if it can't be read. */
    private fun read(place: Uri, isWork: Boolean, now: Long): List<Event>? = runCatching {
        val midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val today = place.buildUpon().also {
            ContentUris.appendId(it, now)
            ContentUris.appendId(it, midnight)
        }.build()
        // Only what Android also gives of the work profile.
        val columns = arrayOf(Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END)
        context.contentResolver.query(today, columns, WANTED, null, "${Instances.BEGIN} ASC")?.use { rows ->
            generateSequence { if (rows.moveToNext()) Event(rows.getLong(0), rows.getString(1).orEmpty().trim(), rows.getLong(2), rows.getLong(3), isWork) else null }
                .filter { it.begin < midnight && it.goneAt > now }.toList()
        }
    }.getOrNull()

    private companion object {
        const val WANTED = "${Calendars.VISIBLE} = 1 AND ${Instances.ALL_DAY} = 0" +
            " AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS} != ${Instances.STATUS_CANCELED})" +
            " AND (${Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${Instances.SELF_ATTENDEE_STATUS} != ${Attendees.ATTENDEE_STATUS_DECLINED})"
    }
}
