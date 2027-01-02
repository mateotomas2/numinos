package io.github.mateotomas2.numinos.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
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
 * the light around them in green and the other texts in blue, and where the apps and the buttons are. It can also color the clock
 * and give the whole home screen to the background, to paint it as it wants.
 */
@RequiresApi(33)
class HomeWords(private val root: View, private val wallpaper: WallpaperView) {
    private val face = root.findViewById<ShadedLayout>(R.id.face)
    private val content = root.findViewById<ShadedLayout>(R.id.content)
    private val buttons = listOf("chatButton" to R.id.open_chat, "settingsButton" to R.id.open_settings).map { (name, id) -> name to root.findViewById<View>(id) }
    private val clock = root.findViewById<TextView>(R.id.time_now)
    private val texts = listOf(R.id.date, R.id.usage, R.id.event, R.id.phrase).map { root.findViewById<TextView>(it) }
    private val recent = root.findViewById<ViewGroup>(R.id.recent)
    private val density = root.resources.displayMetrics.density
    private val box = FloatArray(4)
    private var input = BitmapShader(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private var painted = 0 // What the picture has.
    private var paintedAt = 0L
    private val later = Runnable(wallpaper::soon)
    private var ink: RuntimeShader? = null
    private var inkOf: String? = null
    private var home: RuntimeShader? = null
    private var homeOf: String? = null
    private val appBoxes = FloatArray(4 * HomeSettings.MOST)
    private val appData = FloatArray(2 * HomeSettings.MOST)

    /** If the background paints the whole home screen now. */
    val isWhole get() = home != null

    /** If the background colors the texts now. */
    val isColoring get() = ink != null

    init {
        val room = (24 * density).toInt() // For the slanted letters, which go beyond their box.
        face.around.set(room, room, room, room)
        // Or the colors would stay for a while where the clock was.
        for (view in listOf(root.findViewById(R.id.clock), face, clock, recent)) view.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (l != oldL || t != oldT || r != oldR || b != oldB) wallpaper.soon()
        }
        clock.doAfterTextChanged { clock.postDelayed(wallpaper::refresh, 50) } // Once it has its place. To spare the battery there may be no other frame soon.
    }

    /** Lets [one] color the texts, if it knows how. False if they keep their own color. */
    fun dress(one: Style?): Boolean {
        val code = one?.takeIf { it.hasInk }?.whole
        if (code != inkOf) {
            inkOf = code
            ink = if (one == null || code == null) null else runCatching { StyleCode.compileInk(one) }.getOrNull()
            if (ink == null) face.effect = null else wallpaper.refresh()
        }
        return ink != null
    }

    /** Lets [one] paint the whole home screen, if it knows how. */
    fun hand(one: Style?) {
        val code = one?.takeIf { it.hasHome }?.whole
        if (code == homeOf) return
        homeOf = code
        home = if (one == null || code == null) null else runCatching { StyleCode.compileHome(one) }.getOrNull()
        if (home == null) content.effect = null else wallpaper.refresh()
    }

    /** Before each frame: [fill] gives a shader what the background gets, at the same moment. */
    fun prepare(one: Style, fill: (RuntimeShader) -> Unit) {
        look(one.usesWords)
        val back = wallpaper.parent as View
        // Just after a change they are still of the one before.
        ink?.takeIf { inkOf == one.whole }?.let { ink ->
            fill(ink)
            give(ink)
            val way = face.to(back).apply { preTranslate(-face.around.left.toFloat(), -face.around.top.toFloat()) }
            val rows = FloatArray(9).also(way::getValues)
            ink.setFloatUniform("faceTurn", FloatArray(9) { rows[it % 3 * 3 + it / 3] }) // Shaders take them by columns.
            face.effect = RenderEffect.createRuntimeShaderEffect(ink, "faceTexts")
        }
        home?.takeIf { homeOf == one.whole }?.let { home ->
            fill(home)
            give(home)
            val (x, y) = content.placeOn(wallpaper)
            content.around.set(x.toInt(), y.toInt(), (back.width - x - content.width).toInt().coerceAtLeast(0), (back.height - y - content.height).toInt().coerceAtLeast(0)) // Also behind the system bars.
            home.setFloatUniform("homeStart", x - content.around.left, y - content.around.top)
            content.effect = RenderEffect.createRuntimeShaderEffect(home, "homePieces")
        }
    }

