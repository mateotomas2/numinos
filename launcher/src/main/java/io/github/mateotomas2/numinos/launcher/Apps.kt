package io.github.mateotomas2.numinos.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.text.Collator
import java.text.Normalizer

/**
 * An app with an icon of its own, described by [info], or a [shortcut] that another app added to the home screen, such as
 * a web app. [key] names it and its profile in saved settings.
 */
class App(val key: String, val label: String, val isWork: Boolean, val info: LauncherActivityInfo?, val shortcut: ShortcutInfo? = null) {
    val user: UserHandle get() = shortcut?.userHandle ?: info!!.user
    val packageName: String get() = shortcut?.`package` ?: info!!.componentName.packageName

    val searchable = label.searchable()

    /** Android doesn't tell how long you use apps in other profiles, and counts a shortcut as the app that added it. */
    val isMeasured get() = shortcut == null && user == Process.myUserHandle()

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
            .map { App("$profile/${it.componentName.flattenToString()}", label(it.label.toString()), isWork, it) } +
            launcherApps.shortcuts(user).filter { it.isEnabled }.map { context.shortcutApp(it, isWork) }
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

private fun LauncherApps.shortcuts(user: UserHandle, packageName: String? = null): List<ShortcutInfo> = try {
    // Only the home screen may ask.
    if (!hasShortcutHostPermission()) emptyList()
    else getShortcuts(LauncherApps.ShortcutQuery().setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED).setPackage(packageName), user).orEmpty()
} catch (_: IllegalStateException) {
    emptyList() // That profile is locked.
} catch (_: SecurityException) {
    emptyList()
}

/** A web app or another thing that some app added to the home screen. */
fun Context.shortcutApp(shortcut: ShortcutInfo, isWork: Boolean): App {
    val profile = getSystemService(UserManager::class.java).getSerialNumberForUser(shortcut.userHandle)
    val label = shortcut.shortLabel ?: shortcut.longLabel ?: shortcut.id
    return App("$profile/${shortcut.`package`}#${shortcut.id}", label.toString(), isWork, null, shortcut)
}

fun Context.remove(shortcut: ShortcutInfo) {
    val launcherApps = getSystemService(LauncherApps::class.java)
    val others = launcherApps.shortcuts(shortcut.userHandle, shortcut.`package`).map { it.id } - shortcut.id
    try {
        launcherApps.pinShortcuts(shortcut.`package`, others, shortcut.userHandle)
    } catch (_: IllegalStateException) {
        // That profile is locked, so it stays.
    } catch (_: SecurityException) {
        // This is no longer the home screen.
    }
}

/** Can be slow. */
fun Context.iconOf(app: App): Drawable? {
    if (app.shortcut == null) return app.info?.getBadgedIcon(0)
    return getSystemService(LauncherApps::class.java).getShortcutBadgedIconDrawable(app.shortcut, 0)
}

/** False if it is no longer there. */
fun Context.start(app: App) = launch {
    if (app.shortcut != null) it.startShortcut(app.shortcut, null, null) else it.startMainActivity(app.info!!.componentName, app.user, null, null)
}

/** Opens Android's page about the app, where you can uninstall it. A shortcut has none, so it just opens. False if it is no longer there. */
fun Context.showInfo(app: App) = if (app.info == null) start(app) else launch { it.startAppDetailsActivity(app.info.componentName, app.user, null, null) }

private fun Context.launch(action: (LauncherApps) -> Unit) = try {
    action(getSystemService(LauncherApps::class.java))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (_: IllegalStateException) {
    false
}

/**
 * Matches anywhere in the name, but names that start with the query come first. The apps in a category with a word that
 * starts with it go last. One letter is too little for that, as it would bring in whole categories.
 */
fun List<App>.search(query: String, categoriesOf: (App) -> List<String>): List<App> {
    val wanted = query.trim().searchable()
    fun isInCategory(app: App) = wanted.length > 1 && categoriesOf(app).any { " $wanted" in " ${it.searchable()}" }
    val (named, others) = partition { wanted in it.searchable }
    return named.sortedBy { !it.searchable.startsWith(wanted) } + others.filter(::isInCategory)
}

/** Phones that can duplicate apps keep the copies in a profile of their own. */
private fun LauncherApps.isClone(user: UserHandle) = Build.VERSION.SDK_INT >= 35 &&
    // A phone that refuses to answer must not take the home screen down.
    runCatching { getLauncherUserInfo(user)?.userType }.getOrNull() == UserManager.USER_TYPE_PROFILE_CLONE

/** Lower case and without accents, so "camara" finds "Cámara". */
private fun String.searchable() =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
