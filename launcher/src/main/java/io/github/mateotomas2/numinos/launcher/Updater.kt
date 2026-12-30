package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.text.format.Formatter
import android.widget.ProgressBar
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/** What GitHub says about the published version. Creating it fails if something is missing. */
class Release(text: String) {
    private val json = JSONObject(text)
    private val apk = json.getJSONArray("assets").objects().first { it.getString("name").endsWith(".apk") }
    private val name: String = json.getString("name")
    val build = Regex("build (\\d+)").find(name)!!.groupValues[1].toLong()
    val version = Regex("\\d+(\\.\\d+)+").find(name)?.value.orEmpty()
    val url: String = apk.getString("browser_download_url")
    val size = apk.getLong("size")
    val sha256 = apk.getString("digest").also { require(it.startsWith("sha256:")) }.removePrefix("sha256:")

    /** The lines of every version after [installed], the newest first. They come from CHANGES.md. */
    fun changesSince(installed: String): String {
        val lines = json.optString("body").lines().dropWhile { !it.startsWith(TITLE) }
        return lines.takeWhile { !it.startsWith(TITLE) || isAfter(it.removePrefix(TITLE).trim(), installed) }
            .filter { it.startsWith("- ") }
            .joinToString("\n") { "· " + it.drop(2).trim() }
    }

    private fun isAfter(one: String, other: String): Boolean {
        val (a, b) = listOf(one, other).map { version -> version.split('.').map { it.toIntOrNull() ?: 0 } }
        for (i in 0 until maxOf(a.size, b.size)) {
            val difference = (a.getOrNull(i) ?: 0) - (b.getOrNull(i) ?: 0)
            if (difference != 0) return difference > 0
        }
        return false
    }

    private companion object {
        const val TITLE = "## "
    }
}

/** Looks for new versions of NuminOS in its repository, downloads them and hands them to Android to install. [onChange] hears when [offered] may be another. */
class Updater(private val activity: Activity, private val actions: AppActions, private val onChange: () -> Unit) {
    private val prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val installed = activity.packageManager.getPackageInfo(activity.packageName, 0)
    val version = installed.versionName.orEmpty().substringBefore('-')
    private val file = File(activity.cacheDir, "updates/numinos.apk")
    private var latest = prefs.getString("latest", null)?.let { runCatching { Release(it) }.getOrNull() }
    private var isChecking = false

    /** The new version, unless you said not now. */
    val offered get() = latest?.takeIf { isNew(it) && it.build != prefs.getLong("refused", 0) }

    private fun isNew(release: Release) = release.build > installed.longVersionCode

    /** Asks GitHub from time to time. Without connection nothing happens until the next time. */
    fun refresh() {
        val since = System.currentTimeMillis() - prefs.getLong("checked", 0)
        if (isChecking || since in 0 until EVERY) return
        if (latest?.let(::isNew) != true) file.delete() // Already installed.
        check {}
    }

    private fun check(onDone: (Result<Release>) -> Unit) {
        isChecking = true
        thread {
            val answer = runCatching {
                val text = connect("$site/repos/mateotomas2/numinos/releases/tags/launcher").inputStream.use { it.reader().readText() }
                text to Release(text)
            }
            activity.runOnUiThread {
                isChecking = false
                answer.onSuccess { (text, release) ->
                    latest = release
                    prefs.edit().putString("latest", text).putLong("checked", System.currentTimeMillis()).apply()
                }.onFailure {
                    prefs.edit().putLong("checked", System.currentTimeMillis() - EVERY + AGAIN).apply()
                }
                if (activity.isDestroyed) return@runOnUiThread
                onChange()
                onDone(answer.map { it.second })
            }
        }
    }

    fun search() {
        val waiting = show { text(activity.getString(R.string.update_searching)) }
        check { answer ->
            if (!waiting.isShowing) return@check
            val release = answer.getOrNull()
            when {
                release == null -> show { text(activity.getString(R.string.update_no_connection)) }
                isNew(release) -> show(release)
                else -> show { text(activity.getString(R.string.update_none)) }
            }
        }
    }

