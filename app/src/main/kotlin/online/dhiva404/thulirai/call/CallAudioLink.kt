package online.dhiva404.thulirai.call

import online.dhiva404.thulirai.core.audio.Pcm
import online.dhiva404.thulirai.core.call.PhoneAudio
import online.dhiva404.thulirai.core.helper.Frames
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

/**
 * App end of the loopback link to the privileged helper. Receives the other party's voice and
 * sends audio into the call. Only accepts the helper that presents this call's one-time token.
 * Audio exists in memory only; nothing is written to disk.
 */
class CallAudioLink(private val onCapture: (ShortArray) -> Unit, private val onError: (String) -> Unit) : PhoneAudio {
    val token: String = ByteArray(24).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: Frames.Writer? = null
    @Volatile private var playbackEndsAt = 0L
    @Volatile private var closed = false

    /** Blocks until the helper connects and identifies itself, or the time runs out. */
    fun awaitHelper(callId: String, timeoutMs: Int): Boolean = try {
        server.soTimeout = timeoutMs
        val s = server.accept()
        s.tcpNoDelay = true; s.soTimeout = 5_000
        val reader = Frames.Reader(s.getInputStream())
        val hello = reader.read()
        val ok = hello?.type == Frames.HELLO && String(hello.payload).split("\n").let { it.size == 2 && it[0] == token && it[1] == callId }
        if (!ok) { s.close(); false } else {
            s.soTimeout = 0
            socket = s; writer = Frames.Writer(s.getOutputStream())
            Thread({ readLoop(reader) }, "call-capture").apply { isDaemon = true; start() }
            true
        }
    } catch (e: Exception) { false } finally { runCatching { server.close() } }

    private fun readLoop(reader: Frames.Reader) {
        try {
            while (!closed) {
                val f = reader.read() ?: break
                when (f.type) {
                    Frames.CAPTURE -> onCapture(Pcm.toShorts(f.payload))
                    Frames.ERROR -> onError(String(f.payload))
                }
            }
        } catch (e: Exception) { if (!closed) onError(e.message ?: "audio link broke") }
        if (!closed) onError("audio link closed")
    }

    override fun play(pcm: ShortArray) {
        val w = writer ?: return
        var i = 0
        while (i < pcm.size) {
            val n = minOf(CHUNK, pcm.size - i)
            runCatching { w.write(Frames.PLAY, Pcm.toBytes(pcm.copyOfRange(i, i + n))) }.onFailure { onError("playback failed: ${it.message}"); return }
            i += n
        }
        val now = System.currentTimeMillis()
        playbackEndsAt = maxOf(now, playbackEndsAt) + Pcm.durationMs(pcm.size)
    }

    override fun clear() {
        runCatching { writer?.write(Frames.CLEAR) }
        playbackEndsAt = 0
    }

    override fun queuedMs(): Long = maxOf(0, playbackEndsAt - System.currentTimeMillis())

    fun close() {
        closed = true
        runCatching { server.close() }
        runCatching { socket?.close() }
    }

    private companion object { const val CHUNK = 3_200 } // 200 ms at 16 kHz
}
