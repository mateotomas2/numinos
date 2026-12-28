package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

/**
 * Your videos on a board, with their categories above, and the sheets to organize them. [close] takes the quick menu away,
 * [allow] opens YouTube if its time for today is not over, and [onDone] hears when the last sheet closes.
 */
class VideoMenu(
    private val activity: Activity,
    private val close: () -> Unit = {},
    private val allow: (open: () -> Unit) -> Unit = { it() },
    private val onDone: () -> Unit = {},
) {
    private val videos = Videos(activity)

    private var board: Board<Video>? = null
    private var pictures = Pictures()

    /** What is chosen above: all the videos, or only those of a [category], or of none if it is null. */
    private data class Tab(val isAll: Boolean, val category: String?)

    private var tab = ALL
    private var tabs = emptyList<Tab>()

    /** The one on screen, if any. */
    var sheet: Sheet? = null
        private set

    // LEAD: remove
    fun group(): AppCarousel.Group {
        val open = AppCarousel.Item(null, string(R.string.open), null, null, 1f, listOf(Action(string(R.string.open)) { close(); show() }))
        return AppCarousel.Group(string(R.string.videos), null, false, listOf(open))
    }

    fun show() {
        videos.findTitles { reload() }
        if (sheet?.isOpen == true) return reload()
        val next = CardSheet(activity, string(R.string.videos), ::reload)
        sheet = next
        val thumbnails = Pictures()
        pictures = thumbnails
        next.setOnDismissListener { thumbnails.close() }
        tab = ALL
        tabs = emptyList()
        board = Board(next.cards, R.layout.card_video, { it.key }, ::fill, { video -> allow { open(video) } }, ::showMenu) {
            videos.setOrder(it)
            reload()
        }
        next.setBar(R.string.add_copied_link, ::addCopied) {
            if (videos.categories.isNotEmpty()) text(string(R.string.tabs_about))
            action(string(R.string.new_category)) { askName(R.string.new_category) { videos.addCategory(it) } }
        }
        reload()
        next.show()
    }

    private fun reload() {
        val board = board ?: return
        val sheet = sheet as? CardSheet ?: return
        val all = videos.all
        val categories = videos.categories
        val now = listOf(ALL) + categories.map { Tab(false, it) } + if (all.any { it.category == null }) listOf(Tab(false, null)) else emptyList()
        if (tab !in now) tab = ALL
        if (now != tabs) {
            tabs = now
            sheet.tabs.removeAllViews()
            if (categories.isNotEmpty()) for (one in now) addTab(sheet, one)
        }
        for (i in 0 until sheet.tabs.childCount) sheet.tabs.getChildAt(i).isSelected = now[i] == tab
        val some = if (tab.isAll) all else all.filter { it.category == tab.category }
        board.show(some)
        sheet.sayNothing(if (all.isEmpty()) R.string.videos_none else if (some.isEmpty()) R.string.category_empty else null)
    }

    private fun addTab(sheet: CardSheet, one: Tab) {
        val view = activity.layoutInflater.inflate(R.layout.category_tab, sheet.tabs, false) as TextView
        view.text = if (one.isAll) string(R.string.all_videos) else one.category ?: string(R.string.no_category)
        view.setOnClickListener {
            tab = one
            sheet.cards.scrollTo(0, 0)
            reload()
        }
        if (one.category != null) view.setOnLongClickListener {
            showCategory(one.category)
            true
        }
        sheet.tabs.addView(view)
    }

    private fun fill(card: View, video: Video) {
        val title = card.findViewById<TextView>(R.id.title)
        title.text = video.name
        for (part in listOf(title, card.findViewById<View>(R.id.frame))) part.alpha = if (video.isSeen) SEEN else 1f
        pictures.show(video.key, card.findViewById(R.id.picture), { Thumbnails.of(activity.applicationContext, video) })
    }

    private fun showMenu(video: Video) {
        show(video.name) { actionsOf(video).forEach { action(it.name, it.run) } }
    }

    /** Opening it is always the first. */
    private fun actionsOf(video: Video) = listOf(
        Action(string(R.string.open)) { allow { open(video) } },
        Action(string(R.string.category)) { chooseCategory(video) },
        Action(string(if (video.isSeen) R.string.mark_unseen else R.string.mark_seen)) { videos.setSeen(video.key, !video.isSeen) },
        Action(string(R.string.share)) { share(video) },
        Action(string(R.string.delete)) { delete(video) },
    )

    /** In YouTube or, without it, in the browser. */
    private fun open(video: Video) {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(video.link))
        if (start(Intent(view).setPackage(YOUTUBE)) || start(view)) return
        close()
        say(R.string.video_unopened)
    }

    private fun start(intent: Intent) = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private fun share(video: Video) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, video.link).putExtra(Intent.EXTRA_SUBJECT, video.title)
        start(Intent.createChooser(send, null))
    }

    private fun delete(video: Video) {
        show(video.name) {
            text(string(R.string.delete_video))
            button(string(R.string.delete)) { videos.remove(video.key) }
            action(string(android.R.string.cancel)) {}
        }
    }

    /** Saves the link in a [text] and asks where. False if there is none. */
    fun add(text: String, subject: String? = null): Boolean {
        val link = Videos.linkIn(text) ?: return false
        val video = videos.add(link, Videos.titleIn(text, subject))
        val asked = chooseCategory(video)
        videos.findTitles(isUrgent = true) {
            if (it.key == video.key) asked.findViewById<TextView>(R.id.title).text = it.name
            reload()
        }
        return true
    }

    /** It is already saved, so to leave it there is nothing to do, and to move it, a tap. */
    private fun chooseCategory(video: Video) = show(video.name) {
        heading(string(R.string.saved_in))
        val chosen = video.category
        for (category in videos.categories + null) choice(category ?: string(R.string.no_category), category == chosen) {
            putIn(video.key, category)
            dismiss()
        }
        action(string(R.string.new_category)) { askName(R.string.new_category) { putIn(video.key, videos.addCategory(it)) } }
        button(string(R.string.done)) {}
    }

    private fun putIn(key: String, category: String?) {
        videos.setCategory(key, category)
        videos.lastCategory = category
    }

    private fun addCopied() {
        val copied = activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()
        if (!tab.isAll) videos.lastCategory = tab.category // Where you are looking.
        if (copied == null || !add(copied)) say(R.string.no_copied_link)
    }

    private fun showCategory(category: String) {
        val names = videos.categories
        show(category) {
            action(string(R.string.rename)) {
                askName(R.string.rename, category) {
                    val name = videos.rename(category, it)
                    if (tab.category == category) tab = Tab(false, name)
                }
            }
            // It comes back, as it may have a long way to go.
            fun move(name: Int, by: Int) = action(string(name)) {
                videos.move(category, by)
                reload()
                showCategory(category)
            }
            if (category != names.first()) move(R.string.move_before, -1)
            if (category != names.last()) move(R.string.move_after, 1)
            action(string(R.string.delete_category)) { videos.removeCategory(category) }
        }
    }

    private fun askName(title: Int, current: String = "", onName: (String) -> Unit) = show(string(title)) {
        val name = add<EditText>(R.layout.category_name)
        name.append(current) // Leaves the cursor at the end.
        fun save() {
            if (name.text.isNotBlank()) onName(name.text.toString().trim())
        }
        name.setOnEditorActionListener { _, _, _ -> dismiss(); save(); true }
        button(string(R.string.save), ::save)
        @Suppress("DEPRECATION") // Before Android 11 there is no other way to make room for the keyboard.
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        name.requestFocus()
    }

    /** Over the board or, when it is not there, by itself. */
    private fun show(title: String, fill: Sheet.() -> Unit): Sheet {
        (sheet as? CardSheet)?.takeIf { it.isOpen }?.let { return it.over(title, fill) }
        sheet?.dismiss()
        val next = Sheet(activity, title)
        sheet = next
        next.fill()
        next.setOnDismissListener { if (sheet == next) onDone() } // Otherwise another took its place.
        next.show()
        return next
    }

    private fun string(id: Int) = activity.getString(id)

    private fun say(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    companion object {
        const val YOUTUBE = "com.google.android.youtube"
        private const val SEEN = 0.5f
        private val ALL = Tab(true, null)
    }
}
