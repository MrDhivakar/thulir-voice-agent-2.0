package online.dhiva404.thulirai.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.core.LanguageDetector
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Speaker(context: Context) {
    private val ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = finish(utteranceId)
            override fun onStop(utteranceId: String, interrupted: Boolean) = finish(utteranceId)
            @Deprecated("Required by the base class")
            override fun onError(utteranceId: String) = finish(utteranceId)
        })
    }

    private fun finish(id: String) {
        waiting.remove(id)?.complete(Unit)
    }

    fun voices(): List<String> = runCatching {
        tts.voices.orEmpty().filter { it.locale.language == "en" || it.locale.language == "ta" }.map { it.name }.sorted()
    }.getOrDefault(emptyList())

    /** Suspends until playback finishes or is stopped. False if no engine can speak. */
    suspend fun speak(text: String, rate: Float, voiceName: String): Boolean {
        if (!ready.await() || text.isBlank()) return false
        val tamil = LanguageDetector.detect(text) == Language.TAMIL
        val locale = Locale.forLanguageTag(if (tamil) "ta-IN" else "en-IN")
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) return false
        tts.voices.orEmpty().firstOrNull { it.name == voiceName && it.locale.language == locale.language }?.let { tts.voice = it }
        tts.setSpeechRate(rate)
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        waiting[id] = done
        if (tts.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            waiting.remove(id)
            return false
        }
        done.await()
        return true
    }

    fun stop() {
        tts.stop()
        waiting.keys.toList().forEach(::finish)
    }
}
