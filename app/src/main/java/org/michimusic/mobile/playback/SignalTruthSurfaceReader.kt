package org.michimusic.mobile.playback

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate

/**
 * Shared read boundary for Now Playing, the capsule and the Signal Truth sheet.
 * The same visible-track owner rule, occurrence fence and monotonic clock feed
 * every surface; no surface may promote declared file metadata or a stale PCM
 * snapshot into observed telemetry on its own.
 */
internal object SignalTruthSurfaceReader {
    /** The one-second UI tick only triggers recomposition; evidence evaluation
     * may never run behind the current monotonic clock and reject fresh receipts. */
    fun evaluationNow(cachedTickMs: Long, actualNowMs: Long): Long = maxOf(cachedTickMs, actualNowMs)

    /**
     * The local decoder queue row is independent from endpoint selection:
     * Michi Stream still decodes locally and must resolve its own visible row,
     * while a real remote host never borrows the phone's queue entry.
     */
    fun visibleQueueEntryId(
        isRemoteHost: Boolean,
        currentTrackId: String?,
        entries: List<QueueEntry>,
        queueIndex: Int,
    ): String? {
        if (isRemoteHost || currentTrackId == null) return null
        val row = entries.getOrNull(queueIndex) ?: return null
        return row.entryId.takeIf { it.isNotBlank() && row.canonicalTrackId == currentTrackId }
    }

    fun read(
        observation: AudioSignalObservation,
        visibleTrackId: String?,
        visibleSourceId: String?,
        usesLocalDecoder: Boolean,
        queueEntryId: String?,
        liveOccurrence: SignalTruthPlaybackOccurrence?,
        nowElapsedMs: Long,
    ): AudioSignalObservation {
        val ownerChecked = SignalTruthOwnerPolicy.forVisibleTrack(
            observation, visibleTrackId, usesLocalDecoder, visibleSourceId,
        )
        return SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(
            ownerChecked, nowElapsedMs, queueEntryId,
            visibleTrackId, visibleSourceId, liveOccurrence,
        )
    }
}
