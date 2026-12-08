package online.dhiva404.thulirai.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Any OpenAI-compatible chat endpoint the user chooses (OpenAI, Gemini's OpenAI-compatible URL, OpenRouter,
 * Groq, a self-hosted server ...). Off until the user enters a URL, model and key. The key is stored encrypted.
 */
object OnlineFallback {
    /** Plain chat: only the current sentence is sent. */
    suspend fun chat(url: String, key: String, model: String, text: String): String? =
        post(url, key, model, listOf(mapOf("role" to "user", "content" to text)), 300).getOrNull()

    /** Assistant brain: instructions, recent turns and the sentence. The reply is decoded and validated by ToolCodec, never trusted. */
    suspend fun agent(url: String, key: String, model: String, messages: List<Map<String, String>>): Result<String> =
        post(url, key, model, messages, 400)

    suspend fun test(url: String, key: String, model: String): Result<String> =
        post(url, key, model, listOf(mapOf("role" to "user", "content" to "Reply with the single word OK.")), 20)

    private suspend fun post(url: String, key: String, model: String, messages: List<Map<String, String>>, maxTokens: Int): Result<String> = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext Result.failure(IllegalArgumentException("The URL must start with https://"))
        if (model.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a model name"))
        runCatching {
            val msgs = JSONArray().also { a -> messages.forEach { m -> a.put(JSONObject().put("role", m["role"]).put("content", m["content"])) } }
            val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("messages", msgs)
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 10_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                if (key.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $key")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = connection.responseCode
                if (code != 200) {
                    val detail = (connection.errorStream ?: connection.inputStream).bufferedReader().readText().take(200)
                    throw java.io.IOException("HTTP $code: $detail")
                }
                JSONObject(connection.inputStream.bufferedReader().readText())
                    .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            } finally {
                connection.disconnect()
            }
        }
    }
}
