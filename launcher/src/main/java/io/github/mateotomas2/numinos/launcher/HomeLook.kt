package io.github.mateotomas2.numinos.launcher

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.MarginLayoutParams
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Gives its [Look] to the home screen, whose layout is in [root]. */
class HomeLook(private val root: View, private val wallpaper: WallpaperView) {
    private val context = root.context
    private val look = Look(context)
    private val density = context.resources.displayMetrics.density
    private val time = find<TextView>(R.id.time_now)
    private val line = find<View>(R.id.date_line)
    private val face = find<View>(R.id.face)
    private val clock = find<View>(R.id.clock)
    private val content = find<ShadedLayout>(R.id.content)
    private val recent = find<LinearLayout>(R.id.recent)
    private val icons = listOf(find<ImageView>(R.id.open_settings), find(R.id.open_chat))
    private val halo = context.getColor(R.color.background)
    private val panels = Panels(context)
    private var panes = emptyList<View>() // Besides those of each app.
    private val words: HomeWords?

    /** The room at both sides of an app, inside the glass if there is one. */
    private var inside = 0

    /** Of what is not a name. It is stronger over a background. */
    private var quiet = 0

    /** Each app has its own panel. */
    private var isSplit = false

    /** Where things go, when it is not where they usually do. */
    private var places = Spots.NONE
    private var ofApps: List<Spot>? = null

    /** Whether the apps have a panel behind. */
    var isOnApps = false
        private set

    /** The room between two apps. */
    val gap get() = if (isSplit) 6.dp.roundToInt() else 0

    /** The height of an app, if they fit. */
    val row get() = look[Look.Amount.ROWS].dp

    init {
        val words = if (Build.VERSION.SDK_INT >= 33) HomeWords(root, wallpaper) else null
        this.words = words
        content.onPlaced = ::move
        wallpaper.words = words
        wallpaper.onFrame = {
            panes.forEach { it.background?.invalidateSelf() }
            if (isSplit) for (i in 0 until recent.childCount) recent.getChildAt(i).background?.invalidateSelf()
        }
    }

    /** After the background has changed or started. */
    fun show() {
        val isLiving = wallpaper.visibility == View.VISIBLE
        places = look.places
        ofApps = placesOfApps()
        quiet = context.getColor(if (isLiving) R.color.text_over else R.color.text_quiet)
        val margins = look[Look.Amount.MARGINS].dp
        inside = (margins / 2).coerceAtMost(16 * density).roundToInt()
        recent.setMargins(margins.roundToInt() - inside)
        // Glass needs something to show through it.
        val isPossible = Build.VERSION.SDK_INT >= 33 && (isLiving || panels.current.name != Panels.GLASS)
        isOnApps = isPossible && look.isPanelOnApps
        isSplit = isOnApps && (look.isPanelSplit || ofApps != null)
        val air = if (isOnApps && !isSplit) 8.dp.roundToInt() else 0
        recent.setPadding(0, air, 0, air)
        find<View>(R.id.corners).run { setPadding((margins - 12 * density).coerceAtLeast(0f).roundToInt(), 0, (margins - 12 * density).coerceAtLeast(0f).roundToInt(), 0) }
        icons.forEach { it.imageTintList = ColorStateList.valueOf(quiet) }
        panes = if (isPossible) (if (look.isPanelOnButtons) icons else emptyList()) + listOfNotNull(recent.takeIf { isOnApps && !isSplit }, face.takeIf { look.isPanelOnClock }) else emptyList()
        val round = look[Look.Amount.ROUND].dp
        for (view in icons + recent + face) view.setPane(view in panes, if (view in icons) (round * 2).coerceAtMost(24.dp) else round)
        showClock(isLiving)
        wallpaper.hasMoving = (panes.isNotEmpty() || isSplit) && panels.current.isMoving
        if (Build.VERSION.SDK_INT >= 33) words?.hand(wallpaper.current)
        // What is put elsewhere, or painted by the background, goes out of its parents.
        val isFree = !places.isEmpty || Build.VERSION.SDK_INT >= 33 && words?.isWhole == true
        for (parent in generateSequence(recent.parent as ViewGroup) { it.parent as? ViewGroup }.takeWhile { it != root.parent && it.id != android.R.id.content } + find<ViewGroup>(R.id.corners) + recent) {
            parent.clipChildren = !isFree
            parent.clipToPadding = !isFree
        }
        content.requestLayout()
    }

    private fun View.setPane(isShown: Boolean, radius: Float) {
        background = if (isShown && Build.VERSION.SDK_INT >= 33) {
            val one = panels.current
            fun make(it: Wallpaper) = Pane(this, wallpaper, it, panels.valuesFor(it), look[Look.Amount.FROST] / 100f, radius, look.hasPanelBorder)
            runCatching { make(one) }.getOrElse {
                panels.chosen = null
                make(panels.current)
            }
        } else {
            null
        }
        clipToOutline = isShown
    }

