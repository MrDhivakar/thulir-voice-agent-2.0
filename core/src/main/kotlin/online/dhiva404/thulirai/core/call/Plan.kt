package online.dhiva404.thulirai.core.call

enum class AiMode { ONLINE, OFFLINE, HYBRID }
enum class OnlineProvider(val label: String) {
    GEMINI_LIVE("Gemini Live"),
    OPENAI_REALTIME("OpenAI Realtime"),
    CASCADE("Custom STT + LLM + TTS"),
}

data class EngineFacts(
    val mode: AiMode,
    val provider: OnlineProvider,
    val network: Boolean,
    val providerConfigured: Boolean,
    val offlineModel: Boolean,
    val offlineSpeech: Boolean,
)

sealed interface EngineChoice {
    data class Online(val provider: OnlineProvider) : EngineChoice
    data object Offline : EngineChoice
    data class Unavailable(val reason: String) : EngineChoice
}

object ModeSelector {
    private fun offlineGap(f: EngineFacts): String? = when {
        !f.offlineModel -> "No local model is imported."
        !f.offlineSpeech -> "Offline speech recognition for call audio needs Android 13 or newer with an on-device recogniser."
        else -> null
    }

    private fun onlineGap(f: EngineFacts): String? = when {
        !f.network -> "No network connection."
        !f.providerConfigured -> "${f.provider.label} is not configured (API key or endpoints missing)."
        else -> null
    }

    fun choose(f: EngineFacts): EngineChoice = when (f.mode) {
        AiMode.ONLINE -> onlineGap(f)?.let { EngineChoice.Unavailable(it) } ?: EngineChoice.Online(f.provider)
        AiMode.OFFLINE -> offlineGap(f)?.let { EngineChoice.Unavailable(it) } ?: EngineChoice.Offline
        AiMode.HYBRID -> when {
            onlineGap(f) == null -> EngineChoice.Online(f.provider)
            offlineGap(f) == null -> EngineChoice.Offline
            else -> EngineChoice.Unavailable("Online: ${onlineGap(f)} Offline: ${offlineGap(f)}")
        }
    }

    /** Engine to switch to after the chosen one failed mid-call. Only hybrid mode may switch. */
    fun fallback(f: EngineFacts, failed: EngineChoice): EngineChoice? =
        if (f.mode == AiMode.HYBRID && failed is EngineChoice.Online && offlineGap(f) == null) EngineChoice.Offline else null
}

enum class UnknownCallers { LET_RING, ANSWER_WITH_AI }
enum class TrustedCallers { LET_RING, ANSWER_WITH_AI }

data class AutoAnswerConfig(
    val enabled: Boolean = false,
    val delaySeconds: Int = 15,
    val unknown: UnknownCallers = UnknownCallers.ANSWER_WITH_AI,
    val trusted: TrustedCallers = TrustedCallers.LET_RING,
    val trustedNumbers: Set<String> = emptySet(),
    val maxCallSeconds: Int = 180,
)

sealed interface AnswerDecision {
    data class AnswerAfter(val seconds: Int) : AnswerDecision
    data class LetRing(val reason: String) : AnswerDecision
}

object AutoAnswer {
    /** Compares by the last 10 digits so +91 98765 43210 equals 098765-43210. */
    fun key(number: String): String = number.filter(Char::isDigit).takeLast(10)

    fun decide(config: AutoAnswerConfig, number: String, emergency: Boolean, ownerBusy: Boolean): AnswerDecision {
        if (!config.enabled) return AnswerDecision.LetRing("Automatic answering is off.")
        if (emergency) return AnswerDecision.LetRing("Emergency numbers are never auto-answered.")
        if (ownerBusy) return AnswerDecision.LetRing("Another call is in progress.")
        val known = number.isNotBlank() && config.trustedNumbers.any { key(it).isNotEmpty() && key(it) == key(number) }
        val policy = if (known) config.trusted == TrustedCallers.ANSWER_WITH_AI else config.unknown == UnknownCallers.ANSWER_WITH_AI
        return if (policy) AnswerDecision.AnswerAfter(config.delaySeconds.coerceIn(2, 60))
        else AnswerDecision.LetRing(if (known) "Trusted caller: ringing for you." else "Unknown callers are set to ring.")
    }
}
