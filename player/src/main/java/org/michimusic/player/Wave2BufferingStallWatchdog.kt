package org.michimusic.player

/**
 * Evidence-only watchdog for a local Media3 decoder that stays in BUFFERING while
 * already buffered PCM is not advancing. A watchdog result is NOT user consent.
 *
 * Deliberately contains no Player, stop(), seek(), prepare(), play(), USB route,
 * callback or coroutine dependency. Reinitializing a renderer is reserved for a
 * separately authorized explicit Play through Michi's existing hot-unplug fences.
 */
internal class Wave2BufferingStallWatchdog(
    private val thresholdMs: Long = 2_500L,
    private val minimumBufferedDurationMs: Long = 1_000L,
    private val maximumSampleIntervalMs: Long = 2_000L,
) {
    init {
        require(thresholdMs > 0 && minimumBufferedDurationMs > 0 && maximumSampleIntervalMs > 0)
    }

    data class Identity(
        val queueGeneration: Long,
        val mediaItemCount: Int,
        val mediaItemIndex: Int,
        val mediaId: String,
        val queueEntryId: String?,
        val mediaUri: String?,
        val ownerRevision: Long,
        val intentGeneration: Long,
        val routeGeneration: Long? = null,
        val routeDeviceId: Int? = null,
        val clipStartMs: Long? = null,
        val clipEndMs: Long? = null,
    ) {
        fun isValid(): Boolean = queueGeneration >= 0 && mediaItemCount > 0 &&
            mediaItemIndex in 0 until mediaItemCount && mediaId.isNotBlank() &&
            ownerRevision >= 0 && intentGeneration >= 0
    }

    data class Sample(
        val identity: Identity?,
        val nowElapsedMs: Long,
        val positionMs: Long,
        val bufferedDurationMs: Long,
        val buffering: Boolean,
        val playWhenReady: Boolean,
        val localPhoneOwner: Boolean,
        val handoffPending: Boolean,
        val usbRecoveryRequired: Boolean,
    )

    enum class Observation { NONE, SUSPECTED_STALL_REQUIRES_USER_ACTION }

    private var activeIdentity: Identity? = null
    private var activePositionMs: Long = -1L
    private var firstStationaryAtMs: Long = -1L
    private var lastSampleAtMs: Long = -1L
    private var emitted: Boolean = false

    @Synchronized fun reset() {
        activeIdentity = null
        activePositionMs = -1L
        firstStationaryAtMs = -1L
        lastSampleAtMs = -1L
        emitted = false
    }

    /** Read-only freshness check at actual Play; it cannot create a new stall. */
    @Synchronized fun isCurrentStall(sample: Sample): Boolean = emitted && activeIdentity == sample.identity &&
        activeIdentity != null && activePositionMs == sample.positionMs &&
        sample.nowElapsedMs >= lastSampleAtMs && lastSampleAtMs >= 0L &&
        sample.nowElapsedMs - lastSampleAtMs <= maximumSampleIntervalMs &&
        sample.bufferedDurationMs >= minimumBufferedDurationMs && sample.buffering &&
        sample.playWhenReady && sample.localPhoneOwner && !sample.handoffPending && !sample.usbRecoveryRequired

    @Synchronized fun observe(sample: Sample): Observation {
        val identity = sample.identity
        if (identity == null || !identity.isValid() || sample.nowElapsedMs < 0L ||
            sample.positionMs < 0L || sample.bufferedDurationMs < minimumBufferedDurationMs ||
            !sample.buffering || !sample.playWhenReady || !sample.localPhoneOwner ||
            sample.handoffPending || sample.usbRecoveryRequired
        ) {
            reset()
            return Observation.NONE
        }
        // Elapsed clocks may reset after a reboot and callbacks can be arbitrarily late.
        // A discontinuous observation stream must never be counted as 2.5 s of stall.
        val discontinuity = lastSampleAtMs >= 0L &&
            (sample.nowElapsedMs < lastSampleAtMs ||
                sample.nowElapsedMs - lastSampleAtMs > maximumSampleIntervalMs)
        if (activeIdentity != identity || activePositionMs != sample.positionMs ||
            discontinuity || firstStationaryAtMs < 0L
        ) {
            activeIdentity = identity
            activePositionMs = sample.positionMs
            firstStationaryAtMs = sample.nowElapsedMs
            lastSampleAtMs = sample.nowElapsedMs
            emitted = false
            return Observation.NONE
        }
        lastSampleAtMs = sample.nowElapsedMs
        if (!emitted && sample.nowElapsedMs - firstStationaryAtMs >= thresholdMs) {
            emitted = true
            return Observation.SUSPECTED_STALL_REQUIRES_USER_ACTION
        }
        return Observation.NONE
    }
}
