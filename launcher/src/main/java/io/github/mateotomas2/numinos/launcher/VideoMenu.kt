package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

/**
 * Your videos in the quick menu, and the sheets to organize them. [close] takes the menu away, [allow] opens YouTube if its
 * time for today is not over, and [onDone] hears when the last sheet closes.
 */
class VideoMenu(
    private val activity: Activity,
    private val close: () -> Unit = {},
    private val allow: (open: () -> Unit) -> Unit = { it() },
    private val onDone: () -> Unit = {},
) {
    private val videos = Videos(activity)

    /** The one on screen, if any. */
    var sheet: Sheet? = null
        private set

    /** The categories, each with its videos inside. Without categories, the videos themselves. */
    fun group(): AppCarousel.Group {
        videos.findTitles() // For the next time.
        val folders = videos.categories.map { it to videos.within(it) }.filter { it.second.isNotEmpty() }
        val others = videos.within(null)
        val rows = when {
            folders.isEmpty() -> rowsOf(null, others)
            others.isEmpty() -> folders.map { folder(it.first, it.second) }
            else -> folders.map { folder(it.first, it.second) } + folder(null, others)
        }
        return AppCarousel.Group(string(R.string.videos), null, false, rows + row(string(R.string.configure)) { showSettings() })
    }

    private fun folder(category: String?, inside: List<Video>) =
        AppCarousel.Item(null, nameOf(category), null, null, 1f, listOf(Action(string(R.string.open)) { close(); showAll(category) }), rowsOf(category, inside))

    /** A row that only does one thing. */
    private fun row(name: String, run: () -> Unit) = AppCarousel.Item(null, name, null, null, 1f, listOf(Action(name) { close(); run() }))

    private fun rowsOf(category: String?, inside: List<Video>): List<AppCarousel.Item> {
        val rows = inside.take(MOST).map { AppCarousel.Item(null, it.name, null, null, if (it.isSeen) SEEN else 1f, actionsOf(it)) }
        return if (inside.size > MOST) rows + row(string(R.string.all_videos)) { showAll(category) } else rows
    }

    private fun nameOf(category: String?) = category ?: string(R.string.others)

    /** Opening it is always the first. */
    private fun actionsOf(video: Video) = listOf(
        Action(string(R.string.open)) { allow { open(video) } },
        Action(string(R.string.categories)) { chooseCategories(video.key) },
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

    private fun delete(video: Video) = show(video.name) {
        text(string(R.string.delete_video))
        button(string(R.string.delete)) { videos.remove(video.key) }
        action(string(android.R.string.cancel)) {}
    }

    private fun showAll(category: String?) = show(nameOf(category)) {
        for (video in videos.within(category)) {
            action(video.name) { show(video) }
            if (video.isSeen) rows.getChildAt(rows.childCount - 1).alpha = SEEN
        }
    }

    private fun show(video: Video) = show(video.name) { actionsOf(video).forEach { action(it.name, it.run) } }

    /** Saves the link in a [text] and asks where. False if there is none. */
    fun add(text: String, subject: String? = null): Boolean {
        val link = Videos.linkIn(text) ?: return false
        val isNew = videos.find(Videos.keyOf(link)) == null
        val video = videos.add(link, Videos.titleIn(text, subject))
        if (isNew) chooseFirst(video) else chooseCategories(video.key)
        val asked = sheet
        videos.findTitles(isUrgent = true) {
            if (it.key == video.key && asked == sheet) asked?.findViewById<TextView>(R.id.title)?.text = it.name
        }
        return true
    }

    /** It is already saved, so to leave it there is nothing to do, and to move it, a tap. */
    private fun chooseFirst(video: Video) = show(video.name) {
        heading(string(R.string.saved_in))
        val chosen = video.categories.firstOrNull()
        for (category in videos.categories + null) choice(category ?: string(R.string.no_category), category == chosen) {
            putIn(video.key, category)
            dismiss()
        }
        action(string(R.string.new_category)) { askName(R.string.new_category) { putIn(video.key, videos.addCategory(it)) } }
        button(string(R.string.done)) {}
    }

    private fun putIn(key: String, category: String?) {
        videos.setCategories(key, listOfNotNull(category))
        videos.lastCategory = category
    }

    /** As many as you want. */
    private fun chooseCategories(key: String) {
        val video = videos.find(key) ?: return
        val chosen = video.categories.toMutableList()
        show(video.name) {
            heading(string(R.string.saved_in))
            for (category in videos.categories) choice(category, category in chosen) { row ->
                if (!chosen.remove(category)) chosen += category
                videos.setCategories(key, chosen)
                mark(row, category in chosen)
            }
            action(string(R.string.new_category)) { askName(R.string.new_category) { videos.setCategories(key, (chosen + videos.addCategory(it)).distinct()) } }
            button(string(R.string.done)) {}
        }
    }

    private fun showSettings(): Unit = show(string(R.string.videos)) {
        text(string(R.string.videos_about))
        action(string(R.string.add_copied_link), ::addCopied)
        heading(string(R.string.video_categories))
        for (category in videos.categories) action(category) { showCategory(category) }
        action(string(R.string.new_category)) {
            askName(R.string.new_category) {
                videos.addCategory(it)
                showSettings()
            }
        }
    }

    private fun addCopied() {
        val copied = activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()
        if (copied == null || !add(copied)) say(R.string.no_copied_link)
    }

    private fun showCategory(category: String): Unit = show(category) {
        val names = videos.categories
        action(string(R.string.rename)) {
            askName(R.string.rename, category) {
                videos.rename(category, it)
                showSettings()
            }
        }
        // It comes back, as it may have a long way to go.
        fun move(name: Int, by: Int) = action(string(name)) {
            videos.move(category, by)
            showCategory(category)
        }
        if (category != names.first()) move(R.string.move_up, -1)
        if (category != names.last()) move(R.string.move_down, 1)
        action(string(R.string.delete_category)) {
            videos.removeCategory(category)
            showSettings()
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

    private fun show(title: String, fill: Sheet.() -> Unit) {
        sheet?.dismiss()
        val next = Sheet(activity, title)
        sheet = next
        next.fill()
        next.setOnDismissListener { if (sheet == next) onDone() } // Otherwise another took its place.
        next.show()
    }

    private fun string(id: Int) = activity.getString(id)

    private fun say(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    companion object {
        const val YOUTUBE = "com.google.android.youtube"
        private const val MOST = 20 // More would not be readable in the column.
        private const val SEEN = 0.5f
    }
}
