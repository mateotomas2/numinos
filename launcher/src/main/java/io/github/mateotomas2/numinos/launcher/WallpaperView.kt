package io.github.mateotomas2.numinos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
class WallpaperView(context: Context, attrs: AttributeSet?) : View(context, attrs), SensorEventListener {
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

    /** How much a gesture menu takes the place of the home screen, up to 1. */
    private var hidden = 0f
    private var gesture = Menu.NONE

    /** One that comes from the bottom, in a window of its own, and where it is. */
    private var sheet: Any? = null
    private var sheetShown = 0f
    private val sheetBox = FloatArray(4)

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val felt = floatArrayOf(0f, 1f)
    private val tilt = floatArrayOf(0f, 1f)
    private var charging = false

    /** What is behind the menus that are open, painted by the background. */
    val papers = mutableSetOf<Drawable>()

    /** Something over it moves by itself, though it may not. */
    var hasMoving = false
        set(value) {
            field = value
            if (!value || current != null) return
            isRunning = true // Even without a background.
            goOn()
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
        val step = if (isStill) 1f else ((now - lastFrame) / 400f).coerceIn(0f, 1f)
        lastFrame = now
        if (current?.usesTilt == true && isRunning) reallyTilted()
        pressed = if (isPressed) (pressed + step).coerceAtMost(1f) else (pressed - step).coerceAtLeast(0f)
        if (Build.VERSION.SDK_INT >= 33) current?.let { words?.prepare(it, ::fill) }
        onFrame()
        papers.forEach { it.invalidateSelf() }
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
            paint.shader = null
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
        val power = context.getSystemService(BatteryManager::class.java)
        battery = power.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100) / 100f
        charging = power.isCharging
        sensors.unregisterListener(this)
        if (chosen.usesTilt && !isStill) sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        isRunning = true
        nextFrame.run()
        postDelayed(again, 120) // Once the texts have their place.
    }

    /** How much of a gesture menu there is, up to 1. */
    fun hide(menu: Menu, shown: Float) {
        if (shown > 0) gesture = menu
        if (hidden == shown || shown == 0f && gesture != menu) return
        hidden = shown
        soon()
    }

    /** [menu] is as open as [shown], up to 1, with its sides in pixels of the window. */
    fun follow(menu: Any, left: Float, top: Float, right: Float, bottom: Float, shown: Float) {
        val box = floatArrayOf(left / COARSE, top / COARSE, right / COARSE, bottom / COARSE)
        if (sheet == menu && sheetShown == shown && box.contentEquals(sheetBox)) return
        sheet = menu
        sheetShown = shown
        box.copyInto(sheetBox)
        soon()
    }

    /** [menu] is no longer there. Another may have opened meanwhile. */
    fun leave(menu: Any) {
        if (sheet != menu) return
        sheet = null
        sheetShown = 0f
        soon()
    }

    /** A frame as soon as there can be one, however many times it is asked for. */
    fun soon() {
        if (!isRunning) return invalidate()
        removeCallbacks(nextFrame)
        postOnAnimation(nextFrame)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        for (i in 0..1) felt[i] = (event.values[i] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
    }

    /** Hands shake. */
    private fun reallyTilted() {
        for (i in 0..1) tilt[i] += (felt[i] - tilt[i]) * 0.15f
    }

    /** Another frame now, as something over it has changed. */
    fun refresh() = nextFrame.run()

    fun stop() {
        sensors.unregisterListener(this)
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
        if (isRunning && !isLively) soon()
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
        give(shader)
        paint.renew(shader)
        canvas.drawPaint(paint)
        if (current?.hasMenu != true) coverWithPaper(canvas)
        goOn()
    }

    /** All that the code of the background can ask for. */
    @RequiresApi(33)
    fun give(shader: RuntimeShader) {
        fill(shader)
        words?.give(shader)
    }

    private fun coverWithPaper(canvas: Canvas) {
        val paper = context.getColor(R.color.background)
        canvas.drawColor(((hidden * BEHIND_MENU * 255).toInt() shl 24) or (paper and 0xFFFFFF))
    }

    /** If there is something new to paint all the time. Otherwise it spares the battery. */
    private val isLively get() = !isStill && (hasMoving || current?.isMoving == true || pressed > 0)

    private fun goOn() {
        removeCallbacks(nextFrame)
        if (isRunning) postDelayed(nextFrame, if (isLively) 33 else 60_000)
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
        setFloatUniform("weekday", time.dayOfWeek.value - 1f)
        setFloatUniform("charging", if (charging) 1f else 0f)
        setFloatUniform("dpSize", resources.displayMetrics.density / COARSE)
        setFloatUniform("homeHidden", hidden)
        setFloatUniform("menu", maxOf(hidden, sheetShown))
        setFloatUniform("menuKind", (if (hidden > 0) gesture else if (sheetShown > 0) Menu.SHEET else Menu.NONE).ordinal.toFloat())
        setFloatUniform("menuBox", if (hidden > 0) floatArrayOf(0f, 0f, width.toFloat(), height.toFloat()) else sheetBox)
        setFloatUniform("phoneTilt", tilt)
        setFloatUniform("finger", fingerX, fingerY, pressed)
        setColorUniform("paper", context.getColor(R.color.background))
        setColorUniform("ink", context.getColor(R.color.text))
        setValues(values)
    }

    /** The AI knows them by their order. */
    enum class Menu { NONE, PINNED, CATEGORIES, THINGS, SHEET }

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
