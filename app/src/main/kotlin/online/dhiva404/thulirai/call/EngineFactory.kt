package online.dhiva404.thulirai.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.call.engines.HttpBrain
import online.dhiva404.thulirai.call.engines.HttpStt
import online.dhiva404.thulirai.call.engines.HttpVoice
import online.dhiva404.thulirai.call.engines.LlamaBrain
import online.dhiva404.thulirai.call.engines.LocalStt
import online.dhiva404.thulirai.call.engines.LocalVoice
import online.dhiva404.thulirai.call.engines.OkHttpSocketFactory
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.core.call.CallBrief
import online.dhiva404.thulirai.core.call.CallEngine
import online.dhiva404.thulirai.core.call.CascadeEngine
import online.dhiva404.thulirai.core.call.CallSummarizer
import online.dhiva404.thulirai.core.call.EngineChoice
import online.dhiva404.thulirai.core.call.EngineFacts
import online.dhiva404.thulirai.core.call.GeminiLiveCodec
import online.dhiva404.thulirai.core.call.OnlineProvider
import online.dhiva404.thulirai.core.call.OpenAiRealtimeCodec
import online.dhiva404.thulirai.core.call.RealtimeEngine
import online.dhiva404.thulirai.core.call.RealtimeSettings
import online.dhiva404.thulirai.core.call.ScriptEngine
import online.dhiva404.thulirai.core.pick
import online.dhiva404.thulirai.core.call.TranscriptLine
import online.dhiva404.thulirai.data.Settings

/** Builds the engine the mode selector picked. API keys are read from the Keystore vault at call time. */
class EngineFactory(private val app: App) {
    var status: (String) -> Unit = {}
    private var localVoice: LocalVoice? = null

    fun network(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    suspend fun configured(s: Settings, p: OnlineProvider): Boolean = when (p) {
        OnlineProvider.GEMINI_LIVE -> app.settings.hasApiKey("gemini") && s.geminiModel.isNotBlank()
        OnlineProvider.OPENAI_REALTIME -> app.settings.hasApiKey("openai") && s.openAiModel.isNotBlank()
        OnlineProvider.CASCADE -> app.settings.hasApiKey("cascade-stt") && app.settings.hasApiKey("cascade-llm") && app.settings.hasApiKey("cascade-tts") &&
            s.cascadeLlmModel.isNotBlank() && s.cascadeSttUrl.isNotBlank() && s.cascadeLlmUrl.isNotBlank() && s.cascadeTtsUrl.isNotBlank()
    }

    suspend fun facts(s: Settings) = EngineFacts(
        mode = s.callMode, provider = s.callProvider, network = network(),
        providerConfigured = configured(s, s.callProvider),
        offlineModel = app.ai.resolve(s.activeModel) != null,
        offlineSpeech = LocalStt.available(app),
    )

    fun voice(language: Language, s: Settings): LocalVoice = (localVoice ?: LocalVoice(app, language, s.callVoiceName).also { localVoice = it })

    /** The no-AI engine: owner's script, optional offline speech-to-text for one reply. */
    fun script(brief: CallBrief, s: Settings): CallEngine = ScriptEngine(
        stt = if (LocalStt.available(app)) LocalStt(app, if (s.callLanguage == "ta") "ta-IN" else "en-IN") else null,
        voice = voice(brief.language, s),
        closing = brief.language.pick("Thank you. Goodbye.", "Nandri. Bye.", "நன்றி. வணக்கம்."),
    )

    suspend fun build(choice: EngineChoice, s: Settings, brief: CallBrief): CallEngine = when (choice) {
        is EngineChoice.Online -> when (choice.provider) {
            OnlineProvider.GEMINI_LIVE -> RealtimeEngine(GeminiLiveCodec(RealtimeSettings(s.geminiModel, s.geminiVoice, app.settings.apiKey("gemini"))), OkHttpSocketFactory(status))
            OnlineProvider.OPENAI_REALTIME -> RealtimeEngine(OpenAiRealtimeCodec(RealtimeSettings(s.openAiModel, s.openAiVoice, app.settings.apiKey("openai"), "gpt-4o-mini-transcribe")), OkHttpSocketFactory(status))
            OnlineProvider.CASCADE -> CascadeEngine(
                "Custom STT + LLM + TTS",
                HttpStt(s.cascadeSttUrl, s.cascadeSttModel, app.settings.apiKey("cascade-stt"), langHint(s)),
                HttpBrain(s.cascadeLlmUrl, s.cascadeLlmModel, app.settings.apiKey("cascade-llm")),
                HttpVoice(s.cascadeTtsUrl, s.cascadeTtsModel, s.cascadeTtsVoice, app.settings.apiKey("cascade-tts")),
            )
        }
        EngineChoice.Offline -> CascadeEngine(
            "Offline (on-device)",
            LocalStt(app, if (s.callLanguage == "ta") "ta-IN" else "en-IN"),
            LlamaBrain(app.ai, s.activeModel),
            voice(brief.language, s),
            fillerAfterMs = 4_000,
        )
        is EngineChoice.Unavailable -> error(choice.reason)
    }

    /** Post-call summary: the cascade LLM if configured, else the local model if loaded, else a template. */
    suspend fun summarize(s: Settings, brief: CallBrief, lines: List<TranscriptLine>, message: online.dhiva404.thulirai.core.call.CallMessage?, seconds: Long, offlineUsed: Boolean): String {
        val fallback = CallSummarizer.fallback(brief, lines, message, seconds)
        if (lines.none { it.role == online.dhiva404.thulirai.core.call.Role.CALLER }) return fallback
        return runCatching {
            when {
                !offlineUsed && s.callProvider == OnlineProvider.CASCADE && configured(s, OnlineProvider.CASCADE) && network() ->
                    HttpBrain(s.cascadeLlmUrl, s.cascadeLlmModel, app.settings.apiKey("cascade-llm")).complete(CallSummarizer.prompt(lines))
                offlineUsed -> app.ai.generate(s.activeModel, "<|im_start|>user\n${CallSummarizer.prompt(lines)}<|im_end|>\n<|im_start|>assistant\n", "", 140, 0.2f)?.trim()
                else -> null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { "$it\n$fallback".take(900) } ?: fallback
    }

    private fun langHint(s: Settings) = when (s.callLanguage) { "ta" -> "ta"; "en" -> "en"; else -> "" }

    fun shutdown() { localVoice?.shutdown(); localVoice = null }
}
