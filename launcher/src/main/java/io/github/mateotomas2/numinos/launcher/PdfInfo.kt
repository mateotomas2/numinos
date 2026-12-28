package io.github.mateotomas2.numinos.launcher

import java.io.File
import java.io.RandomAccessFile

/** What a PDF says about itself, read from its ends without opening it as a whole. */
object PdfInfo {
    private const val HEADER = 1024 // Bytes. Some have a little of something else first.
    private const val END = 128 * 1024
    private const val LONGEST = 300 // Letters.

    /** Titles that come from the program that made the file and say nothing. */
    private val USELESS = Regex(
        """microsoft (word|powerpoint|excel)\b.*|(untitled|sin t[ií]tulo|document[o]?|title|t[ií]tulo|layout|presentaci[oó]n( de powerpoint)?|powerpoint presentation|slide)[ _-]*\d*|.*\.(docx?|pptx?|xlsx?|odt|rtf|txt|pdf|indd|qxd|tex|dvi|ps|p65|pmd|cdr|html?|jpe?g|png|tiff?)|https?:.*|[^\p{L}]*|.{1,2}""",
        RegexOption.IGNORE_CASE,
    )

    fun isPdf(file: File) = file.inputStream().use { input ->
        val start = ByteArray(HEADER)
        val count = input.read(start).coerceAtLeast(0)
        "%PDF-" in String(start, 0, count, Charsets.ISO_8859_1)
    }

    fun read(file: File): BookInfo = RandomAccessFile(file, "r").use { opened ->
        fun part(from: Long, size: Long) = ByteArray(size.toInt()).also {
            opened.seek(from)
            opened.readFully(it)
        }.toString(Charsets.ISO_8859_1)
        val size = opened.length()
        val end = part((size - END).coerceAtLeast(0), size.coerceAtMost(END.toLong()))
        // Where it starts matters only if the end does not say it, as in those made to be seen while they download.
        about(end) ?: about(part(0, size.coerceAtMost(END.toLong())) + "\n" + end) ?: BookInfo(null, "", isPdf = true)
    }

    /** Null if this part of the file does not have it. */
    private fun about(text: String): BookInfo? {
        if (Regex("""/Encrypt\s+\d""").containsMatchIn(text)) return null // Its texts are too.
        val (number, version) = Regex("""/Info\s+(\d+)\s+(\d+)\s+R""").findAll(text).lastOrNull()?.destructured ?: return null
        val start = Regex("""(?<!\d)$number\s+$version\s+obj""").findAll(text).lastOrNull()?.range?.last ?: return null
        val info = text.substring(start + 1).substringBefore("endobj")
        val title = value(info, "Title")?.takeUnless(USELESS::matches)
        // With a title like those, the author is often the name of a computer.
        return BookInfo(title, if (title == null) "" else value(info, "Author").orEmpty(), isPdf = true)
    }

    private fun value(info: String, name: String): String? {
        val from = Regex("""/$name\s*(?=[(<])""").find(info)?.range?.last?.plus(1) ?: return null
        val bytes = if (info[from] == '(') literal(info, from + 1) else hexadecimal(info.substring(from + 1).substringBefore('>'))
        val text = when {
            bytes.startsWith("\u00FE\u00FF") -> String(bytes.drop(2).toByteArray(Charsets.ISO_8859_1), Charsets.UTF_16BE)
            bytes.startsWith("\u00EF\u00BB\u00BF") -> String(bytes.drop(3).toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
            else -> String(bytes.toByteArray(Charsets.ISO_8859_1), charset("windows-1252"))
        }
        return text.replace(Regex("""[\s\p{Cntrl}]+"""), " ").trim().takeIf { it.isNotEmpty() && it.length <= LONGEST && '\uFFFD' !in it }
    }

    /** Up to its closing bracket, with one letter for each byte. */
    private fun literal(text: String, from: Int) = buildString {
        var i = from
        var depth = 0
        while (i < text.length) {
            val letter = text[i++]
            if (letter == ')' && depth-- == 0) break
            if (letter == '(') depth++
            if (letter != '\\' || i >= text.length) {
                append(letter)
                continue
            }
            when (val escaped = text[i++]) {
                'n', 'r', 't', 'b', 'f' -> append(' ')
                '\n' -> Unit
                '\r' -> if (text.getOrNull(i) == '\n') i++
                in '0'..'7' -> {
                    val digits = escaped + text.substring(i).take(2).takeWhile { it in '0'..'7' }
                    i += digits.length - 1
                    append((digits.toInt(8) and 255).toChar())
                }
                else -> append(escaped)
            }
        }
    }

    private fun hexadecimal(text: String) =
        text.filter { it.digitToIntOrNull(16) != null }.chunked(2).joinToString("") { it.padEnd(2, '0').toInt(16).toChar().toString() }
}
