package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Paints the home screen as it looks now, with made-up apps, so that the model can see what it has done and nothing of yours. */
object HomePicture {
    private const val WIDTH = 540 // Enough to judge it, and cheap to send.
    private val APPS = listOf("Luna", "Bosque", "Río", "Nube", "Arena", "Faro", "Viento", "Piedra", "Isla", "Lluvia", "Nido", "Cala", "Duna", "Eco", "Sol")

    /** Writes it in [folder], with your photo only if it [isYours] alone. On the main thread, except for the slow part. */
    @Throws(IOException::class)
    suspend fun take(base: Context, folder: File, hasMenu: Boolean = false, isYours: Boolean = false): File {
        val look = Look(base)
        val context = ContextThemeWrapper(Look.wrap(base), R.style.Launcher).also { look.dress(it.theme) }
        val metrics = context.resources.displayMetrics
        val root = LayoutInflater.from(context).inflate(R.layout.home, null)
        val wallpaper = root.findViewById<WallpaperView>(R.id.wallpaper)
        wallpaper.setLayerType(View.LAYER_TYPE_NONE, null) // Without a window there are no layers.
        for (id in listOf(R.id.hint, R.id.update, R.id.search)) root.findViewById<View>(id).visibility = View.GONE
        // Without a window the clocks don't look at the time.
        val now = System.currentTimeMillis()
        root.findViewById<TextClock>(R.id.time_now).run { text = DateFormat.format(if (is24HourModeEnabled) format24Hour else format12Hour, now) }
        root.findViewById<TextClock>(R.id.date).text = DateFormat.format(DateFormat.getBestDateTimePattern(context.resources.configuration.locales[0], "EEEdMMM"), now)
        root.findViewById<TextView>(R.id.usage).run {
            text = context.getString(R.string.usage_beside, context.duration(83 * 60_000L))
            visibility = View.VISIBLE
        }
        val settings = HomeSettings(base.getSharedPreferences("launcher", Context.MODE_PRIVATE))
        root.findViewById<TextView>(R.id.phrase).run {
            text = settings.phrase
            textSize = settings.phraseSize.toFloat()
            visibility = visibleIf(settings.phrase != null)
        }
        wallpaper.hidesPhoto = !isYours
        wallpaper.screenTime = 0.35f
        wallpaper.start()
        val home = HomeLook(root, wallpaper).also { it.show() }
        val recent = root.findViewById<LinearLayout>(R.id.recent)
        val count = if (settings.shown == HomeSettings.Shown.NONE) 0 else settings.count // As many as there really are.
        for ((i, name) in APPS.take(count).withIndex()) {
            val used = 1f * i / count
            val strength = home.strengthAfter(used)
            val row = LayoutInflater.from(context).inflate(R.layout.recent_row, recent, false)
            row.findViewById<TextView>(R.id.label).run {
                text = name
                alpha = strength
            }
            row.findViewById<TextView>(R.id.time).alpha = (1 + strength) / 2
            row.findViewById<TextView>(R.id.time).text = context.duration((used * 60).toInt() * 60_000L)
            row.setTag(R.id.usage, used)
            recent.addView(row)
        }
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        home.fit() // Now that the clock has been measured.
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        if (hasMenu) root.showMenu(wallpaper)
        wallpaper.refresh() // Now that the texts have their place.

        val small = height * WIDTH / width
        val reader = ImageReader.newInstance(WIDTH, small, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_CPU_READ_OFTEN or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val renderer = HardwareRenderer()
        try {
            val node = RenderNode("home").apply { setPosition(0, 0, WIDTH, small) }
            node.beginRecording().run {
                scale(WIDTH / width.toFloat(), WIDTH / width.toFloat())
                drawColor(context.tinted(R.attr.paper))
                root.draw(this)
            }
            node.endRecording()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            wallpaper.stop()
            Styles(base).worked() // The view has no window to say it from.
            return withContext(Dispatchers.IO) {
                var image: Image? = null
                for (attempt in 1..40) {
                    image = reader.acquireNextImage()
                    if (image != null) break
                    delay(50)
                }
                val file = Media.newFile(folder, "jpg")
                (image ?: throw IOException("nothing was painted")).use { it.toBitmap() }.let { picture ->
                    file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                }
                file
            }
        } finally {
            wallpaper.stop()
            renderer.destroy()
            reader.close()
        }
    }

    /** As one of those that come from the bottom, with made-up lines. */
    private fun View.showMenu(wallpaper: WallpaperView) {
        val sheet = LayoutInflater.from(context).inflate(R.layout.sheet, this as ViewGroup, false)
        val panel = sheet.findViewById<View>(R.id.panel)
        sheet.findViewById<TextView>(R.id.title).text = context.getString(R.string.settings)
        val rows = sheet.findViewById<LinearLayout>(R.id.rows)
        for (name in listOf(R.string.settings_apps, R.string.phrase, R.string.style, R.string.letter_size, R.string.gestures)) {
            LayoutInflater.from(context).inflate(R.layout.sheet_row, rows, true)
            rows.getChildAt(rows.childCount - 1).findViewById<TextView>(R.id.label).text = context.getString(name)
        }
        addView(sheet)
        val exact = View.MeasureSpec.EXACTLY
        measure(View.MeasureSpec.makeMeasureSpec(width, exact), View.MeasureSpec.makeMeasureSpec(height, exact))
        layout(0, 0, width, height)
        if (Build.VERSION.SDK_INT >= 33 && wallpaper.current?.hasMenu == true) panel.background = MenuPaper(panel, wallpaper) else panel.background.mutate().alpha = Sheet.SEE_THROUGH
        wallpaper.follow(panel, 0f, panel.top.toFloat(), width.toFloat(), height.toFloat(), 1f)
    }

    private fun Image.toBitmap(): Bitmap {
        val plane = planes[0]
        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        return Bitmap.createBitmap(padded, 0, 0, width, height)
    }
}
