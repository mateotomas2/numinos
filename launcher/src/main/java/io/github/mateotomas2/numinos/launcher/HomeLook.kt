package io.github.mateotomas2.numinos.launcher

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.MarginLayoutParams
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Gives its [Style] to the home screen, whose layout is in [root]. */
class HomeLook(private val root: View, private val wallpaper: WallpaperView) {
    private val context = root.context
    private val styles = Styles(context)
    private val density = context.resources.displayMetrics.density
    private val wide = context.resources.displayMetrics.widthPixels
    private val time = find<TextView>(R.id.time_now)
    private val line = find<View>(R.id.date_line)
    private val event = find<TextView>(R.id.event)
    private val phrase = find<TextView>(R.id.phrase)
    private val texts = listOf<TextView>(find(R.id.date), find(R.id.usage), event, phrase)
    private val face = find<LinearLayout>(R.id.face)
    private val clock = find<LinearLayout>(R.id.clock)
    private val scroll = find<View>(R.id.scroll)
    private val above = find<View>(R.id.above)
    private val recent = find<LinearLayout>(R.id.recent)
    private val corners = find<ViewGroup>(R.id.corners)
    private val icons = listOf(find<ImageView>(R.id.open_settings), find(R.id.open_chat))
    private val halo = context.tinted(R.attr.paper)
    private val words = if (Build.VERSION.SDK_INT >= 33) HomeWords(root, wallpaper) else null
    private var style = styles.current
    private var side = style.side

    /** The room at both sides of everything. */
    private val margin = (wide * 0.09f).roundToInt()

    /** Of what is not a name. It is stronger over a scene. */
    private var quiet = 0

    val hasScene get() = wallpaper.current != null

    init {
        wallpaper.words = words
        // An open menu lets the scene show through, and there the names would be in the way.
        wallpaper.onSheet = { shown -> for (view in listOf(recent, corners)) view.alpha = 1 - shown }
    }

    /** After the style has changed or started. */
    fun show() {
        style = styles.current
        side = styles.sideOf(style)
        quiet = context.getColor(if (hasScene) R.color.text_over else R.color.text_quiet)
        icons.forEach { it.imageTintList = ColorStateList.valueOf(quiet) }
        val edge = margin - (12 * density).roundToInt() // Their drawings have room around.
        corners.setPadding(edge, 0, edge, 0)
        showClock()
        if (Build.VERSION.SDK_INT >= 33) words?.hand(wallpaper.current)
        // What the code of the style paints may go out of its place.
        val isFree = Build.VERSION.SDK_INT >= 33 && words?.isWhole == true
        for (parent in generateSequence(recent.parent as ViewGroup) { it.parent as? ViewGroup }.takeWhile { it != root.parent && it.id != android.R.id.content } + corners + recent) {
            parent.clipChildren = !isFree
            parent.clipToPadding = !isFree
        }
    }

