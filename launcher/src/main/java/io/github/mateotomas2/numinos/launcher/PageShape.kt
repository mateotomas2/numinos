package io.github.mateotomas2.numinos.launcher

import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Finds the white margins of the pages, so that they can be left out. The rectangles go from 0 to 1 of the page. */
object Margins {
    private const val DIFFERENT = 24 // From the paper, of 255.
    private const val AIR = 0.02f // What is left around, of the width of the page.
    private const val ODD_ONES = 0.2f // The part of the pages that may stick out without changing the rest.

    /** Where there is something other than paper, or null on an empty page. A single dot is only dust. */
    fun contentOf(pixels: IntArray, width: Int, height: Int): RectF? {
        val light = IntArray(pixels.size) { pixels[it].run { (Color.red(this) * 3 + Color.green(this) * 6 + Color.blue(this)) / 10 } }
        val tones = IntArray(32)
        for (one in light) tones[one / 8]++
        val paper = tones.indices.maxBy { tones[it] } * 8 + 4 // The most common one.
        val rows = IntArray(height)
        val columns = IntArray(width)
        for (i in light.indices) if (abs(light[i] - paper) > DIFFERENT) {
            rows[i / width]++
            columns[i % width]++
        }
        val top = rows.indexOfFirst { it > 1 }
        val left = columns.indexOfFirst { it > 1 }
        if (top < 0 || left < 0) return null
        return RectF(
            left / width.toFloat(), top / height.toFloat(),
            (columns.indexOfLast { it > 1 } + 1) / width.toFloat(), (rows.indexOfLast { it > 1 } + 1) / height.toFloat(),
        )
    }

    /** What most of the pages use, so that the letters keep their size from one to the next. Covers and drawings don't count. */
    fun common(contents: List<RectF>): RectF? {
        if (contents.isEmpty()) return null
        val i = ((contents.size - 1) * ODD_ONES).toInt()
        return RectF(
            contents.map { it.left }.sorted()[i], contents.map { it.top }.sorted()[i],
            contents.map { it.right }.sortedDescending()[i], contents.map { it.bottom }.sortedDescending()[i],
        )
    }

    /** What to show of a page: the common part and whatever sticks out of it, so that nothing is ever cut. */
    fun frame(common: RectF?, content: RectF?): RectF {
        val frame = RectF(common ?: return RectF(0f, 0f, 1f, 1f))
        if (content != null) frame.union(content)
        frame.inset(-AIR, -AIR)
        frame.intersect(0f, 0f, 1f, 1f)
        return frame
    }
}

/** Where a page is on the screen: whole and centred, or closer and moved around, but never further than its edges. */
class PageZoom(private val pageWidth: Float, private val pageHeight: Float, private val width: Float, private val height: Float) {
    private val whole = min(width / pageWidth, height / pageHeight)

    /** 1 is the whole page. */
    var zoom = 1f
        private set
    var x = 0f
        private set
    var y = 0f
        private set

    val shownWidth get() = pageWidth * whole * zoom
    val shownHeight get() = pageHeight * whole * zoom
    val isWhole get() = zoom == 1f

    /** For two taps: the width of the screen if the page is far from it, as when the phone lies down. */
    val closer = max(CLOSER, width / (pageWidth * whole))
    private val closest = max(CLOSEST, closer * 2)

    init {
        stayInside()
    }

    /** What is at [atX] and [atY] stays there. */
    fun to(next: Float, atX: Float, atY: Float) {
        val times = next.coerceIn(1f, closest) / zoom
        zoom = next.coerceIn(1f, closest)
        x = atX - (atX - x) * times
        y = atY - (atY - y) * times
        stayInside()
    }

    fun moveTo(x: Float, y: Float) {
        this.x = x
        this.y = y
        stayInside()
    }

    private fun stayInside() {
        x = inside(x, shownWidth, width)
        y = inside(y, shownHeight, height)
    }

    private fun inside(at: Float, size: Float, room: Float) = if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)

    /** The part of the page on the screen, from 0 to 1. */
    fun visible() = RectF(
        max(0f, -x / shownWidth), max(0f, -y / shownHeight),
        min(1f, (width - x) / shownWidth), min(1f, (height - y) / shownHeight),
    )

    private companion object {
        const val CLOSER = 2.2f
        const val CLOSEST = 6f
    }
}

object PageColors {
    /** White becomes the [background], so that the page has no edges. */
    fun light(background: Int) = ColorMatrix().apply { setScale(Color.red(background) / 255f, Color.green(background) / 255f, Color.blue(background) / 255f, 1f) }

    /** Dark becomes light, with paper as the [background] and ink as the [text]. Colours keep their hue: a blue link is still blue. */
    fun dark(background: Int, text: Int): ColorMatrix {
        fun row(channel: Int, paper: Int, ink: Int) = FloatArray(5).also { row ->
            // Each one takes away twice how light the whole is.
            val lightness = floatArrayOf(0.3f, 0.59f, 0.11f)
            for (i in 0..2) row[i] = ((if (i == channel) 1f else 0f) - 2 * lightness[i]) * (ink - paper) / 255f
            row[4] = ink.toFloat()
        }
        return ColorMatrix(
            row(0, Color.red(background), Color.red(text)) + row(1, Color.green(background), Color.green(text)) +
                row(2, Color.blue(background), Color.blue(text)) + floatArrayOf(0f, 0f, 0f, 1f, 0f),
        )
    }
}
