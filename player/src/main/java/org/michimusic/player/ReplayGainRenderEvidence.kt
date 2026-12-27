package org.michimusic.player

import java.util.concurrent.atomic.AtomicLong

/**
 * Causal receipt for PCM buffers accepted by ReplayGainAudioProcessor.
 * A receipt describes rendered PCM in the phone's software pipeline, never DAC output.
 * Control changes/Media3 flush invalidate earlier evidence before new gain is published.
 */
internal class ReplayGainRenderEvidence(private val nowNanos: () -> Long = android.os.SystemClock::elapsedRealtimeNanos) {
    internal data class Receipt(
        val revision: Long,
        val processedFrames: Long,
        val rampFramesRemaining: Int,
        val lastFrameGain: Float,
        val observedAtElapsedMs: Long = 0L,
    )

    private val requestedRevision = AtomicLong(0L)
    @Volatile private var lastReceipt: Receipt? = null

    private var observedAtNanos: Long? = null
    private var totalProcessedFrames: Long = 0L

    @Synchronized fun invalidate() {
        requestedRevision.incrementAndGet()
        lastReceipt = null
        observedAtNanos = null
        totalProcessedFrames = 0L
    }

    fun captureRevision(): Long = requestedRevision.get()

    /** Called once per completed PCM buffer, not for each sample. */
    @Synchronized fun confirm(revision: Long, frames: Int, remaining: Int, gain: Float) {
        if (frames <= 0 || remaining < 0 || !gain.isFinite() || gain < 0f) return
        if (revision != requestedRevision.get()) return
        val observed = nowNanos()
        observedAtNanos = observed
        val previous = lastReceipt
        val nextTotal = if (previous?.revision == revision) {
            (totalProcessedFrames + frames.toLong()).coerceAtLeast(totalProcessedFrames)
        } else frames.toLong()
        totalProcessedFrames = nextTotal
        // Preserve zero-allocation steady-state Receipt identity while still refreshing
        // observedAtNanos and totalProcessedFrames (ST-AUD05).
        if (previous != null && previous.revision == revision && remaining == 0 &&
            previous.rampFramesRemaining == 0 && previous.lastFrameGain == gain) {
            return
        }
        val elapsedMs = (observed / 1_000_000L).coerceAtLeast(1L)
        val next = Receipt(revision, nextTotal, remaining, gain, elapsedMs)
        // A change arriving mid-buffer must not revive the old revision.
        if (revision == requestedRevision.get()) lastReceipt = next
    }

    /** Fail closed if a control change races with observation. */
    @Synchronized fun snapshot(): Receipt? {
        val before = requestedRevision.get()
        val receipt = lastReceipt
        val after = requestedRevision.get()
        return receipt?.takeIf { it.revision == before && before == after && it.processedFrames > 0L }
    }

    @Synchronized fun freshSnapshot(expectedRevision: Long, maxAgeNanos: Long = 3_000_000_000L): Receipt? {
        val receipt = snapshot()?.takeIf { it.revision == expectedRevision } ?: return null
        val observed = observedAtNanos ?: return null
        val age = nowNanos() - observed
        return receipt.takeIf { maxAgeNanos >= 0 && age in 0L..maxAgeNanos }
    }

    /** Zero-allocation monotonic elapsedMs of the latest accepted buffer (refreshed even in steady state). */
    @Synchronized fun latestObservedElapsedMs(): Long =
        observedAtNanos?.let { (it / 1_000_000L).coerceAtLeast(1L) } ?: 0L

    /** Zero-allocation monotonic processed frames counter (advances even in steady state, ST-AUD05). */
    @Synchronized fun latestProcessedFrames(): Long = totalProcessedFrames
}
