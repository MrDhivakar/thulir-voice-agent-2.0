package online.dhiva404.thulirai.core.audio

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 16-bit mono little-endian PCM helpers. */
object Pcm {
    const val PHONE_RATE = 16_000

    fun toShorts(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): ShortArray {
        val n = length / 2
        return ShortArray(n) { i ->
            ((bytes[offset + 2 * i].toInt() and 0xFF) or (bytes[offset + 2 * i + 1].toInt() shl 8)).toShort()
        }
    }

    fun toBytes(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            out[2 * i] = (samples[i].toInt() and 0xFF).toByte()
            out[2 * i + 1] = (samples[i].toInt() shr 8).toByte()
        }
        return out
    }

    fun rms(samples: ShortArray): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s
        return sqrt(sum / samples.size)
    }

    fun durationMs(samples: Int, rate: Int = PHONE_RATE): Long = samples * 1000L / rate
}

/** Streaming linear resampler; keeps state across chunks so there are no clicks at boundaries. */
class StreamResampler(private val from: Int, private val to: Int) {
    private var position = 0.0
    private var last = 0

    fun process(input: ShortArray): ShortArray {
        if (from == to) return input
        val step = from.toDouble() / to
        val out = ArrayList<Short>((input.size / step).toInt() + 2)
        while (position < input.size) {
            val index = position.toInt()
            val frac = position - index
            val a = if (index == 0) last else input[index - 1].toInt()
            val b = input[index].toInt()
            out.add((a + (b - a) * frac).roundToInt().toShort())
            position += step
        }
        position -= input.size
        if (input.isNotEmpty()) last = input[input.size - 1].toInt()
        return out.toShortArray()
    }
}

class WavAudio(val sampleRate: Int, val samples: ShortArray)

object Wav {
    /** Reads 16-bit PCM WAV (as written by Android TextToSpeech) and mixes it down to mono. */
    fun parse(b: ByteArray): WavAudio {
        require(b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WAVE") { "Not a WAV file" }
        fun u16(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        fun u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
        var channels = 0
        var rate = 0
        var bits = 0
        var pos = 12
        while (pos + 8 <= b.size) {
            val id = String(b, pos, 4, Charsets.US_ASCII)
            val declared = u32(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                require(body + 16 <= b.size) { "Truncated fmt chunk" }
                val format = u16(body)
                require(format == 1 || format == 0xFFFE) { "Only PCM WAV is supported" }
                channels = u16(body + 2)
                rate = u32(body + 4).toInt()
                bits = u16(body + 14)
            } else if (id == "data") {
                require(channels > 0 && rate > 0) { "data before fmt" }
                require(bits == 16) { "Only 16-bit WAV is supported" }
                val available = (b.size - body).toLong()
                val size = if (declared == 0L || declared > available) available else declared
                val frames = (size / (2 * channels)).toInt()
                val out = ShortArray(frames)
                for (f in 0 until frames) {
                    var sum = 0
                    for (c in 0 until channels) {
                        val o = body + (f * channels + c) * 2
                        sum += ((b[o].toInt() and 0xFF) or (b[o + 1].toInt() shl 8)).toShort().toInt()
                    }
                    out[f] = (sum / channels).toShort()
                }
                return WavAudio(rate, out)
            }
            pos = body + declared.toInt().coerceAtLeast(0) + (declared.toInt() and 1)
        }
        throw IllegalArgumentException("No audio data")
    }

    fun encode(samples: ShortArray, rate: Int): ByteArray {
        val data = Pcm.toBytes(samples)
        fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        return "RIFF".toByteArray() + le32(36 + data.size) + "WAVEfmt ".toByteArray() + le32(16) + le16(1) + le16(1) +
            le32(rate) + le32(rate * 2) + le16(2) + le16(16) + "data".toByteArray() + le32(data.size) + data
    }

    /** WAV from any source to the 16 kHz phone format. */
    fun toPhone(wav: ByteArray): ShortArray {
        val audio = parse(wav)
        return StreamResampler(audio.sampleRate, Pcm.PHONE_RATE).process(audio.samples)
    }
}
