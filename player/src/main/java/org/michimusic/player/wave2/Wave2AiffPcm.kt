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
