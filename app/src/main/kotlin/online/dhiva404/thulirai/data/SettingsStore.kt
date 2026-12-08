package online.dhiva404.thulirai.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.core.call.AiMode
import online.dhiva404.thulirai.core.call.AutoAnswerConfig
import online.dhiva404.thulirai.core.call.OnlineProvider
import online.dhiva404.thulirai.core.call.TrustedCallers
import online.dhiva404.thulirai.core.call.UnknownCallers

data class Settings(
    /** "auto", "en-IN" or "ta-IN" */
    val speechLanguage: String = "auto",
    val voiceName: String = "",
    val speechRate: Float = 1f,
    val speakReplies: Boolean = true,
    val continuous: Boolean = false,
    val wakeWord: Boolean = false,
    val preferOfflineSpeech: Boolean = true,
    val memoryEnabled: Boolean = true,
    val saveHistory: Boolean = true,
    val saveNotifications: Boolean = false,
    val announceNotifications: Boolean = false,
    val announceCalls: Boolean = false,
    val silenceUnknownCalls: Boolean = false,
    val mutedApps: Set<String> = emptySet(),
    val countryCode: String = "91",
    val activeModel: String = "",
    val onlineEnabled: Boolean = false,
    val onlineUrl: String = "",
    val onlineModel: String = "",
    // ---- AI calling ----
    val callMode: AiMode = AiMode.HYBRID,
    val callProvider: OnlineProvider = OnlineProvider.GEMINI_LIVE,
    val autoAnswer: Boolean = false,
    val autoAnswerDelay: Int = 15,
    val unknownCallers: UnknownCallers = UnknownCallers.ANSWER_WITH_AI,
    val trustedCallers: TrustedCallers = TrustedCallers.LET_RING,
    val trustedNumbers: Set<String> = emptySet(),
    val maxCallSeconds: Int = 180,
    val ownerName: String = "",
    val callNotes: String = "",
    /** "auto", "en", "ta" or "tanglish": language of the greeting and of local speech. */
    val callLanguage: String = "auto",
    val geminiModel: String = "gemini-3.8-live",
    val geminiVoice: String = "Kore",
    val openAiModel: String = "gpt-realtime",
    val openAiVoice: String = "marin",
    val cascadeSttUrl: String = "https://api.openai.com/v1/audio/transcriptions",
    val cascadeSttModel: String = "gpt-4o-transcribe",
    val cascadeLlmUrl: String = "https://api.openai.com/v1/chat/completions",
    val cascadeLlmModel: String = "",
    val cascadeTtsUrl: String = "https://api.openai.com/v1/audio/speech",
    val cascadeTtsModel: String = "gpt-4o-mini-tts",
    val cascadeTtsVoice: String = "alloy",
    val callVoiceName: String = "",
    val liveTranscript: Boolean = true,
    /** Owner confirmed they may transcribe calls under local law. Transcripts are never kept without it. */
    val transcriptConsent: Boolean = false,
    val saveTranscripts: Boolean = false,
    /** Said to incoming callers right after the AI disclosure. Also used when no AI engine is available. */
    val callScript: String = "",
    /** Never use AI on calls: only the script is spoken (and one reply is noted if offline speech recognition exists). */
    val scriptOnly: Boolean = false,
) {
    fun autoAnswerConfig() = AutoAnswerConfig(autoAnswer, autoAnswerDelay, unknownCallers, trustedCallers, trustedNumbers, maxCallSeconds)
}

private val Context.dataStore by preferencesDataStore("settings")

