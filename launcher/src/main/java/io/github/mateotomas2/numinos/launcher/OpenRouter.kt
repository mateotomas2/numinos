package io.github.mateotomas2.numinos.launcher

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** The parts of OpenRouter's API the launcher needs. Everything but the sign-in address blocks, so call it off the main thread. */
object OpenRouter {

    class Failure(val status: Int, message: String) : Exception(message)

    class Model(val id: String, val name: String, val promptPrice: Double, val answerPrice: Double)

    /** Fast, cheap and good with tools and languages. */
    const val DEFAULT_MODEL = "anthropic/claude-haiku-5.5"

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
        return call("/api/v1/auth/keys", body = body).getString("key")
    }

    /** Models that can use tools, which is how they change the categories. */
    fun models(onlyPrivate: Boolean): List<Model> {
        val keepNothing = if (onlyPrivate) {
            call("/api/v1/endpoints/zdr").getJSONArray("data").objects()
                .filter { it.canUseTools() }.map { it.getString("model_id") }.toSet()
        } else {
            null
        }
        return call("/api/v1/models").getJSONArray("data").objects()
            .filter { it.canUseTools() && (keepNothing == null || it.getString("id") in keepNothing) }
            .map {
                val pricing = it.getJSONObject("pricing")
                Model(it.getString("id"), it.getString("name"), pricing.optDouble("prompt", 0.0), pricing.optDouble("completion", 0.0))
            }
            .sortedBy { it.name.lowercase() }
    }

    /** Returns the model's next message, which may ask to run some of the [tools]. */
    fun chat(key: String, model: String, onlyPrivate: Boolean, messages: JSONArray, tools: JSONArray): JSONObject {
        val provider = JSONObject().put("require_parameters", true)
        if (onlyPrivate) provider.put("zdr", true).put("data_collection", "deny")
        val body = JSONObject().put("model", model).put("provider", provider).put("messages", messages).put("tools", tools)
        return call("/api/v1/chat/completions", key, body).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
    }

    private fun call(path: String, key: String? = null, body: JSONObject? = null): JSONObject {
        val connection = URL(SITE + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 180_000 // Models that think first take a while.
            if (key != null) connection.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = connection.responseCode
            val text = (if (status < 400) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes().decodeToString() }.orEmpty()
            // An error can also arrive with a normal status once the model has started answering.
            val error = runCatching { JSONObject(text).optJSONObject("error") }.getOrNull()
            if (status >= 400 || error != null) {
                throw Failure(error?.optInt("code", status) ?: status, error?.optString("message").orEmpty())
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
