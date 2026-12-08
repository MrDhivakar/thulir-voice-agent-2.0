package online.dhiva404.thulirai.core.call

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import online.dhiva404.thulirai.core.audio.Pcm
import online.dhiva404.thulirai.core.audio.SilenceAction
import online.dhiva404.thulirai.core.audio.SilenceWatch
import online.dhiva404.thulirai.core.audio.StreamResampler
import online.dhiva404.thulirai.core.audio.UtteranceDetector
import online.dhiva404.thulirai.core.audio.VadConfig
import online.dhiva404.thulirai.core.audio.VadEvent

/** The call's audio path as seen by an engine. 16 kHz mono PCM16. */
interface PhoneAudio {
    fun play(pcm: ShortArray)
    fun clear()
    /** Milliseconds of audio queued for the call but not yet played. */
    fun queuedMs(): Long
}

interface EngineCallbacks {
    fun transcript(role: Role, text: String)
    fun message(m: CallMessage)
    fun endRequested()
}

class EngineFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

interface CallEngine {
    val label: String
    /** Runs until cancelled or until the engine finishes; throws [EngineFailure] if it breaks. */
    suspend fun run(brief: CallBrief, history: List<TranscriptLine>, io: PhoneAudio, cb: EngineCallbacks)
    fun feed(frame: ShortArray)
    /** Owner instruction to relay, e.g. "tell the caller I'll call back later". */
    fun instruct(text: String)
}

interface SpeechToText { suspend fun transcribe(pcm: ShortArray): String? }
interface Brain { suspend fun respond(brief: CallBrief, history: List<TranscriptLine>, userText: String): CallTurn }
interface Voice { suspend fun synthesize(text: String): ShortArray }

/** STT -> LLM -> TTS turn loop, used for the offline engine and for custom online providers. */
class CascadeEngine(
    override val label: String,
    private val stt: SpeechToText,
    private val brain: Brain,
    private val voice: Voice,
    private val vad: VadConfig = VadConfig(),
    private val fillerAfterMs: Long = 3_000,
    private val filler: String = "One moment please.",
    private val clock: () -> Long = System::currentTimeMillis,
) : CallEngine {
    private val frames = Channel<ShortArray>(Channel.UNLIMITED)
    private val instructions = Channel<String>(Channel.UNLIMITED)

    override fun feed(frame: ShortArray) { frames.trySend(frame) }
    override fun instruct(text: String) { instructions.trySend(text) }

    override suspend fun run(brief: CallBrief, history: List<TranscriptLine>, io: PhoneAudio, cb: EngineCallbacks) = coroutineScope {
        val log = ArrayList(history)
        val detector = UtteranceDetector(vad)
        val watch = SilenceWatch()
        var turn: Job? = null
        var talking = false

        suspend fun speak(text: String) {
            val pcm = try { voice.synthesize(text) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw EngineFailure("Speech synthesis failed: ${e.message}", e) }
            io.play(pcm)
        }

        suspend fun respond(userText: String, owner: Boolean) {
            val line = if (owner) "[Owner instruction to relay politely to the caller: $userText]" else userText
            val fillerJob = launch { delay(fillerAfterMs); speak(filler) }
            val result = try {
                brain.respond(brief, log, line)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                throw EngineFailure("AI response failed: ${e.message}", e)
            } finally { fillerJob.cancel() }
            log.add(TranscriptLine(if (owner) Role.OWNER else Role.CALLER, userText, clock()))
            if (result.say.isNotBlank()) {
                log.add(TranscriptLine(Role.AGENT, result.say, clock()))
                cb.transcript(Role.AGENT, result.say)
                speak(result.say)
            }
            result.message?.let { cb.message(it) }
            if (result.action == "end_call") {
                while (io.queuedMs() > 0) delay(100)
                delay(600)
                cb.endRequested()
            }
        }

        launch {
            for (text in instructions) { turn?.cancel(); turn = launch { respond(text, owner = true) } }
        }
        launch {
            while (true) {
                delay(500)
                talking = detector.isSpeaking || io.queuedMs() > 0 || turn?.isActive == true
                when (watch.tick(clock(), talking)) {
                    SilenceAction.PROMPT -> turn = launch { speak("Are you still there?") }
                    SilenceAction.HANG_UP -> { cb.endRequested(); return@launch }
                    SilenceAction.NONE -> Unit
                }
            }
        }
        for (frame in frames) {
            for (event in detector.feed(frame)) when (event) {
                VadEvent.SpeechStarted -> {
                    // Caller talks over us: stop speaking and drop the pending answer.
                    if (io.queuedMs() > 0 || turn?.isActive == true) { turn?.cancel(); io.clear() }
                }
                is VadEvent.Utterance -> {
                    turn?.cancel()
                    turn = launch {
                        val text = try { stt.transcribe(event.pcm) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                            throw EngineFailure("Speech recognition failed: ${e.message}", e)
                        }?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            cb.transcript(Role.CALLER, text)
                            respond(text, owner = false)
                        }
                    }
                }
            }
        }
    }
}

/** Socket the realtime engine talks through; implemented over OkHttp on Android. */
interface RealtimeSocket { fun send(text: String): Boolean; fun close() }
interface RealtimeSocketListener {
    fun onOpen()
    fun onText(text: String)
    fun onClosed(reason: String)
}
fun interface RealtimeSocketFactory { fun open(url: String, headers: Map<String, String>, listener: RealtimeSocketListener): RealtimeSocket }

