package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast

/** Something you can do with an app. */
class Action(val name: String, val run: () -> Unit)

/**
 * What you can do with an app, the same everywhere. [onOrganized] hears when its pin or categories change, and [onMissing]
 * when it turns out to be gone.
 */
class AppActions(
    private val activity: Activity,
    private val open: (App) -> Unit,
    private val onOrganized: () -> Unit,
    private val onMissing: () -> Unit,
) {
    private val organizer = Organizer.of(activity)

    /** The menu on screen, if any. */
    var sheet: Sheet? = null
        private set

    /** Opening it is always the first. */
    fun of(app: App): List<Action> = buildList {
        val isPinned = organizer.isPinned(app)
        add(R.string.open) { open(app) }
        add(if (isPinned) R.string.unpin else R.string.pin) { setPinned(app, !isPinned) }
        add(R.string.categories) { chooseCategories(app) }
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
}
