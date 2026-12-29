package io.github.mateotomas2.numinos.launcher

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.LongBuffer
import kotlin.math.sqrt

/** One file to download, and what it has to be exactly. */
class ModelFile(val name: String, val url: String, val size: Long, val sha256: String)

/** The models that can search by meaning. Each file is always the same version, the one that was tried. */
enum class SearchModel(val title: String, val about: Int, val files: List<ModelFile>, private val asQuestion: String, private val asText: (String) -> String, private val output: String) {
    BEKKO(
        "Bekko", R.string.search_bekko,
        listOf(
            ModelFile("model.onnx", "$HUB/hotchpotch/bekko-embedding-v1-a25m/resolve/44f0b8af0f487acd0ccf1a7cb7ae7a29a6dfc09c/onnx/model.onnx", 199_300_251, "d676a3d4f769e63de4bf6778068761eced1721f29b1b6909e94b3f9544e2edd3"),
            ModelFile(WORDS, "$HUB/hotchpotch/bekko-embedding-v1-a25m/resolve/44f0b8af0f487acd0ccf1a7cb7ae7a29a6dfc09c/tokenizer.json", 34_363_442, "8bd47075711f75a143d1b78e01a41cc65c1c591b00d3cfeffc23db07adce1392"),
        ),
        "", { if (it.isEmpty()) "" else "$it\n" }, "last_hidden_state",
    ),
    GEMMA(
        "EmbeddingGemma", R.string.search_gemma,
        listOf(
            ModelFile("model_q4.onnx", "$HUB/onnx-community/embeddinggemma-300m-ONNX/resolve/5090578d9565bb06545b4552f76e6bc2c93e4a66/onnx/model_q4.onnx", 519_322, "ad1dfee81a70f7944b9b9d1cc6e48075b832881cf33fab2f2b248be78f3f0043"),
            ModelFile("model_q4.onnx_data", "$HUB/onnx-community/embeddinggemma-300m-ONNX/resolve/5090578d9565bb06545b4552f76e6bc2c93e4a66/onnx/model_q4.onnx_data", 196_725_760, "599962c3143b040de2dd05e5975be3e9091dd067cacc6a8f7186e3203bab9e02"),
            ModelFile(WORDS, "$HUB/onnx-community/embeddinggemma-300m-ONNX/resolve/5090578d9565bb06545b4552f76e6bc2c93e4a66/tokenizer.json", 20_323_312, "4dda02faaf32bc91031dc8c88457ac272b00c1016cc679757d1c441b248b9c47"),
        ),
        "task: search result | query: ", { "title: ${it.ifEmpty { "none" }} | text: " }, "sentence_embedding",
    );

    val size get() = files.sumOf { it.size }

    fun question(text: String) = asQuestion + text

    fun text(title: String, text: String) = asText(title) + text

    /** Leaves the downloaded files in [folder] ready to use. */
    fun prepare(folder: File) {
        val words = File(folder, WORDS)
        if (!words.exists()) return // It was done.
        val part = File(folder, "$READY.part")
        Tokenizer.convert(words, part)
        check(part.renameTo(File(folder, READY)))
        words.delete()
    }

    fun load(folder: File): Loaded = Loaded(folder)

    /** The model in memory, a few hundred megabytes. */
    inner class Loaded(folder: File) : Closeable {
        private val words = Tokenizer.read(File(folder, READY))
        private val environment = OrtEnvironment.getEnvironment()
        private val session = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            options.setCPUArenaAllocator(false) // Texts of many lengths would leave it full of holes.
            environment.createSession(File(folder, files[0].name).path, options)
        }

        /** Where the text is among all the meanings, with a length of 1. The nearer two of them are, the more they say the same. */
        fun placeOf(text: String): FloatArray {
            val ids = words.encode(text, MOST)
            val shape = longArrayOf(1, ids.size.toLong())
            OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), shape).use { input ->
                OnnxTensor.createTensor(environment, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape).use { mask ->
                    session.run(mapOf("input_ids" to input, "attention_mask" to mask), setOf(output)).use { result ->
                        val tensor = result[0] as OnnxTensor
                        val size = tensor.info.shape.last().toInt()
                        val all = tensor.floatBuffer
                        val sum = FloatArray(size) // Of every word, or already of the whole text.
                        for (i in 0 until all.remaining()) sum[i % size] += all[i]
                        val length = sqrt(sum.sumOf { (it * it).toDouble() }).toFloat()
                        check(length.isFinite() && length > 0)
                        return FloatArray(size) { sum[it] / length }
                    }
                }
            }
        }

        override fun close() = session.close()
    }

    private companion object {
        const val MOST = 512 // Parts of words. Every text is shorter.
    }
}

private const val HUB = "https://huggingface.co"

/** How to turn text into numbers, as it comes... */
const val WORDS = "tokenizer.json"

/** ...and as it stays. */
const val READY = "words.bin"

/** How near they are, from -1 to 1. */
fun FloatArray.nearTo(other: FloatArray): Float {
    var sum = 0f
    for (i in indices) sum += this[i] * other[i]
    return sum
}
