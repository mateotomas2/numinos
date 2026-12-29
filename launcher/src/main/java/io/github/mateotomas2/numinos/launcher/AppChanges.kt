package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserHandle

/** Hears when apps come and go, in any profile. */
class AppChanges(context: Context, private val onChange: () -> Unit) : LauncherApps.Callback() {

    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    fun start() = launcherApps.registerCallback(this)
    fun stop() = launcherApps.unregisterCallback(this)

    override fun onPackageRemoved(packageName: String, user: UserHandle) = onChange()
    override fun onPackageAdded(packageName: String, user: UserHandle) = onChange()
    override fun onPackageChanged(packageName: String, user: UserHandle) = onChange()
    override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = onChange()
    override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = onChange()
}
