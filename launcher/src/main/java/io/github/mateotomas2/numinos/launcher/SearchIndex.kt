package io.github.mateotomas2.numinos.launcher

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer

/** The kinds of things to search, with what the model needs to be allowed to see them. The [Access.key] of each names its tool. */
enum class Place(val label: Int, val access: Access) {
    NOTES(R.string.notes, Access.NOTES),
    VIDEOS(R.string.videos, Access.VIDEOS),
    BOOKS(R.string.books, Access.BOOKS),
    CHATS(R.string.chats, Access.CHATS),
    JOURNAL(R.string.journal, Access.JOURNAL),
}

/** Something that can be found. It is the same as before while its [stamp] is. */
data class Thing(val place: Place, val key: String, val stamp: String, val title: String)

/** The [text] is the part of it that is nearest to what you looked for, by [score]. */
data class Hit(val place: Place, val key: String, val title: String, val text: String, val score: Float)

/**
 * The texts in small parts, each with its place among the meanings. It has a copy of what it finds, only on this phone, and
 * what you delete is written over. Not for the main thread.
 */
class SearchIndex(context: Context) : SQLiteOpenHelper(context, NAME, null, 2) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE things (place TEXT, key TEXT, stamp TEXT, title TEXT, PRIMARY KEY (place, key))")
        db.execSQL("CREATE TABLE parts (place TEXT, key TEXT, text TEXT, spot BLOB)")
        db.execSQL("CREATE INDEX parts_of ON parts (place, key)")
    }

    /** Until 0.34 the chats had what the model said of your journal, so they are read again. */
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        for (table in listOf("things", "parts")) db.delete(table, "place = ?", arrayOf(Place.CHATS.name))
    }

    /** What it has, with the stamps. */
    fun stamps(): Map<Pair<Place, String>, String> = readableDatabase.rawQuery("SELECT place, key, stamp FROM things", null).use { row ->
        buildMap { while (row.moveToNext()) put(Place.valueOf(row.getString(0)) to row.getString(1), row.getString(2)) }
    }

    /** All of it or nothing. */
    fun put(thing: Thing, parts: List<Pair<String, FloatArray>>) = change { db ->
        remove(db, thing.place, thing.key)
        db.insertOrThrow("things", null, ContentValues().apply {
            put("place", thing.place.name)
            put("key", thing.key)
            put("stamp", thing.stamp)
            put("title", thing.title)
        })
        for ((text, spot) in parts) db.insertOrThrow("parts", null, ContentValues().apply {
            put("place", thing.place.name)
            put("key", thing.key)
            put("text", text)
            put("spot", ByteBuffer.allocate(spot.size * 4).also { it.asFloatBuffer().put(spot) }.array())
        })
    }

    fun remove(gone: Collection<Pair<Place, String>>) = change { db -> gone.forEach { (place, key) -> remove(db, place, key) } }

    private fun remove(db: SQLiteDatabase, place: Place, key: String) {
        for (table in listOf("things", "parts")) db.delete(table, "place = ? AND key = ?", arrayOf(place.name, key))
    }

    private fun change(what: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            what(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** The nearest things to the [question], the best first. The words themselves also count, for names and the like. */
    fun find(question: String, spot: FloatArray, places: Set<Place>, except: String?): List<Hit> {
        val words = wordsOf(question)
        val best = HashMap<Pair<Place, String>, Hit>()
        val names = places.joinToString { "'${it.name}'" }
        readableDatabase.rawQuery("SELECT p.place, p.key, t.title, p.text, p.spot FROM parts p JOIN things t ON t.place = p.place AND t.key = p.key WHERE p.place IN ($names)", null).use { row ->
            while (row.moveToNext()) {
                val place = Place.valueOf(row.getString(0))
                val key = row.getString(1)
                if (place == Place.CHATS && key == except) continue
                val floats = ByteBuffer.wrap(row.getBlob(4)).asFloatBuffer()
                if (floats.remaining() != spot.size) continue
                val title = row.getString(2)
                val text = row.getString(3)
                val there = wordsOf("$title $text")
                val same = if (words.isEmpty()) 0f else words.count { word -> there.any { it.startsWith(word) } } / words.size.toFloat()
                val score = FloatArray(spot.size).also(floats::get).nearTo(spot) + if (same == 1f) ALL_WORDS else same * SOME_WORDS
                if (score > (best[place to key]?.score ?: LEAST)) best[place to key] = Hit(place, key, title, text, score)
            }
        }
        return best.values.sortedByDescending { it.score }.take(MOST)
    }

    private fun wordsOf(text: String) = text.searchable().split(NO_WORD).filter { it.length > 2 }.toSet()

    companion object {
        const val NAME = "search.db"
        private const val MOST = 20
        private const val LEAST = 0.2f // Below it there is little more than noise, with both models.
        private const val ALL_WORDS = 0.3f
        private const val SOME_WORDS = 0.1f
        private const val PART = 500 // Letters.
        private val NO_WORD = Regex("[^\\p{L}\\p{N}]+")

        /** Whole lines while they fit, and long ones by sentences or, at worst, by words. */
        fun partsOf(text: String): List<String> {
            val pieces = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.flatMap(::cut)
            val parts = mutableListOf<StringBuilder>()
            for (piece in pieces) {
                val last = parts.lastOrNull()
                if (last != null && last.length + piece.length < PART) last.append('\n').append(piece) else parts += StringBuilder(piece)
            }
            return parts.map { it.toString() }
        }

        private fun cut(line: String): List<String> {
            val pieces = mutableListOf<String>()
            var rest = line
            while (rest.length > PART) {
                val start = rest.take(PART)
                val sentence = start.indexOfLast { it in ".!?…" }
                val word = start.indexOfLast { it.isWhitespace() }
                var end = if (sentence > PART / 3) sentence + 1 else if (word > 0) word else PART
                if (rest[end - 1].isHighSurrogate()) end--
                pieces += rest.take(end).trim()
                rest = rest.drop(end).trim()
            }
            return pieces + rest.takeIf { it.isNotEmpty() }.let(::listOfNotNull)
        }
    }
}
