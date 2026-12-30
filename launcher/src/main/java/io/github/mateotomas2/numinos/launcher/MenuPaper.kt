package io.github.mateotomas2.numinos.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.RequiresApi

/** Behind a menu that is [view], in a window of its own: what the background that shows now paints for menus. Fails if its code can't do it. */
@RequiresApi(33)
class MenuPaper(private val view: View, private val wallpaper: WallpaperView) : Drawable() {
    private val whole = wallpaper.current!!.whole
    private val shader = Wallpapers.compileMenu(wallpaper.current!!)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = view.context.getColor(R.color.background_raised) } // Until it has painted once.
    private val round = 28 * view.resources.displayMetrics.density

    override fun draw(canvas: Canvas) {
        // With another background chosen meanwhile it stays as it was, as that one has other controls.
        if (wallpaper.current?.whole == whole) {
            val at = view.placeOn(wallpaper)
            wallpaper.give(shader)
            shader.setFloatUniform("sheetStart", at[0], at[1])
            paint.renew(shader)
        }
        canvas.drawRoundRect(0f, 0f, bounds.width().toFloat(), bounds.height() + round, round, round, paint) // The lower corners are out of sight.
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(0, 0, bounds.width(), bounds.height() + round.toInt(), round)

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Where it starts over the background, even from another window. */
fun View.placeOn(wallpaper: WallpaperView): FloatArray {
    val home = wallpaper.parent as View
    val at = FloatArray(2)
    if (rootView == home.rootView) {
        to(home).mapPoints(at)
    } else {
        val own = IntArray(2).also(::getLocationOnScreen)
        val other = IntArray(2).also(home::getLocationOnScreen)
        at[0] = (own[0] - other[0]).toFloat()
        at[1] = (own[1] - other[1]).toFloat()
    }
    return at
}