    fun show(release: Release) = show(activity.getString(R.string.update_title, release.version)) {
        text(release.changesSince(version).ifEmpty { activity.getString(R.string.update_small) })
        heading(Formatter.formatShortFileSize(activity, release.size))
        button(activity.getString(R.string.update)) { download(release) }
        action(activity.getString(R.string.not_now)) {
            prefs.edit().putLong("refused", release.build).apply()
            onChange()
        }
    }

    private fun show(title: String = activity.getString(R.string.app_name), fill: Sheet.() -> Unit): Sheet {
        actions.show(title, fill)
        return actions.sheet!!
    }

    /** Closing its sheet stops it. */
    private fun download(release: Release) {
        lateinit var bar: ProgressBar
        val sheet = show(activity.getString(R.string.update_title, release.version)) {
            text(activity.getString(R.string.update_downloading))
            bar = add(R.layout.sheet_progress)
        }
        thread {
            val result = runCatching {
                if (!file.exists() || sha256(file) != release.sha256) {
                    download(release, isWanted = { sheet.isShowing && !activity.isDestroyed }, onProgress = { bar.progress = it })
                }
                if (!isOurs()) {
                    file.delete()
                    throw IOException("It isn't a new version of this app")
                }
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || !sheet.isShowing) return@runOnUiThread
                when {
                    result.isFailure -> show {
                        text(activity.getString(R.string.update_failed))
                        button(activity.getString(R.string.update_search), ::search) // It may have been replaced by a newer one.
                    }
                    sheet.window!!.decorView.hasWindowFocus() -> {
                        sheet.dismiss()
                        install()
                    }
                    else -> show(activity.getString(R.string.update_title, release.version)) { // Android wouldn't let it open from behind.
                        text(activity.getString(R.string.update_ready))
                        button(activity.getString(R.string.install), ::install)
                    }
                }
            }
        }
    }

    /** Only a file that is exactly the published one gets its final name. */
    private fun download(release: Release, isWanted: () -> Boolean, onProgress: (Int) -> Unit) {
        val part = File(file.path + ".part")
        part.parentFile!!.mkdirs()
        try {
            connect(release.url).inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        done += count
                        if (!isWanted() || done > release.size) throw IOException()
                        output.write(buffer, 0, count)
                        onProgress((done * 100 / release.size).toInt())
                    }
                }
            }
            if (sha256(part) != release.sha256 || !part.renameTo(file)) throw IOException()
        } finally {
            part.delete()
        }
    }

    /** Android would also refuse another signature, but it would install an app with another name as if it were this one. */
    @Suppress("DEPRECATION") // Android 10 only reads the certificates of a file when asked in the old way too.
    private fun isOurs(): Boolean {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val next = activity.packageManager.getPackageArchiveInfo(file.path, flags) ?: return false
        if (next.packageName != activity.packageName || next.longVersionCode <= installed.longVersionCode) return false
        val signers = signersOf(next)
        // If this Android can't tell them, it still checks them itself as it installs.
        return signers.isEmpty() || signers == signersOf(activity.packageManager.getPackageInfo(activity.packageName, flags))
    }

    @Suppress("DEPRECATION")
    private fun signersOf(app: PackageInfo) = (app.signingInfo?.apkContentsSigners ?: app.signatures).orEmpty().toSet()

    private fun install() {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        try {
            activity.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: ActivityNotFoundException) {
            show { text(activity.getString(R.string.update_failed)) }
        }
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "NuminOS") // Android's own would tell the model of the phone.
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Tests have their own. */
        internal var site = "https://api.github.com"
        private const val EVERY = 6 * 60 * 60_000L
        private const val AGAIN = 15 * 60_000L // After an attempt without connection.
    }
}