class RealtimeEngine(
    private val codec: RealtimeCodec,
    private val sockets: RealtimeSocketFactory,
    private val maxReconnects: Int = 2,
    private val backoffMs: Long = 1_000,
) : CallEngine {
    override val label get() = codec.label
    private val toPhone = mutableMapOf<Int, StreamResampler>()
    private var inResampler = StreamResampler(Pcm.PHONE_RATE, codec.inputRate)
    @Volatile private var socket: RealtimeSocket? = null
    @Volatile private var ready = false
    private val pendingText = ArrayList<String>()

    override fun feed(frame: ShortArray) {
        if (!ready) return
        socket?.send(codec.audio(inResampler.process(frame)))
    }

    override fun instruct(text: String) {
        val msg = "[Owner instruction to relay politely to the other person: $text]"
        synchronized(pendingText) {
            if (ready) codec.userText(msg).forEach { socket?.send(it) } else pendingText.add(msg)
        }
    }

    override suspend fun run(brief: CallBrief, history: List<TranscriptLine>, io: PhoneAudio, cb: EngineCallbacks) {
        var attempt = 0
        var endRequested = false
        while (true) {
            val closed = CompletableDeferred<String>()
            ready = false
            inResampler = StreamResampler(Pcm.PHONE_RATE, codec.inputRate)
            toPhone.clear()
            val listener = object : RealtimeSocketListener {
                override fun onOpen() { codec.setup(brief).forEach { socket?.send(it) } }
                override fun onText(text: String) {
                    for (event in codec.parse(text)) handle(event, io, cb) { endRequested = true }
                }
                override fun onClosed(reason: String) { closed.complete(reason) }
            }
            socket = sockets.open(codec.url(), codec.headers(), listener)
            val reason = try { closed.await() } catch (e: CancellationException) { socket?.close(); ready = false; throw e }
            ready = false
            if (endRequested) return
            if (attempt >= maxReconnects) throw EngineFailure("${codec.label} connection lost: $reason")
            attempt++
            delay(backoffMs * attempt)
        }
    }

    private fun handle(e: LiveEvent, io: PhoneAudio, cb: EngineCallbacks, onEnd: () -> Unit) {
        when (e) {
            LiveEvent.Ready -> synchronized(pendingText) {
                ready = true
                pendingText.forEach { m -> codec.userText(m).forEach { socket?.send(it) } }
                pendingText.clear()
            }
            is LiveEvent.Audio -> io.play(toPhone.getOrPut(e.sampleRate) { StreamResampler(e.sampleRate, Pcm.PHONE_RATE) }.process(e.pcm))
            is LiveEvent.CallerText -> cb.transcript(Role.CALLER, e.text)
            is LiveEvent.AgentText -> cb.transcript(Role.AGENT, e.text)
            LiveEvent.Interrupted -> io.clear()
            LiveEvent.TurnComplete -> Unit
            is LiveEvent.Failure -> socket?.close()
            is LiveEvent.Tool -> {
                val reply = when (e.name) {
                    "take_message" -> {
                        cb.message(CallMessage(e.args["caller_name"].orEmpty(), e.args["reason"].orEmpty(), e.args["callback_number"].orEmpty(), e.args["urgency"]?.takeIf { it in setOf("low", "normal", "high") } ?: "normal"))
                        "Message saved."
                    }
                    "end_call" -> {
                        onEnd()
                        // Let the goodbye finish playing, then hang up.
                        Thread { while (io.queuedMs() > 0) Thread.sleep(100); Thread.sleep(800); cb.endRequested(); socket?.close() }.apply { isDaemon = true }.start()
                        "Ending the call now. Say nothing more."
                    }
                    else -> "Unknown tool."
                }
                codec.toolResult(e.id, e.name, reply).forEach { socket?.send(it) }
            }
        }
    }
}

/**
 * No AI at all. The disclosure and the owner's script were already spoken. If [stt] exists the engine
 * listens for one message from the other person, saves it, says [closing] and ends the call; without
 * [stt] it can only speak and hang up, so no reply is captured.
 */
class ScriptEngine(
    private val stt: SpeechToText?,
    private val voice: Voice,
    private val closing: String,
    private val listenMs: Long = 25_000,
    private val vad: VadConfig = VadConfig(),
) : CallEngine {
    private val frames = Channel<ShortArray>(Channel.UNLIMITED)
    override val label get() = if (stt != null) "Script + speech-to-text (no AI)" else "Script only (no AI)"
    override fun feed(frame: ShortArray) { frames.trySend(frame) }
    override fun instruct(text: String) = Unit

    override suspend fun run(brief: CallBrief, history: List<TranscriptLine>, io: PhoneAudio, cb: EngineCallbacks) = coroutineScope {
        suspend fun finish() {
            try { io.play(voice.synthesize(closing)) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw EngineFailure("Speech synthesis failed: ${e.message}", e) }
            while (io.queuedMs() > 0) delay(100)
            delay(500)
            cb.endRequested()
        }
        if (stt == null) { delay(1_500); finish(); return@coroutineScope }
        val detector = UtteranceDetector(vad)
        val heard = withTimeoutOrNull(listenMs) {
            var text: String? = null
            for (frame in frames) {
                for (event in detector.feed(frame)) if (event is VadEvent.Utterance) {
                    val t = try { stt.transcribe(event.pcm) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw EngineFailure("Speech recognition failed: ${e.message}", e) }?.trim().orEmpty()
                    if (t.isNotEmpty()) { text = t; break }
                }
                if (text != null) break
            }
            text
        }
        if (heard != null) {
            cb.transcript(Role.CALLER, heard)
            cb.message(CallMessage("", heard, "", "normal"))
        }
        finish()
    }
}
