package org.michimusic.player

import org.michimusic.core.models.Track

/** Playback-URI disambiguation for duplicate track IDs from independent libraries.
 * A unique ID is enough for legacy queues; duplicate IDs require a unique
 * match to the actual MediaItem URI. No metadata is returned if ambiguous.
 * This is NOT a DAC, sample-content, or digital-fidelity receipt.
 */
internal object SignalTruthTrackCandidatePolicy {
    /** Primary repository results take precedence. A missing primary may use the DAO,
     * but the fallback is subject to exactly the same URI and ambiguity gates.
     */
    fun chooseWithFallback(primary: List<Track>, fallback: List<Track>,
        mediaItemUri: String?, mediaItemPath: String? = null): Track? =
        choose(if (primary.isEmpty()) fallback else primary, mediaItemUri, mediaItemPath)

    fun choose(candidates: List<Track>, mediaItemUri: String?, mediaItemPath: String? = null): Track? {
        if (candidates.isEmpty()) return null
        // Only a missing URI permits legacy single-ID fallback; a mismatching
        // URI must not be attached to a similarly named local library record.
        val observedUri = mediaItemUri?.takeIf { it.isNotBlank() }
            ?: return candidates.singleOrNull()
        return candidates.singleOrNull { candidate ->
            val raw = candidate.filepath
            raw.isNotBlank() && (raw == observedUri ||
                (raw.startsWith('/') && (observedUri == "file://$raw" || mediaItemPath == raw)))
        }
    }
}
