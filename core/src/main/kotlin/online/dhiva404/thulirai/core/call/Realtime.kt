package online.dhiva404.thulirai.core.call

import online.dhiva404.thulirai.core.Json
import online.dhiva404.thulirai.core.audio.Pcm
import java.util.Base64

sealed interface LiveEvent {
    data object Ready : LiveEvent
    class Audio(val pcm: ShortArray, val sampleRate: Int) : LiveEvent
    data class CallerText(val text: String) : LiveEvent
    data class AgentText(val text: String) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class Tool(val id: String, val name: String, val args: Map<String, String>) : LiveEvent
    data class Failure(val message: String) : LiveEvent
}

data class RealtimeSettings(val model: String, val voice: String, val apiKey: String, val transcribeModel: String = "")

/** Wire format of one realtime speech-to-speech provider. Pure functions, no I/O. */
interface RealtimeCodec {
    val label: String
    /** Sample rate the provider expects for audio we send. */
    val inputRate: Int
    fun url(): String
    fun headers(): Map<String, String>
    /** Messages sent right after the socket opens. */
    fun setup(brief: CallBrief): List<String>
    fun audio(pcm: ShortArray): String
    fun userText(text: String): List<String>
    fun toolResult(id: String, name: String, output: String): List<String>
    fun parse(raw: String): List<LiveEvent>
}

internal fun b64(pcm: ShortArray): String = Base64.getEncoder().encodeToString(Pcm.toBytes(pcm))
internal fun unb64(s: String): ShortArray = Pcm.toShorts(Base64.getDecoder().decode(s))

private fun toolArgs(a: Any?): Map<String, String> =
    (a as? Map<*, *>).orEmpty().entries.associate { it.key.toString() to (it.value?.toString().orEmpty()) }

private val takeMessageProps = mapOf(
    "caller_name" to mapOf("type" to "string", "description" to "Name as the other person said it"),
    "reason" to mapOf("type" to "string", "description" to "Why they called, or what they told you, in one or two sentences"),
    "callback_number" to mapOf("type" to "string", "description" to "Number to call back, if different"),
    "urgency" to mapOf("type" to "string", "enum" to listOf("low", "normal", "high")),
)

/** Gemini Live over WebSocket (BidiGenerateContent). */
class GeminiLiveCodec(private val s: RealtimeSettings) : RealtimeCodec {
    override val label = "Gemini Live"
    override val inputRate = 16_000
    override fun url() = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    // Header rather than ?key= so the key never lands in URLs or logs.
    override fun headers() = mapOf("x-goog-api-key" to s.apiKey)

