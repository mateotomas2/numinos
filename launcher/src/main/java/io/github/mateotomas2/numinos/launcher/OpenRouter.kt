package io.github.mateotomas2.numinos.launcher

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** The parts of OpenRouter's API the launcher needs. Everything that connects blocks, so call it off the main thread. */
object OpenRouter {

    class Failure(val status: Int, message: String) : Exception(message)

    private const val SITE = "https://openrouter.ai"

    /** A secret that proves the pasted code was requested by this phone. */
    fun newVerifier(): String = base64Url(ByteArray(32).also { SecureRandom().nextBytes(it) })

    /** Without a callback address, the page shows a code to copy. The key it creates can spend 1 dollar unless you change that. */
    fun signInPage(verifier: String): Uri = Uri.parse("$SITE/auth").buildUpon()
        .appendQueryParameter("code_challenge", base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
        .appendQueryParameter("code_challenge_method", "S256")
        .appendQueryParameter("key_label", "NuminOS")
        .appendQueryParameter("limit", "1")
        .build()

    fun exchangeCode(code: String, verifier: String): String {
        val body = JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256")
        return read(connect("/api/v1/auth/keys", body = body)).getString("key")
    }

    /** Every model you can use from the chat: the ones that write, the ones that draw and the ones that make videos. */
    fun models(): List<Model> {
        val private = catalog("endpoints/zdr").groupBy { it.getString("model_id") }
        val all = catalog("models?output_modalities=all")
        val images = catalog("images/models").mapNotNull { image ->
            val id = image.getString("id")
            Model.image(image, all.find { it.getString("id") == id }?.optJSONObject("pricing"), id in private)
        }
        val videos = catalog("videos/models").mapNotNull { Model.video(it, it.getString("id") in private) }
        val made = (images + videos).map { it.id }.toSet()
        val texts = all.filter { it.getString("id") !in made && it.canChat() }.map { model ->
            val offers = private[model.getString("id")].orEmpty()
            Model.text(model, if (model.lists("supported_parameters", "tools")) offers.any { it.lists("supported_parameters", "tools") } else offers.isNotEmpty())
        }
        return texts + images + videos
    }

    private fun catalog(path: String) = read(connect("/api/v1/$path")).getJSONArray("data").objects()

    private fun JSONObject.canChat(): Boolean {
        val outputs = getJSONObject("architecture")
        return outputs.lists("output_modalities", "text") && !outputs.lists("output_modalities", "audio") && lists("endpoints", "/api/v1/chat/completions")
    }

    private fun JSONObject.lists(name: String, value: String) =
        optJSONArray(name)?.let { all -> (0 until all.length()).any { all.getString(it) == value } } == true

    /** One request with your key. Every way to run it blocks until it ends, unless you [close] it. Without a [body] it only reads. */
    class Call(private val key: String, private val path: String, private val body: JSONObject? = null) {

        @Volatile private var connection: HttpURLConnection? = null
        @Volatile private var isClosed = false

        fun json(): JSONObject = read(open())

        /** Reads an answer as it arrives, adding each piece to [reply] and then calling [onPiece]. */
        fun stream(reply: ReplyBuilder, onPiece: () -> Unit) {
            val connection = open()
            try {
                if (connection.responseCode >= 400) read(connection) // Throws the reason.
                connection.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        // Other lines are blank or comments that keep the connection open.
                        val data = line.takeIf { it.startsWith("data:") }?.removePrefix("data:")?.trim() ?: continue
                        if (data == "[DONE]") return
                        val piece = JSONObject(data)
                        piece.optJSONObject("error")?.let { throw Failure(it.optInt("code"), it.optString("message")) }
                        reply.add(piece)
                        onPiece()
                    }
                }
                if (!reply.isComplete) throw EOFException()
            } finally {
                connection.disconnect()
            }
        }

        fun download(target: File) {
            val connection = open()
            try {
                if (connection.responseCode >= 400) read(connection)
                connection.inputStream.use { from -> target.outputStream().use(from::copyTo) }
            } finally {
                connection.disconnect()
            }
        }

        /** Makes whatever is running fail. OpenRouter then stops a model that is writing, and its cost. */
        fun close() {
            isClosed = true
            connection?.disconnect()
        }

        private fun open(): HttpURLConnection {
            val opened = connect(path, key, body).also { connection = it }
            if (isClosed) throw IOException()
            return opened
        }
    }

    /** The key only ever goes to OpenRouter, even when an answer names another address. */
    fun pathOf(url: String) = url.removePrefix(SITE).takeIf { url.startsWith("$SITE/") } ?: throw IOException()

    private fun connect(path: String, key: String? = null, body: JSONObject? = null): HttpURLConnection {
        val connection = URL(SITE + path).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 300_000 // Some images take minutes.
        connection.setRequestProperty("User-Agent", "NuminOS") // Android's own would tell the model of the phone.
        if (key != null) connection.setRequestProperty("Authorization", "Bearer $key")
        if (body != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val bytes = body.toString().toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size) // Otherwise it keeps a second copy, and videos are big.
            connection.outputStream.use { it.write(bytes) }
        }
        return connection
    }

    private fun read(connection: HttpURLConnection): JSONObject {
        try {
            val status = connection.responseCode
            val text = (if (status < 400) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes().decodeToString() }.orEmpty()
            if (status >= 400) {
                val error = try { JSONObject(text).optJSONObject("error") } catch (_: JSONException) { null }
                throw Failure(status, error?.optString("message").orEmpty())
            }
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun base64Url(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}

fun JSONArray.objects() = List(length()) { getJSONObject(it) }

/** Like optString, but without turning a JSON null into the word "null". */
fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name)
