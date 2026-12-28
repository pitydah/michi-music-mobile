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
    private var eosFinalized = false
    private var epochHadAnyActivity = false
    private var eosFinalizationPending = false
    private var eosPendingClean = false
    private var eosPendingDiscontinuous = false
    private var eosPendingSampleRateHz = 0
    private var eosPendingTpSnap: SignalTruthTruePeakMeter.Snapshot? = null
    private var eosPendingLuRef: SignalTruthLoudnessMeter? = null
    /** Test-only hook invoked after releasing evidenceLock and before committing a reader snapshot. */
    @Volatile internal var onBeforeReaderCommitForTest: ((eosPending: Boolean) -> Unit)? = null
    private val metrologyResetSeq = AtomicLong(0L)
    private var localMetrologyResetSeq = -1L
    private var latestTruePeakSnap: SignalTruthTruePeakMeter.Snapshot? = null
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
            eosFinalized = false
            epochHadAnyActivity = false
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }

    private fun markDiscontinuousIfActiveLocked() {
        if (observedFrames.get() > 0L || epochHadAnyActivity) {
            discontinuous = true
            segmentStartedCleanly = false
            eosCompletedCleanly = false
        }
    }

    /** Caller owns evidenceLock; no external callback while holding the lock. */
    private fun resetObservationsLocked() {
        peakMeter.resetEpoch()
        metrologyResetSeq.incrementAndGet()
        latestTruePeakSnap = null
        latestMetrology = MetrologySnapshot()
        eosFinalizationPending = false
        eosFinalized = false
        eosPendingClean = false
        eosPendingDiscontinuous = false
        eosPendingSampleRateHz = 0
        eosPendingTpSnap = null
        eosPendingLuRef = null
        observedFrames.set(0L)
        observedAtElapsedMs.set(0L)
        firstPulseEpoch.set(0L)
        lastPulseElapsedMs = 0L
        lastMetrologyCommitMs = 0L
    }
    override fun invalidateStageEvidence() {
        synchronized(evidenceLock) {
            markDiscontinuousIfActiveLocked()
            mediaEpoch.incrementAndGet()
            resetObservationsLocked()
        }
        pulse?.notifyStateTransition()
    }
    /** Old buffered PCM may still pass through after Main changed the media epoch.
     * Keep its bytes but do not publish measurements until a pipeline flush. */
    fun suppressRendererBoundaryEvidence() {
        synchronized(evidenceLock) {
            markDiscontinuousIfActiveLocked()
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
            if (hadFrames || mixedHistoryFrames > 0L || epochHadAnyActivity) {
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
                    markDiscontinuousIfActiveLocked()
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
        val capture = synchronized(evidenceLock) {
            if (rendererBoundarySuppressed || observedFrames.get() <= 0L || eosFinalized || eosFinalizationPending) return
            val clean = segmentStartedCleanly && !discontinuous && mixedHistoryFrames == 0L
            EosCapture(truePeakMeter, loudnessMeter, mediaEpoch.get(), metrologyResetSeq.get(), clean, discontinuous, inputAudioFormat.sampleRate)
        }
        val tp = capture.tp ?: return
        if (localMetrologyResetSeq != capture.resetSeq) return
        // R45-04: Flush only lightweight True Peak state on the audio thread.
        // Defer expensive LUFS energy-buffer copy & gated integration to the reader thread.
        tp.flush()
        val tpSnap = tp.snapshot()
        val shouldPulse = synchronized(evidenceLock) {
            if (!rendererBoundarySuppressed && capture.epochBefore == mediaEpoch.get() && capture.resetSeq == metrologyResetSeq.get()) {
                latestTruePeakSnap = tpSnap
                eosCompletedCleanly = capture.isCleanComplete
                eosFinalizationPending = true
                eosPendingClean = capture.isCleanComplete
                eosPendingDiscontinuous = capture.isDiscontinuous
                eosPendingSampleRateHz = capture.sampleRateHz
                eosPendingTpSnap = tpSnap
                eosPendingLuRef = capture.lu
                true
            } else false
        }
        if (shouldPulse) pulse?.notifyStateTransition()
    }

    private data class EosCapture(
        val tp: SignalTruthTruePeakMeter?,
        val lu: SignalTruthLoudnessMeter?,
        val epochBefore: Long,
        val resetSeq: Long,
        val isCleanComplete: Boolean,
        val isDiscontinuous: Boolean,
        val sampleRateHz: Int,
    )

    private fun buildMetrologySnapshot(
        tpSnap: SignalTruthTruePeakMeter.Snapshot?,
        luSnap: SignalTruthLoudnessMeter.Snapshot?,
        eosClean: Boolean,
        isDiscontinuous: Boolean,
        sampleRateHz: Int,
    ): MetrologySnapshot {
        val warmingFrames = (sampleRateHz.coerceAtLeast(1) * 4L) / 10L
        val coverage = when {
            tpSnap == null || tpSnap.framesObserved <= 0L -> SignalMeasurementCoverage.NONE
            isDiscontinuous -> SignalMeasurementCoverage.DISCONTINUOUS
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

    private fun buildMetrologySnapshot(
        tp: SignalTruthTruePeakMeter?,
        lu: SignalTruthLoudnessMeter?,
        eosClean: Boolean,
        isDiscontinuous: Boolean,
        sampleRateHz: Int,
    ): MetrologySnapshot = buildMetrologySnapshot(
        tpSnap = tp?.snapshot(),
        luSnap = lu?.snapshot(),
        eosClean = eosClean,
        isDiscontinuous = isDiscontinuous,
        sampleRateHz = sampleRateHz,
    )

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
        // R42-AUD03: Capture only O(1) True Peak scalars on the audio thread; never run
        // SignalTruthLoudnessMeter.snapshot() inside queueInput().
        val tpSnap = if (runMetrology) tp?.snapshot() else null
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
                if (tpSnap != null) {
                    latestTruePeakSnap = tpSnap
                }
                epochHadAnyActivity = true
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
        val capture = synchronized(evidenceLock) {
            if (!confirmed) {
                // R45-03: Unify indirect fence-failure invalidation with explicit discontinuities.
                markDiscontinuousIfActiveLocked()
                mediaEpoch.incrementAndGet()
                resetObservationsLocked()
            }
            val ep = mediaEpoch.get()
            val ownEp = playbackMediaEpoch.get()
            val frames = observedFrames.get()
            val peakSnap = peakMeter.consumeWindowSnapshot()
            val obsMs = observedAtElapsedMs.get()
            val isValid = !rendererBoundarySuppressed && mixedHistoryFrames == 0L && frames > 0L && ownEp > 0L && obsMs > 0L
            val now = elapsedClockMs()
            val eosPending = eosFinalizationPending
            val finalized = eosFinalized
            // Refresh metrology for multichannel >2ch (loudnessMeter == null) too
            // so True Peak and coverage never freeze after the first snapshot.
            val needRefresh = isValid && (eosPending || !finalized) &&
                (eosPending || loudnessMeter != null || latestTruePeakSnap != null) &&
                (eosPending || lastMetrologyCommitMs == 0L || now - lastMetrologyCommitMs >= METROLOGY_SNAPSHOT_INTERVAL_MS)
            ReaderCapture(
                valid = isValid,
                epoch = ep,
                ownerEpoch = ownEp,
                measuredFrames = frames,
                snapshot = peakSnap,
                obsElapsed = obsMs,
                tpSnap = if (eosPending) eosPendingTpSnap else latestTruePeakSnap,
                luRef = if (eosPending) eosPendingLuRef else loudnessMeter,
                resetSeqBefore = metrologyResetSeq.get(),
                isDiscontinuous = if (eosPending) eosPendingDiscontinuous else discontinuous,
                isEosClean = if (eosPending) eosPendingClean else eosCompletedCleanly,
                sampleRateHz = if (eosPending && eosPendingSampleRateHz > 0) eosPendingSampleRateHz else inputAudioFormat.sampleRate,
                cachedMetro = latestMetrology,
                shouldRefreshLu = needRefresh,
                eosPending = eosPending,
                eosFinalized = finalized,
            )
        }
        // R42-AUD03 / R45-04 / R45-AUD01: Compute LUFS snapshot (including EOS finalization) on the reader thread
        // with evidenceLock released, and reject commits from superseded epochs/resets/finalized EOS.
        var resetRaced = false
        val metro: MetrologySnapshot = if (!capture.valid) {
            MetrologySnapshot()
        } else if (capture.eosFinalized && !capture.eosPending) {
            capture.cachedMetro
        } else if (capture.eosPending || capture.shouldRefreshLu || capture.cachedMetro.coverage == SignalMeasurementCoverage.NONE) {
            val luSnap = capture.luRef?.snapshot()
            val fresh = buildMetrologySnapshot(
                tpSnap = capture.tpSnap,
                luSnap = luSnap,
                eosClean = capture.isEosClean,
                isDiscontinuous = capture.isDiscontinuous,
                sampleRateHz = capture.sampleRateHz,
            )
            onBeforeReaderCommitForTest?.invoke(capture.eosPending)
            val fenceStillOk = rendererEvidenceFence?.invoke() != false
            val committed = synchronized(evidenceLock) {
                // Re-verify fence at commit AND forbid a non-EOS reader refresh from overwriting
                // ANY finalized EOS snapshot (COMPLETE or DISCONTINUOUS).
                val eosAlreadyFinalized = eosFinalized && !eosFinalizationPending
                if (!fenceStillOk) {
                    markDiscontinuousIfActiveLocked()
                    mediaEpoch.incrementAndGet()
                    resetObservationsLocked()
                    false
                } else if (!rendererBoundarySuppressed &&
                    capture.resetSeqBefore == metrologyResetSeq.get() &&
                    capture.epoch == mediaEpoch.get() &&
                    (capture.eosPending || !eosAlreadyFinalized)
                ) {
                    latestMetrology = fresh
                    lastMetrologyCommitMs = elapsedClockMs()
                    if (capture.eosPending) {
                        eosFinalizationPending = false
                        eosFinalized = true
                        eosPendingTpSnap = null
                        eosPendingLuRef = null
                    }
                    true
                } else false
            }
            if (committed) fresh else {
                resetRaced = true
                MetrologySnapshot()
            }
        } else {
            capture.cachedMetro
        }
        val effectiveValid = capture.valid && !resetRaced
        return PcmStageReceipt(
            stageId = stageId,
            state = if (effectiveValid) PcmStageState.APPLIED_PCM_OBSERVED else PcmStageState.CONFIGURED_AWAITING_PCM,
            requestedRevision = capture.epoch,
            appliedRevision = if (effectiveValid) capture.epoch else -1L,
            processedFrames = if (effectiveValid) capture.measuredFrames else 0L,
            // Only non-finite float samples are counted here; integer full scale is not called clipping.
            clippedSamples = capture.snapshot.clippedSamplesInEpoch,
            peakSinceLastReadDbfs = capture.snapshot.peakSinceLastReadDbfs,
            peakSinceEpochDbfs = capture.snapshot.peakSinceEpochDbfs,
            observedAtElapsedMs = if (effectiveValid) capture.obsElapsed else 0L,
            mediaEpoch = if (effectiveValid) capture.ownerEpoch else 0L,
            levelState = if (effectiveValid) capture.snapshot.levelState else SignalLevelState.SIN_DATOS,
            peakSinceEpochDbfsDouble = if (effectiveValid) capture.snapshot.peakSinceEpochDbfsDouble else null,
            truePeakWindowDbtp = if (effectiveValid) metro.truePeakWindowDbtp else null,
            truePeakSegmentDbtp = if (effectiveValid) metro.truePeakSegmentDbtp else null,
            truePeakOversamplingMode = if (effectiveValid) metro.truePeakMode else null,
            truePeakLevelState = if (effectiveValid) metro.truePeakLevelState else SignalLevelState.SIN_DATOS,
            momentaryLufs = if (effectiveValid) metro.momentaryLufs else null,
            shortTermLufs = if (effectiveValid) metro.shortTermLufs else null,
            integratedLufs = if (effectiveValid) metro.integratedLufs else null,
            loudnessLevelState = if (effectiveValid) metro.loudnessLevelState else SignalLevelState.SIN_DATOS,
            measurementCoverage = if (effectiveValid) metro.coverage else SignalMeasurementCoverage.NONE,
        )
    }

    private data class ReaderCapture(
        val valid: Boolean,
        val epoch: Long,
        val ownerEpoch: Long,
        val measuredFrames: Long,
        val snapshot: PeakWindowSnapshot,
        val obsElapsed: Long,
        val tpSnap: SignalTruthTruePeakMeter.Snapshot?,
        val luRef: SignalTruthLoudnessMeter?,
        val resetSeqBefore: Long,
        val isDiscontinuous: Boolean,
        val isEosClean: Boolean,
        val sampleRateHz: Int,
        val cachedMetro: MetrologySnapshot,
        val shouldRefreshLu: Boolean,
        val eosPending: Boolean,
        val eosFinalized: Boolean,
    )

    companion object {
        private const val PULSE_INTERVAL_MS = 250L
        private const val METROLOGY_SNAPSHOT_INTERVAL_MS = 200L
    }
}
