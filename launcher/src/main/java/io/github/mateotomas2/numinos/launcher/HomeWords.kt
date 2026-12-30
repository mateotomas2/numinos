package io.github.mateotomas2.numinos.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.widget.doAfterTextChanged

/**
 * What the background knows of the texts over it, which are in [root]: a small picture with the numbers of the clock in red,
 * the light around them in green and the other texts in blue. It can also color those that have no glass behind, and make the numbers of glass.
 */
@RequiresApi(33)
class HomeWords(private val root: View, private val wallpaper: WallpaperView) {
    private class Ink(val view: TextView, val shader: RuntimeShader)

    private val clock = root.findViewById<TextView>(R.id.time_now)
    private val texts = listOf(R.id.date, R.id.usage, R.id.phrase).map { root.findViewById<TextView>(it) }
    private val recent = root.findViewById<ViewGroup>(R.id.recent)
    private val density = root.resources.displayMetrics.density
    private val matrix = Matrix()
    private val box = FloatArray(4)
    private var input = BitmapShader(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private var painted = 0 // What the picture has.
    private var paintedAt = 0L
    private var inks = emptyList<Ink>()
    private var inkOf: String? = null
    private var hasGlass = false

    init {
        clock.doAfterTextChanged { wallpaper.invalidate() } // To spare the battery there may be no other frame soon.
    }

    /** Lets [one] color the texts, if it knows how. False if they keep their own color, except for the numbers when they are of glass. */
    fun dress(one: Wallpaper?, isGlass: Boolean): Boolean {
        val code = one?.takeIf { it.hasInk || isGlass }?.let { "$isGlass ${it.whole}" }
        if (code != inkOf) {
            inkOf = code
            hasGlass = isGlass && one != null
            val views = listOf(clock) + texts
            inks = if (one == null || code == null) emptyList() else runCatching {
                views.filter { one.hasInk || it == clock }.map { Ink(it, if (isGlass && it == clock) Wallpapers.compileGlass(one) else Wallpapers.compileInk(one)) }
            }.getOrDefault(emptyList())
            for (view in views) {
                view.paint.shader = inks.find { it.view == view }?.shader
                view.invalidate()
            }
        }
        return inks.any { it.view != clock }
    }

    /** So that they are painted again with the background. */
    fun invalidate() = inks.forEach { it.view.invalidate() }

    /** Before each frame: [fill] gives a shader what the background gets, which is also what the inks need. */
    fun prepare(background: RuntimeShader, one: Wallpaper, fill: (RuntimeShader) -> Unit) {
        look(one.usesWords || hasGlass)
        for (shader in inks.map { it.shader } + background) {
            fill(shader)
            shader.setInputBuffer("homeWords", input)
            shader.setFloatUniform("clockBox", box)
        }
        for (ink in inks) {
            val (x, y) = ink.view.placeOver(wallpaper)
            matrix.setScale(WallpaperView.COARSE.toFloat(), WallpaperView.COARSE.toFloat())
            matrix.postTranslate(-x, -y)
            ink.shader.setLocalMatrix(matrix)
            ink.view.paint.renew(ink.shader)
        }
    }

    private fun look(isNeeded: Boolean) {
        val shown = (texts + (0 until recent.childCount).flatMap { i -> recent.getChildAt(i).run { listOf<TextView?>(findViewById(R.id.label), findViewById(R.id.time)) } }.filterNotNull())
            .filter { it.isShownIn(root) && it.layout != null }
        var now = if (isNeeded) 1 else 0
        for (view in shown + clock) {
            val (x, y) = view.placeOver(wallpaper)
            for (part in listOf(view.text.toString().hashCode(), x.toInt(), y.toInt(), view.width, view.textSize.toInt(), view.typeface.hashCode(), (view.alpha * 20).toInt())) now = now * 31 + part
        }
        // While something moves it waits a bit, as this takes a while.
        val time = SystemClock.uptimeMillis()
        if (now == painted || clock.layout == null || wallpaper.width == 0 || painted != 0 && time - paintedAt < LEAST_MILLIS) return
        painted = now
        paintedAt = time

        val numbers = Rect()
        val (x, y) = clock.placeOver(wallpaper)
        val text = clock.text.toString()
        clock.paint.getTextBounds(text, 0, text.length, numbers)
        numbers.offset((x + clock.totalPaddingLeft + clock.layout.getLineLeft(0)).toInt(), (y + clock.totalPaddingTop + clock.layout.getLineBaseline(0)).toInt())
        listOf(numbers.left, numbers.top, numbers.right, numbers.bottom).forEachIndexed { i, side -> box[i] = side / WallpaperView.COARSE.toFloat() }
        if (!isNeeded) return

        // Always a new one: the graphics may still be reading the one before.
        val small = Bitmap.createBitmap(wallpaper.width, wallpaper.height, Bitmap.Config.ARGB_8888)
        small.eraseColor(Color.BLACK)
        val canvas = Canvas(small)
        canvas.scale(1f / WallpaperView.COARSE, 1f / WallpaperView.COARSE)
        clock.writeOn(canvas, Color.RED, 0f)
        for ((radius, strength) in GLOW) clock.writeOn(canvas, Color.rgb(0, strength, 0), radius * density)
        for (view in shown) view.writeOn(canvas, Color.rgb(0, 0, (255 * view.alpha).toInt()), 3 * density)
        input = BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
    }

    /** Adds it to what there is. The blur is in the pixels of the small picture. */
    private fun TextView.writeOn(canvas: Canvas, color: Int, blur: Float) {
        val (x, y) = placeOver(wallpaper)
        val one = TextPaint(paint)
        one.shader = null
        one.clearShadowLayer()
        one.color = color
        one.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        if (blur > 0) one.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        for (line in 0 until layout.lineCount) {
            canvas.drawText(layout.text, layout.getLineStart(line), layout.getLineVisibleEnd(line), x + totalPaddingLeft + layout.getLineLeft(line), y + totalPaddingTop + layout.getLineBaseline(line), one)
        }
    }

    private companion object {
        const val LEAST_MILLIS = 250L

        /** Together they are full at the numbers and fade out far from them. By their radius in dp. */
        val GLOW = listOf(5f to 150, 14f to 220, 34f to 255)
    }
}

/**
 * After its values change. Android only looks at the address of a shader to know if it is another one, and the new one often gets
 * the address that the old one has just left, so the paint went on with the colors of some time ago.
 */
fun Paint.renew(shader: Shader) {
    this.shader = null
    this.shader = shader
}

/** Also in a layout without a window. */
private fun View.isShownIn(root: View): Boolean {
    var one: View? = this
    while (one != null) {
        if (one.visibility != View.VISIBLE) return false
        if (one == root) return true
        one = one.parent as? View
    }
    return true
}

/** Where it is over the background, also in a layout without a window. */
fun View.placeOver(wallpaper: WallpaperView): Pair<Float, Float> {
    var x = 0f
    var y = 0f
    var one: View? = this
    while (one != null && one != wallpaper.parent) {
        x += one.x
        y += one.y
        one = one.parent as? View
        if (one != null) {
            x -= one.scrollX
            y -= one.scrollY
        }
    }
    return x to y
}
