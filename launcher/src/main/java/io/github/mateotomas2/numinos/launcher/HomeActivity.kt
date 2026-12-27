package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import java.text.Collator
import kotlin.concurrent.thread

/** The home screen: every app in alphabetical order. Tap one to open it. */
class HomeActivity : Activity() {

    /** [label] is what the list shows: the app's name, plus its profile when it isn't the personal one. */
    private class App(val name: String, val label: String, val info: LauncherActivityInfo) {
        val key get() = Triple(label, info.componentName, info.user)
        override fun toString() = label
    }

    private lateinit var launcherApps: LauncherApps
    private lateinit var adapter: ArrayAdapter<App>
    private lateinit var list: ListView
    private lateinit var chooseHome: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.home)
        launcherApps = getSystemService(LauncherApps::class.java)
        adapter = ArrayAdapter(this, R.layout.app_row)
        list = findViewById(R.id.apps)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> open(adapter.getItem(position)!!) }
        chooseHome = findViewById(R.id.choose_home)
        chooseHome.setOnClickListener { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
    }

    override fun onStart() {
        super.onStart()
        val isHome = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        chooseHome.visibility = if (isHome) View.GONE else View.VISIBLE
        loadApps()
    }

    /** Pressing Home while already here arrives as a new intent. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        list.setSelection(0)
    }

    /** There is nothing behind the home screen, so Back only returns to the top. */
    @Suppress("OVERRIDE_DEPRECATION")
    @android.annotation.SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() {
        list.setSelection(0)
    }

    /** Reading the names is slow with many apps, so it happens off the main thread. */
    private fun loadApps() {
        thread {
            val collator = Collator.getInstance()
            val personal = Process.myUserHandle()
            // The sort is stable, so with the personal profile first its copy of an app comes first too.
            val apps = launcherApps.profiles.sortedBy { it != personal }
                .flatMap { user ->
                    val profile = if (user == personal) null else profileName(user)
                    launcherApps.getActivityList(null, user)
                        .filter { it.applicationInfo.packageName != packageName }
                        .map {
                            val name = it.label.toString()
                            App(name, if (profile == null) name else getString(R.string.app_in_profile, name, profile), it)
                        }
                }
                .sortedWith { a, b -> collator.compare(a.name, b.name) }
            runOnUiThread {
                val shown = List(adapter.count) { adapter.getItem(it)!! }
                if (shown.map { it.key } != apps.map { it.key }) {
                    adapter.setNotifyOnChange(false)
                    adapter.clear()
                    adapter.addAll(apps)
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    /** Phones that can duplicate apps keep the copies in a profile of their own. */
    private fun profileName(user: UserHandle): String {
        val isClone = Build.VERSION.SDK_INT >= 35 &&
            // Only affects the label, so a phone that refuses to answer must not take the home screen down.
            runCatching { launcherApps.getLauncherUserInfo(user)?.userType }.getOrNull() == UserManager.USER_TYPE_PROFILE_CLONE
        return getString(if (isClone) R.string.profile_clone else R.string.profile_work)
    }

    private fun open(app: App) {
        try {
            launcherApps.startMainActivity(app.info.componentName, app.info.user, null, null)
        } catch (_: ActivityNotFoundException) {
            loadApps() // It was uninstalled or disabled while the list was on screen.
        } catch (_: SecurityException) {
            loadApps()
        }
    }
}
