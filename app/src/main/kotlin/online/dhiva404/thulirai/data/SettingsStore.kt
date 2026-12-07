package online.dhiva404.thulirai.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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
)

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
    val apiKey = stringPreferencesKey("apiKey")
}

private fun Preferences.toSettings(): Settings {
    val d = Settings()
    return Settings(
        this[Keys.speechLanguage] ?: d.speechLanguage, this[Keys.voiceName] ?: d.voiceName,
        this[Keys.speechRate] ?: d.speechRate, this[Keys.speakReplies] ?: d.speakReplies,
        this[Keys.continuous] ?: d.continuous, this[Keys.wakeWord] ?: d.wakeWord,
        this[Keys.preferOffline] ?: d.preferOfflineSpeech, this[Keys.memory] ?: d.memoryEnabled,
        this[Keys.history] ?: d.saveHistory, this[Keys.saveNotifications] ?: d.saveNotifications,
        this[Keys.announceNotifications] ?: d.announceNotifications, this[Keys.announceCalls] ?: d.announceCalls,
        this[Keys.silenceUnknown] ?: d.silenceUnknownCalls, this[Keys.mutedApps] ?: d.mutedApps,
        this[Keys.countryCode] ?: d.countryCode, this[Keys.activeModel] ?: d.activeModel,
        this[Keys.online] ?: d.onlineEnabled, this[Keys.onlineUrl] ?: d.onlineUrl,
        this[Keys.onlineModel] ?: d.onlineModel,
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

    fun setApiKey(key: String) {
        scope.launch {
            context.dataStore.edit { if (key.isBlank()) it.remove(Keys.apiKey) else it[Keys.apiKey] = Vault.encrypt(key) }
        }
    }

    suspend fun apiKey(): String =
        context.dataStore.data.first()[Keys.apiKey]?.let { runCatching { Vault.decrypt(it) }.getOrNull() }.orEmpty()
}

/** AES-GCM with a non-exportable Android Keystore key. */
private object Vault {
    private const val ALIAS = "thulir.apikey"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(blob: String): String {
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }
}
