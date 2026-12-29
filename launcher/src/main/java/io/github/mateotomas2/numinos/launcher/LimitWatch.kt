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
import kotlin.concurrent.thread

/**
 * Tells you when the app on screen reaches its limit. It looks once the time left has passed, and again while there is
 * some left. When the app on screen has no limit, it stops until you open one from NuminOS.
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
        private val handler = Handler(Looper.getMainLooper())

        /** Looks when [left] milliseconds have passed. */
        fun start(context: Context, left: Long) {
            val app = context.applicationContext
            stop(app)
            app.getSystemService(NotificationManager::class.java).cancel(NOTICE)
            // Android delivers alarms like this one late, often by minutes. The home screen usually stays in memory, and
            // then this is on time. The alarm is for when it doesn't.
            handler.postDelayed({ thread { look(app) } }, left + MARGIN)
            app.getSystemService(AlarmManager::class.java).set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + left + MARGIN, alarm(app))
        }

        private fun stop(context: Context) {
            handler.removeCallbacksAndMessages(null)
            context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        }

        private fun alarm(context: Context) =
            PendingIntent.getBroadcast(context, 0, Intent(context, LimitWatch::class.java), PendingIntent.FLAG_IMMUTABLE)

        /** Blocks. */
        private fun look(context: Context) {
            stop(context)
            val usage = Usage(context)
            val app = usage.onScreen() ?: return
            val limit = Limits(context).today(app) ?: return
            val left = limit - usage.today(app)
            if (left > 0) start(context, left) else tell(context, app, limit)
        }

        private fun tell(context: Context, app: String, limit: Long) {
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
                .setOnlyAlertOnce(true) // The alarm may come right after.
                .build())
        }
    }
}
