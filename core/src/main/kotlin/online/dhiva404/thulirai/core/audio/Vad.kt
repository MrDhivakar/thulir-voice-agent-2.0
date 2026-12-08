package online.dhiva404.thulirai.core.audio

class VadConfig(
    val sampleRate: Int = Pcm.PHONE_RATE,
    val minRms: Double = 350.0,
    val noiseFactor: Double = 3.0,
    val startMs: Int = 60,
    val endSilenceMs: Int = 700,
    val maxUtteranceMs: Int = 15_000,
    val preRollMs: Int = 200,
    val minSpeechMs: Int = 160,
)

sealed interface VadEvent {
    data object SpeechStarted : VadEvent
    class Utterance(val pcm: ShortArray) : VadEvent
}

/** Energy-based voice activity detector with an adaptive noise floor. Feed it 10-40 ms chunks. */
class UtteranceDetector(private val cfg: VadConfig = VadConfig()) {
    private var floor = 100.0
    private var voicedMs = 0
    private val preRoll = ArrayDeque<ShortArray>()
    private var preRollMs = 0
    private var buffer = ArrayList<ShortArray>()
    private var speaking = false
    private var silenceMs = 0
    private var speechMs = 0
    private var totalMs = 0

    val isSpeaking: Boolean get() = speaking

    fun reset() {
        voicedMs = 0; preRoll.clear(); preRollMs = 0; buffer = ArrayList(); speaking = false
        silenceMs = 0; speechMs = 0; totalMs = 0
    }

    fun feed(frame: ShortArray): List<VadEvent> {
        if (frame.isEmpty()) return emptyList()
        val ms = (frame.size * 1000L / cfg.sampleRate).toInt().coerceAtLeast(1)
        val level = Pcm.rms(frame)
        val voiced = level > maxOf(cfg.minRms, floor * cfg.noiseFactor)
        val events = ArrayList<VadEvent>(1)
        if (!speaking) {
            if (!voiced) floor = floor * 0.95 + level * 0.05
            voicedMs = if (voiced) voicedMs + ms else 0
            preRoll.addLast(frame); preRollMs += ms
            while (preRollMs - preRoll.first().size * 1000 / cfg.sampleRate > cfg.preRollMs + cfg.startMs) {
                preRollMs -= preRoll.removeFirst().size * 1000 / cfg.sampleRate
            }
            if (voicedMs >= cfg.startMs) {
                speaking = true
                buffer = ArrayList(preRoll)
                totalMs = preRollMs; speechMs = voicedMs; silenceMs = 0
                preRoll.clear(); preRollMs = 0
                events.add(VadEvent.SpeechStarted)
            }
            return events
        }
        buffer.add(frame)
        totalMs += ms
        if (voiced) { silenceMs = 0; speechMs += ms } else silenceMs += ms
        if (silenceMs >= cfg.endSilenceMs || totalMs >= cfg.maxUtteranceMs) {
            val enough = speechMs >= cfg.minSpeechMs
            val pcm = ShortArray(buffer.sumOf { it.size }.toInt())
            var o = 0
            for (f in buffer) { f.copyInto(pcm, o); o += f.size }
            reset()
            if (enough) events.add(VadEvent.Utterance(pcm))
        }
        return events
    }
}

enum class SilenceAction { NONE, PROMPT, HANG_UP }

/** Asks "are you there?" once after a silence, then ends the call if it continues. */
class SilenceWatch(private val promptAfterMs: Long = 9_000, private val hangUpAfterMs: Long = 20_000) {
    private var quietSince = -1L
    private var prompted = false

    fun tick(now: Long, someoneTalking: Boolean): SilenceAction {
        if (someoneTalking) { quietSince = -1; prompted = false; return SilenceAction.NONE }
        if (quietSince < 0) quietSince = now
        val quiet = now - quietSince
        return when {
            quiet >= hangUpAfterMs -> SilenceAction.HANG_UP
            quiet >= promptAfterMs && !prompted -> { prompted = true; SilenceAction.PROMPT }
            else -> SilenceAction.NONE
        }
    }
}
