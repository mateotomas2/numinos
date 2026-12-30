package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.attribute.FileTime
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A copy of everything of yours in one file, sealed with a password, and the way back.
 *
 * What comes back is first unpacked and checked apart, in [NEW]. Then the process ends, and the next one puts it in its
 * place before anything has read the old things, so nothing can write them back. If that is cut short, the next start goes on
 * from where it was: with [READY] the old things are going away, and with [MOVING] the new ones are coming in.
 */
object Backup {
    // Everything that NuminOS keeps has to be in one of these lists, or a test fails.

    /** The settings that go in a copy, by the names of their files. */
    val SETTINGS = listOf("launcher", "look", "notes", "journal", "videos", "books", "reader", "chat_ids")

    /** What stays out of them, by how it starts: the key of OpenRouter, which only this phone can read, and whether a scene is being tried. It stays as it is when a copy comes back. */
    private val NOT_KEYS = mapOf("launcher" to "openrouter_", "look" to "trying")

    /** The index of the search and the model on this phone, the updates, the looks before 0.33, which are already in "look", and the date of the last copy. */
    val NOT_SETTINGS = listOf("search", "updates", "wallpaper", "styles", "backup")

    /** The files and folders that go in a copy. */
    val FILES = listOf("notes", "journal", "places", "chats", "styles", "chat.json", "chat_undo.json")

    /** The models of the search, which can be downloaded again. The same goes for all that is in the cache. */
    val NOT_FILES = listOf("search")

    /** How far a copy is, for the screen, which can also stop it. */
    class Work {
        @Volatile var percent = 0
            private set
        @Volatile var isCancelled = false
        private var done = 0L
        var size = 0L

        fun add(bytes: Int) {
            if (isCancelled) throw CancellationException()
            done += bytes
            percent = if (size == 0L) 0 else (done * 100 / size).toInt().coerceAtMost(100)
        }
    }

