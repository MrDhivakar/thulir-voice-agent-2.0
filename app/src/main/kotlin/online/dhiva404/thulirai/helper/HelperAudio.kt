package online.dhiva404.thulirai.helper

// Capture/playback approach adapted from OpenLine's CallAudioEngine (MIT).

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import online.dhiva404.thulirai.core.helper.Frames
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue

/**
 * Runs inside the privileged helper process (uid shell or root, which hold CAPTURE_AUDIO_OUTPUT).
 * Captures the remote party (VOICE_DOWNLINK) and plays app audio into the telephony output,
 * exchanging both with the app over a loopback socket. Never writes audio to disk.
 */
class HelperAudio(private val context: Context?) {
    private var session: Session? = null

    @Synchronized fun start(callId: String, port: Int, token: String) {
        if (session?.callId == callId) return
        stop()
        session = Session(callId, port, token).also { it.start() }
    }

    @Synchronized fun stop(callId: String? = null) {
        val s = session ?: return
        if (callId != null && s.callId != callId) return
        s.close(); session = null
    }

    @Synchronized fun activeCallId(): String? = session?.callId

    private inner class Session(val callId: String, val port: Int, val token: String) {
        private val record = buildRecord()
        private val track = buildTrack()
        private val queue = LinkedBlockingQueue<ByteArray>()
        private val socket = Socket()
        @Volatile private var running = true
        private lateinit var writer: Frames.Writer
        private val threads = ArrayList<Thread>()

        fun start() {
            socket.connect(InetSocketAddress("127.0.0.1", port), 3_000)
            socket.tcpNoDelay = true
            writer = Frames.Writer(socket.getOutputStream())
            writer.write(Frames.HELLO, "$token\n$callId".toByteArray())
            record.startRecording(); track.play()
            Log.i(TAG, "audio started; playback routed to type=${track.routedDevice?.type}")
            threads += thread("capture") { captureLoop() }
            threads += thread("playback") { playbackLoop() }
            threads += thread("control") { controlLoop() }
        }

        fun close() {
            running = false
            runCatching { socket.close() }
            threads.forEach(Thread::interrupt)
            runCatching { record.stop() }; runCatching { track.stop() }
            threads.forEach { it.join(500) }
            record.release(); track.release()
        }

        private fun captureLoop() {
            val frame = ByteArray(FRAME_BYTES)
            while (running) {
                var read = 0
                while (read < frame.size && running) {
                    val n = record.read(frame, read, frame.size - read)
                    if (n <= 0) return
                    read += n
                }
                writer.write(Frames.CAPTURE, frame.copyOf(read))
            }
        }

        private fun controlLoop() {
            val reader = Frames.Reader(socket.getInputStream())
            while (running) {
                val f = reader.read() ?: break
                when (f.type) {
                    Frames.PLAY -> queue.offer(f.payload)
                    Frames.CLEAR -> { queue.clear(); runCatching { track.pause(); track.flush(); track.play() } }
                }
            }
            running = false
        }

        private fun playbackLoop() {
            while (running) {
                val chunk = try { queue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { return } ?: continue
                track.write(chunk, 0, chunk.size)
            }
        }

        private fun thread(name: String, body: () -> Unit) =
            Thread({ runCatching(body).onFailure { Log.w(TAG, "$name ended", it); runCatching { writer.write(Frames.ERROR, (it.message ?: name).toByteArray()) } } }, "helper-$name").apply { start() }

        @SuppressLint("MissingPermission")
        private fun buildRecord(): AudioRecord {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val b = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_DOWNLINK)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO)).setBufferSizeInBytes(maxOf(min, FRAME_BYTES) * 4)
            if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setContext(context)
            val r = b.build()
            check(r.state == AudioRecord.STATE_INITIALIZED) { r.release(); "VOICE_DOWNLINK capture unavailable on this device" }
            return r
        }

        private fun buildTrack(): AudioTrack {
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val b = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO)).setBufferSizeInBytes(maxOf(min, FRAME_BYTES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) b.setContext(context)
            val t = b.build()
            val device = telephonyOutput() ?: run { t.release(); throw IllegalStateException("TELEPHONY output device not found") }
            t.setPreferredDevice(device)
            return t
        }
    }

    private companion object {
        const val TAG = "ThulirHelperAudio"
        const val RATE = 16_000
        const val FRAME_BYTES = 640

        fun format(mask: Int): AudioFormat = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build()

        fun telephonyOutput(): AudioDeviceInfo? {
            val m = AudioManager::class.java.getDeclaredMethod("getDevicesStatic", Int::class.javaPrimitiveType).apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val devices = m.invoke(null, AudioManager.GET_DEVICES_OUTPUTS) as Array<AudioDeviceInfo>
            return devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }
        }
    }
}
