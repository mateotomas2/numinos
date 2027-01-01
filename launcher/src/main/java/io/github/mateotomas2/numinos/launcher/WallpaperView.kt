package io.github.mateotomas2.numinos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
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

/** Paints the scene of the chosen [Style] while the home screen is in sight. It paints few pixels, few times a second, and Android enlarges them. */
class WallpaperView(context: Context, attrs: AttributeSet?) : View(context, attrs), SensorEventListener {
    private val styles = Styles(context)
    private val paint = Paint()
    /** The one that shows, or null for one without a scene. */
    var current: Style? = null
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

    /** How much a gesture menu takes the place of the home screen, up to 1. */
    private var hidden = 0f
    private var gesture = Menu.NONE

    /** Those from the bottom, in windows of their own: where each one is and how open. One may be leaving as another comes. */
    private val sheets = LinkedHashMap<Any, FloatArray>()
    private val sheetShown get() = sheets.values.maxOfOrNull { it[4] } ?: 0f
    private val sheetBox get() = sheets.values.lastOrNull()?.copyOf(4) ?: FloatArray(4)

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val felt = floatArrayOf(0f, 1f)
    private val tilt = floatArrayOf(0f, 1f)
    private var charging = false

    /** What is behind the menus that are open, painted by the background. */
    val papers = mutableSetOf<Drawable>()

    /** Told how much of a menu from the bottom there is, up to 1. */
    var onSheet: (Float) -> Unit = {}

    /** For a picture that others will see. */
    var hidesPhoto = false
    private var photo = BitmapShader(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    private var photoIs: Any? = null // Which one is ready.
    private val photoSize = floatArrayOf(1f, 1f, 0f) // The last one says if it is yours.

    /** What it knows of the texts over it. */
    var words: HomeWords? = null

    /** How much you used the phone today, up to 1. */
    var screenTime = 0f

    private val working = Runnable(styles::worked)
    private var isPainted = false // Since [working] waits.
    private val nextFrame = Runnable {
        now = SystemClock.uptimeMillis()
        val step = if (isStill) 1f else ((now - lastFrame) / 400f).coerceIn(0f, 1f)
        lastFrame = now
        if (current?.usesTilt == true && isRunning) reallyTilted()
        pressed = if (isPressed) (pressed + step).coerceAtMost(1f) else (pressed - step).coerceAtLeast(0f)
        if (Build.VERSION.SDK_INT >= 33) current?.let { words?.prepare(it, ::fill) }
        papers.forEach { it.invalidateSelf() }
        invalidate()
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
        val chosen = styles.current.takeIf { it.code.isNotEmpty() }
        visibility = visibleIf(chosen != null && StyleCode.IS_POSSIBLE)
        isStill = context.getSystemService(PowerManager::class.java).isPowerSaveMode || !ValueAnimator.areAnimatorsEnabled()
        if (chosen == null || Build.VERSION.SDK_INT < 33) {
            current = null
            paint.shader = null
            tellSheet()
            return stop()
        }
        if (chosen.whole != current?.whole) {
            val shader = if (styles.startTrying()) runCatching { StyleCode.compile(chosen) }.getOrNull() else null
            if (shader == null) {
                styles.current = OurStyles.PLAIN
                current = null
                visibility = GONE
                Toast.makeText(context, R.string.wallpaper_failed, Toast.LENGTH_LONG).show()
                return stop()
            }
            paint.shader = shader
            tellSheet()
            removeCallbacks(working)
            isPainted = false
            postDelayed(working, 5_000)
        }
        current = chosen // Also when only its times a second have changed.
        values = styles.valuesFor(chosen)
        if (chosen.hasPhoto) loadPhoto(chosen)
        val power = context.getSystemService(BatteryManager::class.java)
        battery = power.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100) / 100f
        charging = power.isCharging
        sensors.unregisterListener(this)
        if (chosen.usesTilt && !isStill) sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        isRunning = true
        nextFrame.run()
        postDelayed(again, 120) // Once the texts have their place.
    }

    private fun loadPhoto(one: Style) {
        val own = styles.photoOf(one).takeIf { !hidesPhoto && it.exists() }
        val key = own?.lastModified() ?: 0L
        if (photoIs == one.name to key) return
        val yours = own?.let { BitmapFactory.decodeFile(it.path) }
        val picture = yours ?: BitmapFactory.decodeResource(resources, R.drawable.photo_galaxy)
        photo = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        floatArrayOf(picture.width.toFloat(), picture.height.toFloat(), if (yours != null) 1f else 0f).copyInto(photoSize)
        photoIs = one.name to key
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
        val now = floatArrayOf(left / COARSE, top / COARSE, right / COARSE, bottom / COARSE, shown)
        if (now.contentEquals(sheets[menu])) return
        sheets[menu] = now
        tellSheet()
        soon()
    }

    private fun tellSheet() = onSheet(if (current == null) 0f else sheetShown)

    /** [menu] is no longer there. */
    fun leave(menu: Any) {
        if (sheets.remove(menu) == null) return
        tellSheet()
        soon()
    }

    /** A frame as soon as there can be one, however many times it is asked for. */
    fun soon() {
        if (!isRunning) return invalidate()
        removeCallbacks(nextFrame)
        // A menu that opens asks for it more often than a scene can be painted.
        postDelayed(nextFrame, (lastFrame + LEAST_BETWEEN - SystemClock.uptimeMillis()).coerceIn(0, LEAST_BETWEEN))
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
        if (isPainted) { // You left before the time was over. Android may end the process now, and the style is not to blame.
            isPainted = false
            removeCallbacks(working)
            styles.worked()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (removeCallbacks(working)) styles.worked() // It was left before the time was over, not taken down.
    }

    /** Sees every touch, and takes none. */
    fun touch(event: MotionEvent) {
        if (current?.usesFinger != true) return
        isPressed = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        fingerX = event.x / COARSE
        fingerY = event.y / COARSE
        if (isRunning && !isLively) soon()
    }

    override fun onDraw(canvas: Canvas) {
        val shader = paint.shader
        if (current == null || Build.VERSION.SDK_INT < 33 || shader !is RuntimeShader) return
        give(shader)
        paint.renew(shader)
        canvas.drawPaint(paint)
        isPainted = true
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
        val paper = context.tinted(R.attr.paper)
        canvas.drawColor(((hidden * BEHIND_MENU * 255).toInt() shl 24) or (paper and 0xFFFFFF))
    }

    /** If there is something new to paint all the time. Otherwise it spares the battery. */
    private val isLively get() = !isStill && (current?.isMoving == true || pressed > 0)

    private fun goOn() {
        removeCallbacks(nextFrame)
        if (isRunning) postDelayed(nextFrame, if (!isLively) 60_000 else if (pressed > 0) 33 else 1000L / (current?.frames ?: 30))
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
        setColorUniform("paper", context.tinted(R.attr.paper))
        setColorUniform("ink", context.getColor(R.color.text))
        for ((control, value) in values) if (control.isColor) setColorUniform(control.key, value.toInt()) else setFloatUniform(control.key, value.toFloat())
        setInputShader("photo", photo)
        setFloatUniform("photoSize", photoSize)
    }

    /** The AI knows them by their order. */
    enum class Menu { NONE, PINNED, CATEGORIES, THINGS, SHEET }

    companion object {
        internal const val COARSE = 2 // How many pixels of the screen, at each side, are one of these.
        private const val LEAST_BETWEEN = 24L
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
