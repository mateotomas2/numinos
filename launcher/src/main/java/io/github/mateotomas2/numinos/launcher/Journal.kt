package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate

/** The journal: a Markdown file for each day with something written, and the questions that you can add to a page. Only for the main thread. */
class Journal(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("journal", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "journal")

    /** Those with something written. */
    val days: Set<LocalDate>
        get() = folder.list().orEmpty().filter { it.endsWith(END) }.mapNotNull { runCatching { LocalDate.parse(it.removeSuffix(END)) }.getOrNull() }.toSet()

    /** Its Markdown, or nothing if there is no page. */
    fun read(day: LocalDate): String = try {
        AtomicFile(fileOf(day)).readFully().decodeToString()
    } catch (_: FileNotFoundException) {
        ""
    }

    /** Another one each time the page changes. */
    fun stampOf(day: LocalDate) = fileOf(day).run { "${lastModified()}|${length()}" }

    /** An empty page goes away. */
    @Throws(IOException::class)
    fun save(day: LocalDate, markdown: String) {
        val file = AtomicFile(fileOf(day))
        if (markdown.isBlank()) return file.delete()
        folder.mkdirs()
        val out = file.startWrite()
        try {
            out.write(markdown.toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    /** A few to begin with, until you change them. */
    var questions: List<String>
        get() = prefs.getString("questions", null)?.lines()?.filter { it.isNotEmpty() } ?: context.resources.getStringArray(R.array.journal_questions).toList()
        set(value) = prefs.edit { putString("questions", value.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")) }

    private fun fileOf(day: LocalDate) = File(folder, fileNameOf(day))

    companion object {
        private const val END = ".md"

        fun fileNameOf(day: LocalDate) = "$day$END"
    }
}
