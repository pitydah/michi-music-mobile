package org.michimusic.player.metrology

import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * R4.4 occurrence-bound Media3 input stream MIME tracker for honest remote transcode detection.
 *
 * Mirrors the fail-closed producer-binding contract of [SignalTruthFlacMd5Verifier]:
 * - Stores the actual `Format.sampleMimeType` observed in `Wave2PrecisionCodecAudioRenderer`.
 * - Supports gapless lookahead reconciliation ([reconcilePendingEpoch]) without ever overwriting
 *   an already-bound stream or allowing repeat-one lookahead to steal its predecessor's epoch.
 * - Uses [WeakReference] period-UID identity alongside hash fallback to prevent epoch stealing.
 */
class SignalTruthObservedStreamMimeTracker {
    data class Snapshot(
        val generation: Long,
        val mimeType: String?,
        val mediaEpoch: Long,
        val trackKey: String?,
        val sessionId: String?,
        val queueEntryId: String?,
        val periodUidHash: Int,
    )

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val latest = AtomicReference(
        Snapshot(0L, null, 0L, null, null, null, 0),
    )

    private var activeMime: String? = null
    private var activeMediaEpoch: Long = 0L
    private var activeTrackKey: String? = null
    private var activeSessionId: String? = null
    private var activeQueueEntryId: String? = null
    private var activePeriodUidHash: Int = 0
    private var activePeriodUidRef: WeakReference<Any>? = null

    // Survives clear() so repeat-one lookahead cannot adopt the predecessor's mediaEpoch.
    private var lastBoundEpoch: Long = 0L
    private var lastBoundPeriodUidHash: Int = 0
    private var lastBoundPeriodUidRef: WeakReference<Any>? = null
    @Volatile private var pulse: org.michimusic.player.SignalTruthReactivePulse? = null

    fun attachPulse(pulse: org.michimusic.player.SignalTruthReactivePulse?) {
        this.pulse = pulse
    }

    fun beginStream(
        mimeType: String?,
        mediaEpoch: Long,
        trackKey: String?,
        sessionId: String?,
        queueEntryId: String?,
        periodUidHash: Int,
        periodUid: Any? = null,
    ): Long {
        val gen = synchronized(lock) {
            val g = generation.incrementAndGet()
            val normalized = mimeType?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }
            activeMime = normalized
            activeMediaEpoch = mediaEpoch.coerceAtLeast(0L)
            activeTrackKey = trackKey?.takeIf { it.isNotBlank() }
            activeSessionId = sessionId?.takeIf { it.isNotBlank() }
            activeQueueEntryId = queueEntryId?.takeIf { it.isNotBlank() }
            activePeriodUidHash = periodUidHash
            activePeriodUidRef = periodUid?.let { WeakReference(it) }
            // DeepSeek HIGH-3: Only advance lastBound* when epoch is strictly greater than
            // the previous maximum bound epoch (never let a lower/stale epoch overwrite it).
            if (activeMediaEpoch > lastBoundEpoch) {
                lastBoundEpoch = activeMediaEpoch
                lastBoundPeriodUidHash = activePeriodUidHash
                lastBoundPeriodUidRef = activePeriodUidRef
            }
            latest.set(
                Snapshot(
                    generation = g,
                    mimeType = activeMime,
                    mediaEpoch = activeMediaEpoch,
                    trackKey = activeTrackKey,
                    sessionId = activeSessionId,
                    queueEntryId = activeQueueEntryId,
                    periodUidHash = activePeriodUidHash,
                ),
            )
            g
        }
        pulse?.notifyStateTransition()
        return gen
    }

    fun isEpochBoundToOtherPeriod(mediaEpoch: Long, periodUidHash: Int, periodUid: Any? = null): Boolean =
        synchronized(lock) {
            if (mediaEpoch <= 0L) return@synchronized false
            if (mediaEpoch < lastBoundEpoch) return@synchronized true
            if (mediaEpoch != lastBoundEpoch) return@synchronized false
            val boundObj = lastBoundPeriodUidRef?.get()
            if (periodUid != null && boundObj != null) {
                boundObj !== periodUid
            } else {
                periodUidHash != 0 && lastBoundPeriodUidHash != 0 && periodUidHash != lastBoundPeriodUidHash
            }
        }

    fun reconcilePendingEpoch(
        mediaEpoch: Long,
        sessionId: String,
        queueEntryId: String,
        trackKey: String,
    ): Boolean {
        if (mediaEpoch <= 0L || sessionId.isBlank() || queueEntryId.isBlank() || trackKey.isBlank()) {
            return false
        }
        val promoted = synchronized(lock) {
            if (activeMime == null || activeMediaEpoch != 0L || activeSessionId != null) {
                return@synchronized false
            }
            if (activeQueueEntryId != queueEntryId || activeTrackKey != trackKey) {
                return@synchronized false
            }
            val boundObj = lastBoundPeriodUidRef?.get()
            val activeObj = activePeriodUidRef?.get()
            val samePeriod = if (boundObj != null && activeObj != null) {
                boundObj === activeObj
            } else {
                activePeriodUidHash != 0 && activePeriodUidHash == lastBoundPeriodUidHash
            }
            val epochAllowed = mediaEpoch > lastBoundEpoch || (mediaEpoch == lastBoundEpoch && samePeriod)
            if (!epochAllowed) return@synchronized false

            activeMediaEpoch = mediaEpoch
            activeSessionId = sessionId
            if (mediaEpoch > lastBoundEpoch) {
                lastBoundEpoch = mediaEpoch
                lastBoundPeriodUidHash = activePeriodUidHash
                lastBoundPeriodUidRef = activePeriodUidRef
            }
            val cur = latest.get()
            latest.set(
                cur.copy(
                    mediaEpoch = activeMediaEpoch,
                    sessionId = activeSessionId,
                ),
            )
            true
        }
        if (promoted) pulse?.notifyStateTransition()
        return promoted
    }

    fun clear() {
        synchronized(lock) {
            val gen = generation.incrementAndGet()
            activeMime = null
            activeMediaEpoch = 0L
            activeTrackKey = null
            activeSessionId = null
            activeQueueEntryId = null
            activePeriodUidHash = 0
            activePeriodUidRef = null
            latest.set(Snapshot(gen, null, 0L, null, null, null, 0))
        }
        pulse?.notifyStateTransition()
    }

    fun current(): Snapshot = latest.get()
}
