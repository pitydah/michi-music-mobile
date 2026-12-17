package org.michimusic.player.wave2

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Bounded, clean-room AIFF/AIFF-C PCM wire-format contract.
 * The container headers are big-endian even for AIFC 'sowt' PCM payloads.
 * No format claim is made for codecs other than uncompressed integer PCM.
 */
internal object Wave2AiffPcm {
    data class AudioInfo(
        val channelCount: Int,
        val declaredFrames: Long,
        val bitsPerSample: Int,
        val sampleRateHz: Int,
        val inputLittleEndian: Boolean,
        val compressionFourCc: String,
    ) {
        val inputBytesPerSample: Int = bitsPerSample / 8
        val inputBytesPerFrame: Int = channelCount * inputBytesPerSample
        // Android raw PCM8 is unsigned: signed AIFF PCM8 is widened losslessly to PCM16.
        val outputBitsPerSample: Int = if (bitsPerSample == 8) 16 else bitsPerSample
        val outputBytesPerFrame: Int = channelCount * (outputBitsPerSample / 8)
        val declaredPcmBytes: Long = declaredFrames * inputBytesPerFrame
        val durationUs: Long = declaredFrames * 1_000_000L / sampleRateHz
    }

    fun u16(data: ByteArray, offset: Int): Int {
        require(offset >= 0 && offset + 2 <= data.size) { "Truncated IFF u16" }
        return ((data[offset].toInt() and 255) shl 8) or (data[offset + 1].toInt() and 255)
    }

    fun u32(data: ByteArray, offset: Int): Long {
        require(offset >= 0 && offset + 4 <= data.size) { "Truncated IFF u32" }
        return ((data[offset].toLong() and 255L) shl 24) or
            ((data[offset + 1].toLong() and 255L) shl 16) or
            ((data[offset + 2].toLong() and 255L) shl 8) or (data[offset + 3].toLong() and 255L)
    }

    fun fourCc(bytes: ByteArray, from: Int): String {
        require(from >= 0 && from + 4 <= bytes.size) { "Truncated IFF FourCC" }
        return String(bytes, from, 4, Charsets.US_ASCII)
    }

    /** Finite, positive, integral sample rates only; no silent rounding of unsupported clocks. */
    fun decodeExtended80(rateBytes: ByteArray, start: Int): Int {
        require(start >= 0 && start + 10 <= rateBytes.size) { "Truncated extended80" }
        val sign = rateBytes[start].toInt() and 0x80
        val exponent = ((rateBytes[start].toInt() and 0x7F) shl 8) or
            (rateBytes[start + 1].toInt() and 255)
        val high = u32(rateBytes, start + 2)
        val low = u32(rateBytes, start + 6)
        require(sign == 0 && exponent in 1..0x7FFE && (high and 0x80000000L) != 0L) {
            "Unsupported AIFF sample rate encoding"
        }
        val significand = high.toDouble() / 2_147_483_648.0 + low.toDouble() / 9_223_372_036_854_775_808.0
        val value = Math.scalb(significand, exponent - 16383)
        require(value.isFinite() && value in 8_000.0..384_000.0) { "AIFF rate out of supported range" }
        val rounded = value.roundToInt()
        require(abs(value - rounded) <= 0.000001) { "Non-integral AIFF rate is not representable" }
        return rounded
    }

    fun parseComm(bytes: ByteArray, isAifc: Boolean): AudioInfo {
        require(bytes.size >= (if (isAifc) 22 else 18)) { "Truncated COMM" }
        val channels = u16(bytes, 0)
        val frames = u32(bytes, 2)
        val bits = u16(bytes, 6)
        val rate = decodeExtended80(bytes, 8)
        val codec = if (isAifc) fourCc(bytes, 18) else "NONE"
        require(codec in setOf("NONE", "twos", "sowt")) { "Unsupported AIFF-C compression $codec" }
        require(channels in 1..8 && frames > 0L && bits in setOf(8, 16, 24, 32)) {
            "Unsupported AIFF PCM layout"
        }
        return AudioInfo(channels, frames, bits, rate, codec == "sowt", codec)
    }

    /**
     * Return little-endian Media3 PCM, converting signed AIFF8 to signed 16-bit.
     * Never read past complete interleaved sample frames.
     */
    fun toLittleEndianPcm(input: ByteArray, length: Int, info: AudioInfo): ByteArray {
        require(length in 0..input.size && length % info.inputBytesPerFrame == 0) {
            "Incomplete AIFF PCM frame"
        }
        if (info.bitsPerSample == 8) {
            return ByteArray(length * 2).also { out ->
                for (i in 0 until length) {
                    out[i * 2] = 0
                    out[i * 2 + 1] = input[i] // signed 8-bit sign extension via high byte
                }
            }
        }
        val pcm = input.copyOf(length)
        if (!info.inputLittleEndian) {
            val sampleBytes = info.inputBytesPerSample
            for (i in pcm.indices step sampleBytes) {
                for (j in 0 until sampleBytes / 2) {
                    val right = i + sampleBytes - 1 - j
                    val left = i + j
                    val t = pcm[left]
                    pcm[left] = pcm[right]
                    pcm[right] = t
                }
            }
        }
        return pcm
    }

