package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit
import io.github.mateotomas2.numinos.launcher.ReplyBuilder.Companion.LOCAL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The search by meaning in your notes, videos, books, chats and journal. It is off until you choose a model, which is then
 * downloaded, and from there on everything stays on the phone. Only for the main thread of the main process.
 */
class Search private constructor(private val context: Context) {
    sealed interface State {
        data object Off : State
        data class Downloading(val model: SearchModel, val percent: Int) : State
        data class Preparing(val model: SearchModel) : State

        /** [left] is how many things are still to be read. */
        data class On(val model: SearchModel, val left: Int) : State
    }

    private val prefs = context.getSharedPreferences("search", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "search")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notes = Notes(context)
    private val videos = Videos(context)
    private val books = Books(context)
    private val journal = Journal(context)
    private val chats = ChatStore(File(context.filesDir, "chats"))

    private var index: SearchIndex? = null
    private var installing: Job? = null
    private var reading: Job? = null
    private var resting: Job? = null
    private var forgetAgainAt = 0L

    /** They hear every change of [state]. */
    val listeners = mutableSetOf<() -> Unit>()

    var state: State = SearchModel.entries.find { it.name == prefs.getString("model", null) }?.let { State.On(it, 0) } ?: State.Off
        private set(value) {
            if (field == value) return
            field = value
            listeners.toList().forEach { it() }
        }

    /** Why the last attempt to turn it on failed. */
    var error: Int? = null
        private set

    val isOn get() = state is State.On

    /** Not everything can be found yet. */
    val isReading get() = reading?.isActive == true

    /** Downloads the model and reads everything. What was left of an earlier attempt still counts. */
    fun turnOn(model: SearchModel) {
        if (state !is State.Off) return
        error = null
        state = State.Downloading(model, 0)
        val before = installing
        installing = scope.launch {
            val place = File(folder, model.name)
            before?.join() // It may still be deleting.
            try {
                withContext(Dispatchers.IO) {
                    folder.listFiles().orEmpty().filter { it != place }.forEach { it.deleteRecursively() }
                    place.mkdirs()
                }
                download(model, place)
                state = State.Preparing(model)
                if (!works(model, place)) {
                    withContext(Dispatchers.IO) { place.deleteRecursively() }
                    throw Failure(R.string.search_not_here)
                }
                prefs.edit { putString("model", model.name) }
                state = State.On(model, 0)
                read()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = (failure as? Failure)?.reason ?: R.string.search_failed
                state = State.Off
            }
        }
    }

    /** Deletes the model and all that it had read. It also stops a download. */
    fun turnOff() {
        val before = listOfNotNull(installing, reading)
        before.forEach { it.cancel() }
        prefs.edit { remove("model") }
        thinker(context).rest()
        val old = index
        index = null
        error = null
        installing = scope.launch {
            before.forEach { it.join() }
            withContext(Dispatchers.IO) {
                old?.close()
                context.deleteDatabase(SearchIndex.NAME)
                folder.deleteRecursively()
            }
        }
        state = State.Off
    }

    private class Failure(val reason: Int) : IOException()

    private suspend fun download(model: SearchModel, place: File) {
        val missing = model.files.filter { !File(place, it.name).exists() }
        if (File(place, READY).exists() && missing.all { it.name == WORDS }) return // It was only left to try it.
        if (folder.usableSpace < missing.sumOf { it.size } + SPARE) throw Failure(R.string.search_no_room)
        var before = model.size - missing.sumOf { it.size }
        for (file in missing) {
            withContext(Dispatchers.IO) {
                var shown = -1
                fetch(file, File(place, file.name), isWanted = { isActive }) { done ->
                    val percent = ((before + done) * 100 / model.size).toInt()
                    if (percent != shown) {
                        shown = percent
                        scope.launch { if (installing?.isActive == true && state is State.Downloading) state = State.Downloading(model, percent) }
                    }
                }
            }
            before += file.size
        }
    }

