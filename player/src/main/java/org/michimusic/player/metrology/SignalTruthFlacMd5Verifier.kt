package org.michimusic.player.metrology

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Clean-room RFC 9639 FLAC STREAMINFO MD5 integrity verifier.
 *
 * Verifies the decoded pre-DSP PCM stream against the 16-byte reference MD5 stored in
 * the FLAC STREAMINFO metadata block. Rules:
 * - Reference MD5 of all zeros -> [Status.NO_REFERENCE] (never PASS).
 * - Samples are packed as signed little-endian `ceil(bitsPerSample / 8)` bytes per RFC 9639.
 * - Handles retries / partial-accept deltas without double counting.
 * - Publishes [Status.MATCH] or [Status.MISMATCH] ONLY after exact EOS from frame 0.
 * - Seek, track change, stop, or non-contiguous offset marks [Status.NOT_COMPLETE].
 * - Decoder error marks [Status.DECODE_ERROR].
 * - Thread-safe against A -> B track switch races via monotonic generation tokens.
 */
class SignalTruthFlacMd5Verifier {
    enum class Status {
        IDLE,
        VERIFYING,
        MATCH,
        MISMATCH,
        NO_REFERENCE,
        NOT_COMPLETE,
        DECODE_ERROR,
    }

    data class StreamInfo(
        val minBlockSize: Int,
        val maxBlockSize: Int,
        val sampleRateHz: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val totalSamples: Long,
        val md5Hex: String,
    ) {
        val hasReferenceMd5: Boolean
            get() = md5Hex != ZERO_MD5_HEX
    }

    data class Result(
        val generation: Long,
        val status: Status,
        val referenceMd5Hex: String?,
        val computedMd5Hex: String?,
        val samplesFed: Long,
        val expectedSamples: Long,
    )

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val latestResult = AtomicReference(
        Result(0L, Status.IDLE, null, null, 0L, 0L),
    )

    private var activeInfo: StreamInfo? = null
    private var digest: MessageDigest? = null
    private var samplesFed = 0L
    private var bytesPerSample = 0
    private var activeStatus = Status.IDLE
    private var lastAcceptedEndPos = -1
    private var lastAcceptedBufferToken: Long = -1L

    /** Begin verification for a new track occurrence. Always invalidates prior state. */
    fun beginTrack(streamInfoData: ByteArray?, fromFrameZero: Boolean): Long {
        val gen = generation.incrementAndGet()
        synchronized(lock) {
            resetLocked()
            val info = streamInfoData?.let(::parseStreamInfo)
            if (info == null) {
                activeStatus = Status.IDLE
                latestResult.set(Result(gen, Status.IDLE, null, null, 0L, 0L))
                return gen
            }
            activeInfo = info
            bytesPerSample = (info.bitsPerSample + 7) / 8
            if (!info.hasReferenceMd5) {
                activeStatus = Status.NO_REFERENCE
                latestResult.set(Result(gen, Status.NO_REFERENCE, info.md5Hex, null, 0L, info.totalSamples))
                return gen
            }
            if (!fromFrameZero || bytesPerSample !in 1..4) {
                activeStatus = Status.NOT_COMPLETE
                latestResult.set(Result(gen, Status.NOT_COMPLETE, info.md5Hex, null, 0L, info.totalSamples))
                return gen
            }
            digest = MessageDigest.getInstance("MD5")
            activeStatus = Status.VERIFYING
            latestResult.set(Result(gen, Status.VERIFYING, info.md5Hex, null, 0L, info.totalSamples))
        }
        return gen
    }

