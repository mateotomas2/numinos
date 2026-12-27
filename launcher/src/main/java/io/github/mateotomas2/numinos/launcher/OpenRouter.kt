package io.github.mateotomas2.numinos.launcher

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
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
        .appendQueryParameter("key_label", "NuminOS Launcher")
        .appendQueryParameter("limit", "1")
        .build()

    fun exchangeCode(code: String, verifier: String): String {
        val body = JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256")
        return read(connect("/api/v1/auth/keys", body = body)).getString("key")
    }

    /** Models that can use tools, which is how they change the categories. Newest first. */
    fun models(): List<Model> {
        val private = read(connect("/api/v1/endpoints/zdr")).getJSONArray("data").objects()
            .filter { it.canUseTools() }.map { it.getString("model_id") }.toSet()
        return read(connect("/api/v1/models")).getJSONArray("data").objects()
            .filter { it.canUseTools() }
            .sortedByDescending { it.optLong("created") }
            .map { Model.fromCatalog(it, it.getString("id") in private) }
    }

    /** One answer from a model, as it arrives. */
    class Stream(private val key: String, private val request: JSONObject) {

        @Volatile private var connection: HttpURLConnection? = null
        @Volatile private var isClosed = false

        /** Blocks until the answer is complete, adding each piece to [reply] and then calling [onPiece]. */
        fun read(reply: ReplyBuilder, onPiece: () -> Unit) {
            val connection = connect("/api/v1/chat/completions", key, request).also { connection = it }
            try {
                if (isClosed || connection.responseCode >= 400) read(connection) // Throws the reason.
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
                if (!reply.isComplete) throw java.io.EOFException()
            } finally {
                connection.disconnect()
            }
        }

        /** Makes [read] fail, and OpenRouter stop the model and its cost. */
        fun close() {
            isClosed = true
            connection?.disconnect()
        }
    }

    private fun connect(path: String, key: String? = null, body: JSONObject? = null): HttpURLConnection {
        val connection = URL(SITE + path).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 120_000
        if (key != null) connection.setRequestProperty("Authorization", "Bearer $key")
        if (body != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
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

    private fun JSONObject.canUseTools() =
        optJSONArray("supported_parameters")?.let { all -> (0 until all.length()).any { all.getString(it) == "tools" } } == true

    private fun base64Url(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}

fun JSONArray.objects() = List(length()) { getJSONObject(it) }

/** Like optString, but without turning a JSON null into the word "null". */
fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name)
