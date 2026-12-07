package online.dhiva404.thulirai.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional OpenAI-compatible chat endpoint, off by default. Only the user's
 * current sentence is sent: no history, memories, contacts or notifications.
 */
object OnlineFallback {
    suspend fun chat(url: String, key: String, model: String, text: String): String? = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext null
        runCatching {
            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", 300)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", text)))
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
                check(connection.responseCode == 200)
                JSONObject(connection.inputStream.bufferedReader().readText())
                    .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }
}
