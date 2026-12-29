package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** An EPUB or a PDF, which stays where it is on the phone. [path] is its file, or the address that the file picker gave. [inMenu] says if you chose to see it in NuminOS. */
data class Book(val path: String, val title: String, val author: String, val inMenu: Boolean, val isPdf: Boolean = false) {
    val isPicked get() = path.startsWith("content:")

    /** Not while its memory card is out, for example. */
    val isThere get() = isPicked || File(path).exists()
}

/** The books that NuminOS knows, which of them you want to see, and where you left each one. */
class Books(context: Context) {
    private val prefs = context.getSharedPreferences("books", Context.MODE_PRIVATE) // Only the home screen and the chat, which share a process, use these...
    private val readerPrefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE) // ...and only the reader these.
    private val places = File(context.filesDir, "places")

    /** In your order. New ones go last, by title. */
    val all: List<Book>
        get() {
            val saved = JSONArray(prefs.getString("all", "[]"))
            return List(saved.length()) { i ->
                saved.getJSONObject(i).run { Book(getString("path"), getString("title"), getString("author"), getBoolean("in_menu"), optBoolean("pdf")) }
            }
        }

    val inMenu get() = all.filter { it.inMenu && it.isThere }

    fun add(book: Book) = save(all.filter { it.path != book.path } + book)

    /**
     * Takes what a search [found]. The new ones stay out of sight until you choose them, unless they are chosen ones that
     * moved. Those whose file is gone are forgotten, but not the chosen ones.
     */
    fun update(found: List<FoundBook>) {
        val known = all.associateBy { it.path }
        val gone = known.values.filter { !it.isThere }.toMutableList()
        val moved = mutableMapOf<String, String>() // From where they were to where they are.
        val readable = found.filter { !it.isProtected }.map { one ->
            val before = known[one.path] ?: gone.find { it.title == one.title && it.author == one.author && it.isPdf == one.isPdf }?.also {
                gone -= it
                moved[it.path] = one.path
                place(it.path)?.let { place -> setPlace(one.path, place) }
            }
            Book(one.path, one.title, one.author, before?.inMenu ?: false, one.isPdf)
        }
        val paths = readable.map { it.path }.toSet()
        val kept = known.values.map { old -> readable.find { it.path == (moved[old.path] ?: old.path) } ?: old }.filter { it.path in paths || it.isThere || it.inMenu && it in gone }
        save(kept + readable.filter { it.path !in known && it.path !in moved.values }.sortedBy { it.title.lowercase() })
    }

    /** Of all of them, or only of those in [paths]. The rest stay where they are. */
    fun setOrder(paths: List<String>) = save(all.inOrder(paths) { it.path })

    fun setInMenu(path: String, isIn: Boolean) = save(all.map { if (it.path == path) it.copy(inMenu = isIn) else it })

    private fun save(books: List<Book>) = prefs.edit {
        putString("all", JSONArray(books.map { JSONObject().put("path", it.path).put("title", it.title).put("author", it.author).put("in_menu", it.inMenu).put("pdf", it.isPdf) }).toString())
    }

    /** Where you left it, in the reader's own format. The reader is another process, so settings would not arrive here in time. */
    fun place(path: String): String? = placeOf(path).takeIf { it.exists() }?.readText()

    fun setPlace(path: String, place: String) = AtomicFile(placeOf(path)).run {
        val out = startWrite()
        out.write(place.toByteArray())
        finishWrite(out)
    }

    private fun placeOf(path: String) = File(places, UUID.nameUUIDFromBytes(path.toByteArray()).toString())

    /** How much of it you have read, from 0 to 1, or null if you have not started. */
    fun progress(path: String): Double? {
        val place = place(path) ?: return null
        return JSONObject(place).optJSONObject("locations")?.optDouble("totalProgression")?.takeIf { it > 0 } // NaN is not.
    }

    /** The same in all of them. 1 is the usual. */
    var letterSize: Float
        get() = readerPrefs.getFloat("letter_size", 1f)
        set(value) = readerPrefs.edit { putFloat("letter_size", value) }
}