    /** The date goes as near the numbers as the style says, whatever empty room their letter has around. */
    private fun showClock() {
        val (own, gravity) = style.clock to style.clock.side.gravity
        time.typeface = own.letter.at(own.weight, context.resources)
        time.fontFeatureSettings = "lnum" // All the numbers of the same height.
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, own.size * wide / 100f)
        val room = wide - 2f * margin
        val length = time.paint.measureText("20:08")
        if (length > room) time.setTextSize(TypedValue.COMPLEX_UNIT_PX, time.textSize * room / length)
        val numbers = numbers()
        val font = time.paint.fontMetricsInt
        val gap = own.gap * wide / 100
        val order = if (own.isDateAbove) listOf(phrase, event, line, time) else listOf(time, line, event, phrase)
        order.forEachIndexed { i, view ->
            if (face.getChildAt(i) == view) return@forEachIndexed
            face.removeView(view)
            face.addView(view, i)
        }
        // The date is taller than it looks, to be easy to touch.
        val slack = if (own.isDateAbove) gap - (line.minimumTall() - texts[0].lineHeight) else 0
        (time.layoutParams as MarginLayoutParams).topMargin = font.ascent - numbers.top + slack
        (line.layoutParams as MarginLayoutParams).topMargin = if (own.isDateAbove) 0 else gap - (font.descent - numbers.bottom)
        // The words line up with the numbers, whatever room they have around to be touched.
        for ((one, around) in listOf(line to 8, event to 8, phrase to 24)) (one.layoutParams as MarginLayoutParams).run {
            leftMargin = if (own.side == Side.LEFT) -(around * density).roundToInt() else 0
            rightMargin = if (own.side == Side.RIGHT) -(around * density).roundToInt() else 0
        }
        clock.gravity = gravity
        face.gravity = gravity
        (face.layoutParams as MarginLayoutParams).run {
            leftMargin = margin
            rightMargin = margin
        }
        phrase.gravity = gravity
        for (text in texts) text.typeface = Look(context).typeface
        val isInked = Build.VERSION.SDK_INT >= 33 && words != null && words.dress(wallpaper.current)
        (texts - phrase).forEach { it.setTextColor(if (isInked) (0xE6 shl 24) else quiet) }
        // A soft shadow of the paper's color keeps them apart from what is behind.
        // Even without color it lets the slanted letters go a little beyond their box.
        (texts + time).forEach { it.setShadowLayer(10 * density, 0f, 0f, if (hasScene && !isInked) halo else Color.TRANSPARENT) }
        time.requestLayout()
    }

    /** How visible the name of an app is after using it this [much], up to 1. It fades, and can still be read. */
    fun strengthAfter(much: Float) = 1 - much * if (hasScene) 0.25f else if (context.resources.configuration.isNight()) 0.45f else 0.35f

    private fun View.minimumTall() = (40 * density).roundToInt().coerceAtLeast(measuredHeight)

    /** Around the baseline. */
    private fun numbers() = Rect().also { time.paint.getTextBounds("0123456789", 0, 10, it) }

    /** The clock at its height, and the apps below as high as they can be. Once they have been measured. */
    fun fit() {
        if (scroll.height == 0) return
        val count = recent.childCount
        val free = scroll.height - clock.height - 24 * density - (if (clock.height > 0) (clock.layoutParams as MarginLayoutParams).bottomMargin else 0)
        val back = wallpaper.parent as View
        val middle = face.top + time.top + time.baseline + numbers().exactCenterY()
        val place = back.height * style.clock.y / 100f - scroll.to(back).run { FloatArray(9).also(::getValues)[5] } - middle
        val high = place.coerceAtMost(free - count * LEAST * density).coerceAtLeast(0f).roundToInt()
        if (above.layoutParams.height != high) {
            above.layoutParams.height = high
            above.requestLayout()
        }
        if (count == 0) return
        val height = ((free - high) / count).coerceIn(LEAST * density, MOST * density)
        val typeface = Look(context).typeface
        for (i in 0 until count) recent.getChildAt(i).run {
            minimumHeight = height.toInt()
            setPadding(margin, 0, margin, 0)
            (this as LinearLayout).gravity = Gravity.CENTER
            layoutDirection = if (side == Side.RIGHT) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR // The name at that side, and the time at the other.
            val shadow = if (hasScene) halo else Color.TRANSPARENT
            findViewById<TextView>(R.id.label).run {
                textSize = if (height < 36 * density) 18f else 22f
                this.typeface = typeface
                setShadowLayer(6 * density, 0f, 0f, shadow)
                gravity = side.gravity
                // In the middle, the time goes right beside the name.
                (layoutParams as LinearLayout.LayoutParams).run {
                    width = if (side == Side.CENTER) ViewGroup.LayoutParams.WRAP_CONTENT else 0
                    weight = if (side == Side.CENTER) 0f else 1f
                }
                requestLayout()
            }
            findViewById<TextView>(R.id.time).run {
                setTextColor(quiet)
                this.typeface = typeface
                setShadowLayer(6 * density, 0f, 0f, shadow)
            }
        }
    }

    private val Side.gravity
        get() = when (this) {
            Side.LEFT -> Gravity.LEFT
            Side.CENTER -> Gravity.CENTER_HORIZONTAL
            Side.RIGHT -> Gravity.RIGHT
        }

    private fun <T : View> find(id: Int): T = root.findViewById(id)

    private companion object {
        const val LEAST = 32 // The height of an app, in dp.
        const val MOST = 48
    }
}
