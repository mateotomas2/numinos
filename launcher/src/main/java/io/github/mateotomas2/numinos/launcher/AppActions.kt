package io.github.mateotomas2.numinos.launcher

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import kotlin.concurrent.thread

/** Something you can do with an app. */
class Action(val name: String, val run: () -> Unit)

/**
 * What you can do with an app, the same everywhere. [onOrganized] hears when its pin, categories or limit change, and [onMissing]
 * when it turns out to be gone.
 */
class AppActions(
    private val activity: Activity,
    private val open: (App) -> Unit,
    private val onOrganized: () -> Unit,
    private val onMissing: () -> Unit,
) {
    private val organizer = Organizer.of(activity)
    private val limits = Limits(activity)
    private val usage = Usage(activity.applicationContext)

    /** The menu on screen, if any. */
    var sheet: Sheet? = null
        private set

    /** Opening it is always the first. */
    fun of(app: App): List<Action> = buildList {
        val isPinned = organizer.isPinned(app)
        add(R.string.open) { open(app) }
        add(if (isPinned) R.string.unpin else R.string.pin) { setPinned(app, !isPinned) }
        add(R.string.categories) { chooseCategories(app) }
        if (app.isMeasured) add(R.string.daily_limit) { chooseLimit(app) }
        if (app.shortcut != null) {
            add(R.string.delete) {
                organizer.setPinned(app, false)
                activity.remove(app.shortcut)
                onMissing()
            }
        } else {
            add(R.string.info) { if (!activity.showInfo(app)) onMissing() }
            // Those that came with the phone can't go.
            if ((app.info?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM == 0) add(R.string.uninstall) { uninstall(app) }
        }
    }

    private fun MutableList<Action>.add(name: Int, run: () -> Unit) = add(Action(activity.getString(name), run))

    fun show(app: App) = show(app.label) { of(app).forEach { action(it.name, it.run) } }

    fun show(title: String, fill: Sheet.() -> Unit) {
        sheet?.dismiss()
        sheet = Sheet(activity, title).apply {
            fill()
            show()
        }
    }

    /** Does [open] unless the app's time for today is over. Then it asks first, and [onPause] hears it. */
    fun withinLimit(app: App, onPause: () -> Unit = {}, open: () -> Unit) {
        if (limits.today(app) == null) return open()
        thread {
            val used = usage.today(app.packageName)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                val left = (limits.today(app) ?: Long.MAX_VALUE) - used
                if (left > 0) {
                    if (left < DAY) LimitWatch.start(activity, left)
                    open()
                } else {
                    onPause()
                    pause(app, used, open)
                }
            }
        }
    }

    private fun pause(app: App, used: Long, open: () -> Unit) = show(app.label) {
        text(activity.getString(R.string.limit_over, activity.duration(used), activity.duration(limits.of(app) ?: 0)))
        button(activity.getString(R.string.go_back)) {}
        action(activity.getString(R.string.five_more)) {
            limits.extend(app, used + FIVE_MINUTES)
            LimitWatch.start(activity, FIVE_MINUTES)
            open()
        }
        action(activity.getString(R.string.no_limit_today)) {
            limits.lift(app)
            open()
        }
    }

    private fun chooseLimit(app: App) {
        if (!usage.isAllowed) return show(activity.getString(R.string.see_usage)) {
            text(activity.getString(R.string.usage_about))
            button(activity.getString(R.string.allow)) { Usage.openSettings(activity) }
            action(activity.getString(android.R.string.cancel)) {}
        }
        val current = limits.of(app)
        show(activity.getString(R.string.limit_of, app.label)) {
            for (minutes in LIMITS) {
                val limit = minutes?.let { it * 60_000L }
                choice(if (limit == null) activity.getString(R.string.no_limit) else activity.duration(limit), limit == current) {
                    dismiss()
                    if (limit != null && limits.isEmpty) askToNotify()
                    limits.set(app, limit)
                    onOrganized()
                }
            }
        }
    }

    /** Without it, the app still asks before going over the limit, but nothing tells you while you use it. */
    private fun askToNotify() {
        if (Build.VERSION.SDK_INT < 33) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) activity.requestPermissions(arrayOf(permission), 0)
    }

    private fun setPinned(app: App, pin: Boolean) {
        organizer.setPinned(app, pin)
        onOrganized()
        if (pin) Toast.makeText(activity, R.string.pinned, Toast.LENGTH_SHORT).show()
    }

    /** Android asks before doing it. */
    private fun uninstall(app: App) {
        val uninstall = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null)).putExtra(Intent.EXTRA_USER, app.user)
        try {
            activity.startActivity(uninstall)
        } catch (_: ActivityNotFoundException) {
            activity.showInfo(app)
        }
    }

    private fun chooseCategories(app: App) {
        val names = organizer.allCategories
        if (names.isEmpty()) return nameCategory(app, emptyList())
        val chosen = organizer.categoriesOf(app).toMutableSet()
        show(app.label) {
            for (name in names) choice(name, name in chosen) { row ->
                if (!chosen.remove(name)) chosen += name
                mark(row, name in chosen)
            }
            action(activity.getString(R.string.new_category)) { nameCategory(app, chosen.toList()) }
            button(activity.getString(R.string.save)) { setCategories(app, chosen.toList()) }
        }
    }

    /** Adds the app to a new category, besides the [others] already chosen for it. */
    private fun nameCategory(app: App, others: List<String>) = show(activity.getString(R.string.new_category)) {
        val name = add<EditText>(R.layout.category_name)
        fun save() {
            if (name.text.isNotBlank()) setCategories(app, others + name.text.toString().trim())
        }
        name.setOnEditorActionListener { _, _, _ -> save(); dismiss(); true }
        button(activity.getString(R.string.save), ::save)
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        name.requestFocus()
    }

    private fun setCategories(app: App, categories: List<String>) {
        organizer.setCategories(app, categories)
        onOrganized()
    }

    private companion object {
        val LIMITS = listOf(null, 15, 30, 45, 60, 90, 120) // Minutes.
        const val FIVE_MINUTES = 5 * 60_000L
        const val DAY = 86_400_000L
    }
}
