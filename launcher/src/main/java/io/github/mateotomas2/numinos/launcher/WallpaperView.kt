package io.github.mateotomas2.numinos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.annotation.RequiresApi
import java.time.LocalDateTime
import kotlin.math.cos

/** Paints the chosen [Wallpaper] while the home screen is in sight. It paints few pixels, few times a second, and Android enlarges them. */
class WallpaperView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val wallpapers = Wallpapers(context)
    private val paint = Paint()
    /** The one that shows, or null for the plain one. */
    var current: Wallpaper? = null
        private set
    private var values = emptyList<Pair<Control, Double>>() // Of its controls.
    private var isRunning = false
    private var isStill = false // To spare the battery, or because you turned the animations off.
    private var battery = 1f
    private var now = 0L // The moment of this frame, the same for all that is painted in it.
    private var lastFrame = 0L
    private var pressed = 0f // How much of the finger there is, which comes and goes slowly.
    private var isPressed = false
    private var fingerX = 0f
    private var fingerY = 0f

    /** Where it touches, in pixels of the window, and how much. */
    val finger get() = Triple(fingerX * COARSE, fingerY * COARSE, pressed)

    /** How much a menu covers the home screen, up to 1. */
    var menu = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** What it knows of the texts over it. */
    var words: HomeWords? = null

    /** Told each time that it is painted again. */
    var onFrame: () -> Unit = {}

    /** How much you used the phone today, up to 1. */
    var screenTime = 0f

    private val working = Runnable(wallpapers::worked)
    private val nextFrame = Runnable {
        now = SystemClock.uptimeMillis()
        val step = ((now - lastFrame) / 400f).coerceIn(0f, 1f)
        lastFrame = now
        pressed = if (isPressed) (pressed + step).coerceAtMost(1f) else (pressed - step).coerceAtLeast(0f)
        if (Build.VERSION.SDK_INT >= 33) current?.let { words?.prepare(it, ::fill) }
        onFrame()
        invalidate()
        if (current == null) goOn()
    }
    private val again = Runnable(::refresh)

    init {
        setLayerType(LAYER_TYPE_HARDWARE, Paint(Paint.FILTER_BITMAP_FLAG)) // Painted at its own size and then enlarged.
        pivotX = 0f
        pivotY = 0f
        scaleX = COARSE.toFloat()
        scaleY = COARSE.toFloat()
    }

    override fun onMeasure(width: Int, height: Int) =
        setMeasuredDimension(MeasureSpec.getSize(width) / COARSE + 1, MeasureSpec.getSize(height) / COARSE + 1)

    /** When the home screen shows, or another one was chosen. */
    fun start() {
        val chosen = wallpapers.chosen
        visibility = visibleIf(chosen != null)
        isStill = context.getSystemService(PowerManager::class.java).isPowerSaveMode || !ValueAnimator.areAnimatorsEnabled()
        if (chosen == null || Build.VERSION.SDK_INT < 33) {
            current = null
            return stop()
        }
        if (chosen.whole != current?.whole) {
            val shader = if (wallpapers.startTrying()) runCatching { Wallpapers.compile(chosen) }.getOrNull() else null
            if (shader == null) {
                wallpapers.chosen = null
                current = null
                visibility = GONE
                Toast.makeText(context, R.string.wallpaper_failed, Toast.LENGTH_LONG).show()
                return stop()
            }
            paint.shader = shader
            current = chosen
            removeCallbacks(working)
            postDelayed(working, 5_000)
        }
        values = wallpapers.valuesFor(chosen)
        battery = context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100) / 100f
        isRunning = true
        nextFrame.run()
        postDelayed(again, 120) // Once the texts have their place.
    }

    /** Another frame now, as something over it has changed. */
    fun refresh() = nextFrame.run()

    fun stop() {
        isRunning = false
        isPressed = false
        removeCallbacks(nextFrame)
        removeCallbacks(again)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (removeCallbacks(working)) wallpapers.worked() // It was left before the time was over, not taken down.
    }

    /** Sees every touch, and takes none. */
    fun touch(event: MotionEvent) {
        isPressed = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        fingerX = event.x / COARSE
        fingerY = event.y / COARSE
    }

    /** The same that shows now, for a [canvas] as large as the window. */
    fun paintOn(canvas: Canvas) {
        if (paint.shader == null) return
        canvas.scale(COARSE.toFloat(), COARSE.toFloat())
        canvas.drawPaint(paint)
    }

    override fun onDraw(canvas: Canvas) {
        val shader = paint.shader
        if (current == null || Build.VERSION.SDK_INT < 33 || shader !is RuntimeShader) return
        fill(shader)
        words?.give(shader)
        paint.renew(shader)
        canvas.drawPaint(paint)
        val paper = context.getColor(R.color.background)
        canvas.drawColor(((menu * BEHIND_MENU * 255).toInt() shl 24) or (paper and 0xFFFFFF))
        goOn()
    }

    /** Without a background there may still be something over it that moves. After [start]. */
    fun keepMoving() {
        if (current != null) return
        isRunning = true
        goOn()
    }

    private fun goOn() {
        removeCallbacks(nextFrame)
        if (isRunning) postDelayed(nextFrame, if (isStill) 60_000 else 33)
    }

    @RequiresApi(33)
    private fun fill(shader: RuntimeShader) = shader.run {
        val time = LocalDateTime.now()
        val isDark = resources.configuration.isNightModeActive
        setFloatUniform("size", width.toFloat(), height.toFloat())
        setFloatUniform("time", now % 3_600_000 / 1000f)
        setFloatUniform("day", time.toLocalTime().toSecondOfDay() / 86_400f)
        setFloatUniform("year", time.dayOfYear / 366f)
        setFloatUniform("moon", moonAt(System.currentTimeMillis()))
        setFloatUniform("breath", breathAt(now))
        setFloatUniform("screenTime", screenTime)
        setFloatUniform("battery", battery)
        setFloatUniform("dark", if (isDark) 1f else 0f)
        setFloatUniform("menu", menu)
        setFloatUniform("finger", fingerX, fingerY, pressed)
        setColorUniform("paper", context.getColor(R.color.background))
        setColorUniform("ink", context.getColor(R.color.text))
        setValues(values)
    }

    companion object {
        internal const val COARSE = 2 // How many pixels of the screen, at each side, are one of these.
        private const val BEHIND_MENU = 0.75f // How much of it an open menu covers, to be read.

        /** From 0, new, through 0.5, full. */
        fun moonAt(millis: Long): Float {
            val days = (millis - 947_182_440_000L) / 86_400_000.0 // Since the new moon of January 6, 2000.
            return (days / 29.530588853).mod(1.0).toFloat()
        }

        /** In for 4 seconds and out for 6. */
        fun breathAt(millis: Long): Float {
            val part = millis % 10_000 / 1000f
            val way = if (part < 4) part / 4 else 1 - (part - 4) / 6
            return (1 - cos(way * Math.PI).toFloat()) / 2
        }
    }
}
