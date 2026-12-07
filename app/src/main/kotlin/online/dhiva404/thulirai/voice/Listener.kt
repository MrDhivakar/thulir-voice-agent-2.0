package online.dhiva404.thulirai.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed interface Heard {
    data class Text(val text: String) : Heard
    data object Silence : Heard
    data class Error(val message: String) : Heard
}

/** One utterance from Android's speech recogniser. Must be called on the main thread. */
class Listener(private val context: Context) {
    suspend fun listen(
        language: String,
        preferOffline: Boolean,
        onLevel: (Float) -> Unit,
        onPartial: (String) -> Unit,
    ): Heard {
        if (preferOffline && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            val local = once(SpeechRecognizer.createOnDeviceSpeechRecognizer(context), language, true, onLevel, onPartial)
            // The on-device recogniser may lack the language pack; fall back to the system one.
            if (local !is Heard.Error) return local
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return Heard.Error("No speech recognition service is installed")
        return once(SpeechRecognizer.createSpeechRecognizer(context), language, preferOffline, onLevel, onPartial)
    }

    private suspend fun once(
        recognizer: SpeechRecognizer,
        language: String,
        preferOffline: Boolean,
        onLevel: (Float) -> Unit,
        onPartial: (String) -> Unit,
    ): Heard = suspendCancellableCoroutine { continuation ->
        var finished = false
        fun finish(result: Heard) {
            if (finished) return
            finished = true
            recognizer.destroy()
            continuation.resume(result)
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                finish(if (text.isNullOrBlank()) Heard.Silence else Heard.Text(text))
            }

            override fun onPartialResults(partialResults: Bundle) {
                partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }

            override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))

            override fun onError(error: Int) = finish(
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard.Silence
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Heard.Error("Microphone permission is needed")
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        Heard.Error("Speech recognition needs a network or an offline language pack")
                    else -> Heard.Error("Speech recognition error $error")
                },
            )

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        continuation.invokeOnCancellation {
            // Cancellation originates on the main dispatcher.
            if (!finished) {
                finished = true
                recognizer.destroy()
            }
        }
        recognizer.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline),
        )
    }
}