    fun seekFrame(timeUs: Long, info: AudioInfo): Long =
        ((timeUs.coerceAtLeast(0L) / 1_000_000L) * info.sampleRateHz +
            ((timeUs.coerceAtLeast(0L) % 1_000_000L) * info.sampleRateHz) / 1_000_000L)
            .coerceIn(0L, info.declaredFrames)
}

/** Full, bounded directory walk for exact CUE only. No PCM is consumed while
 * scanning. The caller must reposition on Seek, then call again. A new source
 * epoch owns a fresh instance. Geometry alone is not a content/SAF receipt. */
internal class Wave2AiffExactDirectory {
    data class Geometry(val info: Wave2AiffPcm.AudioInfo, val dataStart: Long, val formEnd: Long)
    sealed interface Step {
        data class Seek(val position: Long) : Step
        data class Done(val geometry: Geometry) : Step
    }
    private var end = -1L
    private var next = 0L
    private var aifc = false
    private var comm: Wave2AiffPcm.AudioInfo? = null
    private var pcmStart = -1L
    private var chunks = 0

    /** read must return exactly n bytes at the current input position or throw. */
    fun step(position: Long, length: Long, read: (Int) -> ByteArray): Step {
        require(length in 12L..(0xffffffffL + 8L) && position in 0..length)
        var pos = position
        fun take(n: Int): ByteArray {
            require(n >= 0 && n.toLong() <= length - pos)
            return read(n).also { require(it.size == n); pos += n }
        }
        if (end < 0L) {
            if (pos != 0L) return Step.Seek(0)
            val h = take(12)
            require(Wave2AiffPcm.fourCc(h, 0) == "FORM")
            val kind = Wave2AiffPcm.fourCc(h, 8)
            require(kind == "AIFF" || kind == "AIFC")
            end = 8L + Wave2AiffPcm.u32(h, 4)
            require(end == length && end >= 54L)
            aifc = kind == "AIFC"
            next = 12L
        }
        require(length == end)
        while (true) {
            if (next == end) {
                val info = requireNotNull(comm)
                require(pcmStart >= 54L)
                return Step.Done(Geometry(info, pcmStart, end))
            }
            require(next in 12L..(end - 8L))
            if (pos != next) return Step.Seek(next)
            require(++chunks <= 256) { "AIFF exact directory budget" }
            val h = take(8)
            val size = Wave2AiffPcm.u32(h, 4)
            val padded = size + (size and 1L)
            require(padded <= end - pos) { "AIFF chunk exceeds FORM" }
            next = pos + padded
            when (Wave2AiffPcm.fourCc(h, 0)) {
                "COMM" -> {
                    require(comm == null && pcmStart < 0L)
                    val prefix = if (aifc) 22 else 18
                    require(size >= prefix.toLong())
                    val b = take(prefix)
                    val rate = exactRate(b, 8)
                    val info = Wave2AiffPcm.parseComm(b, aifc)
                    require(info.sampleRateHz == rate && rate % 75 == 0)
                    require(info.channelCount in 1..2 && info.bitsPerSample in setOf(16, 24, 32))
                    comm = info
                }
                "SSND" -> {
                    val info = requireNotNull(comm)
                    require(pcmStart < 0L && size >= 8L)
                    val b = take(8)
                    val offset = Wave2AiffPcm.u32(b, 0)
                    require(Wave2AiffPcm.u32(b, 4) == 0L && offset <= 8L * 1024 * 1024)
                    require(offset <= size - 8L)
                    // Strict exact subset, not a blanket constraint on ordinary AIFF.
                    require(size - 8L - offset == info.declaredPcmBytes)
                    pcmStart = pos + offset
                }
            }
        }
    }

    companion object {
        /** Integral 80-bit rate without Double rounding or epsilon admission. */
        internal fun exactRate(b: ByteArray, start: Int): Int {
            require(start >= 0 && start <= b.size - 10)
            val signExp = Wave2AiffPcm.u16(b, start)
            require(signExp and 0x8000 == 0)
            val e = signExp - 16383
            require(e in 12..18)
            val m = (Wave2AiffPcm.u32(b, start + 2).toULong() shl 32) or
                Wave2AiffPcm.u32(b, start + 6).toULong()
            require(m and (1uL shl 63) != 0uL)
            val shift = 63 - e
            require(m and ((1uL shl shift) - 1uL) == 0uL)
            val rate = (m shr shift).toInt()
            require(rate in 8000..384000)
            return rate
        }
    }
}
