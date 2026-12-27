package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max

/** Observes PCM AFTER local effects, without changing a single output byte.
 * This stage observes samples in Michi's pipeline, not AudioFlinger/HAL/DAC output.
 * All identity changes reset the window; it never claims downstream bit-perfect.
 */
@OptIn(UnstableApi::class)
class Wave2PostDspPcmObserver(
    /** Same elapsedRealtime clock as SignalTruthTracker in Android production. */
    private val elapsedClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : BaseAudioProcessor(), SignalTruthStageEmitter {
    override val stageId: String = "local:post-dsp-pcm"
    val peakMeter = SignalTruthPeakWindowMeter()
    /** Serializes epoch resets and evidence commits; PCM scanning remains lock-free. */
    private val evidenceLock = Any()
    private val mediaEpoch = AtomicLong(1L)
    private val playbackMediaEpoch = AtomicLong(0L)
    private val observedFrames = AtomicLong(0L)
    private val observedAtElapsedMs = AtomicLong(0L)
    private val firstPulseEpoch = AtomicLong(0L)
    private var rendererBoundarySuppressed = false
    private var pendingCarryFrames = 0L
    private var mixedHistoryFrames = 0L
    @Volatile private var pulse: SignalTruthReactivePulse? = null
    @Volatile private var rendererEvidenceFence: (() -> Boolean)? = null
    fun attachRendererEvidenceFence(fence: (() -> Boolean)?) {
        rendererEvidenceFence = fence
        invalidateStageEvidence()
    }

    override fun attachSignalTruthPulse(pulse: SignalTruthReactivePulse?) { this.pulse = pulse }

    /** Called by playback service on a new track occurrence, even for repeat-one. */
    fun beginMediaEpoch(epoch: Long) {
        synchronized(evidenceLock) {
            playbackMediaEpoch.set(epoch.coerceAtLeast(0L))
            // Internal revision must differ even when the same service epoch is reused.
            // Otherwise an in-flight buffer could be committed to the next occurrence.
            mediaEpoch.incrementAndGet()
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }

    /** Caller owns evidenceLock; no external callback while holding the lock. */
    private fun resetObservationsLocked() {
        peakMeter.resetEpoch()
        observedFrames.set(0L)
        observedAtElapsedMs.set(0L)
        firstPulseEpoch.set(0L)
    }
    override fun invalidateStageEvidence() {
        synchronized(evidenceLock) {
            mediaEpoch.incrementAndGet()
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }
    /** Old buffered PCM may still pass through after Main changed the media epoch.
     * Keep its bytes but do not publish measurements until a pipeline flush. */
    fun suppressRendererBoundaryEvidence() {
        synchronized(evidenceLock) {
            rendererBoundarySuppressed = true
            mediaEpoch.incrementAndGet()
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }
    /** Playback-thread sink checkpoint: skip the mixed sinc prefix after the
     * next internal pipeline flush, not a guessed number of input frames. */
    fun prepareRendererCarryAfterFlush(frames: Long) {
        require(frames >= 0)
        synchronized(evidenceLock) { pendingCarryFrames = frames }
    }
    private fun resetRendererBoundary(commitCarry: Boolean) {
        synchronized(evidenceLock) {
            rendererBoundarySuppressed = false
            mixedHistoryFrames = if (commitCarry) pendingCarryFrames else 0L
            pendingCarryFrames = 0L
            mediaEpoch.incrementAndGet()
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }
    fun discardRendererCarry() { resetRendererBoundary(false) }
    override fun onFlush() { resetRendererBoundary(true) }
    override fun onReset() { resetRendererBoundary(false) }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val begin = inputBuffer.position()
        val end = inputBuffer.limit()
        val encoding = inputAudioFormat.encoding
        val sampleBytes = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> throw IllegalStateException("Unsupported PCM encoding $encoding")
        }
        val frameBytes = sampleBytes * inputAudioFormat.channelCount
        require(frameBytes > 0 && (end - begin) % frameBytes == 0) { "Incomplete PCM frame" }
        if (begin == end) return
        val epochBefore = mediaEpoch.get()
        val rendererConfirmed = rendererEvidenceFence?.invoke() != false
        var peakIntAbs = 0L
        var peakFloatLinear = 0.0
        var invalidFloatSamples = 0L
        var pos = begin
        when (encoding) {
            C.ENCODING_PCM_16BIT -> while (pos < end) {
                val bits = (inputBuffer.get(pos + 1).toInt() shl 8) or (inputBuffer.get(pos).toInt() and 0xff)
                val absVal = abs(bits.toShort().toLong())
                if (absVal > peakIntAbs) peakIntAbs = absVal
                pos += 2
            }
            C.ENCODING_PCM_24BIT -> while (pos < end) {
                // Sign-extend 24-bit signed little-endian integer into 32-bit Int, then Long (no Int.MIN_VALUE overflow).
                val raw = (inputBuffer.get(pos + 2).toInt() shl 16) or
                    ((inputBuffer.get(pos + 1).toInt() and 0xff) shl 8) or
                    (inputBuffer.get(pos).toInt() and 0xff)
                val signed = (raw shl 8) shr 8
                val absVal = abs(signed.toLong())
                if (absVal > peakIntAbs) peakIntAbs = absVal
                pos += 3
            }
            C.ENCODING_PCM_32BIT -> while (pos < end) {
                // Exact 32-bit signed integer magnitude in Long (0 LSB quantization loss).
                val bits = (inputBuffer.get(pos + 3).toInt() shl 24) or
                    ((inputBuffer.get(pos + 2).toInt() and 0xff) shl 16) or
                    ((inputBuffer.get(pos + 1).toInt() and 0xff) shl 8) or
                    (inputBuffer.get(pos).toInt() and 0xff)
                val absVal = abs(bits.toLong())
                if (absVal > peakIntAbs) peakIntAbs = absVal
                pos += 4
            }
            else -> while (pos < end) {
                val bits = (inputBuffer.get(pos + 3).toInt() shl 24) or
                    ((inputBuffer.get(pos + 2).toInt() and 0xff) shl 16) or
                    ((inputBuffer.get(pos + 1).toInt() and 0xff) shl 8) or
                    (inputBuffer.get(pos).toInt() and 0xff)
                val sample = java.lang.Float.intBitsToFloat(bits)
                if (sample.isFinite()) {
                    val absVal = abs(sample.toDouble())
                    if (absVal > peakFloatLinear) peakFloatLinear = absVal
                } else {
                    invalidFloatSamples++
                }
                pos += 4
            }
        }
        val peakLinearDouble = when (encoding) {
            C.ENCODING_PCM_16BIT -> peakIntAbs.toDouble() / 32768.0
            C.ENCODING_PCM_24BIT -> peakIntAbs.toDouble() / 8388608.0
            C.ENCODING_PCM_32BIT -> peakIntAbs.toDouble() / 2147483648.0
            else -> peakFloatLinear
        }
        // Real PCM pass-through with zero ByteBuffer slice allocation; bit-identical bytes.
        val output = replaceOutputBuffer(end - begin)
        inputBuffer.position(begin)
        output.put(inputBuffer)
        output.flip()
        val frames = (end - begin) / frameBytes
        // Time source may be injected or scheduled across the main/playback loopers.
        // Acquire the epoch fence AFTER reading it, then publish metrics atomically
        // with respect to beginMediaEpoch/onFlush/onReset and receipt consumption.
        val observedAt = elapsedClockMs()
        val rendererConfirmedAtCommit = rendererEvidenceFence?.invoke() != false
        val shouldPulse = synchronized(evidenceLock) {
            // Check suppression, fence, and epoch BEFORE advancing mixedHistoryFrames carry.
            if (rendererBoundarySuppressed || !rendererConfirmed || !rendererConfirmedAtCommit || epochBefore != mediaEpoch.get()) {
                false
            } else {
                val mixed = mixedHistoryFrames > 0L
                if (mixed) {
                    mixedHistoryFrames = (mixedHistoryFrames - frames).coerceAtLeast(0L)
                    false
                } else {
                    peakMeter.recordBufferMetricsDouble(
                        peakLinearDouble, invalidFloatSamples, frames.toLong() * inputAudioFormat.channelCount)
                    observedFrames.addAndGet(frames.toLong())
                    observedAtElapsedMs.set(observedAt)
                    firstPulseEpoch.getAndSet(epochBefore) != epochBefore || invalidFloatSamples > 0L
                }
            }
        }
        if (shouldPulse) pulse?.notifyStateTransition()
    }

    override fun currentStageReceipt(): PcmStageReceipt {
        val confirmed = rendererEvidenceFence?.invoke() != false
        return synchronized(evidenceLock) {
        if (!confirmed) { mediaEpoch.incrementAndGet(); resetObservationsLocked() }
        val epoch = mediaEpoch.get()
        val ownerEpoch = playbackMediaEpoch.get()
        val measuredFrames = observedFrames.get()
        val snapshot = peakMeter.consumeWindowSnapshot()
        // A concurrent flush/transition invalidates the snapshot, even when counters
        // were read before its reset reached the audio callback.
        val valid = !rendererBoundarySuppressed && mixedHistoryFrames == 0L && measuredFrames > 0L && ownerEpoch > 0L && observedAtElapsedMs.get() > 0L
        PcmStageReceipt(
            stageId = stageId,
            state = if (valid) PcmStageState.APPLIED_PCM_OBSERVED else PcmStageState.CONFIGURED_AWAITING_PCM,
            requestedRevision = epoch,
            appliedRevision = if (valid) epoch else -1L,
            processedFrames = if (valid) measuredFrames else 0L,
            // Only non-finite float samples are counted here; integer full scale is not called clipping.
            clippedSamples = snapshot.clippedSamplesInEpoch,
            peakSinceLastReadDbfs = snapshot.peakSinceLastReadDbfs,
            peakSinceEpochDbfs = snapshot.peakSinceEpochDbfs,
            observedAtElapsedMs = if (valid) observedAtElapsedMs.get() else 0L,
            mediaEpoch = if (valid) ownerEpoch else 0L,
            levelState = if (valid) snapshot.levelState else org.michimusic.core.models.SignalLevelState.SIN_DATOS,
            peakSinceEpochDbfsDouble = if (valid) snapshot.peakSinceEpochDbfsDouble else null,
        )
        }
    }
}
