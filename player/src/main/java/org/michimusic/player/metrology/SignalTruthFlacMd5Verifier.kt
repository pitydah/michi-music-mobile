package org.michimusic.player.metrology

import org.michimusic.player.SignalTruthReactivePulse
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
 * - Handles retries / partial-accept deltas without double counting or truncating partial samples.
 * - Supports staged byte-array input so callers never read released MediaCodec output buffers.
 * - Publishes [Status.MATCH] or [Status.MISMATCH] ONLY after exact EOS from frame 0.
 * - Seek, track change, stop, or non-contiguous offset marks [Status.NOT_COMPLETE].
 * - Decoder error marks [Status.DECODE_ERROR].
 * - Thread-safe against A -> B track switch races via lock-protected monotonic generations.
 */
class SignalTruthFlacMd5Verifier(
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    constructor() : this({ System.nanoTime() / 1_000_000L })
    enum class Status {
        IDLE,
        VERIFYING,
        MATCH,
        MISMATCH,
        NO_REFERENCE,
        NOT_COMPLETE,
        DECODE_ERROR,
        UNSUPPORTED_FORMAT,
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
        val mediaEpoch: Long = 0L,
        val trackKey: String? = null,
        val sessionId: String? = null,
        val queueEntryId: String? = null,
        val periodUidHash: Int = 0,
        val decoderGeneration: Long = 0L,
    )

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val latestResult = AtomicReference(
        Result(0L, Status.IDLE, null, null, 0L, 0L),
    )

    private var activeInfo: StreamInfo? = null
    private var activeMediaEpoch: Long = 0L
    private var activeTrackKey: String? = null
    private var activeSessionId: String? = null
    private var activeQueueEntryId: String? = null
    private var activePeriodUidHash: Int = 0
    private var activeDecoderGeneration: Long = 0L
    private var digest: MessageDigest? = null
    private var bytesFed = 0L
    private var lastPublishedSamplesFed = 0L
    private var lastProgressPulseMs = 0L
    private var bytesPerSample = 0
    private var activeStatus = Status.IDLE
    private var lastAcceptedEndPos = 0
    private var lastAcceptedBufferToken: Long = -1L
    private val scratch = ByteArray(CHUNK_BYTES)
    private val packed24Scratch = ByteArray(CHUNK_BYTES)
    @Volatile private var pulse: SignalTruthReactivePulse? = null

    fun attachPulse(pulse: SignalTruthReactivePulse?) {
        this.pulse = pulse
    }

    /** Begin verification for a new track occurrence. Always invalidates prior state atomically. */
    fun beginTrack(streamInfoData: ByteArray?, fromFrameZero: Boolean): Long =
        beginTrack(streamInfoData, fromFrameZero, mediaEpoch = 0L, trackKey = null)

    fun beginTrack(streamInfoData: ByteArray?, fromFrameZero: Boolean, mediaEpoch: Long): Long =
        beginTrack(streamInfoData, fromFrameZero, mediaEpoch = mediaEpoch, trackKey = null)

    fun beginTrack(
        streamInfoData: ByteArray?,
        fromFrameZero: Boolean,
        mediaEpoch: Long,
        trackKey: String?,
    ): Long = beginTrack(
        streamInfoData = streamInfoData,
        fromFrameZero = fromFrameZero,
        mediaEpoch = mediaEpoch,
        trackKey = trackKey,
        sessionId = null,
        queueEntryId = null,
        periodUidHash = 0,
        decoderGeneration = 0L,
    )

    fun beginTrack(
        streamInfoData: ByteArray?,
        fromFrameZero: Boolean,
        mediaEpoch: Long,
        trackKey: String?,
        sessionId: String?,
        queueEntryId: String?,
        periodUidHash: Int,
        decoderGeneration: Long,
    ): Long {
        val gen = synchronized(lock) {
            val g = generation.incrementAndGet()
            resetLocked()
            activeMediaEpoch = mediaEpoch
            activeTrackKey = trackKey
            activeSessionId = sessionId
            activeQueueEntryId = queueEntryId
            activePeriodUidHash = periodUidHash
            activeDecoderGeneration = decoderGeneration
            val info = streamInfoData?.let(::parseStreamInfo)
            if (info == null) {
                activeStatus = Status.IDLE
                latestResult.set(makeResultLocked(g, Status.IDLE, null, null, 0L, 0L))
                return@synchronized g
            }
            activeInfo = info
            bytesPerSample = (info.bitsPerSample + 7) / 8
            val expectedTotalSamples = info.totalSamples * info.channels.toLong()
            if (!info.hasReferenceMd5) {
                activeStatus = Status.NO_REFERENCE
                latestResult.set(makeResultLocked(g, Status.NO_REFERENCE, info.md5Hex, null, 0L, expectedTotalSamples))
                return@synchronized g
            }
            if (info.bitsPerSample !in setOf(16, 24, 32) || bytesPerSample !in 1..4) {
                activeStatus = Status.UNSUPPORTED_FORMAT
                latestResult.set(makeResultLocked(g, Status.UNSUPPORTED_FORMAT, info.md5Hex, null, 0L, expectedTotalSamples))
                return@synchronized g
            }
            if (!fromFrameZero) {
                activeStatus = Status.NOT_COMPLETE
                latestResult.set(makeResultLocked(g, Status.NOT_COMPLETE, info.md5Hex, null, 0L, expectedTotalSamples))
                return@synchronized g
            }
            digest = MessageDigest.getInstance("MD5")
            activeStatus = Status.VERIFYING
            latestResult.set(makeResultLocked(g, Status.VERIFYING, info.md5Hex, null, 0L, expectedTotalSamples))
            g
        }
        pulse?.notifyStateTransition()
        return gen
    }

    private fun makeResultLocked(
        gen: Long,
        status: Status,
        referenceMd5Hex: String?,
        computedMd5Hex: String?,
        samplesFed: Long,
        expectedSamples: Long,
    ): Result = Result(
        generation = gen,
        status = status,
        referenceMd5Hex = referenceMd5Hex,
        computedMd5Hex = computedMd5Hex,
        samplesFed = samplesFed,
        expectedSamples = expectedSamples,
        mediaEpoch = activeMediaEpoch,
        trackKey = activeTrackKey,
        sessionId = activeSessionId,
        queueEntryId = activeQueueEntryId,
        periodUidHash = activePeriodUidHash,
        decoderGeneration = activeDecoderGeneration,
    )

    private fun maybePublishProgressLocked(expectedGeneration: Long, info: StreamInfo): Boolean {
        if (activeStatus != Status.VERIFYING || bytesPerSample <= 0) return false
        val samplesComputed = bytesFed / bytesPerSample.toLong()
        if (samplesComputed - lastPublishedSamplesFed < PROGRESS_PUBLISH_STEP_SAMPLES) return false
        lastPublishedSamplesFed = samplesComputed
        latestResult.set(
            makeResultLocked(
                gen = expectedGeneration,
                status = Status.VERIFYING,
                referenceMd5Hex = info.md5Hex,
                computedMd5Hex = null,
                samplesFed = samplesComputed,
                expectedSamples = info.totalSamples * info.channels.toLong(),
            ),
        )
        val nowMs = clockMs()
        return if (nowMs - lastProgressPulseMs >= PROGRESS_PULSE_MIN_INTERVAL_MS) {
            lastProgressPulseMs = nowMs
            true
        } else false
    }

    /**
     * Feed a pre-snapshotted PCM buffer obeying the decoder's actual output encoding.
     * Supports canonical RFC 9639 packing:
     * - 16-bit FLAC + ENCODING_PCM_16BIT (2): 2 bytes LE direct.
     * - 24-bit FLAC + ENCODING_PCM_24BIT (21): 3 bytes LE direct.
     * - 24-bit FLAC + ENCODING_PCM_32BIT (22): validates left-aligned Android container
     *   (LSB byte == 0x00) and hashes canonical 3 bytes LE `(b1, b2, b3)`.
     * - 32-bit FLAC + ENCODING_PCM_32BIT (22): 4 bytes LE direct.
     * Any other encoding/alignment transitions cleanly to [Status.UNSUPPORTED_FORMAT].
     */
    fun feedAcceptedPcmContainer(
        expectedGeneration: Long,
        stagedBytes: ByteArray,
        stagedLength: Int,
        acceptedBytes: Int,
        bufferToken: Long,
        outputPcmEncoding: Int,
    ) {
        if (acceptedBytes <= 0 || stagedLength <= 0) return
        var shouldPulse = false
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val info = activeInfo ?: return
            val md = digest ?: return
            val isDirectMatch = (info.bitsPerSample == 16 && outputPcmEncoding == PCM_ENCODING_16BIT) ||
                (info.bitsPerSample == 24 && outputPcmEncoding == PCM_ENCODING_24BIT) ||
                (info.bitsPerSample == 32 && outputPcmEncoding == PCM_ENCODING_32BIT)
            val is16In32Container = info.bitsPerSample == 16 && outputPcmEncoding == PCM_ENCODING_32BIT
            val is24In32Container = info.bitsPerSample == 24 && outputPcmEncoding == PCM_ENCODING_32BIT
            if (!isDirectMatch && !is16In32Container && !is24In32Container) {
                activeStatus = Status.UNSUPPORTED_FORMAT
                digest = null
                val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                latestResult.set(
                    makeResultLocked(
                        gen = expectedGeneration,
                        status = Status.UNSUPPORTED_FORMAT,
                        referenceMd5Hex = info.md5Hex,
                        computedMd5Hex = null,
                        samplesFed = samplesComputed,
                        expectedSamples = info.totalSamples * info.channels.toLong(),
                    ),
                )
                shouldPulse = true
                return@synchronized
            }
            val safeLen = stagedLength.coerceAtMost(stagedBytes.size)
            val newEnd = acceptedBytes.coerceIn(0, safeLen)
            val consumedFrom = if (bufferToken >= 0L && bufferToken == lastAcceptedBufferToken) {
                lastAcceptedEndPos
            } else {
                lastAcceptedBufferToken = bufferToken
                lastAcceptedEndPos = 0
                0
            }
            if (newEnd <= consumedFrom) return
            val delta = newEnd - consumedFrom
            if (isDirectMatch) {
                md.update(stagedBytes, consumedFrom, delta)
                lastAcceptedEndPos = newEnd
                bytesFed += delta.toLong()
                shouldPulse = maybePublishProgressLocked(expectedGeneration, info)
            } else if (is16In32Container) {
                if (delta % 4 != 0) {
                    activeStatus = Status.NOT_COMPLETE
                    digest = null
                    val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                    latestResult.set(
                        makeResultLocked(
                            expectedGeneration, Status.NOT_COMPLETE, info.md5Hex, null, samplesComputed,
                            info.totalSamples * info.channels.toLong(),
                        ),
                    )
                    shouldPulse = true
                    return@synchronized
                }
                var src = consumedFrom
                val endPos = newEnd
                var packedLen = 0
                while (src < endPos) {
                    if (stagedBytes[src] != 0.toByte() || stagedBytes[src + 1] != 0.toByte()) {
                        activeStatus = Status.UNSUPPORTED_FORMAT
                        digest = null
                        val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                        latestResult.set(
                            makeResultLocked(
                                expectedGeneration, Status.UNSUPPORTED_FORMAT, info.md5Hex, null, samplesComputed,
                                info.totalSamples * info.channels.toLong(),
                            ),
                        )
                        shouldPulse = true
                        return@synchronized
                    }
                    packed24Scratch[packedLen++] = stagedBytes[src + 2]
                    packed24Scratch[packedLen++] = stagedBytes[src + 3]
                    src += 4
                    if (packedLen + 2 > packed24Scratch.size) {
                        md.update(packed24Scratch, 0, packedLen)
                        bytesFed += packedLen.toLong()
                        packedLen = 0
                    }
                }
                if (packedLen > 0) {
                    md.update(packed24Scratch, 0, packedLen)
                    bytesFed += packedLen.toLong()
                }
                lastAcceptedEndPos = newEnd
                shouldPulse = maybePublishProgressLocked(expectedGeneration, info)
            } else {
                if (delta % 4 != 0) {
                    activeStatus = Status.NOT_COMPLETE
                    digest = null
                    val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                    latestResult.set(
                        makeResultLocked(
                            expectedGeneration, Status.NOT_COMPLETE, info.md5Hex, null, samplesComputed,
                            info.totalSamples * info.channels.toLong(),
                        ),
                    )
                    shouldPulse = true
                    return@synchronized
                }
                var src = consumedFrom
                val endPos = newEnd
                var packedLen = 0
                while (src < endPos) {
                    if (stagedBytes[src] != 0.toByte()) {
                        activeStatus = Status.UNSUPPORTED_FORMAT
                        digest = null
                        val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                        latestResult.set(
                            makeResultLocked(
                                expectedGeneration, Status.UNSUPPORTED_FORMAT, info.md5Hex, null, samplesComputed,
                                info.totalSamples * info.channels.toLong(),
                            ),
                        )
                        shouldPulse = true
                        return@synchronized
                    }
                    packed24Scratch[packedLen++] = stagedBytes[src + 1]
                    packed24Scratch[packedLen++] = stagedBytes[src + 2]
                    packed24Scratch[packedLen++] = stagedBytes[src + 3]
                    src += 4
                    if (packedLen + 3 > packed24Scratch.size) {
                        md.update(packed24Scratch, 0, packedLen)
                        bytesFed += packedLen.toLong()
                        packedLen = 0
                    }
                }
                if (packedLen > 0) {
                    md.update(packed24Scratch, 0, packedLen)
                    bytesFed += packedLen.toLong()
                }
                lastAcceptedEndPos = newEnd
                shouldPulse = maybePublishProgressLocked(expectedGeneration, info)
            }
        }
        if (shouldPulse) pulse?.notifyStateTransition()
    }

    /**
     * Feed a pre-snapshotted byte array (safe to call AFTER MediaCodec releases its output buffer).
     * Supports partial-accept retries by tracking the cumulative accepted offset for [bufferToken].
     */
    fun feedAcceptedStagedBytes(
        expectedGeneration: Long,
        stagedBytes: ByteArray,
        stagedLength: Int,
        acceptedBytes: Int,
        bufferToken: Long,
    ) {
        if (acceptedBytes <= 0 || stagedLength <= 0) return
        var shouldPulse = false
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val info = activeInfo
            val md = digest ?: return
            val safeLen = stagedLength.coerceAtMost(stagedBytes.size)
            val newEnd = acceptedBytes.coerceIn(0, safeLen)
            val consumedFrom = if (bufferToken >= 0L && bufferToken == lastAcceptedBufferToken) {
                lastAcceptedEndPos
            } else {
                lastAcceptedBufferToken = bufferToken
                lastAcceptedEndPos = 0
                0
            }
            if (newEnd <= consumedFrom) return
            val delta = newEnd - consumedFrom
            md.update(stagedBytes, consumedFrom, delta)
            lastAcceptedEndPos = newEnd
            bytesFed += delta.toLong()
            if (info != null) shouldPulse = maybePublishProgressLocked(expectedGeneration, info)
        }
        if (shouldPulse) pulse?.notifyStateTransition()
    }

    /**
     * Feed decoded pre-DSP signed little-endian PCM bytes directly from a caller-owned [ByteBuffer].
     * Never pass a released MediaCodec output buffer; use [feedAcceptedStagedBytes] instead.
     */
    fun feedAcceptedPcmBytes(
        expectedGeneration: Long,
        buffer: ByteBuffer,
        startOffset: Int,
        acceptedBytes: Int,
        bufferToken: Long = -1L,
    ) {
        if (acceptedBytes <= 0) return
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val md = digest ?: return
            val limit = buffer.limit()
            if (startOffset < 0 || startOffset >= limit) return

            val consumedFrom = if (bufferToken >= 0L && bufferToken == lastAcceptedBufferToken) {
                lastAcceptedEndPos
            } else {
                lastAcceptedBufferToken = bufferToken
                lastAcceptedEndPos = 0
                0
            }
            val newEnd = acceptedBytes.coerceIn(0, limit - startOffset)
            if (newEnd <= consumedFrom) return
            val delta = newEnd - consumedFrom
            var readPos = startOffset + consumedFrom
            var rem = delta
            while (rem > 0) {
                val n = rem.coerceAtMost(scratch.size)
                for (i in 0 until n) scratch[i] = buffer.get(readPos + i)
                md.update(scratch, 0, n)
                readPos += n
                rem -= n
            }
            lastAcceptedEndPos = newEnd
            bytesFed += delta.toLong()
        }
    }

    /** Convenience method for unit tests feeding complete RFC 9639 packed signed LE PCM arrays. */
    fun feedPackedLeBytes(expectedGeneration: Long, bytes: ByteArray, length: Int = bytes.size) {
        if (length <= 0) return
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val md = digest ?: return
            val safeLen = length.coerceIn(0, bytes.size)
            if (safeLen <= 0) return
            md.update(bytes, 0, safeLen)
            bytesFed += safeLen.toLong()
        }
    }

    /**
     * Convenience method for signed integer samples packed to RFC 9639 signed little-endian bytes.
     */
    fun feedIntSamples(expectedGeneration: Long, samples: IntArray, count: Int = samples.size) {
        if (count <= 0) return
        synchronized(lock) {
            if (expectedGeneration != generation.get() || activeStatus != Status.VERIFYING) return
            val md = digest ?: return
            val bps = bytesPerSample
            if (bps !in 1..4) return
            val safeCount = count.coerceIn(0, samples.size)
            var idx = 0
            while (idx < safeCount) {
                val batch = ((scratch.size / bps).coerceAtLeast(1)).coerceAtMost(safeCount - idx)
                var p = 0
                for (i in 0 until batch) {
                    val v = samples[idx + i]
                    for (b in 0 until bps) scratch[p++] = ((v ushr (b * 8)) and 0xFF).toByte()
                }
                md.update(scratch, 0, p)
                bytesFed += p.toLong()
                idx += batch
            }
        }
    }

    /** Finalize verification ONLY on exact end-of-stream. */
    fun finishAtEos(expectedGeneration: Long): Result {
        val (res, transitioned) = synchronized(lock) {
            if (expectedGeneration != generation.get()) return@synchronized latestResult.get() to false
            if (activeStatus != Status.VERIFYING) return@synchronized latestResult.get() to false
            val info = activeInfo ?: return@synchronized latestResult.get() to false
            val md = digest ?: return@synchronized latestResult.get() to false
            val expectedSamplesTotal = info.totalSamples * info.channels.toLong()
            val expectedBytesTotal = expectedSamplesTotal * bytesPerSample.toLong()
            val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
            // A sample/byte count mismatch means observation was incomplete or truncated,
            // never proof that the file's canonical PCM MD5 differs.
            if (info.totalSamples > 0L && bytesFed != expectedBytesTotal) {
                activeStatus = Status.NOT_COMPLETE
                digest = null
                val incomplete = makeResultLocked(
                    gen = expectedGeneration,
                    status = Status.NOT_COMPLETE,
                    referenceMd5Hex = info.md5Hex,
                    computedMd5Hex = null,
                    samplesFed = samplesComputed,
                    expectedSamples = expectedSamplesTotal,
                )
                latestResult.set(incomplete)
                return@synchronized incomplete to true
            }
            val computedHex = toHex(md.digest())
            val status = if (computedHex == info.md5Hex) Status.MATCH else Status.MISMATCH
            activeStatus = status
            digest = null
            val done = makeResultLocked(
                gen = expectedGeneration,
                status = status,
                referenceMd5Hex = info.md5Hex,
                computedMd5Hex = computedHex,
                samplesFed = samplesComputed,
                expectedSamples = expectedSamplesTotal,
            )
            latestResult.set(done)
            done to true
        }
        if (transitioned) pulse?.notifyStateTransition()
        return res
    }

    /** Mark format incompatible with canonical FLAC MD5 verification (e.g., Float32 or unknown packing). */
    fun markUnsupportedFormat(expectedGeneration: Long = generation.get()) {
        val transitioned = synchronized(lock) {
            if (expectedGeneration != generation.get()) return@synchronized false
            if (activeStatus == Status.VERIFYING && activeInfo != null) {
                activeStatus = Status.UNSUPPORTED_FORMAT
                digest = null
                val info = activeInfo!!
                val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                latestResult.set(
                    makeResultLocked(
                        gen = expectedGeneration,
                        status = Status.UNSUPPORTED_FORMAT,
                        referenceMd5Hex = info.md5Hex,
                        computedMd5Hex = null,
                        samplesFed = samplesComputed,
                        expectedSamples = info.totalSamples * info.channels.toLong(),
                    ),
                )
                true
            } else false
        }
        if (transitioned) pulse?.notifyStateTransition()
    }

    /** Mark verification incomplete (seek, stop, discontinuity, or background skip). */
    fun markNotComplete(expectedGeneration: Long = generation.get()) {
        val transitioned = synchronized(lock) {
            if (expectedGeneration != generation.get()) return@synchronized false
            if (activeStatus == Status.VERIFYING) {
                activeStatus = Status.NOT_COMPLETE
                digest = null
                val info = activeInfo
                val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
                latestResult.set(
                    makeResultLocked(
                        gen = expectedGeneration,
                        status = Status.NOT_COMPLETE,
                        referenceMd5Hex = info?.md5Hex,
                        computedMd5Hex = null,
                        samplesFed = samplesComputed,
                        expectedSamples = (info?.totalSamples ?: 0L) * (info?.channels ?: 0).toLong(),
                    ),
                )
                true
            } else false
        }
        if (transitioned) pulse?.notifyStateTransition()
    }

    /** Mark verification failed due to decode error (never overwrites terminal MATCH/MISMATCH). */
    fun markDecodeError(expectedGeneration: Long = generation.get()) {
        val transitioned = synchronized(lock) {
            if (expectedGeneration != generation.get()) return@synchronized false
            if (activeStatus == Status.MATCH || activeStatus == Status.MISMATCH) return@synchronized false
            activeStatus = Status.DECODE_ERROR
            digest = null
            val info = activeInfo
            val samplesComputed = if (bytesPerSample > 0) bytesFed / bytesPerSample.toLong() else 0L
            latestResult.set(
                makeResultLocked(
                    gen = expectedGeneration,
                    status = Status.DECODE_ERROR,
                    referenceMd5Hex = info?.md5Hex,
                    computedMd5Hex = null,
                    samplesFed = samplesComputed,
                    expectedSamples = (info?.totalSamples ?: 0L) * (info?.channels ?: 0).toLong(),
                ),
            )
            true
        }
        if (transitioned) pulse?.notifyStateTransition()
    }

    fun currentResult(): Result = latestResult.get()

    private fun resetLocked() {
        activeInfo = null
        activeMediaEpoch = 0L
        activeTrackKey = null
        activeSessionId = null
        activeQueueEntryId = null
        activePeriodUidHash = 0
        activeDecoderGeneration = 0L
        digest = null
        bytesFed = 0L
        lastPublishedSamplesFed = 0L
        lastProgressPulseMs = 0L
        bytesPerSample = 0
        activeStatus = Status.IDLE
        lastAcceptedEndPos = 0
        lastAcceptedBufferToken = -1L
    }

    companion object {
        const val ZERO_MD5_HEX = "00000000000000000000000000000000"
        const val PCM_ENCODING_16BIT = 2 // AudioFormat.ENCODING_PCM_16BIT / C.ENCODING_PCM_16BIT
        const val PCM_ENCODING_24BIT = 21 // AudioFormat.ENCODING_PCM_24BIT_PACKED / C.ENCODING_PCM_24BIT
        const val PCM_ENCODING_32BIT = 22 // AudioFormat.ENCODING_PCM_32BIT / C.ENCODING_PCM_32BIT
        private const val CHUNK_BYTES = 4096
        private const val PROGRESS_PUBLISH_STEP_SAMPLES = 12_000L
        private const val PROGRESS_PULSE_MIN_INTERVAL_MS = 250L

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
                    val blockLen = ((data[5].toInt() and 0xFF) shl 16) or
                        ((data[6].toInt() and 0xFF) shl 8) or
                        (data[7].toInt() and 0xFF)
                    if (blockLen != 34) return null
                    8
                }
                else -> return null
            }
            val minBlock = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val maxBlock = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
            if ((minBlock != 0 || maxBlock != 0) && (minBlock < 16 || maxBlock < minBlock)) return null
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
