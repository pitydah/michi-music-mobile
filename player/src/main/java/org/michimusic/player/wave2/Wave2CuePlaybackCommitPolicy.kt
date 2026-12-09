package org.michimusic.player.wave2

/** Prevents auto-play before the MediaSession resolver returns the complete
 * service-rebuilt program. A client-side optimistic MediaController timeline is
 * NOT a resolution receipt; it has no serviceVerified bit.
 *
 * The bit is an in-process dispatch acknowledgement, NOT decoder PCM evidence,
 * DAC attestation, or a security credential. LibraryProvider independently
 * validates every URI, identity and clipping window before setting it.
 */
object Wave2CuePlaybackCommitPolicy {
    data class Clip(
        val mediaId: String,
        val queueEntryId: String,
        val uri: String,
        val startMs: Long,
        val endMs: Long,
    )
    data class Observed(val clip: Clip, val serviceVerified: Boolean)
    data class Request(
        val clips: List<Clip>,
        val startIndex: Int,
        val outputRevision: Long,
        val intentGeneration: Long,
    )
    enum class Decision { WAITING_FOR_SERVICE, REJECTED, ACCEPTED }

    fun evaluate(request: Request, timeline: List<Observed>, currentIndex: Int,
        outputRevision: Long, intentGeneration: Long): Decision {
        if (request.outputRevision != outputRevision ||
            request.intentGeneration != intentGeneration) return Decision.REJECTED
        if (request.clips.isEmpty() || request.clips.size > 99 ||
            request.startIndex !in request.clips.indices ||
            request.clips.map { it.queueEntryId }.distinct().size != request.clips.size ||
            request.clips.any { it.queueEntryId.isBlank() || it.uri.isBlank() ||
                it.startMs < 0 || it.endMs <= it.startMs } ||
            !Wave2CueBatchPolicy.isCanonicalRequest(request.clips.map { it.mediaId }))
            return Decision.REJECTED
        // Old or optimistic timelines are not evidence of service acceptance.
        if (timeline.none { it.serviceVerified }) return Decision.WAITING_FOR_SERVICE
        // Once a verified CUE item appears, any partial/mixed/reordered answer
        // represents a failed authorization, never an instruction to play.
        if (timeline.size != request.clips.size ||
            currentIndex != request.startIndex ||
            timeline.any { !it.serviceVerified } ||
            timeline.map { it.clip } != request.clips) return Decision.REJECTED
        return Decision.ACCEPTED
    }
}
