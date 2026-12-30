package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast

/** Gives every screen the letters that you chose, before it is made. And before all, a copy that you are bringing back takes its place. */
class NuminOS : Application() {
    private var isRestored = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        isRestored = runCatching { Backup.finish(this) }.onFailure { Log.e("NuminOS", "The copy is not in its place yet", it) }.getOrDefault(false)
    }

    override fun onCreate() {
        super.onCreate()
        if (isRestored) Handler(Looper.getMainLooper()).postDelayed({ Toast.makeText(this, R.string.backup_restored, Toast.LENGTH_LONG).show() }, 1000) // With the home screen already there.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, state: Bundle?) = Look(activity).dress(activity.theme)
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