private object Keys {
    val speechLanguage = stringPreferencesKey("speechLanguage")
    val voiceName = stringPreferencesKey("voiceName")
    val speechRate = floatPreferencesKey("speechRate")
    val speakReplies = booleanPreferencesKey("speakReplies")
    val continuous = booleanPreferencesKey("continuous")
    val wakeWord = booleanPreferencesKey("wakeWord")
    val preferOffline = booleanPreferencesKey("preferOffline")
    val memory = booleanPreferencesKey("memory")
    val history = booleanPreferencesKey("history")
    val saveNotifications = booleanPreferencesKey("saveNotifications")
    val announceNotifications = booleanPreferencesKey("announceNotifications")
    val announceCalls = booleanPreferencesKey("announceCalls")
    val silenceUnknown = booleanPreferencesKey("silenceUnknown")
    val mutedApps = stringSetPreferencesKey("mutedApps")
    val countryCode = stringPreferencesKey("countryCode")
    val activeModel = stringPreferencesKey("activeModel")
    val online = booleanPreferencesKey("online")
    val onlineUrl = stringPreferencesKey("onlineUrl")
    val onlineModel = stringPreferencesKey("onlineModel")
    val callMode = stringPreferencesKey("callMode")
    val callProvider = stringPreferencesKey("callProvider")
    val autoAnswer = booleanPreferencesKey("autoAnswer")
    val autoAnswerDelay = intPreferencesKey("autoAnswerDelay")
    val unknownCallers = stringPreferencesKey("unknownCallers")
    val trustedCallers = stringPreferencesKey("trustedCallers")
    val trustedNumbers = stringSetPreferencesKey("trustedNumbers")
    val maxCallSeconds = intPreferencesKey("maxCallSeconds")
    val ownerName = stringPreferencesKey("ownerName")
    val callNotes = stringPreferencesKey("callNotes")
    val callLanguage = stringPreferencesKey("callLanguage")
    val geminiModel = stringPreferencesKey("geminiModel")
    val geminiVoice = stringPreferencesKey("geminiVoice")
    val openAiModel = stringPreferencesKey("openAiModel")
    val openAiVoice = stringPreferencesKey("openAiVoice")
    val cascadeSttUrl = stringPreferencesKey("cascadeSttUrl")
    val cascadeSttModel = stringPreferencesKey("cascadeSttModel")
    val cascadeLlmUrl = stringPreferencesKey("cascadeLlmUrl")
    val cascadeLlmModel = stringPreferencesKey("cascadeLlmModel")
    val cascadeTtsUrl = stringPreferencesKey("cascadeTtsUrl")
    val cascadeTtsModel = stringPreferencesKey("cascadeTtsModel")
    val cascadeTtsVoice = stringPreferencesKey("cascadeTtsVoice")
    val callVoiceName = stringPreferencesKey("callVoiceName")
    val liveTranscript = booleanPreferencesKey("liveTranscript")
    val transcriptConsent = booleanPreferencesKey("transcriptConsent")
    val saveTranscripts = booleanPreferencesKey("saveTranscripts")
    val callScript = stringPreferencesKey("callScript")
    val scriptOnly = booleanPreferencesKey("scriptOnly")
}

private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, default: E): E =
    this[key]?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

private fun Preferences.toSettings(): Settings {
    val d = Settings()
    return Settings(
        speechLanguage = this[Keys.speechLanguage] ?: d.speechLanguage,
        voiceName = this[Keys.voiceName] ?: d.voiceName,
        speechRate = this[Keys.speechRate] ?: d.speechRate,
        speakReplies = this[Keys.speakReplies] ?: d.speakReplies,
        continuous = this[Keys.continuous] ?: d.continuous,
        wakeWord = this[Keys.wakeWord] ?: d.wakeWord,
        preferOfflineSpeech = this[Keys.preferOffline] ?: d.preferOfflineSpeech,
        memoryEnabled = this[Keys.memory] ?: d.memoryEnabled,
        saveHistory = this[Keys.history] ?: d.saveHistory,
        saveNotifications = this[Keys.saveNotifications] ?: d.saveNotifications,
        announceNotifications = this[Keys.announceNotifications] ?: d.announceNotifications,
        announceCalls = this[Keys.announceCalls] ?: d.announceCalls,
        silenceUnknownCalls = this[Keys.silenceUnknown] ?: d.silenceUnknownCalls,
        mutedApps = this[Keys.mutedApps] ?: d.mutedApps,
        countryCode = this[Keys.countryCode] ?: d.countryCode,
        activeModel = this[Keys.activeModel] ?: d.activeModel,
        onlineEnabled = this[Keys.online] ?: d.onlineEnabled,
        onlineUrl = this[Keys.onlineUrl] ?: d.onlineUrl,
        onlineModel = this[Keys.onlineModel] ?: d.onlineModel,
        callMode = enum(Keys.callMode, d.callMode),
        callProvider = enum(Keys.callProvider, d.callProvider),
        autoAnswer = this[Keys.autoAnswer] ?: d.autoAnswer,
        autoAnswerDelay = this[Keys.autoAnswerDelay] ?: d.autoAnswerDelay,
        unknownCallers = enum(Keys.unknownCallers, d.unknownCallers),
        trustedCallers = enum(Keys.trustedCallers, d.trustedCallers),
        trustedNumbers = this[Keys.trustedNumbers] ?: d.trustedNumbers,
        maxCallSeconds = this[Keys.maxCallSeconds] ?: d.maxCallSeconds,
        ownerName = this[Keys.ownerName] ?: d.ownerName,
        callNotes = this[Keys.callNotes] ?: d.callNotes,
        callLanguage = this[Keys.callLanguage] ?: d.callLanguage,
        geminiModel = this[Keys.geminiModel] ?: d.geminiModel,
        geminiVoice = this[Keys.geminiVoice] ?: d.geminiVoice,
        openAiModel = this[Keys.openAiModel] ?: d.openAiModel,
        openAiVoice = this[Keys.openAiVoice] ?: d.openAiVoice,
        cascadeSttUrl = this[Keys.cascadeSttUrl] ?: d.cascadeSttUrl,
        cascadeSttModel = this[Keys.cascadeSttModel] ?: d.cascadeSttModel,
        cascadeLlmUrl = this[Keys.cascadeLlmUrl] ?: d.cascadeLlmUrl,
        cascadeLlmModel = this[Keys.cascadeLlmModel] ?: d.cascadeLlmModel,
        cascadeTtsUrl = this[Keys.cascadeTtsUrl] ?: d.cascadeTtsUrl,
        cascadeTtsModel = this[Keys.cascadeTtsModel] ?: d.cascadeTtsModel,
        cascadeTtsVoice = this[Keys.cascadeTtsVoice] ?: d.cascadeTtsVoice,
        callVoiceName = this[Keys.callVoiceName] ?: d.callVoiceName,
        liveTranscript = this[Keys.liveTranscript] ?: d.liveTranscript,
        transcriptConsent = this[Keys.transcriptConsent] ?: d.transcriptConsent,
        saveTranscripts = this[Keys.saveTranscripts] ?: d.saveTranscripts,
        callScript = this[Keys.callScript] ?: d.callScript,
        scriptOnly = this[Keys.scriptOnly] ?: d.scriptOnly,
    )
}

