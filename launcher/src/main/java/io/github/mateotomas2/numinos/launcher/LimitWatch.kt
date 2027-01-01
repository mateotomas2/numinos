package io.github.mateotomas2.numinos.launcher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import kotlin.concurrent.thread

/**
 * Tells you when the app on screen reaches its limit, wherever you opened it from. While there are limits it looks again
 * once the shortest time left has passed, and more often if some app is already over its own.
 */
class LimitWatch : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        thread {
            look(context.applicationContext)
            result.finish()
        }
    }

    companion object {
        private const val CHANNEL = "limits"
        private const val NOTICE = 1
        private const val MARGIN = 1_000L // The app takes a moment to open.
        private const val LEAST = 60_000L
        private const val WHEN_OVER = 2 * 60_000L // You may open it from anywhere.
        private const val TOLD = "limit_told"
        private const val TOLD_AT = "limit_told_at"
        private val handler = Handler(Looper.getMainLooper())

        /** An app opens with [left] milliseconds to go. */
        fun start(context: Context, left: Long) {
            context.getSystemService(NotificationManager::class.java).cancel(NOTICE)
            lookIn(context.applicationContext, left + MARGIN)
        }

        /** Looks now, as the limits have changed. */
        fun check(context: Context) {
            val app = context.applicationContext
            thread { look(app) }
        }

        private fun lookIn(app: Context, millis: Long) {
            stop(app)
            // Android delivers alarms like this one late, often by minutes. The home screen usually stays in memory, and
            // then this is on time. The alarm is for when it doesn't.
            handler.postDelayed({ thread { look(app) } }, millis)
            app.getSystemService(AlarmManager::class.java).set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + millis, alarm(app))
        }

        private fun stop(context: Context) {
            handler.removeCallbacksAndMessages(null)
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        }

        private fun alarm(context: Context) =
            PendingIntent.getBroadcast(context, 0, Intent(context, LimitWatch::class.java), PendingIntent.FLAG_IMMUTABLE)

        /** Blocks. It is an extra, so if Android refuses something it waits for the next time, and the home screen goes on. */
        fun look(context: Context) {
            runCatching { lookNow(context) }.onFailure { Log.w("LimitWatch", it) }
        }

        private fun lookNow(context: Context) {
            stop(context)
            val limits = Limits(context)
            val usage = Usage(context)
            if (limits.isEmpty || !usage.isAllowed) return
            val times = usage.days(1).values.single()
            val lefts = limits.packages.mapNotNull { app -> limits.today(app)?.let { app to it - (times[app] ?: 0) } }.toMap()
            val now = usage.onScreen()
            if (now != null && (lefts[now.app] ?: 1) <= 0) tell(context, now, limits.today(now.app)!!)
            val next = lefts.minOfOrNull { (app, left) -> if (left <= 0) WHEN_OVER else if (app == now?.app) left + MARGIN else maxOf(left, LEAST) } ?: return
            lookIn(context, next)
        }

        /** Once for each time you open it. */
        private fun tell(context: Context, visit: Usage.Visit, limit: Long) {
            val app = visit.app
            val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            if (prefs.getString(TOLD, null) == app && prefs.getLong(TOLD_AT, 0) >= visit.start) return
            prefs.edit { putString(TOLD, app).putLong(TOLD_AT, System.currentTimeMillis()) }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.limits), NotificationManager.IMPORTANCE_HIGH))
            val name = try {
                context.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)) }
            } catch (_: PackageManager.NameNotFoundException) {
                return // Just uninstalled.
            }
            val home = PendingIntent.getActivity(context, 0, Intent(context, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.notify(NOTICE, Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_limit)
                .setContentTitle(name)
                .setContentText(context.getString(R.string.limit_reached, context.duration(limit)))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(home)
                .setAutoCancel(true)
                .build())
        }
    }
}