    /** The date goes as near the numbers as you want, whatever empty room their letter has around. */
    private fun showClock(isLiving: Boolean) {
        val height = look[Look.Amount.CLOCK_HEIGHT]
        find<View>(R.id.above).weight(height)
        find<View>(R.id.below).weight(100 - height)
        time.typeface = look.clockTypeface
        time.fontFeatureSettings = "lnum" // All the numbers of the same height.
        val spacing = look[Look.Amount.LETTERS] / 100f
        time.letterSpacing = spacing
        time.setTextSize(TypedValue.COMPLEX_UNIT_DIP, look[Look.Amount.CLOCK_SIZE].toFloat())
        val room = context.resources.displayMetrics.widthPixels - 64 * density
        val wide = time.paint.measureText("20:08")
        if (wide > room) time.setTextSize(TypedValue.COMPLEX_UNIT_PX, time.textSize * room / wide)
        val numbers = Rect()
        time.paint.getTextBounds("0123456789", 0, 10, numbers)
        val font = time.paint.fontMetricsInt
        (time.layoutParams as MarginLayoutParams).topMargin = font.ascent - numbers.top
        (line.layoutParams as MarginLayoutParams).topMargin = look[Look.Amount.CLOCK_GAP].dp.roundToInt() - (font.descent - numbers.bottom)
        time.requestLayout()
        val isGlass = face.background != null
        val side = if (isGlass) 24.dp.roundToInt() else 0
        face.setPadding(side, if (isGlass) 22.dp.roundToInt() else 0, side, 0)
        val texts = listOf<TextView>(find(R.id.date), find(R.id.usage), find(R.id.phrase))
        texts.forEach { it.letterSpacing = spacing }
        // Over glass the background is almost of the paper's color, whatever it is outside.
        val isInked = Build.VERSION.SDK_INT >= 33 && words != null && words.dress(wallpaper.current.takeUnless { isGlass }, look.areNumbersGlass)
        texts.take(2).forEach { it.setTextColor(if (isInked) (0xCC shl 24) else quiet) }
        // Without glass, a soft shadow of the paper's color keeps them apart from what is behind.
        // Even without color it lets the slanted letters go a little beyond their box.
        (texts + time).forEach { it.setShadowLayer(10 * density, 0f, 0f, if (isLiving && !isGlass && !isInked) halo else Color.TRANSPARENT) }
    }

    /** The apps, each one [height] high. */
    fun fit(height: Float = row) {
        ofApps = placesOfApps()
        for (i in 0 until recent.childCount) fit(recent.getChildAt(i), height, ofApps?.get(i))
    }

    private fun placesOfApps() = context.resources.displayMetrics.run { places.forApps(recent.childCount, widthPixels / density, heightPixels / density, look[Look.Amount.ROWS].toFloat()) }

    private fun fit(row: View, height: Float, place: Spot?) {
        row.layoutParams.width = if (place == null) LayoutParams.MATCH_PARENT else (place.width / 100 * context.resources.displayMetrics.widthPixels).roundToInt()
        row.minimumHeight = height.toInt()
        row.setPadding(inside, 0, inside, 0)
        row.setPane(isSplit, look[Look.Amount.ROUND].dp)
        (row.layoutParams as MarginLayoutParams).bottomMargin = gap
        val shadow = if (wallpaper.visibility == View.VISIBLE) halo else Color.TRANSPARENT // A panel can be clear.
        val spacing = look[Look.Amount.LETTERS] / 100f
        row.findViewById<TextView>(R.id.label).run {
            textSize = if (height < 36 * density) 18f else 22f
            letterSpacing = spacing
            setShadowLayer(6 * density, 0f, 0f, shadow)
            gravity = when (place?.align) {
                "center" -> Gravity.CENTER
                "right" -> Gravity.END
                else -> Gravity.START
            }
        }
        row.findViewById<TextView>(R.id.time).run {
            visibility = visibleIf(place?.hasTime != false)
            setTextColor(quiet)
            letterSpacing = spacing
            setShadowLayer(6 * density, 0f, 0f, shadow)
        }
    }

    /** After everything has its usual place. */
    private fun move() {
        val rows = (0 until recent.childCount).map(recent::getChildAt)
        val moved = mutableListOf<Pair<View, View>>()
        fun put(view: View, place: Spot?, seen: View = view) {
            view.pivotX = if (seen == view) view.width / 2f else seen.left + seen.width / 2f
            view.pivotY = if (seen == view) view.height / 2f else seen.top + seen.height / 2f
            view.scaleX = (place?.size ?: 100f) / 100
            view.scaleY = view.scaleX
            view.rotation = place?.turn ?: 0f
            view.translationX = 0f
            view.translationY = 0f
            if (place == null) return
            val box = RectF(0f, 0f, seen.width.toFloat(), seen.height.toFloat())
            seen.to(content).mapRect(box)
            // As near as it can be without leaving the screen.
            fun within(at: Float, size: Float, room: Int) = if (size >= room) room / 2f else at.coerceIn(size / 2, room - size / 2)
            view.translationX = within(place.x / 100 * content.width, box.width(), content.width) - box.centerX()
            view.translationY = within(place.y / 100 * content.height, box.height(), content.height) - box.centerY()
            moved += seen to view
        }
        put(clock, places.clock, face)
        put(icons[0], places.settings)
        put(icons[1], places.chat)
        rows.forEachIndexed { i, row -> put(row, ofApps?.getOrNull(i)) }
        content.moved = moved
        wallpaper.soon()
    }

    private fun View.weight(part: Int) {
        (layoutParams as LinearLayout.LayoutParams).weight = part.toFloat()
        requestLayout()
    }

    private fun View.setMargins(side: Int) {
        (layoutParams as MarginLayoutParams).run {
            leftMargin = side
            rightMargin = side
        }
        requestLayout()
    }

    private val Int.dp get() = this * density

    private fun <T : View> find(id: Int): T = root.findViewById(id)
}
