package org.michimusic.player

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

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
)

/** Medidor acumulativo lock-free inspirado en CamillaDSP GetSignalLevelsSince + GetSignalPeaksSinceStart. */
class SignalTruthPeakWindowMeter {
    private val sinceLastBits = AtomicInteger(0)
    private val sinceEpochBits = AtomicInteger(0)
    private val clippedSamples = AtomicLong(0L)
    private val observedSamples = AtomicLong(0L)

    fun resetEpoch() {
        sinceLastBits.set(0)
        sinceEpochBits.set(0)
        clippedSamples.set(0L)
        observedSamples.set(0L)
    }

    fun recordBufferMetrics(bufferPeakLinear: Float, bufferClippedCount: Long, sampleCount: Long) {
        val safePeak = if (bufferPeakLinear.isFinite()) abs(bufferPeakLinear) else 0f
        updateMaxFloat(sinceLastBits, safePeak)
        updateMaxFloat(sinceEpochBits, safePeak)
        if (bufferClippedCount > 0L) clippedSamples.addAndGet(bufferClippedCount)
        if (sampleCount > 0L) observedSamples.addAndGet(sampleCount)
    }

    fun consumeWindowSnapshot(): PeakWindowSnapshot {
        val lastLinear = Float.fromBits(sinceLastBits.getAndSet(0))
        val epochLinear = Float.fromBits(sinceEpochBits.get())
        return PeakWindowSnapshot(
            peakSinceLastReadDbfs = linearToDbfs(lastLinear),
            peakSinceEpochDbfs = linearToDbfs(epochLinear),
            clippedSamplesInEpoch = clippedSamples.get(),
            samplesObservedInEpoch = observedSamples.get(),
        )
    }

    private fun updateMaxFloat(target: AtomicInteger, candidate: Float) {
        while (true) {
            val prevBits = target.get()
            val prev = Float.fromBits(prevBits)
            if (candidate <= prev) return
            if (target.compareAndSet(prevBits, candidate.toRawBits())) return
        }
    }

    private fun linearToDbfs(linear: Float): Float {
        if (!linear.isFinite() || linear <= 1e-6f) return -120f
        return (20.0 * log10(max(linear.toDouble(), 1e-6))).toFloat()
    }
}
