package io.github.mateotomas2.numinos.launcher

import android.util.JsonReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.PriorityQueue

/**
 * Turns text into the numbers that a model of the Gemma family knows: it starts with single letters and joins the pairs that
 * the model learnt, the most usual first. [ofWords] is for those that never join two words, and also start with a space.
 */
class Tokenizer private constructor(
    private val ofWords: Boolean,
    private val letters: Map<Int, Int>,
    private val bytes: IntArray,
    private val pairs: LongArray, // In order, to look them up.
    private val ranks: IntArray,
    private val joined: IntArray,
) {
    /** At most [most] numbers, with those for the start and the end. */
    fun encode(text: String, most: Int): LongArray {
        val lines = text.replace(BLANK, " ").replace(' ', SPACE).split(AROUND_LINES).filter { it.isNotEmpty() } // The ends of the lines stand alone.
        val parts = if (!ofWords) lines else lines.flatMap { line ->
            if (line[0] == '\n') listOf(line) else (if (line[0] == SPACE) line else SPACE + line).split(BEFORE_SPACE).filter { it.isNotEmpty() }
        }
        val ids = parts.flatMap(::join).take(most - 2)
        return longArrayOf(START) + ids.map { it.toLong() } + END
    }

    private fun join(part: String): List<Int> {
        val ids = part.codePoints().toArray().flatMap { letter ->
            letters[letter]?.let(::listOf) ?: String(Character.toChars(letter)).toByteArray().map { bytes[it.toInt() and 0xFF] }
        }.toIntArray()
        val next = IntArray(ids.size) { it + 1 }
        val before = IntArray(ids.size) { it - 1 }
        val waiting = PriorityQueue<IntArray>(compareBy({ it[RANK] }, { it[AT] }))
        fun look(at: Int) {
            if (at < 0 || next[at] >= ids.size) return
            val place = pairs.binarySearch(pairOf(ids[at], ids[next[at]]))
            if (place >= 0) waiting += intArrayOf(ranks[place], at, ids[at], ids[next[at]], joined[place])
        }
        for (i in ids.indices) look(i)
        while (true) {
            val (_, at, left, right, whole) = waiting.poll() ?: break
            val other = next[at]
            if (ids[at] != left || other >= ids.size || ids[other] != right) continue // One of them was joined before.
            ids[at] = whole
            ids[other] = GONE
            next[at] = next[other]
            if (next[at] < ids.size) before[next[at]] = at
            look(before[at])
            look(at)
        }
        return ids.filter { it != GONE }
    }

    /** Much smaller than the file of the model, and quicker to read. */
    private fun write(file: File) = DataOutputStream(file.outputStream().buffered(BUFFER)).use { out ->
        out.writeBoolean(ofWords)
        out.writeInt(letters.size)
        letters.forEach { (letter, id) -> out.writeInt(letter); out.writeInt(id) }
        bytes.forEach(out::writeInt)
        out.writeInt(pairs.size)
        for (i in pairs.indices) {
            out.writeLong(pairs[i])
            out.writeInt(ranks[i])
            out.writeInt(joined[i])
        }
    }

    companion object {
        private const val SPACE = '▁'
        private val BLANK = Regex("[^\\S\n]+")
        private val AROUND_LINES = Regex("(?<=\n)(?!\n)|(?<!\n)(?=\n)")
        private val BEFORE_SPACE = Regex("(?=$SPACE)")
        private const val START = 2L
        private const val END = 1L
        private const val UNKNOWN = 3 // A few bytes, which are always whole letters.
        private const val GONE = -1
        private const val RANK = 0
        private const val AT = 1
        private const val BUFFER = 1 shl 16

        private fun pairOf(left: Int, right: Int) = left.toLong() shl 32 or right.toLong()

        fun read(file: File): Tokenizer = DataInputStream(file.inputStream().buffered(BUFFER)).use { input ->
            val ofWords = input.readBoolean()
            val letters = HashMap<Int, Int>()
            repeat(input.readInt()) { letters[input.readInt()] = input.readInt() }
            val bytes = IntArray(256) { input.readInt() }
            val count = input.readInt()
            val pairs = LongArray(count)
            val ranks = IntArray(count)
            val joined = IntArray(count)
            for (i in 0 until count) {
                pairs[i] = input.readLong()
                ranks[i] = input.readInt()
                joined[i] = input.readInt()
            }
            Tokenizer(ofWords, letters, bytes, pairs, ranks, joined)
        }

        /** Reads a tokenizer.json, which is large, and leaves in [to] only what is needed. */
        fun convert(json: File, to: File) {
            val ids = HashMap<String, Int>(1 shl 19)
            val merges = ArrayList<LongArray>(600_000) // The pair, its rank and what it gives.
            var ofWords = false
            JsonReader(json.reader().buffered(BUFFER)).use { reader ->
                reader.each { name ->
                    when (name) {
                        "pre_tokenizer" -> reader.each { if (it == "prepend_scheme") ofWords = reader.nextString() == "always" else reader.skipValue() }
                        "model" -> reader.each { part ->
                            when (part) {
                                "vocab" -> reader.each { ids[it] = reader.nextInt() }
                                "merges" -> {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        reader.beginArray()
                                        val left = reader.nextString()
                                        val right = reader.nextString()
                                        reader.endArray()
                                        val whole = ids[left + right] ?: throw IOException("The pair is unknown")
                                        merges += longArrayOf(pairOf(ids.getValue(left), ids.getValue(right)), merges.size.toLong(), whole.toLong())
                                    }
                                    reader.endArray()
                                }
                                else -> reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
            }
            merges.sortBy { it[0] }
            Tokenizer(
                ofWords,
                ids.filterKeys { it.isNotEmpty() && it.codePointCount(0, it.length) == 1 }.mapKeys { it.key.codePointAt(0) },
                IntArray(256) { ids["<0x%02X>".format(it)] ?: UNKNOWN },
                LongArray(merges.size) { merges[it][0] },
                IntArray(merges.size) { merges[it][1].toInt() },
                IntArray(merges.size) { merges[it][2].toInt() },
            ).write(to)
        }

        private fun JsonReader.each(what: (String) -> Unit) {
            beginObject()
            while (hasNext()) what(nextName())
            endObject()
        }
    }
}
