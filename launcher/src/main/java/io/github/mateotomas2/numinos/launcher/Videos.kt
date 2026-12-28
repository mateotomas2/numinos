package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * A YouTube video or playlist. [title] may be null or a guess until [isNamed]: YouTube has been asked. [category] is null for
 * those in none.
 */
data class Video(val link: String, val title: String?, val isNamed: Boolean, val category: String?, val isSeen: Boolean) {
    /** The same whatever moment the link starts at. */
    val key get() = Videos.keyOf(link)

    val name get() = title ?: link.substringAfter("www.")
}

/** The same list with those that [keys] names in that order, in the places they had among the rest. */
fun <T> List<T>.inOrder(keys: List<String>, keyOf: (T) -> String): List<T> {
    val byKey = associateBy(keyOf)
    val next = keys.distinct().mapNotNull(byKey::get).iterator()
    val named = keys.toSet()
    return map { if (keyOf(it) in named) next.next() else it }
}

/** The videos you saved and your categories for them. Only for the main thread of the app's main process. */
class Videos(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("videos", Context.MODE_PRIVATE)

    /** In your order. New ones go first. */
    val all: List<Video>
        get() {
            val saved = JSONArray(prefs.getString("all", "[]"))
            return List(saved.length()) { i ->
                saved.getJSONObject(i).run {
                    // Version 0.20.0 let a video have several. It stays in the first.
                    val category = optJSONArray("categories")?.optString(0) ?: optString("category")
                    Video(getString("link"), optString("title").ifEmpty { null }, getBoolean("named"), category.ifEmpty { null }, getBoolean("seen"))
                }
            }
        }

    /** In your order. They may be empty. */
    val categories: List<String>
        get() = JSONArray(prefs.getString("categories", "[]")).run { List(length(), ::getString) }

    /** The category of the last video, for the next one, or null for none. */
    var lastCategory: String?
        get() = prefs.getString("last", null)?.takeIf { it in categories }
        set(value) = prefs.edit { putString("last", value) }

    fun find(key: String) = all.find { it.key == key }

    /** Those in [category], or in none if it is null. */
    fun within(category: String?) = all.filter { it.category == category }

    /** Saves a [link] in the last category used. One that was already here comes to the front, as it was. */
    fun add(link: String, title: String?): Video {
        val before = find(keyOf(link))
        val video = before?.copy(link = link, title = before.title ?: title) ?: Video(link, title, false, lastCategory, false)
        save(listOf(video) + all.filter { it.key != video.key })
        return video
    }

    fun setCategory(key: String, category: String?) = change(key) { it.copy(category = category) }

    /** Of all of them, or only of those in [keys]. The rest stay where they are. */
    fun setOrder(keys: List<String>) = save(all.inOrder(keys) { it.key })

    fun setCategoryOrder(names: List<String>) = saveCategories(categories.inOrder(names) { it })

    fun setSeen(key: String, isSeen: Boolean) = change(key) { it.copy(isSeen = isSeen) }

    fun remove(key: String) = save(all.filter { it.key != key })

    /** For several changes at once. */
    fun edit(how: (List<Video>) -> List<Video>) = save(how(all))

    /** Returns its name, which is that of the one you had if only the capitals change. */
    fun addCategory(name: String): String {
        val names = categories
        return names.find { it.equals(name, ignoreCase = true) } ?: name.also { saveCategories(names + it) }
    }

    /** With the name of another category, both become one. */
    fun rename(from: String, to: String) {
        val name = categories.find { it != from && it.equals(to, ignoreCase = true) } ?: to
        val last = lastCategory
        saveCategories(categories.map { if (it == from) name else it }.distinct())
        save(all.map { if (it.category == from) it.copy(category = name) else it })
        if (last == from) lastCategory = name
    }

    /** Its videos stay. */
    fun removeCategory(name: String) {
        saveCategories(categories - name)
        save(all.map { if (it.category == name) it.copy(category = null) else it })
    }

    /** Be careful with those that have videos. */
    fun setCategories(names: List<String>) = saveCategories(names)

    /** Up is a [by] of -1, and down 1. */
    fun move(name: String, by: Int) {
        val names = categories.toMutableList()
        val place = names.indexOf(name)
        names.removeAt(place)
        names.add((place + by).coerceIn(0, names.size), name)
        saveCategories(names)
    }

    private fun change(key: String, how: (Video) -> Video) = save(all.map { if (it.key == key) how(it) else it })

    private fun saveCategories(names: List<String>) = prefs.edit { putString("categories", JSONArray(names).toString()) }

    private fun save(videos: List<Video>) = prefs.edit {
        putString("all", JSONArray(videos.map {
            JSONObject().put("link", it.link).put("title", it.title).put("named", it.isNamed).put("category", it.category).put("seen", it.isSeen)
        }).toString())
    }

    /**
     * Asks YouTube for the titles still missing and tells [onNamed] each video that gets one. Without a connection it leaves
     * them for another time, at least a minute later unless [isUrgent].
     */
    fun findTitles(isUrgent: Boolean = false, onNamed: (Video) -> Unit = {}) {
        val missing = all.filter { !it.isNamed && it.key !in asking }.map { it.key }
        val now = SystemClock.elapsedRealtime()
        if (missing.isEmpty() || !isUrgent && now < askAgainAt) return
        askAgainAt = now + 60_000
        asking += missing
        thread {
            val main = Handler(Looper.getMainLooper())
            for (key in missing) {
                val answer = runCatching { askTitle(key) } // Fails if it has to wait.
                main.post {
                    asking -= key
                    answer.onSuccess { title ->
                        change(key) { it.copy(title = title ?: it.title, isNamed = true) }
                        find(key)?.let(onNamed)
                    }
                }
            }
        }
    }

    companion object {
        private val asking = mutableSetOf<String>()
        private var askAgainAt = 0L

        /** Replaced in tests. */
        internal var askTitle: (String) -> String? = ::titleFromYouTube

        private val LINK = Regex("""(?<![\w.-])(?:https?://)?(?:www\.|m\.|music\.)?(youtube\.com|youtu\.be)/([^\s"'<>]+)""", RegexOption.IGNORE_CASE)
        private val ID = Regex("""^[\w-]{11}(?![\w-])""")
        private val LIST = Regex("""^[\w-]{12,}""")
        private val MOMENT = Regex("""^\d[\dhms]*""")
        private val QUOTED = Regex("""["“«](.+)["”»]""")

        /**
         * Saves the YouTube link in a [text] shared from another app and, over [activity], asks where. [subject] is its
         * Intent.EXTRA_SUBJECT, which may have the title. False, and nothing happens, if there is no such link.
         * [onDone] comes when the last sheet closes.
         */
        fun addShared(activity: Activity, text: String, subject: String? = null, onDone: () -> Unit = {}) =
            VideoMenu(activity, onDone = onDone).add(text, subject)

        fun keyOf(link: String) = link.substringBefore("&t=")

        /** The first link to a video or playlist, always written the same way and without what tells who shared it. */
        fun linkIn(text: String): String? = LINK.findAll(text).firstNotNullOfOrNull { found ->
            val (host, rest) = found.destructured
            val uri = Uri.parse("https://$host/$rest")
            val parts = uri.pathSegments
            val id = if (host.equals("youtu.be", ignoreCase = true)) parts.firstOrNull() else when (parts.firstOrNull()) {
                "watch" -> uri.getQueryParameter("v")
                "shorts", "live" -> parts.getOrNull(1)
                "playlist" -> return@firstNotNullOfOrNull uri.getQueryParameter("list")?.let(LIST::find)?.let { "https://www.youtube.com/playlist?list=${it.value}" }
                else -> null
            }
            val moment = uri.getQueryParameter("t")?.let(MOMENT::find)?.let { "&t=${it.value}" }.orEmpty()
            id?.let(ID::find)?.let { "https://www.youtube.com/watch?v=${it.value}$moment" }
        }

        /** The title that came with a link, if any. YouTube writes it between quotes, in the subject or, before, in the text. */
        fun titleIn(text: String, subject: String?): String? = listOfNotNull(subject, text.replace(LINK, "")).firstNotNullOfOrNull {
            (QUOTED.find(it)?.groupValues?.get(1) ?: it).trim().takeIf { title -> title.isNotEmpty() && title.length <= 200 && '\n' !in title }
        }

        /** Its public address for this, which needs no account and only gets the link. Null if it has no title to give. */
        private fun titleFromYouTube(link: String): String? {
            val connection = URL("https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(link, "UTF-8")).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.setRequestProperty("User-Agent", "NuminOS") // By default it has the model of the phone.
                val code = connection.responseCode
                if (code in listOf(400, 401, 404)) return null // Private, or gone.
                if (code != 200) throw IOException("$code")
                return JSONObject(connection.inputStream.bufferedReader().readText()).optString("title").ifBlank { null }
            } finally {
                connection.disconnect()
            }
        }
    }
}
