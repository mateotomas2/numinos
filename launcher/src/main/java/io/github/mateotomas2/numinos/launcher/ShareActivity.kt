package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import java.io.IOException

/** Gets the text that other apps share with NuminOS. A YouTube link is for the videos, and anything else is a new note, also a long text with such a link. */
class ShareActivity : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(LetterSize.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        if (savedInstanceState != null || intent.action != Intent.ACTION_SEND || text.isNullOrEmpty()) return finish()
        if (text.length < LONG && addVideo(text, subject)) return
        try {
            Notes(this).save(null, noteOf(text, subject))
            Toast.makeText(this, R.string.note_saved, Toast.LENGTH_SHORT).show()
        } catch (_: IOException) {
            Toast.makeText(this, R.string.note_not_saved, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    /** True if the text has a YouTube link. Then the videos ask where to save it, over this activity, and finish it. */
    private fun addVideo(text: String, subject: String?) = Videos.addShared(this, text, subject, onDone = ::finish)

    companion object {
        private const val LONG = 300

        /** Browsers send the name of the page apart from its address. */
        internal fun noteOf(text: String, subject: String?): String {
            val title = subject?.replace('\n', ' ')?.trim().orEmpty()
            return if (title.isEmpty() || title in text) text else "# $title\n\n$text"
        }
    }
}
