package org.michimusic.player.wave2

/**
 * MediaSession receives a *whole CUE program*, not a collection of independent
 * songs. A silently dropped/forged segment would shift queue indices and make
 * the user's confirmed CUE order different from the one Media3 executes.
 *
 * This policy does not trust CUE extras or grant file access. Each clip must
 * first be independently resolved by LibraryProvider against a physical owned
 * row; this then verifies the batch is complete, ordered and unambiguous.
 */
object Wave2CueBatchPolicy {
    data class VerifiedClip(
        val mediaId: String,
        val queueEntryId: String,
        val physicalTrackId: String,
        val sourceId: String,
        val sourceUri: String,
        val trackNumber: Int,
        val startMs: Long,
        val endMs: Long,
    )

    /** A malformed ID in the reserved namespace must fail closed, not fall
     * back to ordinary song lookup. */
    fun containsReservedCue(mediaIds: List<String>): Boolean =
        Wave2CuePersistencePolicy.containsTransientId(mediaIds)

    /** R5/R6 only dispatch direct song/cue-v1-* IDs. Contextual/ambiguous
     * paths and mixed physical/CUE requests cannot masquerade as a program. */
    fun isCanonicalRequest(mediaIds: List<String>): Boolean =
        mediaIds.size in 1..99 &&
            mediaIds.distinct().size == mediaIds.size &&
            mediaIds.all { id ->
                id.startsWith("song/") && id.count { it == '/' } == 1 &&
                    Wave2CueProgram.isCueMediaId(id.removePrefix("song/"))
            }

    fun acceptsWholeProgram(requestedIds: List<String>, verified: List<VerifiedClip>): Boolean {
        if (!isCanonicalRequest(requestedIds) || verified.size != requestedIds.size ||
            verified.map { it.mediaId } != requestedIds) return false
        if (verified.map { it.queueEntryId }.distinct().size != verified.size ||
            verified.map { it.sourceId }.distinct().size != 1) return false
        val seenUris = HashSet<String>()
        var previous: VerifiedClip? = null
        for (clip in verified) {
            if (clip.queueEntryId.isBlank() || clip.physicalTrackId.isBlank() ||
                clip.sourceUri.isBlank() || clip.trackNumber !in 1..99 ||
                clip.startMs < 0L || clip.endMs <= clip.startMs ||
                clip.queueEntryId.any(Char::isISOControl)) return false
            val earlier = previous
            if (earlier != null && clip.trackNumber <= earlier.trackNumber) return false
            if (earlier?.sourceUri == clip.sourceUri) {
                // Segments of one physical file share an exact clipping boundary.
                if (clip.physicalTrackId != earlier.physicalTrackId ||
                    clip.startMs != earlier.endMs) return false
            } else {
                // A previously left physical FILE cannot reappear later.
                if (!seenUris.add(clip.sourceUri)) return false
            }
            previous = clip
        }
        return true
    }
}
