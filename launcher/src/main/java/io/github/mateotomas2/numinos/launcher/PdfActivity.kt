package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.RectF
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** A PDF, handled like the other books in [ReaderActivity], which opens it. */
class PdfActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    private val books by lazy { Books(this) }
    private lateinit var path: String
    private lateinit var bar: PageBar
    private lateinit var preview: TextView
    private lateinit var pages: PageView
    private lateinit var pdf: PdfFile
    private var isOpen = false
    private var isDark = true // At night. Scans and photos look bad.

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        path = intent.getStringExtra(ReaderActivity.BOOK) ?: return finish()
        title = intent.getStringExtra(ReaderActivity.TITLE)
        setContentView(R.layout.reader)
        findViewById<View>(R.id.root).keepClearOfSystemBars()
        preview = findViewById(R.id.preview)
        preview.text = title // Until it opens.
        pages = PageView(this, lifecycleScope)
        findViewById<FrameLayout>(R.id.book).addView(pages)
        bar = findViewById(R.id.pages)
        pages.onTurned = { bar.page = it }
        pages.onMenu = ::showMenu
        bar.onMoved = ::showPreview
        bar.onChosen = { page ->
            preview.visibility = View.GONE
            if (page != null) {
                bar.page = page
                pages.goTo(page)
            }
        }
        findViewById<View>(R.id.open_menu).run {
            contentDescription = getString(R.string.pdf_menu)
            setOnClickListener { showMenu() }
        }
        pdf = PdfFile(applicationContext, path)
        lifecycleScope.launch { open() }
    }

    /** Another book was chosen with this one still open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(ReaderActivity.BOOK) in listOf(null, path)) return
        setIntent(intent)
        recreate()
    }

    private suspend fun open() {
        val place = books.place(path)?.let(::JSONObject)
        val options = place?.optJSONObject("pdf")
        pages.hidesMargins = options?.optBoolean("hides_margins", true) ?: true
        isDark = options?.optBoolean("dark", true) ?: true
        pdf.common = options?.optJSONArray("common")?.run { RectF(at(0), at(1), at(2), at(3)) }
        val total = try {
            pdf.open()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return leave(if (e is SecurityException) R.string.book_password else R.string.book_unreadable)
        } catch (_: OutOfMemoryError) {
            return leave(R.string.book_unreadable)
        }
        isOpen = true
        val page = ((place?.optJSONObject("locations")?.optInt("position", 1) ?: 1) - 1).coerceIn(0, total - 1)
        showColors()
        bar.total = total
        bar.page = page
        pages.show(pdf, total, page)
        preview.visibility = View.GONE
    }

    private fun JSONArray.at(i: Int) = getDouble(i).toFloat()

    private fun leave(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private val isNight get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun showColors() {
        val background = getColor(R.color.background)
        pages.colors = when {
            !isNight -> PageColors.light(background)
            isDark -> PageColors.dark(background, getColor(R.color.text))
            else -> null
        }
    }

    private fun showPreview(page: Int) {
        if (preview.visibility != View.VISIBLE) preview.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        preview.text = getString(R.string.page_of, page + 1, bar.total)
        preview.visibility = View.VISIBLE
    }

    private fun showMenu() {
        if (!isOpen) return
        Sheet(this, title.toString()).run {
            text(getString(R.string.pdf_about))
            choice(getString(R.string.pdf_margins), pages.hidesMargins) { row ->
                pages.hidesMargins = !row.isSelected
                mark(row, pages.hidesMargins)
            }
            if (isNight) choice(getString(R.string.pdf_dark), isDark) { row ->
                isDark = !row.isSelected
                mark(row, isDark)
                showColors()
            }
            show()
        }
    }

    /** In the same form as the other reader, for [Books.progress], with what you chose for this book. */
    override fun onStop() {
        if (isOpen) {
            val read = if (bar.total > 1) pages.page / (bar.total - 1.0) else 1.0
            val options = JSONObject().put("hides_margins", pages.hidesMargins).put("dark", isDark)
            pdf.common?.run { options.put("common", JSONArray(listOf(left, top, right, bottom).map { it.toDouble() })) }
            val locations = JSONObject().put("position", pages.page + 1).put("totalProgression", read)
            books.setPlace(path, JSONObject().put("locations", locations).put("pdf", options).toString())
        }
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::pdf.isInitialized) pdf.close()
    }
}
