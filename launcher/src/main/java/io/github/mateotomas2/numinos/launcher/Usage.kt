package io.github.mateotomas2.numinos.launcher

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** How long each app has been on screen, by package. Android only tells it about this profile, so never about work apps. */
class Usage(private val context: Context) {

    /** [lastUsed] is null when Android has no record. */
    class Habit(val millis: Long, val lastUsed: LocalDate?)

    private val manager = context.getSystemService(UsageStatsManager::class.java)
    private val zone = ZoneId.systemDefault()

    val isAllowed get() = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

    /** The last [count] days up to now, today last. Android forgets the details after about a week. Blocks. */
    fun days(count: Int): Map<LocalDate, Map<String, Long>> {
        val now = System.currentTimeMillis()
        val today = LocalDate.now(zone)
        val limits = (0 until count).map { today.minusDays(count - 1L - it) }.associateWith { it.atStartOfDay(zone).toInstant().toEpochMilli() }
        val visits = visits(limits.values.first(), now)
        return limits.mapValues { (day, start) ->
            val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            visits.groupBy { it.app }.mapValues { (_, all) -> all.sumOf { (minOf(it.end, end) - maxOf(it.start, start)).coerceAtLeast(0) } }
                .filterValues { it > 0 }
        }
    }

    /** How long this app has been on screen today. Blocks. */
    fun today(packageName: String) = days(1).values.single()[packageName] ?: 0

    /** The app on screen now, since you opened it, or null with the screen off. Each of its screens is another visit, and so is what you come back from at once. Blocks. */
    fun onScreen(): Visit? {
        val now = System.currentTimeMillis()
        val all = visits(now - 86_400_000L, now)
        val last = all.lastOrNull()?.takeIf { it.end == now } ?: return null
        val start = all.filter { it.app == last.app }.reversed().fold(last.start) { since, one -> if (since - one.end < AT_ONCE) minOf(since, one.start) else since }
        return Visit(last.app, start, now)
    }

    /** When each app was last on screen, in about the last two days. Blocks. */
    fun lastSeen(): Map<String, Long> {
        val now = System.currentTimeMillis()
        return visits(now - 2 * 86_400_000L, now).groupBy { it.app }.mapValues { (_, all) -> all.maxOf { it.end } }
    }

    /** About the last month, and the last time in about a year. Blocks. */
    fun habits(): Map<String, Habit> {
        val now = Instant.now()
        fun since(days: Long) = manager.queryAndAggregateUsageStats(now.minusSeconds(days * 86_400).toEpochMilli(), now.toEpochMilli())
        val month = since(30)
        return since(365).mapValues { (app, year) ->
            val last = year.lastTimeUsed.takeIf { it > YEAR_2000 }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            Habit(month[app]?.totalTimeInForeground ?: 0, last)
        }
    }

    /** The time in each app in the last month, more or less, as Android only keeps whole weeks or months of it. Blocks. */
    fun lastMonth(): Map<String, Long> {
        val now = System.currentTimeMillis()
        return manager.queryAndAggregateUsageStats(now - 30 * 86_400_000L, now).mapValues { it.value.totalTimeInForeground }
    }

    /** The time in each app in all that Android remembers, which is about two years. Blocks. */
    fun always(): Map<String, Long> = manager.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, 0, System.currentTimeMillis()).orEmpty()
        .groupBy { it.packageName }.mapValues { (_, years) -> years.sumOf { it.totalTimeInForeground } }

    class Visit(val app: String, val start: Long, val end: Long)

    private fun visits(from: Long, to: Long): List<Visit> {
        val events = manager.queryEvents(from, to) ?: return emptyList()
        val counter = Counter(from)
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) counter.add(event.eventType, event.packageName, event.className, event.timeStamp)
        return counter.finish(to)
    }

    /** Turns the comings and goings of screens into visits. Only one app counts at a time. */
    class Counter(private val from: Long) {
        private val visits = mutableListOf<Visit>()
        private var app: String? = null
        private var screen: String? = null
        private var since = from
        private var isFirst = true

        fun add(type: Int, app: String?, screen: String?, time: Long) {
            when (type) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    close(time)
                    this.app = app
                    this.screen = screen
                    since = time
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    if (isFirst) this.app = app // It was already open when the time we look at began.
                    if (this.app == app && (isFirst || this.screen == screen)) close(time)
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> close(time)
                else -> return
            }
            isFirst = false
        }

        fun finish(now: Long): List<Visit> {
            close(now)
            return visits
        }

        private fun close(time: Long) {
            app?.let { visits += Visit(it, since, time) }
            app = null
        }
    }

    companion object {
        private const val AT_ONCE = 60_000L
        private const val YEAR_2000 = 946_684_800_000 // Apps never used say 1970.

        /** Android only lets you give this permission by hand. */
        fun openSettings(context: Context) {
            val settings = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            try {
                context.startActivity(Intent(settings).setData(Uri.fromParts("package", context.packageName, null)))
            } catch (_: ActivityNotFoundException) {
                context.startActivity(settings) // Some phones can only show the list with every app.
            }
        }
    }
}

/** What Android can tell about this app: nothing for work apps and copies. */
fun Map<String, Long>.of(app: App): Long = if (app.isMeasured) this[app.packageName] ?: 0 else 0

/** The time in these apps together. Some have more than one icon, but their time only counts once. */
fun Map<String, Long>.inAll(apps: List<App>) = apps.filter { it.isMeasured }.map { it.packageName }.distinct().sumOf { this[it] ?: 0 }

/** How long each app takes on an average day. Android may have forgotten the first days, which then don't count. */
fun Collection<Map<String, Long>>.average(apps: List<App>): Map<String, Long> {
    val days = count { it.inAll(apps) > 0 }.coerceAtLeast(1)
    return apps.filter { it.isMeasured }.map { it.packageName }.distinct().associateWith { app -> sumOf { it[app] ?: 0 } / days }
}

/** As in "2 h 10 min". */
fun Context.duration(millis: Long): String {
    val minutes = (millis / 60_000).toInt()
    return when {
        minutes < 60 -> getString(R.string.minutes, minutes)
        minutes % 60 == 0 -> getString(R.string.hours, minutes / 60)
        else -> getString(R.string.hours_minutes, minutes / 60, minutes % 60)
    }
}
