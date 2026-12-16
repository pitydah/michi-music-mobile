package org.michimusic.mobile.playback

import org.michimusic.core.models.Track

/** Coherent owner capture for MPX stable presentation and temporal evidence. */
internal data class UI9PlaybackCapture(
    val epoch: Long,
    val presentation: ActivePlaybackPresentation,
    val identityKey: String,
    val positionMs: Long?,
    val durationMs: Long?,
    val temporalValid: Boolean,
    val stale: Boolean,
    val emptyNotice: String? = null,
) {
    override fun toString(): String = "UI9PlaybackCapture(redacted)"
}

private const val MPX_CAPTURE_TIME_UNSET = -9223372036854775807L

internal fun ui9MpxTemporalFractionValid(positionMs: Long?, durationMs: Long?): Boolean {
    if (positionMs == null || durationMs == null) return false
    if (durationMs <= 0L || durationMs == MPX_CAPTURE_TIME_UNSET || durationMs == Long.MAX_VALUE) return false
    if (positionMs < 0L || positionMs == MPX_CAPTURE_TIME_UNSET || positionMs == Long.MAX_VALUE) return false
    return true
}

internal fun ui9MiniPlayerIdentityKey(
    epoch: Long,
    presentation: ActivePlaybackPresentation,
    sessionState: PlaybackSessionState? = null,
    queueIntent: String? = null,
): String {
    val track: Track = presentation.currentTrack ?: return "none|$epoch|${presentation.endpoint.id}"
    val identity = ui9ActionIdentity(track).stableKey()
    val remoteEvidence = if (presentation.isRemoteActive && sessionState != null) {
        val queueItem = sessionState.queueItemIds.getOrNull(presentation.queueIndex).orEmpty()
        listOf(
            sessionState.remoteQueueId,
            sessionState.remoteServerBootId,
            sessionState.remoteQueueVersionKnown.toString(),
            sessionState.remoteQueueVersion.toString(),
            sessionState.remotePlaybackGeneration.toString(),
            queueItem,
            sessionState.queueItemIds.size.toString(),
            sessionState.ui9QueueRevision?.toString().orEmpty(),
        ).joinToString("|")
    } else ""
    return listOf(
        epoch.toString(),
        presentation.endpoint.id,
        presentation.isRemoteActive.toString(),
        identity,
        presentation.queueIndex.toString(),
        presentation.occurrenceId.orEmpty(),
        queueIntent.orEmpty(),
        remoteEvidence,
    ).joinToString("\u001f")
}

/**
 * Builds the one coherent capture used by chrome, wrapper and tests. Remote
 * snapshots with an incoherent queue-item vector are not allowed to carry a
 * temporal identity; they degrade honestly to unknown.
 */
internal fun ui9BuildPlaybackCapture(
    epoch: Long,
    sessionState: PlaybackSessionState,
    presentation: ActivePlaybackPresentation,
    forceTemporalInvalid: Boolean = false,
    emptyNotice: String? = null,
    queueIntent: String? = null,
): UI9PlaybackCapture {
    val key = ui9MiniPlayerIdentityKey(epoch, presentation, sessionState, queueIntent)
    val remoteAmbiguous = presentation.isRemoteActive && sessionState.queueItemIds.isNotEmpty() && (
        sessionState.queueItemIds.size != sessionState.queue.size ||
            presentation.queueIndex !in sessionState.queueItemIds.indices ||
            sessionState.queueItemIds.getOrNull(presentation.queueIndex).isNullOrBlank()
        )
    val valid = !forceTemporalInvalid && !remoteAmbiguous && presentation.currentTrack != null &&
        ui9MpxTemporalFractionValid(presentation.position, presentation.duration)
    val stale = presentation.operationalState.kind == UI9OperationalKind.DISCONNECTED ||
        (presentation.isRemoteActive && presentation.endpoint.id != PlaybackEndpoint.LocalPhone.id &&
            !presentation.endpoint.isConnected && !presentation.endpoint.isLocal)
    return UI9PlaybackCapture(
        epoch = epoch,
        presentation = presentation,
        identityKey = key,
        positionMs = presentation.position,
        durationMs = presentation.duration,
        temporalValid = valid,
        stale = stale,
        emptyNotice = emptyNotice,
    )
}