private fun MutablePreferences.write(s: Settings) {
    this[Keys.speechLanguage] = s.speechLanguage; this[Keys.voiceName] = s.voiceName
    this[Keys.speechRate] = s.speechRate; this[Keys.speakReplies] = s.speakReplies
    this[Keys.continuous] = s.continuous; this[Keys.wakeWord] = s.wakeWord
    this[Keys.preferOffline] = s.preferOfflineSpeech; this[Keys.memory] = s.memoryEnabled
    this[Keys.history] = s.saveHistory; this[Keys.saveNotifications] = s.saveNotifications
    this[Keys.announceNotifications] = s.announceNotifications; this[Keys.announceCalls] = s.announceCalls
    this[Keys.silenceUnknown] = s.silenceUnknownCalls; this[Keys.mutedApps] = s.mutedApps
    this[Keys.countryCode] = s.countryCode; this[Keys.activeModel] = s.activeModel
    this[Keys.online] = s.onlineEnabled; this[Keys.onlineUrl] = s.onlineUrl
    this[Keys.onlineModel] = s.onlineModel
    this[Keys.callMode] = s.callMode.name; this[Keys.callProvider] = s.callProvider.name
    this[Keys.autoAnswer] = s.autoAnswer; this[Keys.autoAnswerDelay] = s.autoAnswerDelay
    this[Keys.unknownCallers] = s.unknownCallers.name; this[Keys.trustedCallers] = s.trustedCallers.name
    this[Keys.trustedNumbers] = s.trustedNumbers; this[Keys.maxCallSeconds] = s.maxCallSeconds
    this[Keys.ownerName] = s.ownerName; this[Keys.callNotes] = s.callNotes; this[Keys.callLanguage] = s.callLanguage
    this[Keys.geminiModel] = s.geminiModel; this[Keys.geminiVoice] = s.geminiVoice
    this[Keys.openAiModel] = s.openAiModel; this[Keys.openAiVoice] = s.openAiVoice
    this[Keys.cascadeSttUrl] = s.cascadeSttUrl; this[Keys.cascadeSttModel] = s.cascadeSttModel
    this[Keys.cascadeLlmUrl] = s.cascadeLlmUrl; this[Keys.cascadeLlmModel] = s.cascadeLlmModel
    this[Keys.cascadeTtsUrl] = s.cascadeTtsUrl; this[Keys.cascadeTtsModel] = s.cascadeTtsModel
    this[Keys.cascadeTtsVoice] = s.cascadeTtsVoice; this[Keys.callVoiceName] = s.callVoiceName
    this[Keys.liveTranscript] = s.liveTranscript; this[Keys.transcriptConsent] = s.transcriptConsent
    this[Keys.saveTranscripts] = s.saveTranscripts && s.transcriptConsent
    this[Keys.callScript] = s.callScript; this[Keys.scriptOnly] = s.scriptOnly
}

class SettingsStore(private val context: Context, private val scope: CoroutineScope) {
    private val state = MutableStateFlow(Settings())
    val flow: StateFlow<Settings> = state
    val value: Settings get() = state.value

    fun start() {
        scope.launch { context.dataStore.data.map { it.toSettings() }.collect { state.value = it } }
    }

    /** Reads from disk; use in freshly started processes where [value] may still be default. */
    suspend fun load(): Settings = context.dataStore.data.first().toSettings()

    fun update(change: (Settings) -> Settings) {
        scope.launch { context.dataStore.edit { it.write(change(it.toSettings())) } }
    }

    suspend fun clear() {
        context.dataStore.edit { it.clear() }
    }

    /** [name] "apiKey" is the legacy online chat fallback; others are "gemini", "openai", "cascade-stt", "cascade-llm", "cascade-tts". */
    fun setApiKey(key: String, name: String = "apiKey") {
        val pref = stringPreferencesKey(if (name == "apiKey") "apiKey" else "key_$name")
        scope.launch {
            context.dataStore.edit { if (key.isBlank()) it.remove(pref) else it[pref] = Vault.encrypt(key) }
        }
    }

    suspend fun apiKey(name: String = "apiKey"): String {
        val pref = stringPreferencesKey(if (name == "apiKey") "apiKey" else "key_$name")
        return context.dataStore.data.first()[pref]?.let { runCatching { Vault.decrypt(it) }.getOrNull() }.orEmpty()
    }

    suspend fun hasApiKey(name: String): Boolean = apiKey(name).isNotBlank()
}
