package online.dhiva404.thulirai.core.helper

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Framing of the loopback audio link between the privileged helper process and the app:
 * [type:1][length:4 big endian][payload]. Audio is 16 kHz mono PCM16 little endian.
 */
object Frames {
    const val HELLO = 1      // helper -> app: token + call id (UTF-8)
    const val CAPTURE = 2    // helper -> app: caller audio
    const val PLAY = 3       // app -> helper: audio for the call
    const val CLEAR = 4      // app -> helper: drop queued playback
    const val QUEUE = 5      // helper -> app: queued playback in ms (4 bytes)
    const val ERROR = 6      // helper -> app: text
    const val MAX_PAYLOAD = 1 shl 20

    class Frame(val type: Int, val payload: ByteArray)

    class Writer(out: OutputStream) {
        private val data = DataOutputStream(out)
        @Synchronized fun write(type: Int, payload: ByteArray = ByteArray(0)) {
            require(payload.size <= MAX_PAYLOAD) { "Frame too large" }
            data.writeByte(type); data.writeInt(payload.size); data.write(payload); data.flush()
        }
    }

    class Reader(input: InputStream) {
        private val data = DataInputStream(input)
        /** Null at a clean end of stream. */
        fun read(): Frame? {
            val type = try { data.readUnsignedByte() } catch (e: EOFException) { return null }
            val size = data.readInt()
            if (size < 0 || size > MAX_PAYLOAD) throw java.io.IOException("Bad frame length $size")
            val payload = ByteArray(size)
            data.readFully(payload)
            return Frame(type, payload)
        }
    }

    fun intBytes(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    fun bytesInt(b: ByteArray) = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
}
