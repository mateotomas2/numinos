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
import kotlin.math.sign

/**
 * Apps in a column that lives as long as the finger is down. The column stays still: each app has its own height, between
 * the middle of the screen and the bottom, where a thumb gets to while it holds the phone. The finger moves a lens over
 * it, and lifting the finger opens the app under the lens. Moving the finger straight to the right closes it.
 *
 * With [groups] it goes in steps: first the column has the groups, moving the finger to the left enters the one under the
 * lens, whose apps take the column, and moving it to the right goes back. Going on down below the column leads to the
 * search, and going up above it closes it.
 *
 * Either way, stopping on an app and moving to the left goes one step further, to what you can do with it. A row with others
 * inside has them in between.
 */
class AppCarousel(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /**
     * A row: an [app] or, without one, a group, an action or another thing with its own [actions], the first of which opens it.
     * [category] is only set on the first app of each. [strength] is how visible the name is, up to 1. With [rows] inside, moving to
     * the left shows them instead of the actions.
     */
    class Item(
        val app: App?,
        val name: String,
        val category: String?,
        val time: String?,
        val strength: Float,
        val actions: List<Action> = emptyList(),
        val rows: List<Item> = emptyList(),
    )

    /** Apps that show together. */
    class Group(val name: String, val category: String?, val isWork: Boolean, val items: List<Item>)

    /** How a gesture ends. */
    enum class End { OPENED, SEARCHED, CANCELLED }

    var groups = emptyList<Group>()
        set(value) {
            field = value
            group = value.singleOrNull() // With nothing to choose from, it goes straight to the apps.
            step(if (group == null) Step.GROUPS else Step.APPS)
        }

    /** The apps, when there are no [groups]. */
    var items = emptyList<Item>()
        set(value) {
            field = value
            if (at == Step.APPS) step(at)
        }

    private enum class Step { GROUPS, APPS, INSIDE, ACTIONS }

    private var at = Step.APPS

    /** What the column has now. */
    private var column = emptyList<Item>()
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

    /** What you can do with an app. The first is always to open it, which goes to [onChosen]. */
    var actionsOf: (App) -> List<Action> = { emptyList() }

    /** The app to open. */
    var onChosen: (App) -> Unit = {}

    /** To search: in a group, to look through its list, or in all of them, to type. Without it, what would search only closes. */
    var onSearch: ((Group?) -> Unit)? = {}

    /** Told once per touch that opened it, with how long the finger was down. */
    var onEnd: (End, Long) -> Unit = { _, _ -> }

    /** A group was entered. */
    var onEntered: () -> Unit = {}

    /** Shows how to enter a group. */
    var showsHint = false

    /** From 0, closed, to 1, open. */
    var onShown: (Float) -> Unit = {}

    private var places = FloatArray(0) // Where each app is in the column, in steps.
    private var top = 0f // The height of the first app...
    private var step = 0f // ...and how far the finger moves to get to the next.
    private var chosen = NONE
    private var focus = 0f // The place under the lens, which rests on an app and hurries between two.

    private var group: Group? = null // The one entered.
    private var inside: Item? = null // The row entered, among those of the group.
    private var held: Item? = null // The one whose actions show...
    private var actions = emptyList<Action>() // ...which are these.
    private var sideways = 0f // How far the finger has gone straight to a side: to the left below 0.
    private var spent = 0 // The side of the stroke that made the last step, as it may still be going on. It makes no more, until the finger stops or turns.
    private var heldY = 0f // Where it was before that. The lens stays there meanwhile.
    private var arrival = 1f // The column of the next step comes in from a side, until this is 1.
    private var arrivalSide = 1 // From the right, or from the left below 0.
    private var arrivalAnimator: ValueAnimator? = null
    private var hasEntered = false // Until the finger gets to the apps there is nothing to close.
    private var lens = 1f // How much it enlarges: nothing while the finger is above the apps.
    private var lensAnimator: ValueAnimator? = null

    private var isOpen = false
    private var openedAt = 0L // Or when it entered the group.
    private var hasToEnd = false // It opened with this touch, and [onEnd] is still to be told.
    private var downTime = 0L
    private var fromX = 0f // Sideways moves are measured from here.
    private var fromY = 0f
    private var fromTime = 0L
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
    private val timePaint = paint(TIME, R.color.text_quiet)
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
            hasToEnd = false
            fromX = startX
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                fingerX = event.x
                fingerY = event.y
                if (isOpen) {
                    browse(event)
                } else if (groups.isEmpty()) {
                    fromX = maxOf(fromX, event.x)
                    if (fromX - event.x > OPEN_AFTER.dp) open(event)
                }
            }
            MotionEvent.ACTION_UP -> {
                val item = column.getOrNull(chosen)
                val isFlick = event.eventTime - openedAt <= FLICK // It had no time to choose anything.
                when {
                    !isOpen -> end(End.CANCELLED, event)
                    groups.isNotEmpty() && (!hasEntered || isFlick && at != Step.ACTIONS) -> search(group, event)
                    item == null || isFlick -> {
                        close()
                        end(End.CANCELLED, event)
                    }
                    at == Step.GROUPS -> search(groups[chosen], event)
                    at == Step.ACTIONS && chosen > 0 -> {
                        hasToEnd = false // It neither opened anything nor changed its mind.
                        close()
                        actions[chosen].run()
                    }
                    else -> {
                        val opened = if (at == Step.ACTIONS) held!! else item
                        if (opened.app != null) onChosen(opened.app) else opened.actions.first().run()
                        end(End.OPENED, event)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                close()
                end(End.CANCELLED, event)
            }
        }
    }

    private fun end(how: End, event: MotionEvent) {
        if (!hasToEnd) return
        hasToEnd = false
        onEnd(how, event.eventTime - event.downTime)
    }

    fun close(animate: Boolean = true) {
        isOpen = false
        show(0f, animate)
    }

    /** Opens a browser at once. */
    fun start(event: MotionEvent) {
        downTime = event.downTime
        fingerX = event.x
        fingerY = event.y
        open(event)
    }

    private fun browse(event: MotionEvent) {
        val across = event.x - fromX
        val along = event.y - fromY
        if (hypot(across, along) > SEGMENT.dp) {
            // A right thumb going up also goes to the right, and going down to the left, more so near the top. That is not a move to a side.
            val isArc = across * along < 0
            val limit = if (!isArc) 1.2f else if (event.y < heightOnScreen(STEEP_ABOVE)) 3.5f else 1.8f
            val isSideways = abs(across) > abs(along) * limit
            if (spent != 0 && (!isSideways || event.eventTime - fromTime > REST)) {
                spent = 0
                sideways = 0f
            }
            if (isSideways) {
                sideways = if (across * sideways < 0) across else sideways + across
            } else {
                hold(event)
            }
            from(event)
        }
        val goesLeft = spent >= 0 && chosen != NONE
        val goesRight = spent <= 0
        val canGoBack = at > Step.APPS || at == Step.APPS && groups.size > 1
        when {
            goesLeft && at == Step.GROUPS && -sideways > STEP_AFTER.dp -> {
                group = groups[chosen]
                goTo(Step.APPS, event)
                onEntered()
            }
            goesLeft && at == Step.APPS && -sideways > STEP_AFTER.dp && column.getOrNull(chosen)?.rows.orEmpty().isNotEmpty() -> {
                inside = column[chosen]
                goTo(Step.INSIDE, event)
            }
            goesLeft && (at == Step.APPS || at == Step.INSIDE) && -sideways > ACTIONS_AFTER.dp && chosen in column.indices -> {
                held = column[chosen]
                actions = held!!.run { if (app != null) actionsOf(app) else actions }
                if (actions.size > 1) goTo(Step.ACTIONS, event)
            }
            goesRight && canGoBack && sideways > STEP_AFTER.dp -> {
                if (at == Step.APPS) group = null
                goTo(if (at == Step.APPS) Step.GROUPS else if (at == Step.ACTIONS && inside != null) Step.INSIDE else Step.APPS, event)
            }
            goesRight && groups.isEmpty() && at == Step.APPS && sideways > CLOSE_AFTER.dp -> {
                from(event)
                return close()
            }
        }
        if (onSearch != null && groups.isNotEmpty() && at != Step.ACTIONS && event.y > heightOnScreen(SEARCH_AT)) return search(group, event)
        if (sideways != 0f) fingerY = heldY
        update()
    }

    private fun hold(event: MotionEvent) {
        sideways = 0f
        heldY = event.y
    }

    private fun goTo(next: Step, event: MotionEvent) {
        val isBack = next < at
        spent = if (isBack) 1 else -1
        if (!isBack) openedAt = event.eventTime
        hold(event)
        fingerY = event.y
        step(next)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        arrivalSide = if (isBack) -1 else 1
        arrivalAnimator?.cancel()
        arrivalAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 140
            addUpdateListener {
                arrival = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun step(next: Step) {
        at = next
        if (next < Step.INSIDE) inside = null
        column = when (next) {
            Step.GROUPS -> groups.map { Item(null, it.name, null, null, 1f) }
            Step.APPS -> group?.items ?: items
            Step.INSIDE -> inside!!.rows
            Step.ACTIONS -> actions.map { Item(null, it.name, null, null, 1f) }
        }
    }

    /** Looks through [inside], or types if there is none. */
    private fun search(inside: Group?, event: MotionEvent) {
        val onSearch = onSearch
        if (onSearch == null) {
            close()
            return end(End.CANCELLED, event)
        }
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        close(animate = false)
        onSearch(inside)
        end(End.SEARCHED, event)
    }

    private fun from(event: MotionEvent) {
        fromX = event.x
        fromY = event.y
        fromTime = event.eventTime
    }

    private fun open(event: MotionEvent) {
        if (!onOpening()) return
        isOpen = true
        openedAt = event.eventTime
        hasToEnd = true
        from(event)
        hold(event)
        hasEntered = false
        arrivalAnimator?.cancel()
        arrival = 1f
        if (groups.isEmpty()) step(Step.APPS) // It may have been left at some actions.
        spent = if (groups.isEmpty()) -1 else 0 // A stroke to the left or one down.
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
        if (column.isEmpty()) return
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
        if (column.isEmpty()) {
            val lines = resources.getString(R.string.nothing_pinned).lines()
            lines.forEachIndexed { i, line -> canvas.drawText(line, x, height / 2f + i * quietPaint.fontSpacing, quietPaint) }
            return
        }
        var center = top + focus * step
        val header = when (at) {
            Step.GROUPS -> resources.getString(R.string.enter_hint).takeIf { showsHint }
            Step.APPS -> group?.name.takeIf { groups.size > 1 }
            Step.INSIDE -> inside?.name
            Step.ACTIONS -> held?.run { app?.label ?: name }
        }
        if (header != null) canvas.drawText(header, x, heightOnScreen(HEADER_PLACE), if (at == Step.GROUPS) quietPaint else groupPaint)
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
        canvas.save()
        canvas.translate((1 - arrival) * arrivalSide * SLIDE.dp, 0f)
        val below = squeeze(places.last(), end)
        val above = squeeze(0f, start)
        fun heightOf(place: Float) = center + spread(place - focus).let { it * if (it > 0) below else above }

        val showsAll = step >= READABLE.dp // Otherwise the names only fit under the lens, and initials show the way.
        val hasCategories = column.any { it.category != null }
        var lastSign = -Float.MAX_VALUE
        fun drawSign(text: String, place: Float) {
            val y = heightOf(place)
            if (y - lastSign < titlePaint.textSize) return
            lastSign = y
            canvas.drawText(text, x, y - (titlePaint.ascent() + titlePaint.descent()) / 2, titlePaint)
        }
        column.forEachIndexed { i, item ->
            val distance = abs(places[i] - focus)
            if (item.category != null) drawSign(item.category, places[i] - TITLE_PLACE)
            val inLens = (GAPS.size - distance).coerceIn(0f, 1f) * lens // Gone just outside it.
            if (!showsAll && !hasCategories && inLens == 0f && item.initial != column.getOrNull(i - 1)?.initial) drawSign(item.initial, places[i])
            if (showsAll || inLens > 0) drawName(canvas, item, x, heightOf(places[i]), distance, (if (showsAll) 1f else inLens) * arrival)
        }
        canvas.restore()
    }

    /** What the finger finds beyond the column. Returns where it must end. */
    private fun drawBrowser(canvas: Canvas): Float {
        val x = SIDE.dp
        if (hasEntered) {
            closePaint.alpha = (255 * (0.55f + 0.45f * (1 - lens))).toInt()
            closePaint.textSize = (16 + 10 * (1 - lens)).sp
            canvas.drawText(resources.getString(R.string.close), x, heightOnScreen(CLOSE_PLACE), closePaint)
        }
        val searchY = minOf(heightOnScreen(SEARCH_AT), height - BOTTOM.dp)
        if (at != Step.ACTIONS && onSearch != null) canvas.drawText(resources.getString(R.string.search), x, searchY, quietPaint)
        return searchY - quietPaint.fontSpacing * 1.4f
    }

    private fun drawName(canvas: Canvas, item: Item, x: Float, y: Float, distance: Float, visible: Float) {
        val near = (1 - distance).coerceAtLeast(0f) * lens
        val size = sizeAt(distance)
        val scale = size / namePaint.textSize
        timePaint.textSize = (size * 0.8f).coerceAtMost(TIME.sp)
        val timeRoom = if (item.time == null) 0f else timePaint.measureText(item.time) + TIME_GAP.dp
        val name = TextUtils.ellipsize(item.name, namePaint, (width - 2 * x - timeRoom) / scale, TextUtils.TruncateAt.END).toString()
        val strength = item.strength + (1 - item.strength) * near
        namePaint.alpha = (255 * visible * strength * (FAINT + (1 - FAINT) * (1 - distance / GAPS.size).coerceAtLeast(0f) * lens)).toInt()
        val below = -(namePaint.ascent() + namePaint.descent()) / 2 // From the middle of the letters to their base.
        canvas.save()
        canvas.scale(scale, scale, x, y)
        canvas.drawText(name, x, y + below, namePaint)
        canvas.restore()
        if (item.time == null) return
        timePaint.alpha = (255 * visible).toInt()
        canvas.drawText(item.time, x + namePaint.measureText(name) * scale + TIME_GAP.dp, y + below * scale, timePaint)
    }

    private val Item.initial get() = (app?.searchable ?: name).take(1).uppercase()

    private val Int.dp get() = this * resources.displayMetrics.density
    private val Float.dp get() = this * resources.displayMetrics.density
    private val Float.sp get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, this, resources.displayMetrics)

    private companion object {
        const val NONE = -1
        const val OPEN_AFTER = 40
        const val CLOSE_AFTER = 56 // To the right.
        const val SEGMENT = 6 // How much of a move tells its direction.
        const val STEP_AFTER = 36 // To a side, to enter a group or go back.
        const val ACTIONS_AFTER = 48
        const val STEEP_ABOVE = 0.62f // Of the screen. Further up, the arc of a thumb is almost level.
        const val REST = 150L // For a move of a segment: the finger had stopped.
        const val FLICK = 200L

        const val REACH_TOP = 0.52f // Of the screen.
        const val REACH_BOTTOM = 0.9f
        const val HEADER_PLACE = 0.41f
        const val CLOSE_PLACE = 0.485f
        const val BROWSER_TOP = 0.55f
        const val BROWSER_BOTTOM = 0.85f
        const val SEARCH_AT = 0.925f
        const val CLOSE_GAP = 16
        const val GIVE = 24
        const val LONGEST_STEP = 72
        const val READABLE = 11
        const val TITLE_ROOM = 0.8f // In steps.
        const val TITLE_PLACE = 0.85f

        val GAPS = intArrayOf(42, 30, 24, 20) // Between the names under the lens, from its center.
        val SIZES = floatArrayOf(36f, 24f, 20f, 18f, 17f)
        const val TITLE = 12f
        const val TIME = 16f
        const val FAINT = 0.8f
        const val TIME_GAP = 12
        const val SIDE = 32
        const val BOTTOM = 12
        const val SLIDE = 72
    }
}
