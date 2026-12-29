package io.github.mateotomas2.numinos.launcher

/** What a line of a note can be. Without one, it is plain text. */
enum class Kind(val prefix: String) {
    TITLE("# "), SUBTITLE("## "), BULLET("- "), NUMBER("1. "), TODO("- [ ] "), DONE("- [x] "), QUOTE("> ")
}

/** How a line starts in the file. The [prefix] stays as it was written, with its indentation. */
data class Mark(val kind: Kind, val prefix: String = kind.prefix) {
    val indent get() = prefix.takeWhile { it == ' ' || it == '\t' }

    fun with(next: Kind) = when {
        kind == Kind.TODO && next == Kind.DONE -> Mark(next, prefix.replace("[ ]", "[x]"))
        kind == Kind.DONE && next == Kind.TODO -> Mark(next, prefix.replace(Regex("\\[[xX]]"), "[ ]"))
        next in listOf(Kind.TITLE, Kind.SUBTITLE, Kind.QUOTE) -> Mark(next)
        else -> Mark(next, indent + next.prefix)
    }

    /** That of the line after it, or null if it is plain. */
    fun next() = when (kind) {
        Kind.TITLE, Kind.SUBTITLE -> null
        Kind.DONE -> with(Kind.TODO)
        else -> this
    }
}

/** A line without its Markdown. [styles] has, for each letter, [Markdown.ITALIC] and [Markdown.BOLD] added up. */
class Line(val mark: Mark?, val text: String, val styles: ByteArray = ByteArray(text.length))

/**
 * Reads and writes the Markdown of the notes. What it doesn't know, such as links, tables or code, is plain text and is
 * written as it was. A backslash goes before what would otherwise be read as a style.
 */
object Markdown {
    const val ITALIC = 1 // As many as its asterisks.
    const val BOLD = 2

    private val HEADING = Regex("^#{1,6} ")
    private val TASK = Regex("^[ \t]*[-*+] \\[([ xX])] ")
    private val BULLET = Regex("^[ \t]*[-*+] ")
    private val NUMBER = Regex("^[ \t]*(\\d{1,9})[.)] ")
    private val QUOTE = Regex("^> ?")
    private val RULE = Regex("^[ \t]*([-*_])([ \t]*\\1){2,}[ \t]*$")
    private val FENCE = Regex("^ {0,3}(`{3,}(?=[^`]*$)|~{3,})")
    private val CODE = Regex("(?<!`)(`+)(?!`).+?(?<!`)\\1(?!`)")
    private val TICKS = Regex("`+")
    private val ESCAPED_START = Regex("^([ \t]*)\\\\([-+#>])")
    private val ESCAPED_NUMBER = Regex("^([ \t]*\\d{1,9})\\\\([.)] )")
    private val ESCAPED_BOX = Regex("^\\\\(\\[[ xX]] )")

    fun parse(markdown: String): List<Line> {
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val isCode = codeAmong(lines)
        return lines.mapIndexed { i, line -> if (isCode[i]) Line(null, line) else parseLine(line) }
    }

    fun write(lines: List<Line>): String {
        val prefixes = prefixes(lines.map { it.mark })
        val plain = lines.mapIndexed { i, line -> prefixes[i] + line.text }
        val isCode = codeAmong(plain)
        return lines.indices.joinToString("\n") { if (isCode[it]) plain[it] else writeLine(lines[it], prefixes[it]) }
    }

    /** The first line with something. */
    fun titleOf(markdown: String) = parse(markdown).firstOrNull { it.text.isNotBlank() }?.text?.trim()?.take(80).orEmpty()

    /** The number of each line, or 0. Each list goes on from its first number. */
    fun numbers(marks: List<Mark?>): IntArray {
        val lists = mutableMapOf<Int, Int>() // The last number of each indentation.
        return IntArray(marks.size) { i ->
            val mark = marks[i]
            val indent = mark?.indent?.length ?: -1
            lists.keys.removeAll { it > indent }
            if (mark?.kind != Kind.NUMBER) {
                lists -= indent
                0
            } else {
                val number = lists[indent]?.plus(1) ?: NUMBER.find(mark.prefix)!!.groupValues[1].toInt()
                lists[indent] = number
                number
            }
        }
    }

    private fun prefixes(marks: List<Mark?>): List<String> {
        val numbers = numbers(marks)
        return marks.mapIndexed { i, mark -> if (mark?.kind == Kind.NUMBER) mark.indent + numbers[i] + mark.prefix.takeLast(2) else mark?.prefix.orEmpty() }
    }

    /** Which lines are in a block of code, with those that open and close it. */
    private fun codeAmong(lines: List<String>): BooleanArray {
        val isCode = BooleanArray(lines.size)
        var i = 0
        while (i < lines.size) {
            val fence = FENCE.find(lines[i])?.groupValues?.get(1)
            val end = if (fence == null) -1 else (i + 1 until lines.size).firstOrNull {
                val other = lines[it].trim()
                other.length >= fence.length && other.all { letter -> letter == fence[0] }
            } ?: -1
            if (end > 0) isCode.fill(true, i, end + 1)
            i = maxOf(i, end) + 1
        }
        return isCode
    }

