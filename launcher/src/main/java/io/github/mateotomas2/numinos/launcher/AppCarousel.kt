package io.github.mateotomas2.numinos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Apps in a column that lives as long as the finger is down. The column stays still: each app has its own height, between
 * the middle of the screen and the bottom, where a thumb gets to while it holds the phone. The finger moves a lens over
 * it, and lifting the finger opens the app under the lens. Moving the finger straight to the right closes it.
 *
 * With [groups] it is a browser: each group has its own point to the left or the right of where the finger started, going on down below the apps leads to the
 * search, and going up above them closes it.
 */
class AppCarousel(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** [category] is only set on the first app of each. [strength] is how visible the name is, up to 1. */
    class Item(val app: App, val name: String, val category: String?, val time: String?, val strength: Float)

    /** Apps that show together. */
    class Group(val name: String, val category: String?, val isWork: Boolean, val items: List<Item>)

    var groups = emptyList<Group>()
        set(value) {
            field = value
            group = 0
            row = value.indices.toList()
            items = value.firstOrNull()?.items.orEmpty()
        }

    var items = emptyList<Item>()
        set(value) {
            field = value
            var place = 0f
            places = FloatArray(value.size) { i ->
                if (i > 0) place += if (value[i].category != null) 1 + TITLE_ROOM else 1f
                place
            }
            if (isOpen) arrange()
            invalidate()
        }

    /** Asked before it opens. False stays closed. */
    var onOpening: () -> Boolean = { true }

    /** The app to open. */
    var onChosen: (App) -> Unit = {}

    /** To search, from the group that was showing. */
    var onSearch: (Group) -> Unit = {}

    /** From 0, closed, to 1, open. */
    var onShown: (Float) -> Unit = {}

    private var places = FloatArray(0) // Where each app is in the column, in steps.
    private var top = 0f // The height of the first app...
    private var step = 0f // ...and how far the finger moves to get to the next.
    private var chosen = NONE
    private var focus = 0f // The place under the lens, which rests on an app and hurries between two.

    private var group = 0
    private var row = emptyList<Int>() // The groups from left to right.
    private var startX = 0f // The point of the first group, the one it opens with.
    private var groupStep = 0f // How far the points are from each other.
    private var isSideways = false
    private var groupShown = 0f // The place in the row, on its way to that of [group].
    private var groupAnimator: ValueAnimator? = null
    private var hasEntered = false // Until the finger gets to the apps there is nothing to close.
    private var lens = 1f // How much it enlarges: nothing while the finger is above the apps.
    private var lensAnimator: ValueAnimator? = null

    private var isOpen = false
    private var openedAt = 0L
    private var downTime = 0L
    private var fromX = 0f // Sideways moves are measured from here.
    private var fromY = 0f
    private var fingerX = 0f
    private var fingerY = 0f
    private var shown = 0f
    private var animator: ValueAnimator? = null

    private fun paint(size: Float, color: Int) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = size.sp
        typeface = resources.getFont(R.font.nunito)
        this.color = context.getColor(color)
    }

    private val namePaint = paint(SIZES[0], R.color.text)
    private val quietPaint = paint(16f, R.color.text_quiet)
    private val titlePaint = paint(TITLE, R.color.text_quiet)
    private val groupPaint = paint(18f, R.color.text)
    private val closePaint = paint(16f, R.color.text)

    init {
        alpha = 0f
    }

    /** [startX] is where the finger came down. */
    fun follow(event: MotionEvent, startX: Float) {
        if (event.downTime != downTime) {
            downTime = event.downTime
            fromX = startX
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                fingerX = event.x
                fingerY = event.y
                if (isOpen) {
                    if (groups.isNotEmpty()) return browse(event)
                    // A thumb going up also goes to the right, in an arc. Only a sideways move closes.
                    if (abs(event.y - fromY) > STRAIGHT.dp || event.x < fromX) from(event)
                    if (event.x - fromX > CLOSE_AFTER.dp) {
                        from(event)
                        close()
                    } else {
                        update()
                    }
                } else if (groups.isEmpty()) {
                    fromX = maxOf(fromX, event.x)
                    if (fromX - event.x > OPEN_AFTER.dp) open(event)
                }
            }
            MotionEvent.ACTION_UP -> {
                val item = items.getOrNull(chosen)
                val isFlick = event.eventTime - openedAt <= FLICK // It had no time to choose anything.
                when {
                    !isOpen -> return
                    groups.isNotEmpty() && (isFlick || !hasEntered) -> search()
                    item != null && !isFlick -> onChosen(item.app)
                    else -> close()
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> close()
        }
    }

    fun close(animate: Boolean = true) {
        isOpen = false
        show(0f, animate)
    }

    /** Opens a browser at once. */
    fun start(event: MotionEvent) {
        fingerX = event.x
        fingerY = event.y
        open(event)
    }

    private fun browse(event: MotionEvent) {
        val across = event.x - fromX
        val along = event.y - fromY
        if (hypot(across, along) > SEGMENT.dp) {
            // A right thumb going up also goes to the right, and going down to the left. That moves the points along with it.
            val isArc = across * along < 0 && !isSideways
            isSideways = abs(across) > abs(along) * (if (isArc) 2.2f else 1.2f)
            if (!isSideways) startX += across
            from(event)
        }
        val first = -row.indexOf(0)
        val last = first + row.lastIndex
        // Beyond the last group there is nothing, so coming back starts at once.
        startX = startX.coerceIn(event.x - last * groupStep, event.x - first * groupStep)
        val exact = (event.x - startX) / groupStep
        val place = exact.roundToInt()
        val current = row.indexOf(group) + first
        // A little more than half way, so that it doesn't tremble between two.
        if (place != current && abs(exact - current) > 0.6f) changeGroup(place - first)
        if (event.y > heightOnScreen(SEARCH_AT)) search() else update()
    }

    /** Spreads the groups to both sides of the finger, so that all are within its reach: those of work to the left, if they fit. */
    private fun arrangeGroups() {
        val left = (fingerX - ROW_MARGIN.dp).coerceAtLeast(0f)
        val right = (width - ROW_MARGIN.dp - fingerX).coerceAtLeast(0f)
        groupStep = minOf(GROUP_STEP.dp, (left + right) / groups.size)
        val others = groups.size - 1
        val most = (right / groupStep).toInt().coerceAtMost(others)
        val least = (others - (left / groupStep).toInt()).coerceIn(0, most)
        val onRight = (groups.count { !it.isWork } - 1).coerceIn(least, most)
        row = (onRight + 1..others) + (0..onRight)
        startX = fingerX
        groupShown = row.indexOf(group).toFloat()
        isSideways = false
    }

    private fun changeGroup(place: Int) {
        group = row[place]
        items = groups[group].items
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        groupAnimator?.cancel()
        groupAnimator = ValueAnimator.ofFloat(groupShown, place.toFloat()).apply {
            duration = 120
            addUpdateListener {
                groupShown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun search() {
        val from = groups[group]
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        close(animate = false)
        onSearch(from)
    }

    private fun from(event: MotionEvent) {
        fromX = event.x
        fromY = event.y
    }

    private fun open(event: MotionEvent) {
        if (!onOpening()) return
        isOpen = true
        openedAt = event.eventTime
        from(event)
        hasEntered = false
        groupAnimator?.cancel()
        if (groups.isNotEmpty()) arrangeGroups()
        lensAnimator?.cancel()
        lens = if (groups.isEmpty()) 1f else 0f
        chosen = NONE
        arrange()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        show(1f, true)
    }

    /** Gives the apps their heights, which only depend on the list, so your thumb can learn them. */
    private fun arrange() {
        val first = heightOnScreen(if (groups.isEmpty()) REACH_TOP else BROWSER_TOP)
        val reach = heightOnScreen(if (groups.isEmpty()) REACH_BOTTOM else BROWSER_BOTTOM) - first
        val steps = (places.lastOrNull() ?: 0f).coerceAtLeast(1f)
        step = minOf(reach / steps, LONGEST_STEP.dp)
        top = first + (reach - step * steps) / 2
        focusOnFinger()
    }

    /** Where a [part] of the screen is in this view, whose own height the keyboard may be cutting. */
    private fun heightOnScreen(part: Float) = rootView.height * part - IntArray(2).also(::getLocationInWindow)[1]

    private fun update() {
        val before = chosen
        focusOnFinger()
        if (chosen != before) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun focusOnFinger() {
        if (items.isEmpty()) return
        val exact = ((fingerY - top) / step).coerceIn(0f, places.last())
        val nearest = places.indices.minBy { abs(places[it] - exact) }
        val away = exact - places[nearest]
        val neighbour = places.getOrElse(nearest + sign(away).toInt()) { places[nearest] + 1 }
        val half = abs(neighbour - places[nearest]) / 2
        val part = if (half == 0f) 0f else away / half
        focus = places[nearest] + half * part * part * part * part * part

        val isAbove = groups.isNotEmpty() && fingerY < heightOnScreen((CLOSE_PLACE + BROWSER_TOP) / 2)
        if (!isAbove) hasEntered = true
        if (isAbove != (chosen == NONE)) enlarge(!isAbove)
        chosen = if (isAbove) NONE else nearest
    }

    private fun enlarge(on: Boolean) {
        if (groups.isEmpty()) return // Its lens is always there.
        lensAnimator?.cancel()
        lensAnimator = ValueAnimator.ofFloat(lens, if (on) 1f else 0f).apply {
            duration = 120
            addUpdateListener {
                lens = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun show(target: Float, animate: Boolean) {
        animator?.cancel()
        fun set(value: Float) {
            shown = value
            alpha = value
            translationX = (1 - value) * SLIDE.dp
            onShown(value)
        }
        if (!animate) return set(target)
        if (shown == target) return
        animator = ValueAnimator.ofFloat(shown, target).apply {
            duration = 160
            addUpdateListener { set(it.animatedValue as Float) }
            start()
        }
    }

    /** How far from the center of the lens it draws what is [steps] away. The lens pushes the rest of the column aside. */
    private fun spread(steps: Float) = steps * step + (enlarged(steps) - steps * step) * lens

    private fun enlarged(steps: Float): Float {
        var left = abs(steps)
        var distance = 0f
        for (gap in GAPS) {
            distance += minOf(left, 1f) * maxOf(gap.dp, step)
            left -= 1
            if (left <= 0) return distance * sign(steps)
        }
        return (distance + left * step) * sign(steps)
    }

    /** The size of a name this far from the lens. */
    private fun sizeAt(steps: Float): Float {
        val i = steps.toInt()
        val far = (step * 0.85f).coerceAtMost(SIZES.last().sp)
        if (i >= SIZES.lastIndex) return far
        val near = SIZES[i] + (SIZES[i + 1] - SIZES[i]) * (steps - i)
        // The last steps lead to the size of the rest.
        val enlarged = maxOf(near.sp - (SIZES.last().sp - far) * (steps / SIZES.lastIndex).coerceAtMost(1f), far)
        return far + (enlarged - far) * lens
    }

    override fun onDraw(canvas: Canvas) {
        val x = SIDE.dp
        if (items.isEmpty()) {
            val lines = resources.getString(R.string.nothing_pinned).lines()
            lines.forEachIndexed { i, line -> canvas.drawText(line, x, height / 2f + i * quietPaint.fontSpacing, quietPaint) }
            return
        }
        var center = top + focus * step
        val end = if (groups.isEmpty()) height - BOTTOM.dp else drawBrowser(canvas)
        val start = if (groups.isEmpty()) -Float.MAX_VALUE else heightOnScreen(CLOSE_PLACE) + CLOSE_GAP.dp
        // What the lens pushes aside must still fit before what comes next. The lens gives way a little, mostly to the nearer
        // end, which has fewer apps to share the lack of room, and then they get closer.
        val lackAbove = (start - center - spread(-focus)).coerceIn(0f, GIVE.dp)
        val lackBelow = (center + spread(places.last() - focus) - end).coerceIn(0f, GIVE.dp)
        val part = focus / places.last().coerceAtLeast(1f)
        center += lackAbove * (1 - part) - lackBelow * part
        fun squeeze(place: Float, limit: Float): Float {
            val needed = spread(place - focus)
            return if (needed == 0f) 1f else ((limit - center) / needed).coerceIn(0.3f, 1f)
        }
        val below = squeeze(places.last(), end)
        val above = squeeze(0f, start)
        fun heightOf(place: Float) = center + spread(place - focus).let { it * if (it > 0) below else above }

        val showsAll = step >= READABLE.dp // Otherwise the names only fit under the lens, and initials show the way.
        val hasCategories = items.any { it.category != null }
        var lastSign = -Float.MAX_VALUE
        fun drawSign(text: String, place: Float) {
            val y = heightOf(place)
            if (y - lastSign < titlePaint.textSize) return
            lastSign = y
            canvas.drawText(text, x, y - (titlePaint.ascent() + titlePaint.descent()) / 2, titlePaint)
        }
        items.forEachIndexed { i, item ->
            val distance = abs(places[i] - focus)
            if (item.category != null) drawSign(item.category, places[i] - TITLE_PLACE)
            val inLens = (GAPS.size - distance).coerceIn(0f, 1f) * lens // Gone just outside it.
            if (!showsAll && !hasCategories && inLens == 0f && item.initial != items.getOrNull(i - 1)?.initial) drawSign(item.initial, places[i])
            if (showsAll || inLens > 0) drawName(canvas, item, x, heightOf(places[i]), distance, if (showsAll) 1f else inLens)
        }
    }

    /** The groups above the apps, and what the finger finds beyond them. Returns where the apps must end. */
    private fun drawBrowser(canvas: Canvas): Float {
        val x = SIDE.dp
        if (groups.size > 1) {
            // A dot for each point, and the names go by so that the chosen one is over its own.
            val widths = row.map { groupPaint.measureText(groups[it].name) + GROUP_GAP.dp }
            fun centerOf(i: Int) = widths.take(i).sum() + widths[i] / 2
            fun dotOf(i: Float) = startX + (i - row.indexOf(0)) * groupStep
            val before = groupShown.toInt()
            val after = (before + 1).coerceAtMost(row.lastIndex)
            val part = groupShown - before
            val half = (widths[before] + (widths[after] - widths[before]) * part - GROUP_GAP.dp) / 2
            val place = dotOf(groupShown).coerceIn(minOf(x + half, width / 2f), maxOf(width - x - half, width / 2f))
            val shift = place - centerOf(before) - (centerOf(after) - centerOf(before)) * part
            val y = heightOnScreen(GROUPS_PLACE)
            row.forEachIndexed { i, one ->
                val near = (1 - abs(i - groupShown)).coerceIn(0f, 1f)
                groupPaint.alpha = (255 * (0.45f + 0.55f * near)).toInt()
                canvas.drawText(groups[one].name, centerOf(i) + shift - (widths[i] - GROUP_GAP.dp) / 2, y, groupPaint)
                canvas.drawCircle(dotOf(i.toFloat()), y + DOTS_BELOW.dp, (2 + 2 * near).dp, groupPaint)
            }
        }
        if (hasEntered) {
            closePaint.alpha = (255 * (0.55f + 0.45f * (1 - lens))).toInt()
            closePaint.textSize = (16 + 10 * (1 - lens)).sp
            canvas.drawText(resources.getString(R.string.close), x, heightOnScreen(CLOSE_PLACE), closePaint)
        }
        val searchY = minOf(heightOnScreen(SEARCH_AT), height - BOTTOM.dp)
        canvas.drawText(resources.getString(R.string.search), x, searchY, quietPaint)
        return searchY - quietPaint.fontSpacing * 1.4f
    }

    private fun drawName(canvas: Canvas, item: Item, x: Float, y: Float, distance: Float, visible: Float) {
        val near = (1 - distance).coerceAtLeast(0f) * lens
        val scale = sizeAt(distance) / namePaint.textSize
        canvas.save()
        canvas.scale(scale, scale, x, y)
        val timeRoom = if (item.time == null) 0f else quietPaint.measureText(item.time) + TIME_GAP.dp
        val name = TextUtils.ellipsize(item.name, namePaint, width - 2 * x - timeRoom, TextUtils.TruncateAt.END).toString()
        val strength = item.strength + (1 - item.strength) * near
        namePaint.alpha = (255 * visible * strength * (FAINT + (1 - FAINT) * (1 - distance / GAPS.size).coerceAtLeast(0f) * lens)).toInt()
        val baseline = y - (namePaint.ascent() + namePaint.descent()) / 2
        canvas.drawText(name, x, baseline, namePaint)
        if (item.time != null && near > 0) {
            quietPaint.alpha = (255 * near).toInt()
            canvas.drawText(item.time, x + namePaint.measureText(name) + TIME_GAP.dp, baseline, quietPaint)
            quietPaint.alpha = 255
        }
        canvas.restore()
    }

    private val Item.initial get() = app.searchable.take(1).uppercase()

    private val Int.dp get() = this * resources.displayMetrics.density
    private val Float.dp get() = this * resources.displayMetrics.density
    private val Float.sp get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, this, resources.displayMetrics)

    private companion object {
        const val NONE = -1
        const val OPEN_AFTER = 40
        const val CLOSE_AFTER = 56 // To the right...
        const val STRAIGHT = 16 // ...without going up or down more than this.
        const val SEGMENT = 6 // How much of a move tells its direction.
        const val GROUP_STEP = 40
        const val ROW_MARGIN = 20
        const val DOTS_BELOW = 16
        const val FLICK = 200L

        const val REACH_TOP = 0.52f // Of the screen.
        const val REACH_BOTTOM = 0.9f
        const val GROUPS_PLACE = 0.41f
        const val CLOSE_PLACE = 0.485f
        const val BROWSER_TOP = 0.55f
        const val BROWSER_BOTTOM = 0.85f
        const val SEARCH_AT = 0.925f
        const val GROUP_GAP = 24
        const val CLOSE_GAP = 16
        const val GIVE = 24
        const val LONGEST_STEP = 72
        const val READABLE = 11
        const val TITLE_ROOM = 0.8f // In steps.
        const val TITLE_PLACE = 0.85f

        val GAPS = intArrayOf(42, 30, 24, 20) // Between the names under the lens, from its center.
        val SIZES = floatArrayOf(36f, 24f, 20f, 18f, 17f)
        const val TITLE = 12f
        const val FAINT = 0.8f
        const val TIME_GAP = 12
        const val SIDE = 32
        const val BOTTOM = 12
        const val SLIDE = 72
    }
}
