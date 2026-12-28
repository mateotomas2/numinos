package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.widget.Toast

/** Android opens it when an app wants to add something to the home screen, such as a browser with a web app. */
class AddShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        val shortcut = request?.shortcutInfo
        if (shortcut == null || !request.isValid) return finish()
        val app = shortcutApp(shortcut, isWork = shortcut.userHandle != Process.myUserHandle())
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.add_shortcut, app.label))
            .setPositiveButton(R.string.add) { _, _ ->
                if (request.isValid && request.accept()) {
                    Organizer.of(this).setPinned(app, true)
                    Toast.makeText(this, R.string.pinned, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }
}
