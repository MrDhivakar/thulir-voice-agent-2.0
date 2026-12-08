package online.dhiva404.thulirai.call

import android.os.Build
import android.telecom.Call
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Background audio processing is a @SystemApi on [Call]; the default phone app may use it
 * (this is how OpenLine does it). Called by reflection, and every failure is returned, never hidden.
 */
object CallHidden {
    init { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { HiddenApiBypass.addHiddenApiExemptions("L") } }

    fun enter(call: Call): Result<Unit> = runCatching {
        Call::class.java.getMethod("enterBackgroundAudioProcessing").invoke(call); Unit
    }.recoverCatching { throw IllegalStateException("Cannot take the call into background audio processing: ${it.cause?.message ?: it.message}") }

    /** [ring] false: the call goes back to normal handset audio and stays connected. */
    fun exit(call: Call, ring: Boolean = false): Result<Unit> = runCatching {
        Call::class.java.getMethod("exitBackgroundAudioProcessing", Boolean::class.javaPrimitiveType).invoke(call, ring); Unit
    }.recoverCatching { throw IllegalStateException("Cannot hand the call back: ${it.cause?.message ?: it.message}") }

    const val STATE_AUDIO_PROCESSING = 12
}