    private fun markOf(line: String): Mark? {
        if (RULE.matches(line)) return null
        HEADING.find(line)?.let { return Mark(if (it.value == "# ") Kind.TITLE else Kind.SUBTITLE, it.value) }
        TASK.find(line)?.let { return Mark(if (it.groupValues[1] == " ") Kind.TODO else Kind.DONE, it.value) }
        BULLET.find(line)?.let { return Mark(Kind.BULLET, it.value) }
        NUMBER.find(line)?.let { return Mark(Kind.NUMBER, it.value) }
        return QUOTE.find(line)?.let { Mark(Kind.QUOTE, it.value) }
    }

    private fun parseLine(line: String): Line {
        val mark = markOf(line)
        val rest = line.substring(mark?.prefix?.length ?: 0).replace(ESCAPED_START, "$1$2").replace(ESCAPED_NUMBER, "$1$2")
        return styled(mark, if (mark?.kind == Kind.BULLET) rest.replace(ESCAPED_BOX, "$1") else rest)
    }

    private class Stars(val at: Int, val count: Int, val canOpen: Boolean, val canClose: Boolean)

    /** Each group of asterisks turns its styles on or off. Those without a pair are text. */
    private fun styled(mark: Mark?, source: String): Line {
        val text = StringBuilder()
        val styles = mutableListOf<Byte>()
        val code = CODE.findAll(source).associate { it.range.first to it.value }
        val stars = starsIn(source, code)
        var style = 0
        fun add(part: String, how: Int = style) {
            text.append(part)
            repeat(part.length) { styles += how.toByte() }
        }
        var i = 0
        while (i < source.length) {
            val group = stars[i]
            if (code[i] != null) {
                add(code.getValue(i))
                i += code.getValue(i).length
            } else if (isEscape(source, i)) {
                add(source.substring(i + 1, i + 2))
                i += 2
            } else if (group == null) {
                add(source.substring(i, i + 1))
                i++
            } else {
                var next = style
                var left = if (group.count > 3) group.count else 0
                if (left == 0) for (one in listOf(ITALIC, BOLD)) if (group.count and one != 0) {
                    val isPaired = if (style and one != 0) group.canClose
                    else group.canOpen && stars.values.any { it.at > i && it.count <= 3 && it.count and one != 0 && it.canClose }
                    if (isPaired) next = next xor one else left += one
                }
                add("*".repeat(left), style and next)
                style = next
                i += group.count
            }
        }
        return Line(mark, text.toString(), styles.toByteArray())
    }

    private fun isEscape(source: String, i: Int) = source[i] == '\\' && i + 1 < source.length && source[i + 1] in "\\*"

    private fun starsIn(source: String, code: Map<Int, String>): Map<Int, Stars> {
        val stars = mutableMapOf<Int, Stars>()
        var i = 0
        while (i < source.length) {
            var end = i + 1
            if (code[i] != null) end = i + code.getValue(i).length
            else if (isEscape(source, i)) end = i + 2
            else if (source[i] == '*') {
                while (end < source.length && source[end] == '*') end++
                stars[i] = Stars(i, end - i, end < source.length && !source[end].isWhitespace(), i > 0 && !source[i - 1].isWhitespace())
            }
            i = end
        }
        return stars
    }

    private fun writeLine(line: Line, prefix: String): String {
        val styles = stylesToWrite(line)
        val start = if (prefix == ">" && line.text.startsWith(" ")) "> " else prefix
        val simple = start + write(line.text, styles, escapes = false)
        val read = parseLine(simple)
        if (read.mark?.kind == line.mark?.kind && read.mark?.prefix.orEmpty() == start && read.text == line.text && read.styles.contentEquals(styles)) return simple
        val rest = write(line.text, styles, escapes = true)
        return start + when {
            line.mark?.kind == Kind.BULLET && Regex("^\\[[ xX]] ").containsMatchIn(rest) -> "\\" + rest
            NUMBER.containsMatchIn(rest) -> rest.replace(Regex("^([ \t]*\\d+)"), "$1\\\\")
            else -> rest.replace(Regex("^([ \t]*)([-+#>])"), "$1\\\\$2")
        }
    }

    /** Markdown can't style half of a piece of code, nor the spaces at the ends. */
    private fun stylesToWrite(line: Line): ByteArray {
        val styles = line.styles.copyOf()
        for (code in CODE.findAll(line.text) + TICKS.findAll(line.text)) styles.fill(styles[code.range.first], code.range.first, code.range.last + 1)
        for (one in listOf(ITALIC, BOLD)) for (order in listOf(line.text.indices, line.text.indices.reversed())) {
            var isInside = false
            for (i in order) {
                if (styles[i].toInt() and one == 0) isInside = false
                else if (!isInside && line.text[i].isWhitespace()) styles[i] = (styles[i] - one).toByte()
                else isInside = true
            }
        }
        return styles
    }

    private fun write(text: String, styles: ByteArray, escapes: Boolean) = buildString {
        val inCode = CODE.findAll(text).flatMap { it.range }.toSet()
        var style = 0
        for (i in 0..text.length) {
            val next = if (i < text.length) styles[i].toInt() else 0
            append("*".repeat(style xor next))
            style = next
            if (i == text.length) break
            if (escapes && text[i] in "\\*" && i !in inCode) append('\\')
            append(text[i])
        }
    }
}