    /**
     * Feed decoded pre-DSP signed little-endian PCM bytes accepted by the sink.
     * Supports partial-accept retries on the same buffer by accepting only the newly consumed delta.
     *
     * @param expectedGeneration token returned by [beginTrack] to prevent A->B races.
     * @param bufferToken unique per-output-buffer sequence id (pass -1L to skip dedup).
     * @param startOffset byte offset inside [buffer] representing start of the buffer slice.
     * @param acceptedBytes cumulative bytes of this buffer accepted so far (0..remaining).
     */
    fun feedAcceptedPcmBytes(
        expectedGeneration: Long,
        buffer: ByteBuffer,
        startOffset: Int,
        acceptedBytes: Int,
        bufferToken: Long = -1L,
    ) {
        if (acceptedBytes <= 0 || expectedGeneration != generation.get()) return
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val info = activeInfo ?: return
            val md = digest ?: return
            val frameBytes = bytesPerSample * info.channels
            if (frameBytes <= 0) return

            val consumedFrom = if (bufferToken >= 0L && bufferToken == lastAcceptedBufferToken) {
                lastAcceptedEndPos
            } else {
                lastAcceptedBufferToken = bufferToken
                lastAcceptedEndPos = 0
                0
            }
            val newEnd = acceptedBytes.coerceAtMost(buffer.limit() - startOffset)
            if (newEnd <= consumedFrom) return
            val delta = newEnd - consumedFrom
            val dup = buffer.duplicate()
            dup.position(startOffset + consumedFrom)
            dup.limit(startOffset + newEnd)
            val tmp = ByteArray(delta.coerceAtMost(CHUNK_BYTES))
            var rem = delta
            while (rem > 0) {
                val n = rem.coerceAtMost(tmp.size)
                dup.get(tmp, 0, n)
                md.update(tmp, 0, n)
                rem -= n
            }
            lastAcceptedEndPos = newEnd
            samplesFed += delta.toLong() / bytesPerSample.toLong()
        }
    }

    /** Convenience method for unit tests feeding complete RFC 9639 packed signed LE PCM arrays. */
    fun feedPackedLeBytes(expectedGeneration: Long, bytes: ByteArray, length: Int = bytes.size) {
        if (length <= 0 || expectedGeneration != generation.get()) return
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val md = digest ?: return
            md.update(bytes, 0, length)
            if (bytesPerSample > 0) {
                samplesFed += length.toLong() / bytesPerSample.toLong()
            }
        }
    }

    /**
     * Convenience method for signed integer samples (e.g. from PCM16/24/32 decoders)
     * packed to RFC 9639 signed little-endian `ceil(bitsPerSample / 8)` bytes.
     */
    fun feedIntSamples(expectedGeneration: Long, samples: IntArray, count: Int = samples.size) {
        if (count <= 0 || expectedGeneration != generation.get()) return
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val md = digest ?: return
            val bps = bytesPerSample
            if (bps !in 1..4) return
            val out = ByteArray(count * bps)
            var p = 0
            for (i in 0 until count) {
                val v = samples[i]
                for (b in 0 until bps) {
                    out[p++] = ((v ushr (b * 8)) and 0xFF).toByte()
                }
            }
            md.update(out, 0, p)
            samplesFed += count.toLong()
        }
    }

    /** Finalize verification ONLY on exact end-of-stream. */
    fun finishAtEos(expectedGeneration: Long): Result {
        synchronized(lock) {
            if (expectedGeneration != generation.get()) return latestResult.get()
            if (activeStatus != Status.VERIFYING) return latestResult.get()
            val info = activeInfo ?: return latestResult.get()
            val md = digest ?: return latestResult.get()
            val computedHex = toHex(md.digest())
            val expectedTotal = info.totalSamples * info.channels.toLong()
            val status = when {
                info.totalSamples > 0L && samplesFed != expectedTotal -> Status.MISMATCH
                computedHex == info.md5Hex -> Status.MATCH
                else -> Status.MISMATCH
            }
            activeStatus = status
            digest = null
            val res = Result(
                generation = expectedGeneration,
                status = status,
                referenceMd5Hex = info.md5Hex,
                computedMd5Hex = computedHex,
                samplesFed = samplesFed,
                expectedSamples = expectedTotal,
            )
            latestResult.set(res)
            return res
        }
    }

    /** Mark verification incomplete (seek, stop, discontinuity, or background skip). */
    fun markNotComplete(expectedGeneration: Long = generation.get()) {
        synchronized(lock) {
            if (expectedGeneration != generation.get()) return
            if (activeStatus == Status.VERIFYING) {
                activeStatus = Status.NOT_COMPLETE
                digest = null
                val info = activeInfo
                latestResult.set(
                    Result(
                        generation = expectedGeneration,
                        status = Status.NOT_COMPLETE,
                        referenceMd5Hex = info?.md5Hex,
                        computedMd5Hex = null,
                        samplesFed = samplesFed,
                        expectedSamples = (info?.totalSamples ?: 0L) * (info?.channels ?: 0).toLong(),
                    ),
                )
            }
        }
    }

    /** Mark verification failed due to decode error. */
    fun markDecodeError(expectedGeneration: Long = generation.get()) {
        synchronized(lock) {
            if (expectedGeneration != generation.get()) return
            activeStatus = Status.DECODE_ERROR
            digest = null
            val info = activeInfo
            latestResult.set(
                Result(
                    generation = expectedGeneration,
                    status = Status.DECODE_ERROR,
                    referenceMd5Hex = info?.md5Hex,
                    computedMd5Hex = null,
                    samplesFed = samplesFed,
                    expectedSamples = (info?.totalSamples ?: 0L) * (info?.channels ?: 0).toLong(),
                ),
            )
        }
    }

    fun currentResult(): Result = latestResult.get()

    private fun resetLocked() {
        activeInfo = null
        digest = null
        samplesFed = 0L
        bytesPerSample = 0
        activeStatus = Status.IDLE
        lastAcceptedEndPos = -1
        lastAcceptedBufferToken = -1L
    }

    companion object {
        const val ZERO_MD5_HEX = "00000000000000000000000000000000"
        private const val CHUNK_BYTES = 4096

        /**
         * Parse FLAC STREAMINFO block from either:
         * - raw 34-byte STREAMINFO payload, or
         * - 42-byte Media3 initializationData (`fLaC` + 4-byte metadata block header + 34-byte payload).
         */
        fun parseStreamInfo(data: ByteArray): StreamInfo? {
            val offset = when (data.size) {
                34 -> 0
                42 -> {
                    if (data[0].toInt().toChar() != 'f' || data[1].toInt().toChar() != 'L' ||
                        data[2].toInt().toChar() != 'a' || data[3].toInt().toChar() != 'C'
                    ) return null
                    if ((data[4].toInt() and 0x7F) != 0) return null
                    8
                }
                else -> return null
            }
            val minBlock = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val maxBlock = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
            val b10 = data[offset + 10].toInt() and 0xFF
            val b11 = data[offset + 11].toInt() and 0xFF
            val b12 = data[offset + 12].toInt() and 0xFF
            val b13 = data[offset + 13].toInt() and 0xFF
            val b14 = data[offset + 14].toInt() and 0xFF
            val b15 = data[offset + 15].toInt() and 0xFF
            val b16 = data[offset + 16].toInt() and 0xFF
            val b17 = data[offset + 17].toInt() and 0xFF

            val sampleRate = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
            val channels = ((b12 ushr 1) and 0x07) + 1
            val bitsPerSample = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
            val totalSamples = ((b13.toLong() and 0x0FL) shl 32) or
                (b14.toLong() shl 24) or (b15.toLong() shl 16) or
                (b16.toLong() shl 8) or b17.toLong()
            if (sampleRate <= 0 || channels !in 1..8 || bitsPerSample !in 4..32) return null

            val md5Hex = toHex(data, offset + 18, 16)
            return StreamInfo(
                minBlockSize = minBlock,
                maxBlockSize = maxBlock,
                sampleRateHz = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                totalSamples = totalSamples,
                md5Hex = md5Hex,
            )
        }

        private fun toHex(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): String {
            val hex = CharArray(length * 2)
            val digits = "0123456789abcdef"
            for (i in 0 until length) {
                val v = bytes[offset + i].toInt() and 0xFF
                hex[i * 2] = digits[v ushr 4]
                hex[i * 2 + 1] = digits[v and 0x0F]
            }
            return String(hex)
        }
    }
}
