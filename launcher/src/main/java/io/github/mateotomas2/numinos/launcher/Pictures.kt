package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** Puts pictures that take a while in their views as they come, and keeps the last ones in memory. Only for the main thread. */
class Pictures {
    private val known = object : LruCache<String, Bitmap>(MOST) {
        override fun sizeOf(key: String, picture: Bitmap) = picture.byteCount
    }
    private val missing = mutableSetOf<String>()
    private val workers = Executors.newFixedThreadPool(2) { Thread(it).apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** [load] runs on another thread, and null means that there is none. [onShown] hears when the view has it, or no longer does. */
    fun show(key: String, view: ImageView, load: () -> Bitmap?, onShown: (Boolean) -> Unit = {}) {
        view.tag = key
        view.animate().cancel()
        view.alpha = 1f
        val picture = known[key]
        view.setImageBitmap(picture)
        onShown(picture != null)
        if (picture != null || key in missing || workers.isShutdown) return
        workers.execute {
            if (view.tag != key) return@execute // Already far away.
            val loaded = runCatching(load).getOrNull()
            main.post {
                if (loaded == null) missing += key else known.put(key, loaded)
                if (loaded == null || view.tag != key) return@post
                view.setImageBitmap(loaded)
                view.alpha = 0f
                view.animate().alpha(1f).duration = 150
                onShown(true)
            }
        }
    }

    /** No more pictures are needed. */
    fun close() {
        workers.shutdownNow()
    }

    private companion object {
        const val MOST = 12_000_000 // Bytes.
    }
}

/** The pictures of the videos, which come from YouTube once and stay in the cache. */
object Thumbnails {
    /** Null if there is none. Fails without a connection. Replaced in tests. */
    internal var get: (String) -> ByteArray? = ::fromInternet

    private fun fileOf(context: Context, key: String) = File(File(context.cacheDir, "thumbnails"), Uri.parse(key).run { getQueryParameter("v") ?: getQueryParameter("list") }!!)

    /** Null if it has none. Blocks. */
    fun of(context: Context, video: Video): Bitmap? {
        val file = fileOf(context, video.key)
        if (!file.exists()) {
            val bytes = addressOf(video.key)?.let { get(it) } ?: return null
            if (decode(bytes) == null) return null
            file.parentFile!!.mkdirs()
            val part = File.createTempFile("part", null, file.parentFile)
            part.writeBytes(bytes)
            part.renameTo(file)
        }
        return decode(file.readBytes())
    }

    fun forget(context: Context, key: String) {
        fileOf(context, key).delete()
    }

    /** A playlist has to be asked for its own. */
    private fun addressOf(key: String): String? {
        Uri.parse(key).getQueryParameter("v")?.let { return "https://i.ytimg.com/vi/$it/mqdefault.jpg" }
        return about(key)?.optString("thumbnail_url")?.takeIf { it.startsWith("https://") }
    }

    /** What YouTube tells about a video or playlist, which needs no account and only gets the link. Null if it has nothing to tell. */
    fun about(link: String): JSONObject? =
        get("https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(link, "UTF-8"))?.let { JSONObject(it.decodeToString()) }

    private fun decode(bytes: ByteArray): Bitmap? {
        val how = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, how)
        how.inSampleSize = maxOf(1, how.outWidth / WIDTH)
        how.inJustDecodeBounds = false
        how.inPreferredConfig = Bitmap.Config.RGB_565
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, how)
    }

    private fun fromInternet(address: String): ByteArray? {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "NuminOS") // By default it has the model of the phone.
            val code = connection.responseCode
            if (code in listOf(400, 401, 404)) return null // Private, or gone.
            if (code != 200) throw IOException("$code")
            return connection.inputStream.readBytes()
        } finally {
            connection.disconnect()
        }
    }

    private const val WIDTH = 320
}
