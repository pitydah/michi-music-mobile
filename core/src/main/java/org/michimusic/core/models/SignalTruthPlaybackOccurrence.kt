package org.michimusic.core.models

/** Independent playback transition published by the service BEFORE the tracker is updated.
 * QueueEntry alone is insufficient: repeat-one may replay the identical row A -> A.
 * This is a local ownership fence, not proof of decoded PCM or a physical DAC.
 */
data class SignalTruthPlaybackOccurrence(
    val sessionId: String = "",
    val mediaEpoch: Long = 0L,
    val queueEntryId: String? = null,
    val trackId: String? = null,
    val sourceId: String? = null,
) {
    val isBound: Boolean get() = sessionId.isNotBlank() && mediaEpoch > 0L &&
        !queueEntryId.isNullOrBlank() && !trackId.isNullOrBlank() && sourceId != null
}
