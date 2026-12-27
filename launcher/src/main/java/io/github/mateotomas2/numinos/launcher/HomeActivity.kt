package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import java.text.Collator
import kotlin.concurrent.thread

/** The home screen: every app in alphabetical order. Tap one to open it. */
class HomeActivity : Activity() {

    private class App(val label: String, val info: LauncherActivityInfo) {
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
            val apps = launcherApps.getActivityList(null, Process.myUserHandle())
                .filter { it.applicationInfo.packageName != packageName }
                .map { App(it.label.toString(), it) }
                .sortedWith { a, b -> collator.compare(a.label, b.label) }
            runOnUiThread {
                val shown = List(adapter.count) { adapter.getItem(it)!! }
                if (shown.map { it.label to it.info.componentName } != apps.map { it.label to it.info.componentName }) {
                    adapter.setNotifyOnChange(false)
                    adapter.clear()
                    adapter.addAll(apps)
                    adapter.notifyDataSetChanged()
                }
            }
        }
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
