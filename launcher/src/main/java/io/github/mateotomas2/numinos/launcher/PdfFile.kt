package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A page as drawn for a screen, without its margins if [frame] leaves them out. Without [picture], it could not be drawn. */
class DrawnPage(val picture: Bitmap?, val frame: RectF, val width: Float, val height: Float)

/** A PDF, drawn by Android. It only takes one thing at a time, so everything waits for its turn away from the screen. */
class PdfFile(private val context: Context, private val path: String) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val turn = Dispatchers.IO.limitedParallelism(1)
    private var file: ParcelFileDescriptor? = null
    private var pdf: PdfRenderer? = null
    private val contents = mutableMapOf<Int, RectF?>() // Where each page has something. Null if it is empty.

    /** The part that most pages use. It is kept with the place in the book, so that it is the same the next time. */
    var common: RectF? = null

    /** Returns how many pages it has. Throws a SecurityException if it has a password, and others if it is broken. */
    suspend fun open(): Int = withContext(turn) {
        val opened = BookFiles.open(context, path)
        file = opened
        val pdf = PdfRenderer(opened)
        this@PdfFile.pdf = pdf
        if (pdf.pageCount == 0) throw IOException(path)
        if (common == null) common = Margins.common(sample(pdf.pageCount))
        pdf.pageCount
    }

    /** A few pages from all over the book. */
    private fun sample(count: Int): List<RectF> {
        val until = SystemClock.uptimeMillis() + PATIENCE
        val pages = if (count <= SAMPLES) (0 until count).toList() else List(SAMPLES) { (it * 2 + 1) * count / (SAMPLES * 2) }
        return pages.mapNotNull { if (SystemClock.uptimeMillis() > until) null else attempt { contentOf(it) } }
    }

    private fun contentOf(index: Int): RectF? = contents.getOrPut(index) {
        use(index) { page ->
            val scale = min(SMALL / page.width.toFloat(), 2f * SMALL / page.height)
            val small = draw(page, scale, 0f, 0f, page.width * scale, page.height * scale)
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            Margins.contentOf(pixels, small.width, small.height).also { small.recycle() }
        }
    }

    /** The whole page, as large as fits. */
    suspend fun page(index: Int, width: Int, height: Int, hidesMargins: Boolean): DrawnPage = withContext(turn) {
        attempt {
            val frame = if (hidesMargins) Margins.frame(common, contentOf(index)) else RectF(0f, 0f, 1f, 1f)
            use(index) { page ->
                val shownWidth = frame.width() * page.width
                val shownHeight = frame.height() * page.height
                val scale = min(width / shownWidth, height / shownHeight)
                val picture = draw(page, scale, frame.left * page.width, frame.top * page.height, shownWidth * scale, shownHeight * scale)
                DrawnPage(picture, frame, shownWidth, shownHeight)
            }
        } ?: DrawnPage(null, RectF(0f, 0f, 1f, 1f), width.toFloat(), height.toFloat())
    }

    /** Only [part] of what [drawn] shows, which goes from 0 to 1, so that it is sharp from close and still no larger than the screen. */
    suspend fun part(index: Int, drawn: DrawnPage, part: RectF, width: Float, height: Float): Bitmap? = withContext(turn) {
        attempt {
            use(index) { page ->
                val left = drawn.frame.left * page.width + part.left * drawn.width
                val top = drawn.frame.top * page.height + part.top * drawn.height
                draw(page, width / (part.width() * drawn.width), left, top, width, height)
            }
        }
    }

    private fun <T> use(index: Int, run: (PdfRenderer.Page) -> T): T = pdf!!.openPage(index).use(run)

    /** From a point of the page on, with [scale] pixels for each of its units. */
    private fun draw(page: PdfRenderer.Page, scale: Float, left: Float, top: Float, width: Float, height: Float): Bitmap {
        val picture = Bitmap.createBitmap(max(1, width.roundToInt()), max(1, height.roundToInt()), Bitmap.Config.ARGB_8888)
        picture.eraseColor(Color.WHITE) // Pages have no paper of their own.
        val place = Matrix().apply {
            setScale(scale, scale)
            postTranslate(-left * scale, -top * scale)
        }
        page.render(picture, null, place, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return picture
    }

    /** Null with a broken page, or one that doesn't fit in the memory. The others may still be fine. */
    private fun <T> attempt(run: () -> T): T? = try {
        run()
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** After whatever it is doing. */
    fun close() {
        CoroutineScope(turn).launch {
            attempt { pdf?.close() }
            attempt { file?.close() } // Already closed, unless it could not be opened.
        }
    }

    private companion object {
        const val SAMPLES = 10
        const val PATIENCE = 1500 // Milliseconds. Scanned pages are slow.
        const val SMALL = 240 // Pixels, enough to find the margins.
    }
}