    override fun setup(brief: CallBrief): List<String> = listOf(
        Json.stringify(
            mapOf(
                "setup" to mapOf(
                    "model" to if (s.model.startsWith("models/")) s.model else "models/${s.model}",
                    "generationConfig" to mapOf(
                        "responseModalities" to listOf("AUDIO"),
                        "speechConfig" to mapOf("voiceConfig" to mapOf("prebuiltVoiceConfig" to mapOf("voiceName" to s.voice))),
                    ),
                    "systemInstruction" to mapOf("parts" to listOf(mapOf("text" to CallPrompts.system(brief) + " The greeting has already been spoken; do not greet again."))),
                    "inputAudioTranscription" to emptyMap<String, Any>(),
                    "outputAudioTranscription" to emptyMap<String, Any>(),
                    "tools" to listOf(
                        mapOf(
                            "functionDeclarations" to listOf(
                                mapOf("name" to "take_message", "description" to "Save the result or message of this call for the phone owner.",
                                    "parameters" to mapOf("type" to "OBJECT", "properties" to takeMessageProps.mapValues { (_, v) -> v.mapValues { (k, x) -> if (k == "type") (x as String).uppercase() else x } }, "required" to listOf("reason"))),
                                mapOf("name" to "end_call", "description" to "Hang up after saying goodbye."),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )

    override fun audio(pcm: ShortArray) = Json.stringify(mapOf("realtimeInput" to mapOf("audio" to mapOf("data" to b64(pcm), "mimeType" to "audio/pcm;rate=16000"))))
    // clientContent interrupts current generation, which is what an owner instruction should do.
    override fun userText(text: String) = listOf(
        Json.stringify(mapOf("clientContent" to mapOf("turns" to listOf(mapOf("role" to "user", "parts" to listOf(mapOf("text" to text)))), "turnComplete" to true))),
    )

    override fun toolResult(id: String, name: String, output: String) = listOf(
        Json.stringify(mapOf("toolResponse" to mapOf("functionResponses" to listOf(mapOf("id" to id, "name" to name, "response" to mapOf("result" to output)))))),
    )

    override fun parse(raw: String): List<LiveEvent> {
        val m = try { Json.parse(raw) as? Map<*, *> } catch (e: IllegalArgumentException) { null } ?: return emptyList()
        val out = ArrayList<LiveEvent>()
        if (m.containsKey("setupComplete")) out.add(LiveEvent.Ready)
        (m["error"] as? Map<*, *>)?.let { out.add(LiveEvent.Failure(it["message"]?.toString() ?: "Gemini error")) }
        (m["serverContent"] as? Map<*, *>)?.let { sc ->
            val parts = ((sc["modelTurn"] as? Map<*, *>)?.get("parts") as? List<*>).orEmpty()
            for (p in parts) {
                val inline = (p as? Map<*, *>)?.get("inlineData") as? Map<*, *> ?: continue
                val data = inline["data"] as? String ?: continue
                val rate = Regex("rate=(\\d+)").find(inline["mimeType"]?.toString().orEmpty())?.groupValues?.get(1)?.toInt() ?: 24_000
                out.add(LiveEvent.Audio(unb64(data), rate))
            }
            (sc["inputTranscription"] as? Map<*, *>)?.get("text")?.toString()?.let { out.add(LiveEvent.CallerText(it)) }
            (sc["outputTranscription"] as? Map<*, *>)?.get("text")?.toString()?.let { out.add(LiveEvent.AgentText(it)) }
            if (sc["interrupted"] == true) out.add(LiveEvent.Interrupted)
            if (sc["turnComplete"] == true) out.add(LiveEvent.TurnComplete)
        }
        ((m["toolCall"] as? Map<*, *>)?.get("functionCalls") as? List<*>)?.forEach { c ->
            val call = c as? Map<*, *> ?: return@forEach
            out.add(LiveEvent.Tool(call["id"]?.toString().orEmpty(), call["name"]?.toString().orEmpty(), toolArgs(call["args"])))
        }
        return out
    }
}

/** OpenAI Realtime over WebSocket (GA event names; the older beta audio names are also accepted). */
class OpenAiRealtimeCodec(private val s: RealtimeSettings) : RealtimeCodec {
    override val label = "OpenAI Realtime"
    override val inputRate = 24_000
    override fun url() = "wss://api.openai.com/v1/realtime?model=${java.net.URLEncoder.encode(s.model, "UTF-8")}"
    override fun headers() = mapOf("Authorization" to "Bearer ${s.apiKey}")

    override fun setup(brief: CallBrief): List<String> = listOf(
        Json.stringify(
            mapOf(
                "type" to "session.update",
                "session" to mapOf(
                    "type" to "realtime",
                    "instructions" to CallPrompts.system(brief) + " The greeting has already been spoken; do not greet again.",
                    "output_modalities" to listOf("audio"),
                    "audio" to mapOf(
                        "input" to mapOf(
                            "format" to mapOf("type" to "audio/pcm", "rate" to 24000),
                            "transcription" to mapOf("model" to s.transcribeModel.ifBlank { "gpt-4o-transcribe" }),
                            "turn_detection" to mapOf("type" to "server_vad", "threshold" to 0.5, "prefix_padding_ms" to 300, "silence_duration_ms" to 600, "create_response" to true, "interrupt_response" to true),
                        ),
                        "output" to mapOf("format" to mapOf("type" to "audio/pcm", "rate" to 24000), "voice" to s.voice),
                    ),
                    "tools" to listOf(
                        mapOf("type" to "function", "name" to "take_message", "description" to "Save the result or message of this call for the phone owner.",
                            "parameters" to mapOf("type" to "object", "properties" to takeMessageProps, "required" to listOf("reason"))),
                        mapOf("type" to "function", "name" to "end_call", "description" to "Hang up after saying goodbye.",
                            "parameters" to mapOf("type" to "object", "properties" to emptyMap<String, Any>())),
                    ),
                ),
            ),
        ),
    )

    override fun audio(pcm: ShortArray) = Json.stringify(mapOf("type" to "input_audio_buffer.append", "audio" to b64(pcm)))

    override fun userText(text: String) = listOf(
        Json.stringify(mapOf("type" to "conversation.item.create", "item" to mapOf("type" to "message", "role" to "user", "content" to listOf(mapOf("type" to "input_text", "text" to text))))),
        Json.stringify(mapOf("type" to "response.create")),
    )

    override fun toolResult(id: String, name: String, output: String) = listOf(
        Json.stringify(mapOf("type" to "conversation.item.create", "item" to mapOf("type" to "function_call_output", "call_id" to id, "output" to Json.stringify(mapOf("result" to output))))),
        Json.stringify(mapOf("type" to "response.create")),
    )

    override fun parse(raw: String): List<LiveEvent> {
        val m = try { Json.parse(raw) as? Map<*, *> } catch (e: IllegalArgumentException) { null } ?: return emptyList()
        return when (val type = m["type"]?.toString().orEmpty()) {
            "session.updated" -> listOf(LiveEvent.Ready)
            "response.output_audio.delta", "response.audio.delta" -> (m["delta"] as? String)?.let { listOf(LiveEvent.Audio(unb64(it), 24_000)) }.orEmpty()
            "response.output_audio_transcript.delta", "response.audio_transcript.delta" -> (m["delta"] as? String)?.let { listOf(LiveEvent.AgentText(it)) }.orEmpty()
            "conversation.item.input_audio_transcription.completed" -> (m["transcript"] as? String)?.let { listOf(LiveEvent.CallerText(it)) }.orEmpty()
            "input_audio_buffer.speech_started" -> listOf(LiveEvent.Interrupted)
            "response.done" -> listOf(LiveEvent.TurnComplete)
            "response.function_call_arguments.done" -> {
                val args = try { toolArgs(Json.parse(m["arguments"]?.toString().orEmpty().ifBlank { "{}" })) } catch (e: IllegalArgumentException) { emptyMap() }
                listOf(LiveEvent.Tool(m["call_id"]?.toString().orEmpty(), m["name"]?.toString().orEmpty(), args))
            }
            "error" -> listOf(LiveEvent.Failure((m["error"] as? Map<*, *>)?.get("message")?.toString() ?: "OpenAI error"))
            else -> if (type.isEmpty()) emptyList() else emptyList()
        }
    }
}
