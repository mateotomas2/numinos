package io.github.mateotomas2.numinos.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The covers of the books, kept small in the cache. */
object Covers {
    private const val WIDTH = 360
    private const val HEIGHT = 720 // At most.
    private const val MOST_PIXELS = 100_000_000L

    /** Null if it has none or can't be read. It may take a while, so call it off the main thread. */
    fun of(context: Context, book: Book): Bitmap? = try {
        val file = fileOf(context, book)
        if (file == null) null else {
            // One at a time, as they need memory.
            if (!file.exists()) synchronized(this) { if (!file.exists()) save(file, make(context, book)) }
            if (file.length() == 0L) null else BitmapFactory.decodeFile(file.path)
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Named after the version of the book that it belongs to. Null if the book can't be reached now. */
    private fun fileOf(context: Context, book: Book): File? {
        val version = if (book.isPicked) {
            context.contentResolver.query(Uri.parse(book.path), null, null, null, null)?.use {
                fun number(column: String) = it.getColumnIndex(column).let { i -> if (i < 0) 0 else it.getLong(i) }
                if (it.moveToFirst()) "${number(OpenableColumns.SIZE)}-${number(Document.COLUMN_LAST_MODIFIED)}" else null
            }
        } else {
            File(book.path).takeIf { it.canRead() }?.run { "${length()}-${lastModified()}" }
        }
        return version?.let { File(context.cacheDir, "covers/${UUID.nameUUIDFromBytes(book.path.toByteArray())}-$it") }
    }

    /** An empty file remembers that there is none. */
    private fun save(file: File, cover: ByteArray?) {
        val folder = file.parentFile!!
        folder.mkdirs()
        val book = file.name.take(36) // The rest is the version.
        folder.listFiles { old -> old.name.startsWith(book) }?.forEach { it.delete() }
        val new = File(folder, "new")
        new.writeBytes(cover ?: ByteArray(0))
        new.renameTo(file)
    }

    private fun make(context: Context, book: Book): ByteArray? = try {
        if (book.isPdf) {
            // Its process can end halfway with a broken file. The "unstable" client only makes this call fail then.
            context.contentResolver.acquireUnstableContentProviderClient("${context.packageName}.covers")?.use {
                it.call("cover", book.path, null)?.getByteArray("cover")
            }
        } else {
            BookFiles.withZip(context, book.path) { zip ->
                BookFiles.coverOf(zip)?.let { entry -> read { options -> zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) } } }
            }?.let(::pack)
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Reads its size first, to load it no larger than needed. */
    private fun read(decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(options)
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > MOST_PIXELS) return null
        val scale = min(1f, min(WIDTH / width.toFloat(), HEIGHT / height.toFloat()))
        val large = decode(BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((1 / scale).toInt()) }) ?: return null
        val small = Bitmap.createBitmap(max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
        Canvas(small).run {
            drawColor(Color.WHITE)
            drawBitmap(large, null, Rect(0, 0, small.width, small.height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return small
    }

    fun pack(cover: Bitmap): ByteArray = ByteArrayOutputStream().also { cover.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()

    /** The first page. */
    fun drawPdf(context: Context, path: String): Bitmap = BookFiles.open(context, path).use { file ->
        PdfRenderer(file).use { pdf ->
            pdf.openPage(0).use { page ->
                val scale = min(WIDTH / page.width.toFloat(), HEIGHT / page.height.toFloat())
                val cover = Bitmap.createBitmap(max(1, (page.width * scale).roundToInt()), max(1, (page.height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
                cover.eraseColor(Color.WHITE)
                page.render(cover, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cover
            }
        }
    }
}

/** Lets the home screen ask the reader's process for the cover of a PDF. */
class PdfCovers : ContentProvider() {
    override fun onCreate() = true

    /** [arg] is the path of the book. */
    override fun call(method: String, arg: String?, extras: Bundle?) = Bundle().apply {
        try {
            putByteArray("cover", Covers.pack(Covers.drawPdf(context!!, arg!!)))
        } catch (_: Exception) {
            // It has none.
        } catch (_: OutOfMemoryError) {
            // Neither.
        }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
