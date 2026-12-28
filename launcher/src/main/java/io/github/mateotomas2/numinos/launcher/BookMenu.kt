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
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.roundToInt

typealias BookSettings = BookMenu // LEAD: remove

/** The books you want to see, on a board, and the sheets where you find and choose them. */
class BookMenu(
    private val activity: Activity,
    @Suppress("UNUSED_PARAMETER") actions: AppActions? = null, // LEAD: remove
) {
    /** With how much of it you have read. */
    private data class Card(val book: Book, val progress: Double?)

    private val books = Books(activity)
    private var board: Board<Card>? = null
    private var pictures = Pictures()
    private var isAsking = false // For access to the files, on another screen.

    /** The one on screen, if any. */
    var sheet: CardSheet? = null
        private set

    fun show() {
        if (sheet?.isOpen == true) return reload()
        val next = CardSheet(activity, string(R.string.books), ::reload)
        sheet = next
        val covers = Pictures()
        pictures = covers
        next.setOnDismissListener { covers.close() }
        board = Board(next.cards, R.layout.card_book, { it.book.path }, ::fill, { ReaderActivity.open(activity, it.book) }, { showMenu(it.book) }) {
            books.setOrder(it)
            reload()
        }
        next.setBar(R.string.books_search, { if (EpubFiles.canSearch(activity)) search() else offerAccess() }) {
            if (books.all.any { it.isThere }) action(string(R.string.books_choose)) { choose() }
            action(string(R.string.books_add), ::pick)
        }
        reload()
        next.show()
    }

    private fun reload() {
        val all = books.inMenu.map { Card(it, books.progress(it.path)) }
        board?.show(all)
        sheet?.sayNothing(if (all.isEmpty()) R.string.books_none else null)
    }

    private fun fill(view: View, card: Card) {
        val book = card.book
        // The name goes on the cover if there is no picture, and otherwise under it.
        val under = view.findViewById<TextView>(R.id.under)
        under.text = book.title
        view.findViewById<TextView>(R.id.title).text = book.title
        view.findViewById<TextView>(R.id.author).text = book.author
        pictures.show(book.path, view.findViewById(R.id.picture), { Covers.of(activity.applicationContext, book) }) {
            under.visibility = if (it) View.VISIBLE else View.INVISIBLE
            view.findViewById<View>(R.id.words).visibility = if (it) View.INVISIBLE else View.VISIBLE
        }
        view.findViewById<View>(R.id.progress).run {
            visibility = if (card.progress == null) View.INVISIBLE else View.VISIBLE
            contentDescription = card.progress?.let { string(R.string.percent, (it * 100).roundToInt()) }
        }
        val read = card.progress?.toFloat() ?: 0f
        for ((id, part) in listOf(R.id.read to read, R.id.unread to 1 - read)) view.findViewById<View>(id).run {
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { weight = part }
        }
    }

    private fun showMenu(book: Book) {
        sheet!!.over(book.title) {
            action(string(R.string.open)) { ReaderActivity.open(activity, book) }
            action(string(R.string.book_hide)) { books.setInMenu(book.path, false) }
        }
    }

    /** [locked] is how many books the last search found that can't be opened. */
    private fun choose(locked: Int = 0) {
        sheet!!.over(string(R.string.books_choose)) {
            val all = books.all.filter { it.isThere }
            if (all.isEmpty()) text(string(R.string.nothing_found))
            if (locked > 0) text(activity.resources.getQuantityString(R.plurals.books_locked, locked, locked))
            // Each kind, with its heading if it has one.
            for ((heading, some) in listOf(null to all)) {
                if (heading != null && some.isNotEmpty()) heading(string(heading))
                for (book in some) choice(listOf(book.title, book.author).filter { it.isNotEmpty() }.joinToString(" · "), book.inMenu) { row ->
                    books.setInMenu(book.path, !row.isSelected)
                    mark(row, !row.isSelected)
                }
            }
        }
    }

    private fun search() {
        show() // It may have closed while you were in the settings.
        val waiting = sheet!!.over(string(R.string.books)) { text(string(R.string.books_searching)) }
        thread {
            val found = EpubFiles.search(activity.applicationContext)
            activity.runOnUiThread {
                books.update(found)
                if (!activity.isDestroyed && waiting.isOpen) choose(found.count { it.isProtected })
            }
        }
    }

    private fun offerAccess() {
        sheet!!.over(string(R.string.books)) {
            text(string(R.string.books_access))
            button(string(R.string.allow), ::askForAccess)
            action(string(R.string.books_add), ::pick)
        }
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

    /** The file chosen goes straight to the board. */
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
                        if (!activity.isDestroyed) show()
                    }
                }
            }
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull() ?: string(R.string.book)

    private fun string(id: Int, vararg parts: Any) = activity.getString(id, *parts)

    private fun say(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val PICK = 1
    }
}
