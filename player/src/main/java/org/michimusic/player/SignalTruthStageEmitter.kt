package org.michimusic.player

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalMeasurementCoverage
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10

enum class PcmStageState {
    BYPASSED,
    CONFIGURED_AWAITING_PCM,
    RAMPING_PCM,
    APPLIED_PCM_OBSERVED,
}

data class PcmStageReceipt(
    val stageId: String,
    val state: PcmStageState,
    val requestedRevision: Long,
    val appliedRevision: Long,
    val processedFrames: Long,
    val clippedSamples: Long,
    val peakSinceLastReadDbfs: Float,
    val peakSinceEpochDbfs: Float,
    val observedAtElapsedMs: Long,
    val processingSpeedRatio: Float? = null,
    /** Service-owned track occurrence. This is separate from requestedRevision (flush). */
    val mediaEpoch: Long = 0L,
    /** R3.1 explicit level state so measured digital silence is distinct from missing data. */
    val levelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    /** R3.1 high-precision Double peak dBFS when levelState == VALOR_FINITO (never NaN/Infinity). */
    val peakSinceEpochDbfsDouble: Double? = null,
    /** R4.1 live True Peak (ITU-R BS.1770-5) and K-weighted loudness (BS.1770-5 / EBU Tech 3341). */
    val truePeakWindowDbtp: Double? = null,
    val truePeakSegmentDbtp: Double? = null,
    val truePeakOversamplingMode: String? = null,
    val truePeakLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    val momentaryLufs: Double? = null,
    val shortTermLufs: Double? = null,
    val integratedLufs: Double? = null,
    val loudnessLevelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    val measurementCoverage: SignalMeasurementCoverage = SignalMeasurementCoverage.NONE,
) {
    val hasMeasuredWindow: Boolean
        get() = state == PcmStageState.APPLIED_PCM_OBSERVED &&
            appliedRevision == requestedRevision &&
            processedFrames > 0L &&
            observedAtElapsedMs > 0L
}

interface SignalTruthStageEmitter {
    val stageId: String
    fun attachSignalTruthPulse(pulse: SignalTruthReactivePulse?)
    fun currentStageReceipt(): PcmStageReceipt
    fun invalidateStageEvidence()
}

/** Bus reactivo lock-free para despertar a SignalTruthTracker sin bloquear el hilo de audio. */
class SignalTruthReactivePulse {
    private val _pulses = MutableSharedFlow<Long>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val pulses: SharedFlow<Long> = _pulses.asSharedFlow()
    private val sequence = AtomicLong(0L)

    fun notifyStateTransition() {
        _pulses.tryEmit(sequence.incrementAndGet())
    }
}

data class PeakWindowSnapshot(
    val peakSinceLastReadDbfs: Float,
    val peakSinceEpochDbfs: Float,
    val clippedSamplesInEpoch: Long,
    val samplesObservedInEpoch: Long,
    val levelState: SignalLevelState = SignalLevelState.SIN_DATOS,
    val peakSinceEpochDbfsDouble: Double? = null,
)

/**
 * Lock-free cumulative peak meter (Double precision, zero PCM32 mantissa loss).
 * Preserves legacy Float dBFS floor (-120f) for zero while exposing explicit SignalLevelState.
 */
class SignalTruthPeakWindowMeter {
    private val sinceLastBits = AtomicLong(0.0.toRawBits())
    private val sinceEpochBits = AtomicLong(0.0.toRawBits())
    private val clippedSamples = AtomicLong(0L)
    private val observedSamples = AtomicLong(0L)

    fun resetEpoch() {
        sinceLastBits.set(0.0.toRawBits())
        sinceEpochBits.set(0.0.toRawBits())
        clippedSamples.set(0L)
        observedSamples.set(0L)
    }

    fun recordBufferMetrics(bufferPeakLinear: Float, bufferClippedCount: Long, sampleCount: Long) {
        recordBufferMetricsDouble(bufferPeakLinear.toDouble(), bufferClippedCount, sampleCount)
    }

    fun recordBufferMetricsDouble(bufferPeakLinear: Double, bufferClippedCount: Long, sampleCount: Long) {
        val safePeak = if (bufferPeakLinear.isFinite()) abs(bufferPeakLinear) else 0.0
        updateMaxDouble(sinceLastBits, safePeak)
        updateMaxDouble(sinceEpochBits, safePeak)
        if (bufferClippedCount > 0L) clippedSamples.addAndGet(bufferClippedCount)
        if (sampleCount > 0L) observedSamples.addAndGet(sampleCount)
    }

    fun consumeWindowSnapshot(): PeakWindowSnapshot {
        val lastLinear = Double.fromBits(sinceLastBits.getAndSet(0.0.toRawBits()))
        val epochLinear = Double.fromBits(sinceEpochBits.get())
        val totalSamples = observedSamples.get()
        val invalid = clippedSamples.get()
        val state = when {
            totalSamples <= 0L -> SignalLevelState.SIN_DATOS
            epochLinear == 0.0 && invalid > 0L -> SignalLevelState.INVALIDO
            epochLinear == 0.0 -> SignalLevelState.CERO_MEDIDO
            epochLinear.isFinite() && epochLinear > 0.0 -> SignalLevelState.VALOR_FINITO
            else -> SignalLevelState.INVALIDO
        }
        val peakDouble = if (state == SignalLevelState.VALOR_FINITO) 20.0 * log10(epochLinear) else null
        return PeakWindowSnapshot(
            peakSinceLastReadDbfs = linearToDbfsFloat(lastLinear),
            peakSinceEpochDbfs = linearToDbfsFloat(epochLinear),
            clippedSamplesInEpoch = invalid,
            samplesObservedInEpoch = totalSamples,
            levelState = state,
            peakSinceEpochDbfsDouble = peakDouble,
        )
    }

    private fun updateMaxDouble(target: AtomicLong, candidate: Double) {
        while (true) {
            val prevBits = target.get()
            val prev = Double.fromBits(prevBits)
            if (candidate <= prev) return
            if (target.compareAndSet(prevBits, candidate.toRawBits())) return
        }
    }

    private fun linearToDbfsFloat(linear: Double): Float {
        if (!linear.isFinite() || linear <= 1e-6) return -120f
        return (20.0 * log10(linear)).toFloat()
    }
}