    /** Blocks. Returns how many photos and videos of the chats stayed out, the oldest, as they take more than the [room]. */
    fun save(context: Context, out: OutputStream, password: CharArray, date: Long, work: Work = Work(), room: Long = MEDIA_ROOM): Int {
        val chats = File(context.filesDir, "chats")
        val all = FILES.flatMap { name -> File(context.filesDir, name).walk().filter { it.isFile && it.extension != "new" } } // Those are half written.
        val (media, rest) = all.partition { it.parentFile?.parentFile == chats }
        var left = room
        val (fitting, tooMuch) = media.sortedByDescending { it.lastModified() }.partition { file -> (file.length() <= left).also { if (it) left -= file.length() } }
        val files = rest + fitting
        work.size = files.sumOf { it.length() }

        val sealed = Seal.new(date).write(out, password)
        ZipOutputStream(sealed).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            zip.put(ABOUT, JSONObject().put("app", versionOf(context)).put("size", work.size))
            for (name in SETTINGS) zip.put("$SETTINGS_IN/$name.json", toJson(settings(context, name).all.filterKeys { !isKept(name, it) }))
            for (file in files) {
                val input = try {
                    file.inputStream()
                } catch (_: IOException) {
                    continue // Deleted meanwhile.
                }
                zip.putNextEntry(ZipEntry("$FILES_IN/${file.relativeTo(context.filesDir).invariantSeparatorsPath}").apply { setLastModifiedTime(FileTime.fromMillis(file.lastModified())) })
                input.use { it.copyTo(zip, work) }
                zip.closeEntry()
            }
        }
        sealed.finish()
        return tooMuch.size
    }

    /** Blocks. Checks all of it and leaves it ready for [replace], without touching anything of yours. */
    @Throws(IOException::class)
    fun unpack(context: Context, input: InputStream, password: CharArray, work: Work = Work()) {
        discard(context)
        val folder = placeOf(context, NEW)
        try {
            val sealed = Seal.read(input).open(input, password)
            val zip = ZipInputStream(sealed)
            if (zip.nextEntry?.name != ABOUT) throw BackupFailure(R.string.backup_damaged)
            val about = JSONObject(zip.readBytes().decodeToString())
            if (about.getLong("app") > versionOf(context)) throw BackupFailure(R.string.backup_newer)
            work.size = about.getLong("size")
            if (context.filesDir.usableSpace < work.size + SPARE) throw BackupFailure(R.string.backup_no_room)
            for (entry in generateSequence { zip.nextEntry }) {
                val file = fileFor(entry.name, folder) ?: throw BackupFailure(R.string.backup_damaged)
                file.parentFile!!.mkdirs()
                if (!file.createNewFile()) throw BackupFailure(R.string.backup_damaged) // Twice the same.
                file.outputStream().use {
                    zip.copyTo(it, work)
                    it.fd.sync() // What there was goes away soon.
                }
                entry.lastModifiedTime?.let { file.setLastModified(it.toMillis()) }
            }
            while (sealed.read(ByteArray(1024)) >= 0) Unit // Up to the end, which proves that nothing is missing.
            for (name in SETTINGS) readSettings(folder, name)
        } catch (failure: Exception) {
            discard(context)
            throw if (failure is ZipException || failure is JSONException || failure is IllegalArgumentException) BackupFailure(R.string.backup_damaged) else failure
        }
    }

    /** Only what is in the lists, and nowhere else. */
    private fun fileFor(name: String, folder: File): File? {
        val parts = name.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || it.any { letter -> letter == '\\' || letter.isISOControl() } }) return null
        val isKnown = when (parts[0]) {
            SETTINGS_IN -> parts.size == 2 && parts[1] in SETTINGS.map { "$it.json" }
            FILES_IN -> parts.size > 1 && parts[1] in FILES
            else -> false
        }
        return File(folder, name).takeIf { isKnown }
    }

    /** Forgets what was unpacked. */
    fun discard(context: Context) {
        placeOf(context, NEW).deleteRecursively()
    }

    /**
     * Puts what was unpacked in place of what there is, ending all the processes. Android opens the home screen again.
     * Those that start meanwhile wait in [finish] until this one is dead, as only that lets go of the lock.
     */
    fun replace(activity: Activity) = locked(activity) {
        val ready = placeOf(activity, READY)
        ready.deleteRecursively() // There is none, unless the storage failed.
        move(placeOf(activity, NEW), ready)
        try {
            val manager = activity.getSystemService(ActivityManager::class.java)
            // The other screens would come back with what they were showing.
            for (task in manager.appTasks) runCatching { if (task.taskInfo?.taskId != activity.taskId) task.finishAndRemoveTask() }
            val others = manager.runningAppProcesses.orEmpty().filter { it.uid == Process.myUid() && it.pid != Process.myPid() }.map { it.pid }
            others.forEach(Process::killProcess)
            val until = SystemClock.elapsedRealtime() + 1000
            while (others.any { File("/proc/$it").exists() } && SystemClock.elapsedRealtime() < until) Thread.sleep(10)
        } finally {
            exit()
        }
    }

    /** At the start of every process, before anything reads. True if a copy has come back. */
    @Throws(IOException::class)
    fun finish(context: Context): Boolean {
        val ready = placeOf(context, READY)
        val moving = placeOf(context, MOVING)
        if (!ready.exists() && !moving.exists()) {
            if (Application.getProcessName() == context.packageName) placeOf(context, "").deleteRecursively() // Of one that was cut short.
            return false
        }
        return locked(context) {
            if (ready.exists()) {
                for (name in FILES) File(context.filesDir, name).deleteRecursively()
                moving.deleteRecursively()
                move(ready, moving)
            }
            if (!moving.exists()) return@locked false // Another process has done it.
            for (name in FILES) {
                val next = File(moving, "$FILES_IN/$name")
                if (!next.exists()) continue // It wasn't in the copy, or is already in its place.
                val place = File(context.filesDir, name)
                place.deleteRecursively()
                move(next, place)
            }
            for (name in SETTINGS) put(context, name, readSettings(moving, name))
            val done = placeOf(context, DONE)
            done.deleteRecursively()
            move(moving, done) // At once, as half of it would look like a copy without the rest.
            done.deleteRecursively()
            true
        }
    }

    private fun put(context: Context, name: String, values: Map<String, Any>) {
        val prefs = settings(context, name)
        val edit = prefs.edit()
        prefs.all.keys.filter { !isKept(name, it) }.forEach(edit::remove)
        for ((key, value) in values) if (!isKept(name, key)) when (value) {
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is String -> edit.putString(key, value)
            is Set<*> -> edit.putStringSet(key, value.map { "$it" }.toSet())
        }
        if (!edit.commit()) throw IOException()
    }

    /** Each value goes with its type, as Android fails if it is read as another. */
    private fun toJson(values: Map<String, Any?>) = JSONObject().also { all ->
        for ((key, value) in values) all.put(key, JSONArray().put(when (value) {
            is Boolean -> "boolean"
            is Int -> "int"
            is Long -> "long"
            is Float -> "float"
            is String -> "string"
            is Set<*> -> "set"
            else -> continue
        }).put(if (value is Set<*>) JSONArray(value) else "$value"))
    }

    private fun readSettings(folder: File, name: String): Map<String, Any> {
        val file = File(folder, "$SETTINGS_IN/$name.json").takeIf { it.exists() } ?: return emptyMap() // From before NuminOS had them.
        val all = JSONObject(file.readText())
        return all.keys().asSequence().associateWith { key ->
            val value = all.getJSONArray(key)
            when (value.getString(0)) {
                "boolean" -> value.getString(1).toBooleanStrict()
                "int" -> value.getString(1).toInt()
                "long" -> value.getString(1).toLong()
                "float" -> value.getString(1).toFloat()
                "string" -> value.getString(1)
                "set" -> value.getJSONArray(1).run { List(length(), ::getString) }.toSet()
                else -> throw JSONException(key)
            }
        }
    }

    private fun isKept(name: String, key: String) = NOT_KEYS[name]?.let(key::startsWith) == true

    /** As they are now, also those that the reader writes in its own process. */
    @Suppress("DEPRECATION")
    private fun settings(context: Context, name: String) = context.getSharedPreferences(name, Context.MODE_MULTI_PROCESS)

    private fun ZipOutputStream.put(name: String, content: JSONObject) {
        putNextEntry(ZipEntry(name))
        write(content.toString().toByteArray())
        closeEntry()
    }

    private fun InputStream.copyTo(out: OutputStream, work: Work) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val size = read(buffer)
            if (size < 0) return
            out.write(buffer, 0, size)
            work.add(size)
        }
    }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) throw IOException("$from")
    }

    /** One process at a time. If it dies, Android opens the lock. */
    private fun <T> locked(context: Context, what: () -> T): T = RandomAccessFile(File(context.noBackupFilesDir, "restore.lock"), "rw").use {
        it.channel.lock()
        what()
    }

    /** In the same storage as the rest, so that moving it is only a change of name. */
    private fun placeOf(context: Context, step: String) = File(context.noBackupFilesDir, "restore/$step")

    private fun versionOf(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** The tests stay alive. */
    internal var exit: () -> Unit = { Process.killProcess(Process.myPid()) }

    private const val NEW = "new"
    private const val READY = "ready"
    private const val MOVING = "moving"
    private const val DONE = "done"
    private const val ABOUT = "copy.json"
    private const val SETTINGS_IN = "settings"
    private const val FILES_IN = "files"
    private const val MEDIA_ROOM = 500_000_000L
    private const val SPARE = 50_000_000L
}
