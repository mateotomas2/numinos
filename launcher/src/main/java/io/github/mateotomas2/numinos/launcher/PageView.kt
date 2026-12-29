package io.github.mateotomas2.numinos.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import androidx.core.animation.doOnEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The pages of a PDF, one by one. Tap a side or swipe to turn the page, and tap the middle for the menu. Pinch, or tap the
 * middle twice, to see it closer. Then a finger moves it around, and two taps anywhere bring the whole page back.
 */
@SuppressLint("ViewConstructor") // Only made from code.
class PageView(context: Context, private val scope: CoroutineScope) : View(context) {

    /** You turned to this page. */
    var onTurned: (Int) -> Unit = {}
    var onMenu: () -> Unit = {}

    var hidesMargins = true
        set(value) {
            field = value
            work()
        }

    var colors: ColorMatrix? = null
        set(value) {
            field = value
            paint.colorFilter = value?.let(::ColorMatrixColorFilter)
            invalidate()
        }

    var page = 0
        private set
    private var total = 0
    private var pdf: PdfFile? = null

    /** How a page was asked for. If it changes, the page has to be drawn again. */
    private data class Shape(val width: Int, val height: Int, val hidesMargins: Boolean)

    private class Ready(val shape: Shape, val drawn: DrawnPage) {
        val zoom = PageZoom(drawn.width, drawn.height, shape.width.toFloat(), shape.height.toFloat())
    }

    private class Detail(val part: RectF, val picture: Bitmap?)

    private val ready = mutableMapOf<Int, Ready>() // The one being read and its neighbours, so that they are there when you turn.
    private var detail: Detail? = null // The part you see of a page that is closer.
    private val calls = Channel<Unit>(Channel.CONFLATED)