    /** Goes on from where it was. Only a file that is exactly the expected one gets its name. */
    private fun fetch(file: ModelFile, to: File, isWanted: () -> Boolean, onProgress: (Long) -> Unit) {
        val part = File(to.path + ".part")
        if (part.length() > file.size) part.delete()
        var done = part.length()
        if (done < file.size) {
            val connection = connect(file.url)
            if (done > 0) connection.setRequestProperty("Range", "bytes=$done-")
            try {
                if (connection.responseCode !in listOf(200, 206)) throw IOException("Answer ${connection.responseCode}")
                if (connection.responseCode == 200) done = 0
                connection.inputStream.use { input ->
                    FileOutputStream(part, done > 0).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            done += count
                            if (!isWanted()) throw CancellationException()
                            if (done > file.size) break
                            output.write(buffer, 0, count)
                            onProgress(done)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        if (part.length() < file.size) throw IOException("It was cut")
        if (sha256(part) != file.sha256) {
            part.delete()
            throw IOException("It is another file")
        }
        if (!part.renameTo(to)) throw IOException("It could not get its name")
    }

    /** Some phone could get wrong numbers from it, and then every search would be nonsense. */
    private suspend fun works(model: SearchModel, place: File): Boolean {
        val texts = listOf(model.question("insomnio"), model.text("", "He dormido fatal, me he despertado a las cuatro"), model.text("", "Presupuesto de la reforma del baño"))
        repeat(2) {
            try {
                val (question, near, far) = texts.map { thinker(context).placeOf(model, place, it) }
                return question.nearTo(near) > question.nearTo(far)
            } catch (_: IOException) {
                // Android may have taken its process away.
            }
        }
        return false
    }

    /** What has changed since the last time. */
    private fun read(): Job? {
        val model = (state as? State.On)?.model ?: return null
        reading?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            try {
                val things = things()
                val known = withContext(Dispatchers.IO) { index().stamps() }
                val next = things.filter { known[it.place to it.key] != it.stamp }
                val gone = known.keys - things.map { it.place to it.key }.toSet()
                if (gone.isNotEmpty()) withContext(Dispatchers.IO) { index().remove(gone) }
                var failures = 0
                next.forEachIndexed { i, thing ->
                    if (failures == 3) return@forEachIndexed // The model is not well. The next search goes on from here.
                    state = State.On(model, next.size - i)
                    try {
                        val title = if (thing.place == Place.NOTES || thing.place == Place.CHATS) thing.title else ""
                        val parts = SearchIndex.partsOf(textOf(thing)).map { it to thinker(context).placeOf(model, File(folder, model.name), model.text(title, it)) }
                        withContext(Dispatchers.IO) { index().put(thing, parts) }
                        failures = 0
                    } catch (_: IOException) {
                        failures++ // Or it has gone meanwhile.
                    } catch (_: JSONException) {
                        // A chat that can't be read.
                    }
                }
            } catch (_: SQLiteException) {
                // Such as without room on the phone. The next search tries again.
            } finally {
                if (isActive) state = State.On(model, 0)
                rest()
            }
        }.also { reading = it }
    }

    /** Forgets what you have deleted, without waiting for the next search. */
    fun forgetGone() {
        val now = SystemClock.elapsedRealtime()
        if (!isOn || isReading || now < forgetAgainAt) return
        forgetAgainAt = now + 60_000
        scope.launch {
            try {
                val present = things().map { it.place to it.key }.toSet()
                withContext(Dispatchers.IO) { index().run { (stamps().keys - present).takeIf { it.isNotEmpty() }?.let(::remove) } }
            } catch (_: SQLiteException) {
                // The next time.
            } catch (_: IOException) {
                // Something could not be read, or went away meanwhile. The same.
            }
        }
    }

    /** To have it at hand, before you have finished writing what you look for. */
    fun prepare() {
        read()
    }

    /** The best first. With [patience] it waits for what is still to be read, up to those milliseconds. Null if the model failed. */
    suspend fun find(question: String, places: Set<Place>, except: String? = null, patience: Long = 0): List<Hit>? {
        val model = (state as? State.On)?.model ?: return null
        read()?.let { if (patience > 0) withTimeoutOrNull(patience) { it.join() } }
        return try {
            val spot = thinker(context).placeOf(model, File(folder, model.name), model.question(question.trim().take(300)))
            if (isOn) withContext(Dispatchers.IO) { index().find(question, spot, places, except) } else null
        } catch (_: IOException) {
            null
        } catch (_: SQLiteException) {
            null
        } finally {
            rest()
        }
    }

    /** Frees the memory after a while without searches. */
    private fun rest() {
        resting?.cancel()
        resting = scope.launch {
            delay(REST)
            if (!isReading) thinker(context).rest()
        }
    }

    private fun index() = index ?: SearchIndex(context).also { index = it }

    private suspend fun things(): List<Thing> {
        val saved = withContext(Dispatchers.IO) { chats.list() }
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(context.resources.configuration.locales[0])
        return notes.all.map { Thing(Place.NOTES, it.id, "${it.changed}", it.title) } +
            videos.all.filter { it.title != null }.map { Thing(Place.VIDEOS, it.key, "${it.title}|${it.category}", it.name) } +
            books.all.filter { it.isThere && (it.inMenu || !it.isPdf) }.map { Thing(Place.BOOKS, it.path, "${it.title}|${it.author}", it.title) } + // The other PDFs can be anything.
            journal.days.sortedDescending().map { Thing(Place.JOURNAL, it.toString(), journal.stampOf(it), it.format(date)) } +
            saved.map { Thing(Place.CHATS, it.id, "${it.changedAt}", it.title) }
    }

    private suspend fun textOf(thing: Thing): String = when (thing.place) {
        Place.NOTES -> plain(notes.read(thing.key).orEmpty())
        Place.VIDEOS -> videos.find(thing.key)?.let { listOfNotNull(it.name, it.category).joinToString("\n") }.orEmpty()
        Place.BOOKS -> books.all.find { it.path == thing.key }?.let { "${it.title}\n${it.author}" }.orEmpty()
        Place.JOURNAL -> plain(journal.read(LocalDate.parse(thing.key)))
        Place.CHATS -> withContext(Dispatchers.IO) { textOf(chats.read(thing.key)) }
    }

    /** Once the model has read the journal, its answers can quote it, and neither the search nor another chat would ask for your fingerprint. */
    private fun textOf(chat: List<JSONObject>): String {
        val pages = chat.indexOfFirst { it.optJSONObject(LOCAL)?.has("isPages") == true }
        return chat.filterIndexed { i, it -> it.text("role") == "user" || it.text("role") == "assistant" && (pages < 0 || i < pages) }
            .joinToString("\n") { plain(it.text("content")) }
    }

    private fun plain(markdown: String) = Markdown.parse(markdown).joinToString("\n") { it.text }

    companion object {
        /** Its engine is only for the processor of almost every phone. */
        val IS_POSSIBLE get() = "arm64-v8a" in Build.SUPPORTED_ABIS || isTest

        /** Whether it has been turned on. */
        val isUsed get() = shared?.isOn == true

        /** Tests have their own. */
        internal var isTest = false
        internal var connect: (String) -> HttpURLConnection = { url ->
            (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "NuminOS") // Android's own would tell the model of the phone.
            }
        }
        internal var thinker: (Context) -> Thinker = { context -> remote ?: RemoteThinker(context).also { remote = it } }
        private var remote: RemoteThinker? = null

        private const val SPARE = 200_000_000L // For what it reads, and so as not to fill the phone.
        private const val REST = 60_000L

        private var shared: Search? = null

        fun of(context: Context) = shared ?: Search(context.applicationContext).also { shared = it }

        /** The files in [sha256] are large. */
        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
