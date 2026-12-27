package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalMeasurementCoverage
import org.michimusic.player.metrology.SignalTruthLoudnessMeter
import org.michimusic.player.metrology.SignalTruthTruePeakMeter
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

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
    /** Serializes epoch/carry/fence transitions and snapshot commits; PCM scanning & DSP metrology run lock-free. */
    private val evidenceLock = Any()
    private val mediaEpoch = AtomicLong(1L)
    private val playbackMediaEpoch = AtomicLong(0L)
    private val observedFrames = AtomicLong(0L)
    private val observedAtElapsedMs = AtomicLong(0L)
    private val firstPulseEpoch = AtomicLong(0L)
    private var rendererBoundarySuppressed = false
    private var pendingCarryFrames = 0L
    private var mixedHistoryFrames = 0L
    private var truePeakMeter: SignalTruthTruePeakMeter? = null
    private var loudnessMeter: SignalTruthLoudnessMeter? = null
    private var frameScratch = DoubleArray(0)
    private var lastPulseElapsedMs = 0L
    private var lastMetrologyCommitMs = 0L
    private var segmentStartedCleanly = false
    private var discontinuous = false
    private var eosCompletedCleanly = false
    private val metrologyResetSeq = AtomicLong(0L)
    private var localMetrologyResetSeq = -1L
    private data class MetrologySnapshot(
        val truePeakWindowDbtp: Double? = null,
        val truePeakSegmentDbtp: Double? = null,
        val truePeakMode: String? = null,
        val truePeakLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
        val momentaryLufs: Double? = null,
        val shortTermLufs: Double? = null,
        val integratedLufs: Double? = null,
        val loudnessLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
        val coverage: SignalMeasurementCoverage = SignalMeasurementCoverage.NONE,
    )
    private var latestMetrology: MetrologySnapshot = MetrologySnapshot()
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
            segmentStartedCleanly = true
            discontinuous = false
            eosCompletedCleanly = false
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }

    /** Caller owns evidenceLock; no external callback while holding the lock. */
    private fun resetObservationsLocked() {
        peakMeter.resetEpoch()
        metrologyResetSeq.incrementAndGet()
        latestMetrology = MetrologySnapshot()
        observedFrames.set(0L)
        observedAtElapsedMs.set(0L)
        firstPulseEpoch.set(0L)
        lastPulseElapsedMs = 0L
        lastMetrologyCommitMs = 0L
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
            val hadFrames = observedFrames.get() > 0L
            rendererBoundarySuppressed = false
            mixedHistoryFrames = if (commitCarry) pendingCarryFrames else 0L
            pendingCarryFrames = 0L
            if (hadFrames || mixedHistoryFrames > 0L) {
                discontinuous = true
                segmentStartedCleanly = false
                eosCompletedCleanly = false
            }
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
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> {
                synchronized(evidenceLock) {
                    val sr = inputAudioFormat.sampleRate
                    val ch = inputAudioFormat.channelCount
                    if (sr >= 8_000 && ch in 1..SignalTruthTruePeakMeter.MAX_CHANNELS) {
                        truePeakMeter = SignalTruthTruePeakMeter(sr, ch)
                        // Skip allocating 288 KB + running biquads for unconfirmed multichannel (>2 ch).
                        loudnessMeter = if (ch <= 2) {
                            SignalTruthLoudnessMeter(
                                sampleRateHz = sr,
                                channelCount = ch,
                                channelLayoutConfirmed = true,
                            ).also { it.preallocateExactBuffer() }
                        } else null
                        frameScratch = DoubleArray(ch)
                    } else {
                        truePeakMeter = null
                        loudnessMeter = null
                        frameScratch = DoubleArray(0)
                    }
                    localMetrologyResetSeq = -1L
                    mediaEpoch.incrementAndGet()
                    resetObservationsLocked()
                }
                inputAudioFormat
            }
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }

    override fun onQueueEndOfStream() {
        val fenceOk = rendererEvidenceFence?.invoke() != false
        if (!fenceOk) return
        val (tp, lu, epochBefore, resetSeq, isCleanComplete) = synchronized(evidenceLock) {
            if (rendererBoundarySuppressed || observedFrames.get() <= 0L) return
            val clean = segmentStartedCleanly && !discontinuous && mixedHistoryFrames == 0L
            Quint(truePeakMeter, loudnessMeter, mediaEpoch.get(), metrologyResetSeq.get(), clean)
        }
        if (tp == null) return
        if (localMetrologyResetSeq != resetSeq) return
        tp.flush()
        val snap = buildMetrologySnapshot(tp, lu, eosClean = isCleanComplete)
        val shouldPulse = synchronized(evidenceLock) {
            if (!rendererBoundarySuppressed && epochBefore == mediaEpoch.get() && resetSeq == metrologyResetSeq.get()) {
                eosCompletedCleanly = isCleanComplete
                latestMetrology = snap
                true
            } else false
        }
        if (shouldPulse) pulse?.notifyStateTransition()
    }

    private data class Quint<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)

    private fun buildMetrologySnapshot(
        tp: SignalTruthTruePeakMeter?,
        lu: SignalTruthLoudnessMeter?,
        eosClean: Boolean = false,
    ): MetrologySnapshot {
        val tpSnap = tp?.snapshot()
        val luSnap = lu?.snapshot()
        val warmingFrames = (inputAudioFormat.sampleRate.coerceAtLeast(1) * 4L) / 10L
        val coverage = when {
            tpSnap == null || tpSnap.framesObserved <= 0L -> SignalMeasurementCoverage.NONE
            discontinuous -> SignalMeasurementCoverage.DISCONTINUOUS
            eosClean -> SignalMeasurementCoverage.COMPLETE
            // ST-AUD03 (DeepSeek MEDIUM): determine 400 ms warming purely by frame count
            // so early digital silence and >2 ch (loudnessMeter == null) stay WARMING_UP.
            tpSnap.framesObserved < warmingFrames -> SignalMeasurementCoverage.WARMING_UP
            else -> SignalMeasurementCoverage.PARTIAL
        }
        return MetrologySnapshot(
            truePeakWindowDbtp = tpSnap?.truePeakWindowDbtp,
            truePeakSegmentDbtp = tpSnap?.truePeakSegmentDbtp,
            truePeakMode = tpSnap?.oversamplingMode?.name,
            truePeakLevelState = tpSnap?.levelState ?: SignalLevelState.SIN_DATOS,
            momentaryLufs = luSnap?.momentaryLufs,
            shortTermLufs = luSnap?.shortTermLufs,
            integratedLufs = luSnap?.integratedLufs,
            loudnessLevelState = luSnap?.levelState ?: SignalLevelState.SIN_DATOS,
            coverage = coverage,
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val begin = inputBuffer.position()
        val end = inputBuffer.limit()
        val encoding = inputAudioFormat.encoding
        val channels = inputAudioFormat.channelCount
        val sampleBytes = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> throw IllegalStateException("Unsupported PCM encoding $encoding")
        }
        val frameBytes = sampleBytes * channels
        require(frameBytes > 0 && (end - begin) % frameBytes == 0) { "Incomplete PCM frame" }
        if (begin == end) return
        val frames = (end - begin) / frameBytes
        // Real PCM pass-through with zero ByteBuffer slice allocation; bit-identical bytes.
        val output = replaceOutputBuffer(end - begin)
        inputBuffer.position(begin)
        output.put(inputBuffer)
        output.flip()
        val rendererConfirmed = rendererEvidenceFence?.invoke() != false
        // Capture epoch/carry/meter references under brief lock, then scan PCM & DSP metrology LOCK-FREE.
        val (epochBefore, skipFrames, resetSeq) = synchronized(evidenceLock) {
            if (rendererBoundarySuppressed || !rendererConfirmed) return
            val skip = if (mixedHistoryFrames > 0L) {
                val s = minOf(mixedHistoryFrames, frames.toLong()).toInt()
                mixedHistoryFrames -= s.toLong()
                s
            } else 0
            Triple(mediaEpoch.get(), skip, metrologyResetSeq.get())
        }
        val validFrames = frames - skipFrames
        if (validFrames <= 0) return
        val tp = truePeakMeter
        val lu = loudnessMeter
        val scratch = frameScratch
        val runMetrology = (tp != null || lu != null) && scratch.size == channels
        if (runMetrology && localMetrologyResetSeq != resetSeq) {
            tp?.reset()
            lu?.reset()
            localMetrologyResetSeq = resetSeq
        }
        // output starts at index 0 after flip(), independent of inputBuffer.position()
        val validBegin = skipFrames * frameBytes
        var peakIntAbs = 0L
        var peakFloatLinear = 0.0
        var invalidFloatSamples = 0L
        var pos = validBegin
        repeat(validFrames) {
            for (ch in 0 until channels) {
                val norm: Double
                when (encoding) {
                    C.ENCODING_PCM_16BIT -> {
                        val bits = (output.get(pos + 1).toInt() shl 8) or (output.get(pos).toInt() and 0xff)
                        val signed = bits.toShort().toLong()
                        val absVal = abs(signed)
                        if (absVal > peakIntAbs) peakIntAbs = absVal
                        norm = signed.toDouble() / 32768.0
                        pos += 2
                    }
                    C.ENCODING_PCM_24BIT -> {
                        val raw = (output.get(pos + 2).toInt() shl 16) or
                            ((output.get(pos + 1).toInt() and 0xff) shl 8) or
                            (output.get(pos).toInt() and 0xff)
                        val signed = ((raw shl 8) shr 8).toLong()
                        val absVal = abs(signed)
                        if (absVal > peakIntAbs) peakIntAbs = absVal
                        norm = signed.toDouble() / 8388608.0
                        pos += 3
                    }
                    C.ENCODING_PCM_32BIT -> {
                        val bits = (output.get(pos + 3).toInt() shl 24) or
                            ((output.get(pos + 2).toInt() and 0xff) shl 16) or
                            ((output.get(pos + 1).toInt() and 0xff) shl 8) or
                            (output.get(pos).toInt() and 0xff)
                        val signed = bits.toLong()
                        val absVal = abs(signed)
                        if (absVal > peakIntAbs) peakIntAbs = absVal
                        norm = signed.toDouble() / 2147483648.0
                        pos += 4
                    }
                    else -> {
                        val bits = (output.get(pos + 3).toInt() shl 24) or
                            ((output.get(pos + 2).toInt() and 0xff) shl 16) or
                            ((output.get(pos + 1).toInt() and 0xff) shl 8) or
                            (output.get(pos).toInt() and 0xff)
                        val sample = java.lang.Float.intBitsToFloat(bits)
                        if (sample.isFinite()) {
                            val d = sample.toDouble()
                            val absVal = abs(d)
                            if (absVal > peakFloatLinear) peakFloatLinear = absVal
                            norm = d
                        } else {
                            invalidFloatSamples++
                            norm = Double.NaN
                        }
                        pos += 4
                    }
                }
                if (runMetrology) scratch[ch] = norm
            }
            if (runMetrology) {
                tp?.processFrame(scratch, 0)
                lu?.processFrame(scratch, 0)
            }
        }
        // Restore output buffer position (0) so Media3 reads every byte bit-identically.
        output.position(0)
        val peakLinearDouble = when (encoding) {
            C.ENCODING_PCM_16BIT -> peakIntAbs.toDouble() / 32768.0
            C.ENCODING_PCM_24BIT -> peakIntAbs.toDouble() / 8388608.0
            C.ENCODING_PCM_32BIT -> peakIntAbs.toDouble() / 2147483648.0
            else -> peakFloatLinear
        }
        val observedAt = elapsedClockMs()
        val needsMetrologySnap = runMetrology &&
            (observedFrames.get() == 0L || observedAt - lastMetrologyCommitMs >= METROLOGY_SNAPSHOT_INTERVAL_MS)
        val metroSnap = if (needsMetrologySnap) buildMetrologySnapshot(tp, lu) else null
        val rendererConfirmedAtCommit = rendererEvidenceFence?.invoke() != false
        val shouldPulse = synchronized(evidenceLock) {
            if (rendererBoundarySuppressed || !rendererConfirmedAtCommit ||
                epochBefore != mediaEpoch.get() || resetSeq != metrologyResetSeq.get()
            ) {
                false
            } else {
                peakMeter.recordBufferMetricsDouble(
                    peakLinearDouble, invalidFloatSamples, validFrames.toLong() * channels,
                )
                if (metroSnap != null) {
                    latestMetrology = metroSnap
                    lastMetrologyCommitMs = observedAt
                }
                observedFrames.addAndGet(validFrames.toLong())
                observedAtElapsedMs.set(observedAt)
                val first = firstPulseEpoch.getAndSet(epochBefore) != epochBefore
                val periodic = observedAt - lastPulseElapsedMs >= PULSE_INTERVAL_MS
                if (first || periodic || invalidFloatSamples > 0L) {
                    lastPulseElapsedMs = observedAt
                    true
                } else false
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
            val metro = latestMetrology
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
                levelState = if (valid) snapshot.levelState else SignalLevelState.SIN_DATOS,
                peakSinceEpochDbfsDouble = if (valid) snapshot.peakSinceEpochDbfsDouble else null,
                truePeakWindowDbtp = if (valid) metro.truePeakWindowDbtp else null,
                truePeakSegmentDbtp = if (valid) metro.truePeakSegmentDbtp else null,
                truePeakOversamplingMode = if (valid) metro.truePeakMode else null,
                truePeakLevelState = if (valid) metro.truePeakLevelState else SignalLevelState.SIN_DATOS,
                momentaryLufs = if (valid) metro.momentaryLufs else null,
                shortTermLufs = if (valid) metro.shortTermLufs else null,
                integratedLufs = if (valid) metro.integratedLufs else null,
                loudnessLevelState = if (valid) metro.loudnessLevelState else SignalLevelState.SIN_DATOS,
                measurementCoverage = if (valid) metro.coverage else SignalMeasurementCoverage.NONE,
            )
        }
    }

    companion object {
        private const val PULSE_INTERVAL_MS = 250L
        private const val METROLOGY_SNAPSHOT_INTERVAL_MS = 200L
    }
}
