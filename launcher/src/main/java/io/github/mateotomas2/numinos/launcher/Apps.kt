package io.github.mateotomas2.numinos.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.text.Collator
import java.text.Normalizer

/** [key] names the app and its profile in saved settings. */
class App(val key: String, val label: String, val isWork: Boolean, val info: LauncherActivityInfo) {
    val searchable = label.searchable()

    /** Android doesn't tell how long you use apps in other profiles. */
    val isMeasured get() = info.user == Process.myUserHandle()

    override fun toString() = label
}

/** [workProfile] is null when the phone has none. */
class Apps(val all: List<App>, val workProfile: UserHandle?, val isWorkPaused: Boolean)

/** Reading the names is slow with many apps, so call this off the main thread. */
fun loadApps(context: Context): Apps {
    val launcherApps = context.getSystemService(LauncherApps::class.java)
    val userManager = context.getSystemService(UserManager::class.java)
    val personal = Process.myUserHandle()
    val (own, others) = launcherApps.profiles.partition { it == personal }
    val (clones, work) = others.partition { launcherApps.isClone(it) }

    fun read(user: UserHandle, isWork: Boolean, label: (String) -> String = { it }): List<App> {
        val profile = userManager.getSerialNumberForUser(user)
        return launcherApps.getActivityList(null, user)
            .filter { it.applicationInfo.packageName != context.packageName }
            .map { App("$profile/${it.componentName.flattenToString()}", label(it.label.toString()), isWork, it) }
    }

    val collator = Collator.getInstance()
    val all = own.flatMap { read(it, false) } +
        clones.flatMap { user -> read(user, false) { context.getString(R.string.app_copy, it) } } +
        work.flatMap { read(it, true) }
    val workProfile = work.firstOrNull()
    return Apps(
        all.sortedWith { a, b -> collator.compare(a.label, b.label) },
        workProfile,
        workProfile != null && userManager.isQuietModeEnabled(workProfile),
    )
}

/** Opens Android's page about the app, where you can uninstall it. False if it is no longer there. */
fun Context.showInfo(app: App) = try {
    getSystemService(LauncherApps::class.java).startAppDetailsActivity(app.info.componentName, app.info.user, null, null)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/** Matches anywhere in the name, but names that start with the query come first. */
fun List<App>.search(query: String): List<App> {
    val wanted = query.trim().searchable()
    return filter { wanted in it.searchable }.sortedBy { !it.searchable.startsWith(wanted) }
}

/** Phones that can duplicate apps keep the copies in a profile of their own. */
private fun LauncherApps.isClone(user: UserHandle) = Build.VERSION.SDK_INT >= 35 &&
    // A phone that refuses to answer must not take the home screen down.
    runCatching { getLauncherUserInfo(user)?.userType }.getOrNull() == UserManager.USER_TYPE_PROFILE_CLONE

/** Lower case and without accents, so "camara" finds "Cámara". */
private fun String.searchable() =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
