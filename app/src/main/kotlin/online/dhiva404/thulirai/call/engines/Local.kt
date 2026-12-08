package online.dhiva404.thulirai.call.engines

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import online.dhiva404.thulirai.ai.AiEngine
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.core.audio.Pcm
import online.dhiva404.thulirai.core.audio.Wav
import online.dhiva404.thulirai.core.call.Brain
import online.dhiva404.thulirai.core.call.CallBrief
import online.dhiva404.thulirai.core.call.CallTurn
import online.dhiva404.thulirai.core.call.CallTurnCodec
import online.dhiva404.thulirai.core.call.SpeechToText
import online.dhiva404.thulirai.core.call.TranscriptLine
import online.dhiva404.thulirai.core.call.Voice
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Android TTS rendered to PCM (synthesizeToFile) so it can be sent into the call instead of the
 * loudspeaker. The temporary WAV is deleted straight after it is read.
 */
class LocalVoice(private val context: Context, private val language: Language, private val voiceName: String) : Voice {
    private val ready = CompletableDeferred<Boolean>()
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }.also { engine ->
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) { waiting.remove(utteranceId)?.complete(true) }
            @Deprecated("Required by the base class") override fun onError(utteranceId: String) { waiting.remove(utteranceId)?.complete(false) }
            override fun onStop(utteranceId: String, interrupted: Boolean) { waiting.remove(utteranceId)?.complete(false) }
        })
    }

    override suspend fun synthesize(text: String): ShortArray = withContext(Dispatchers.IO) {
        check(ready.await()) { "Text-to-speech engine unavailable" }
        val tamil = language == Language.TAMIL || online.dhiva404.thulirai.core.LanguageDetector.detect(text) == Language.TAMIL
        val locale = Locale.forLanguageTag(if (tamil) "ta-IN" else "en-IN")
        check(tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE) { "No ${locale.toLanguageTag()} voice installed" }
        tts.voices.orEmpty().firstOrNull { it.name == voiceName && it.locale.language == locale.language }?.let { tts.voice = it }
        val id = UUID.randomUUID().toString()
        val file = File(context.cacheDir, "tts-$id.wav")
        val done = CompletableDeferred<Boolean>().also { waiting[id] = it }
        try {
            check(tts.synthesizeToFile(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), null, file, id) == TextToSpeech.SUCCESS) { "TTS refused the text" }
            check(withTimeoutOrNull(30_000) { done.await() } == true) { "TTS did not finish" }
            Wav.toPhone(file.readBytes())
        } finally { waiting.remove(id); file.delete() }
    }

    fun shutdown() { runCatching { tts.shutdown() } }
}

/**
 * Offline speech recognition: the on-device recogniser reads the caller's PCM through a pipe
 * (EXTRA_AUDIO_SOURCE). Needs Android 13+; no audio leaves the phone.
 */
class LocalStt(private val context: Context, private val languageTag: String) : SpeechToText {
    override suspend fun transcribe(pcm: ShortArray): String? {
        check(available(context)) { "On-device speech recognition unavailable" }
        val pipe = ParcelFileDescriptor.createPipe()
        val read = pipe[0]; val write = pipe[1]
        val writer = Thread {
            runCatching { ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(Pcm.toBytes(pcm)) } }
        }
        return try {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val rec = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    fun finish(text: String?) { if (cont.isActive) cont.resume(text); runCatching { rec.destroy() } }
                    rec.setRecognitionListener(object : RecognitionListener {
                        override fun onResults(results: Bundle) { finish(results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()) }
                        override fun onError(error: Int) { finish(null) } // no match is normal for noise
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    cont.invokeOnCancellation { runCatching { rec.cancel(); rec.destroy() } }
                    rec.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                    })
                    writer.start()
                }
            }
        } finally { runCatching { read.close() } }
    }

    companion object {
        fun available(c: Context) = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)
    }
}

/** The local llama.cpp model, constrained to the call-turn JSON by a GBNF grammar. */
class LlamaBrain(private val ai: AiEngine, private val modelName: String) : Brain {
    override suspend fun respond(brief: CallBrief, history: List<TranscriptLine>, userText: String): CallTurn {
        val prompt = CallTurnCodec.chatml(brief, history, userText)
        val raw = ai.generate(modelName, prompt, CallTurnCodec.grammar(), maxTokens = 160, temperature = 0.3f)
            ?: throw IllegalStateException("Local model could not generate a reply")
        return CallTurnCodec.decode(raw) ?: CallTurn("Sorry, could you say that again?", "none", null)
    }
}
