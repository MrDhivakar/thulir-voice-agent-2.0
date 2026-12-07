package online.dhiva404.thulirai.ai

import androidx.annotation.Keep

@Keep
fun interface ProgressListener {
    fun onProgress(progress: Float)
}

/** Native methods; see src/main/cpp/jni.cpp. */
@Keep
object LlamaBridge {
    val available: Boolean = runCatching { System.loadLibrary("thulir_llama") }.isSuccess

    external fun create(): Long
    external fun load(handle: Long, path: ByteArray, contextTokens: Int, threads: Int, listener: ProgressListener): Boolean
    external fun generate(handle: Long, prompt: ByteArray, grammar: ByteArray, maxTokens: Int, temperature: Float): ByteArray?
    external fun cancel(handle: Long)
    external fun unload(handle: Long)
}
