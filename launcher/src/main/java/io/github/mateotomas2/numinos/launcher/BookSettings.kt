package io.github.mateotomas2.numinos.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread

/** The sheet where you find your books and choose those of the quick menu. */
class BookSettings(private val activity: Activity, private val actions: AppActions) {
    private val books = Books(activity)
    private var isAsking = false // For access to the files, on another screen.

    /** [locked] is how many books the last search found that can't be opened. */
    fun show() = show(0)

    private fun show(locked: Int) = actions.show(activity.getString(R.string.books)) {
        val all = books.all.filter { it.isThere }
        text(activity.getString(if (all.isEmpty()) R.string.books_none else R.string.books_about))
        if (locked > 0) text(activity.resources.getQuantityString(R.plurals.books_locked, locked, locked))
        // Before the books, as there may be many.
        action(activity.getString(R.string.books_search)) { if (EpubFiles.canSearch(activity)) search() else offerAccess() }
        action(activity.getString(R.string.books_add), ::pick)
        if (all.isNotEmpty()) heading(activity.getString(R.string.books_in_menu))
        for (book in all) choice(listOf(book.title, book.author).filter { it.isNotEmpty() }.joinToString(" · "), book.inMenu) { row ->
            books.setInMenu(book.path, !row.isSelected)
            mark(row, !row.isSelected)
        }
    }

    private fun search() {
        actions.show(activity.getString(R.string.books)) { text(activity.getString(R.string.books_searching)) }
        val waiting = actions.sheet
        thread {
            val found = EpubFiles.search(activity.applicationContext)
            activity.runOnUiThread {
                books.update(found)
                if (!activity.isDestroyed && actions.sheet == waiting && waiting?.isShowing == true) show(found.count { it.isProtected })
            }
        }
    }

    private fun offerAccess() = actions.show(activity.getString(R.string.books)) {
        text(activity.getString(R.string.books_access))
        button(activity.getString(R.string.allow), ::askForAccess)
        action(activity.getString(R.string.books_add), ::pick)
    }

    @SuppressLint("InlinedApi") // Only from Android 11 on.
    private fun askForAccess() {
        isAsking = true
        if (Build.VERSION.SDK_INT < 30) return activity.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 0)
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${activity.packageName}")))
        } catch (_: ActivityNotFoundException) {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) // Some phones only have the list of all the apps.
        }
    }

    /** Back from allowing it or not. */
    fun onResume() {
        if (!isAsking) return
        isAsking = false
        if (EpubFiles.canSearch(activity)) search()
    }

    /** Needs no access. Any file can be chosen, as many apps don't say which ones are EPUBs. */
    private fun pick() {
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)
        } catch (_: ActivityNotFoundException) {
            say(R.string.book_unreadable)
        }
    }

    /** The file chosen goes straight to the menu. */
    fun onResult(request: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (request != PICK) return
        thread {
            val resolver = activity.contentResolver
            val info = runCatching { resolver.openInputStream(uri)?.use(EpubFiles::read) }.getOrNull()
                // Some books can only be read by jumping around the file.
                ?: runCatching { resolver.openFileDescriptor(uri, "r")?.use { EpubFiles.read(File("/proc/self/fd/${it.fd}")) } }.getOrNull()
            val title = info?.title ?: nameOf(uri)
            activity.runOnUiThread {
                when {
                    info == null -> say(R.string.book_unreadable)
                    info.isProtected -> say(R.string.book_locked)
                    else -> {
                        // To open it also after the phone restarts.
                        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        books.add(Book(uri.toString(), title, info.author, inMenu = true))
                        if (!activity.isDestroyed) show(0)
                    }
                }
            }
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull() ?: activity.getString(R.string.book)

    private fun say(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val PICK = 1
    }
}
