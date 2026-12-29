package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Color
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.navigator.util.DirectionalNavigationAdapter
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import kotlin.math.roundToInt

/** A book, page by page, for one thumb: tap a side to turn the page, the middle for the menu, and drag the line below to go far. */
@OptIn(ExperimentalReadiumApi::class)
class ReaderActivity : FragmentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    private val books by lazy { Books(this) }
    private lateinit var path: String
    private lateinit var bar: PageBar
    private lateinit var preview: TextView
    private var publication: Publication? = null
    private var reader: EpubNavigatorFragment? = null
    private var pages = emptyList<Locator>() // About as long as those on paper, whatever the size of the letters.
    private var chapters = emptyList<String>() // The one of each page.

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null) // It opens the book again, so Android must not try to bring the reader back itself.
        path = intent.getStringExtra(BOOK) ?: return finish()
        title = intent.getStringExtra(TITLE)
        setContentView(R.layout.reader)
        findViewById<View>(R.id.root).keepClearOfSystemBars()
        preview = findViewById(R.id.preview)
        preview.text = title // Until it opens.
        bar = findViewById(R.id.pages)
        bar.onMoved = ::showPreview
        bar.onChosen = { page ->
            preview.visibility = View.GONE
            if (page != null) {
                bar.page = page
                reader?.go(pages[page], animated = false)
            }
        }
        findViewById<View>(R.id.open_menu).setOnClickListener { showMenu() }
        lifecycleScope.launch { open() }
    }

    /** Another book was chosen with this one still open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(BOOK) in listOf(null, path)) return
        setIntent(intent)
        recreate()
    }

    private suspend fun open() {
        val opened = withContext(Dispatchers.IO) {
            // The reader needs the positions at once, and would stop the screen to count them.
            read()?.also {
                publication = it
                pages = it.positions()
            }
        }
        if (opened == null) {
            Toast.makeText(this, R.string.book_unreadable, Toast.LENGTH_LONG).show()
            return finish()
        }
        chapters = chaptersOf(opened)
        lifecycle.withStarted { show(opened) } // Android accepts no new fragments in the background.
    }

    private suspend fun read(): Publication? {
        val http = DefaultHttpClient()
        val retriever = AssetRetriever(contentResolver, http)
        val url = if (path.startsWith("content:")) Uri.parse(path).toAbsoluteUrl() else File(path).toUrl(isDirectory = false)
        val asset = retriever.retrieve(url ?: return null).getOrElse { return null }
        val opened = PublicationOpener(DefaultPublicationParser(this, http, retriever, null)).open(asset, allowUserInteraction = false).getOrElse { return null }
        if (!isDestroyed) return opened
        opened.close() // You left meanwhile.
        return null
    }

    private fun show(opened: Publication) {
        supportFragmentManager.fragmentFactory = EpubNavigatorFactory(opened).createFragmentFactory(
            initialLocator = books.place(path)?.let { Locator.fromJSON(JSONObject(it)) },
            initialPreferences = preferences(),
            listener = object : EpubNavigatorFragment.Listener {
                override fun onExternalLinkActivated(url: AbsoluteUrl) = Unit // Reading stays in the book.
            },
            configuration = EpubNavigatorFragment.Configuration {
                shouldApplyInsetsPadding = false // The whole screen already keeps clear.
                servedAssets = listOf("fonts/.*")
                addFontFamilyDeclaration(NUNITO) {
                    addFontFace {
                        addSource("fonts/nunito.ttf")
                        setFontWeight(200..1000)
                    }
                }
            },
        )
        supportFragmentManager.beginTransaction().add(R.id.book, EpubNavigatorFragment::class.java, Bundle(), "reader").commitNow()
        val shown = supportFragmentManager.findFragmentByTag("reader") as EpubNavigatorFragment
        reader = shown
        shown.addInputListener(DirectionalNavigationAdapter(shown, horizontalEdgeThresholdPercent = SIDES, animatedTransition = true))
        shown.addInputListener(object : InputListener {
            override fun onTap(event: TapEvent): Boolean {
                showMenu()
                return true
            }
        })
        preview.visibility = View.GONE
        bar.total = pages.size
        lifecycleScope.launch {
            shown.currentLocator.collect { place -> place.locations.position?.let { bar.page = (it - 1).coerceIn(pages.indices) } }
        }
    }

    private fun preferences() = EpubPreferences(
        scroll = false,
        fontSize = books.letterSize.toDouble(),
        fontFamily = NUNITO,
        theme = if (isNight) Theme.DARK else Theme.LIGHT,
        backgroundColor = Color(getColor(R.color.background)),
        textColor = Color(getColor(R.color.text)),
    )

    private val isNight get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun contents(opened: Publication): List<Pair<Link, Int>> = buildList {
        fun add(links: List<Link>, depth: Int) {
            for (link in links) {
                if (link.title != null) add(link to depth)
                add(link.children, depth + 1)
            }
        }
        add(opened.tableOfContents, 0)
    }

    private val Link.file get() = url().removeFragment().toString()

    /** The contents only say where a chapter starts, so the pages after it are its own too. */
    private fun chaptersOf(opened: Publication): List<String> {
        val starts = contents(opened).reversed().associate { (link, _) -> link.file to link.title!! } // The first one of each file wins.
        var last = ""
        return pages.map { page -> (starts[page.href.removeFragment().toString()] ?: last).also { last = it } }
    }

    private fun showPreview(page: Int) {
        val number = getString(R.string.page_of, page + 1, pages.size)
        val text = if (chapters[page].isEmpty()) number else "${chapters[page]}\n$number"
        if (preview.text.lines().first() != text.lines().first()) preview.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        preview.text = text
        preview.visibility = View.VISIBLE
    }

    /** The size of the letters and the contents. */
    private fun showMenu() {
        val opened = publication ?: return
        val reader = reader ?: return
        Sheet(this, title.toString()).run {
            addLetterSize()
            val contents = contents(opened)
            if (contents.isNotEmpty()) heading(getString(R.string.contents))
            val here = contents.indexOfFirst { (link, _) -> link.title == chapters.getOrNull(bar.page) }
            contents.forEachIndexed { i, (link, depth) ->
                choice("    ".repeat(depth) + link.title, i == here) {
                    dismiss()
                    opened.locatorFromLink(link)?.let { reader.go(it, animated = false) }
                }
            }
            show()
        }
    }

    private fun Sheet.addLetterSize() {
        val row = add<View>(R.layout.sheet_amount)
        row.findViewById<TextView>(R.id.amount_title).setText(R.string.letter_size)
        val number = row.findViewById<TextView>(R.id.number)
        fun showSize() {
            number.text = getString(R.string.percent, (books.letterSize * 100).roundToInt())
        }
        showSize()
        row.findViewById<SeekBar>(R.id.bar).run {
            contentDescription = getString(R.string.letter_size)
            max = LARGEST - SMALLEST
            progress = (books.letterSize * 10).roundToInt() - SMALLEST
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    books.letterSize = (SMALLEST + progress) / 10f
                    showSize()
                    reader?.submitPreferences(preferences())
                }
            })
        }
    }

    override fun onStop() {
        reader?.let { books.setPlace(path, it.currentLocator.value.toJSON().toString()) }
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        publication?.close()
    }

    companion object {
        const val BOOK = "book"
        const val TITLE = "title"
        private const val SIDES = 0.4 // How much of the screen each one takes. The rest opens the menu.
        private const val SMALLEST = 7 // Tenths of the usual size.
        private const val LARGEST = 22
        private val NUNITO = FontFamily("Nunito")

        /** Any book, in the reader that it needs. */
        fun open(context: Context, book: Book) {
            val reader = if (book.isPdf) PdfActivity::class.java else ReaderActivity::class.java
            context.startActivity(Intent(context, reader).putExtra(BOOK, book.path).putExtra(TITLE, book.title))
        }
    }
}