    /** What it knows. */
    fun give(shader: RuntimeShader) {
        shader.setInputBuffer("homeWords", input)
        shader.setFloatUniform("clockBox", box)
        for ((name, button) in buttons) shader.setFloatUniform(name, boxOf(button))
        val count = recent.childCount.coerceAtMost(HomeSettings.MOST)
        for (i in 0 until count) {
            val row = recent.getChildAt(i)
            boxOf(row).copyInto(appBoxes, i * 4)
            appData[i * 2] = row.getTag(R.id.usage) as? Float ?: 0f
            appData[i * 2 + 1] = if (row.isPressed) 1f else 0f
        }
        shader.setFloatUniform("appCount", count.toFloat())
        shader.setFloatUniform("appBox", appBoxes)
        shader.setFloatUniform("appData", appData)
    }

    /** In the pixels of the background. */
    private fun boxOf(view: View, inside: RectF = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())): FloatArray {
        view.to(wallpaper.parent as View).mapRect(inside)
        return floatArrayOf(inside.left, inside.top, inside.right, inside.bottom).also { for (i in it.indices) it[i] /= WallpaperView.COARSE.toFloat() }
    }

    private fun look(isNeeded: Boolean) {
        if (clock.layout == null || wallpaper.width == 0) return
        // Always, as the scene is built around it.
        val numbers = Rect()
        val text = clock.text.toString()
        clock.paint.getTextBounds(text, 0, text.length, numbers)
        numbers.offset((clock.totalPaddingLeft + clock.layout.getLineLeft(0)).toInt(), (clock.totalPaddingTop + clock.layout.getLineBaseline(0)).toInt())
        boxOf(clock, RectF(numbers)).copyInto(box)
        if (!isNeeded) return

        val shown = (texts + (0 until recent.childCount).flatMap { i -> recent.getChildAt(i).run { listOf<TextView?>(findViewById(R.id.label), findViewById(R.id.time)) } }.filterNotNull())
            .filter { it.isShownIn(root) && it.layout != null }
        var now = 1
        for (view in shown + clock) {
            for (part in listOf(view.text.toString().hashCode(), view.to(wallpaper.parent as View).hashOf(), view.width, view.textSize.toInt(), view.typeface.hashCode(), (view.alpha * 20).toInt())) now = now * 31 + part
        }
        // While something moves it waits a bit, as this takes a while.
        val time = SystemClock.uptimeMillis()
        if (now == painted) return
        if (painted != 0 && time - paintedAt < LEAST_MILLIS) {
            wallpaper.removeCallbacks(later)
            wallpaper.postDelayed(later, LEAST_MILLIS) // To spare the battery there may be no other frame soon.
            return
        }
        painted = now
        paintedAt = time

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
        canvas.save()
        canvas.concat(to(wallpaper.parent as View))
        val one = TextPaint(paint)
        one.clearShadowLayer()
        one.color = color
        one.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        if (blur > 0) one.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        for (line in 0 until layout.lineCount) {
            canvas.drawText(layout.text, layout.getLineStart(line), layout.getLineVisibleEnd(line), totalPaddingLeft + layout.getLineLeft(line), totalPaddingTop.toFloat() + layout.getLineBaseline(line), one)
        }
        canvas.restore()
    }

    private companion object {
        const val LEAST_MILLIS = 250L

        /** Together they are full at the numbers and fade out far from them. By their radius in dp. */
        val GLOW = listOf(5f to 150, 14f to 220, 34f to 255)
    }
}

/** By tenths of a pixel. */
private fun Matrix.hashOf() = FloatArray(9).also(::getValues).fold(0) { all, one -> all * 31 + (one * 10).toInt() }

/** After its values change. Android only looks at the address of a shader to know if it is another one, and the new one can get that of the old one. */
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
