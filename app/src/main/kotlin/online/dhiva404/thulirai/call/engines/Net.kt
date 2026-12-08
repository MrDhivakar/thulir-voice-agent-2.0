package online.dhiva404.thulirai.call.engines

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import online.dhiva404.thulirai.core.Json
import online.dhiva404.thulirai.core.audio.Wav
import online.dhiva404.thulirai.core.call.Brain
import online.dhiva404.thulirai.core.call.CallBrief
import online.dhiva404.thulirai.core.call.CallTurn
import online.dhiva404.thulirai.core.call.CallTurnCodec
import online.dhiva404.thulirai.core.call.RealtimeSocket
import online.dhiva404.thulirai.core.call.RealtimeSocketFactory
import online.dhiva404.thulirai.core.call.RealtimeSocketListener
import online.dhiva404.thulirai.core.call.SpeechToText
import online.dhiva404.thulirai.core.call.TranscriptLine
import online.dhiva404.thulirai.core.call.Voice
import java.util.concurrent.TimeUnit

internal object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS).build()
    }

    fun call(req: Request): ByteArray = client.newCall(req).execute().use { r: Response ->
        val body = r.body?.bytes() ?: ByteArray(0)
        if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}: ${String(body).take(200)}")
        body
    }
}

/** Realtime WebSocket over OkHttp. Gemini sends JSON in binary frames, OpenAI in text frames. */
class OkHttpSocketFactory(private val status: (String) -> Unit) : RealtimeSocketFactory {
    override fun open(url: String, headers: Map<String, String>, listener: RealtimeSocketListener): RealtimeSocket {
        status("Connecting")
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val ws = Http.client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { status("Connected"); listener.onOpen() }
            override fun onMessage(webSocket: WebSocket, text: String) = listener.onText(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = listener.onText(bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { status("Disconnected"); listener.onClosed("closed $code $reason".trim()) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                status("Connection failed"); listener.onClosed(response?.let { "HTTP ${it.code}" } ?: (t.message ?: "failure"))
            }
        })
        return object : RealtimeSocket {
            override fun send(text: String) = ws.send(text)
            override fun close() { ws.close(1000, "bye") }
        }
    }
}

private fun bearer(key: String) = "Bearer $key"

/** OpenAI-compatible /audio/transcriptions. */
class HttpStt(private val url: String, private val model: String, private val key: String, private val language: String) : SpeechToText {
    override suspend fun transcribe(pcm: ShortArray): String? = withContext(Dispatchers.IO) {
        val wav = Wav.encode(pcm, 16_000)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .apply { if (language.isNotBlank()) addFormDataPart("language", language) }
            .addFormDataPart("file", "caller.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        val raw = Http.call(Request.Builder().url(url).header("Authorization", bearer(key)).post(body).build())
        ((Json.parse(String(raw)) as? Map<*, *>)?.get("text") as? String)
    }
}

/** OpenAI-compatible /chat/completions returning the call-turn JSON. */
class HttpBrain(private val url: String, private val model: String, private val key: String) : Brain {
    override suspend fun respond(brief: CallBrief, history: List<TranscriptLine>, userText: String): CallTurn = withContext(Dispatchers.IO) {
        val payload = Json.stringify(mapOf(
            "model" to model, "temperature" to 0.3, "max_tokens" to 220,
            "messages" to CallTurnCodec.chatMessages(brief, history, userText),
        ))
        val raw = Http.call(Request.Builder().url(url).header("Authorization", bearer(key)).post(payload.toRequestBody("application/json".toMediaType())).build())
        val content = (((Json.parse(String(raw)) as? Map<*, *>)?.get("choices") as? List<*>)?.firstOrNull() as? Map<*, *>)
            ?.let { (it["message"] as? Map<*, *>)?.get("content") as? String }.orEmpty()
        CallTurnCodec.decode(content) ?: CallTurn(content.take(300).ifBlank { "Sorry, could you repeat that?" }, "none", null)
    }

    /** Plain-text completion for the post-call summary. */
    suspend fun complete(prompt: String): String? = withContext(Dispatchers.IO) {
        val payload = Json.stringify(mapOf("model" to model, "temperature" to 0.2, "max_tokens" to 160,
            "messages" to listOf(mapOf("role" to "user", "content" to prompt))))
        val raw = Http.call(Request.Builder().url(url).header("Authorization", bearer(key)).post(payload.toRequestBody("application/json".toMediaType())).build())
        (((Json.parse(String(raw)) as? Map<*, *>)?.get("choices") as? List<*>)?.firstOrNull() as? Map<*, *>)
            ?.let { (it["message"] as? Map<*, *>)?.get("content") as? String }?.trim()
    }
}

/** OpenAI-compatible /audio/speech, requesting WAV so no decoder is needed. */
class HttpVoice(private val url: String, private val model: String, private val voice: String, private val key: String) : Voice {
    override suspend fun synthesize(text: String): ShortArray = withContext(Dispatchers.IO) {
        val payload = Json.stringify(mapOf("model" to model, "voice" to voice, "input" to text, "response_format" to "wav"))
        Wav.toPhone(Http.call(Request.Builder().url(url).header("Authorization", bearer(key)).post(payload.toRequestBody("application/json".toMediaType())).build()))
    }
}
