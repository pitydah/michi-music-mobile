package org.michimusic.player

import org.michimusic.core.models.Track

internal data class SignalTruthResolvedQueueTrack(val track: Track, val queueEntryId: String?)

/** The MediaLibrarySession rebuilds MediaItems; never drop a verified queue
 * occurrence or select the first same-ID item from a different library.
 * No URI = no transported row proof, even if the track id is unique.
 */
internal object SignalTruthQueueResolutionPolicy {
    fun resolve(
        mediaSongId: String,
        metadataSongId: String?, metadataSourceId: String?,
        metadataQueueEntryId: String?,
        playbackUri: String?, playbackPath: String?,
        primary: List<Track>, fallback: List<Track>,
    ): SignalTruthResolvedQueueTrack? {
        val token = SignalTruthQueueEntryPolicy.verifiedEntryId(
            mediaSongId, metadataSongId, metadataSourceId, metadataQueueEntryId,
        )
        // A row token without a playable URI is not a valid playback owner.
        if (token != null && playbackUri.isNullOrBlank()) return null
        val sourcePrimary = if (token != null) primary.filter { it.sourceId == metadataSourceId }
            else primary
        val sourceFallback = if (token != null) fallback.filter { it.sourceId == metadataSourceId }
            else fallback
        val match = SignalTruthTrackCandidatePolicy.chooseWithFallback(
            sourcePrimary, sourceFallback, playbackUri, playbackPath,
        ) ?: return null
        return SignalTruthResolvedQueueTrack(match, token)
    }
}
