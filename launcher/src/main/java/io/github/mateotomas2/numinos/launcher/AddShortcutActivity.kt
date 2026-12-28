package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.widget.Toast

/** Android opens it when an app wants to add something to the home screen, such as a browser with a web app. */
class AddShortcutActivity : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        val shortcut = request?.shortcutInfo
        if (shortcut == null || !request.isValid) return finish()
        val app = shortcutApp(shortcut, isWork = shortcut.userHandle != Process.myUserHandle())
        Sheet(this, getString(R.string.add_shortcut, app.label)).apply {
            button(getString(R.string.add)) {
                if (request.isValid && request.accept()) {
                    Organizer.of(context).setPinned(app, true)
                    Toast.makeText(context, R.string.pinned, Toast.LENGTH_SHORT).show()
                }
            }
            action(getString(android.R.string.cancel)) {}
            setOnDismissListener { finish() }
            show()
        }
    }
}