    private var shift = 0f // How far to the side the page is, while it turns.
    private var isTouched = false
    private var hasPinched = false // In this touch.
    private var isTurning = false // The finger is moving the page to the side.
    private var hasMoved = false
    private var speed = 0f // Of the finger when it left.
    private var animation: ValueAnimator? = null
    private val scroller = OverScroller(context)

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        typeface = resources.getFont(R.font.nunito)
        textAlign = Paint.Align.CENTER
        color = context.getColor(R.color.text_quiet)
    }
    private val gap = 24 * resources.displayMetrics.density // Between two pages.

    init {
        scope.launch { for (call in calls) while (drawNext()) Unit }
    }

    fun show(pdf: PdfFile, total: Int, page: Int) {
        this.pdf = pdf
        this.total = total
        this.page = page
        work()
    }

    /** Goes far, at once. */
    fun goTo(page: Int) {
        settle()
        leave()
        this.page = page
        work()
        invalidate()
    }

    private fun turn(side: Int) {
        settle()
        val next = page + side
        if (next in 0 until total) {
            leave()
            page = next
            shift += side * (width + gap) // It stays where it was, and comes from there.
            onTurned(next)
            work()
        }
        animation = ValueAnimator.ofFloat(shift, 0f).apply {
            duration = TURN
            addUpdateListener {
                shift = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** Ends whatever was moving. */
    private fun settle() {
        animation?.end()
        animation = null
        scroller.forceFinished(true)
    }

    /** The next time, the page is whole again. */
    private fun leave() {
        ready[page]?.zoom?.to(1f, 0f, 0f)
        detail = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        settle()
        shift = 0f
        work()
    }

    // What is missing is drawn one by one, the page being read first.

    private fun work() {
        calls.trySend(Unit)
    }

    /** Returns false when there is nothing left to draw. */
    private suspend fun drawNext(): Boolean {
        val pdf = pdf ?: return false
        if (width == 0 || height == 0) return false
        val shape = Shape(width, height, hidesMargins)
        val near = listOf(page, page + 1, page - 1).filter { it in 0 until total }
        val current = ready[page]
        if (current?.shape == shape && !current.zoom.isWhole) {
            if (isTouched || animation?.isRunning == true || !scroller.isFinished) return false // It calls again when it stops.
            val part = current.zoom.visible()
            if (detail?.part != part) {
                val asked = page
                val zoom = current.zoom
                val picture = pdf.part(asked, current.drawn, part, part.width() * zoom.shownWidth, part.height() * zoom.shownHeight)
                if (page == asked && ready[asked] == current && !zoom.isWhole) detail = Detail(part, picture)
                invalidate()
                return true
            }
        }
        val missing = near.find { ready[it]?.shape != shape } ?: return false
        val drawn = pdf.page(missing, shape.width, shape.height, shape.hidesMargins)
        if (missing == page) detail = null
        ready[missing] = Ready(shape, drawn)
        ready.keys.retainAll { abs(it - page) <= 1 }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        for (index in page - 1..page + 1) {
            val left = shift + (index - page) * (width + gap)
            if (left > -width && left < width) ready[index]?.let { draw(canvas, index, it, left) }
        }
    }

    private fun draw(canvas: Canvas, index: Int, one: Ready, left: Float) {
        val picture = one.drawn.picture
        if (picture == null) {
            canvas.drawText(resources.getString(R.string.page_unreadable), left + width / 2f, height / 2f, textPaint)
            return
        }
        val zoom = one.zoom
        if (zoom.isWhole) {
            // On whole pixels, to be sharp.
            canvas.drawBitmap(picture, (left + zoom.x).roundToInt().toFloat(), zoom.y.roundToInt().toFloat(), paint)
            return
        }
        place.set(0f, 0f, zoom.shownWidth, zoom.shownHeight)
        place.offset(left + zoom.x, zoom.y)
        canvas.drawBitmap(picture, null, place, paint)
        val sharp = detail?.takeIf { index == page && it.picture != null } ?: return
        place.set(sharp.part.left * zoom.shownWidth, sharp.part.top * zoom.shownHeight, sharp.part.right * zoom.shownWidth, sharp.part.bottom * zoom.shownHeight)
        place.offset(left + zoom.x, zoom.y)
        canvas.drawBitmap(sharp.picture!!, null, place, paint)
    }

    // The fingers.

    private val zoom get() = ready[page]?.takeIf { it.drawn.picture != null }?.zoom
    private val isWhole get() = zoom?.isWhole != false

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            hasPinched = !isTurning && zoom != null
            return hasPinched
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val zoom = zoom ?: return false
            zoom.to(zoom.zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            invalidate()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        /** The sides don't wait for a second tap, so that turning is quick. */
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val side = sideOf(e.x)
            if (isWhole && side != 0) turn(side)
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (sideOf(e.x) == 0) onMenu()
            return true
        }

        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (e.actionMasked != MotionEvent.ACTION_UP || hasPinched || hasMoved) return true
            val side = sideOf(e.x)
            if (isWhole && side != 0) turn(side) else zoom?.let { animateZoom(if (it.isWhole) it.closer else 1f, e.x, e.y) }
            return true
        }

        override fun onScroll(first: MotionEvent?, now: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (pinch.isInProgress) return true
            val zoom = zoom
            if (zoom != null && !zoom.isWhole) {
                zoom.moveTo(zoom.x - distanceX, zoom.y - distanceY)
            } else if (!hasPinched && now.pointerCount == 1) {
                if (!isTurning && (hasMoved || abs(distanceX) < abs(distanceY))) return true.also { hasMoved = true } // Up or down does nothing.
                isTurning = true
                val isEnd = page - sign(shift - distanceX).toInt() !in 0 until total
                shift -= if (isEnd) distanceX / 3 else distanceX
            }
            hasMoved = true
            invalidate()
            return true
        }

        override fun onFling(first: MotionEvent?, now: MotionEvent, speedX: Float, speedY: Float): Boolean {
            speed = speedX
            val zoom = zoom ?: return true
            if (zoom.isWhole || hasPinched) return true
            scroller.fling(
                zoom.x.toInt(), zoom.y.toInt(), speedX.toInt(), speedY.toInt(),
                (width - zoom.shownWidth).toInt().coerceAtMost(0), 0, (height - zoom.shownHeight).toInt().coerceAtMost(0), 0,
            )
            postInvalidateOnAnimation()
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    /** -1 is the page before, and 1 the next one. */
    private fun sideOf(x: Float) = if (x < width * SIDES) -1 else if (x > width * (1 - SIDES)) 1 else 0

    private fun animateZoom(target: Float, x: Float, y: Float) {
        settle()
        val zoom = zoom ?: return
        animation = ValueAnimator.ofFloat(zoom.zoom, target).apply {
            duration = TURN
            addUpdateListener {
                zoom.to(it.animatedValue as Float, x, y)
                invalidate()
            }
            doOnEnd {
                if (zoom.isWhole) detail = null
                post { work() } // Once it is no longer running.
            }
            start()
        }
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        zoom?.moveTo(scroller.currX.toFloat(), scroller.currY.toFloat())
        if (scroller.isFinished) work() else postInvalidateOnAnimation()
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility") // The line below also turns the pages.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pdf == null) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            settle()
            isTouched = true
            hasPinched = false
            isTurning = false
            hasMoved = false
            speed = 0f
        }
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            isTouched = false
            if (isTurning) {
                isTurning = false
                val isFast = abs(speed) > ViewConfiguration.get(context).scaledMinimumFlingVelocity * 4
                val goes = event.actionMasked == MotionEvent.ACTION_UP && if (isFast) speed * shift > 0 else abs(shift) > width / 4
                turn(if (goes) -sign(shift).toInt() else 0)
            } else {
                zoom?.let { if (!it.isWhole && it.zoom < ALMOST_WHOLE) it.to(1f, 0f, 0f) }
                if (isWhole) detail = null
                invalidate()
            }
            work()
        }
        return true
    }

    private companion object {
        const val SIDES = 0.36f // Of the width, a bit less than in the other reader to leave room for two taps.
        const val TURN = 200L
        const val ALMOST_WHOLE = 1.08f
    }
}
