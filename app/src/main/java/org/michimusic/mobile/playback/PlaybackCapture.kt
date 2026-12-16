package org.michimusic.mobile.playback

import org.michimusic.core.models.Track

/** Which owner accredits musical time for the active presentation. */
internal enum class UI9TemporalAuthority { LOCAL_PHONE, STREAM_RECEIVER, REMOTE_HOST }

internal fun ui9TemporalAuthority(presentation: ActivePlaybackPresentation): UI9TemporalAuthority = when {
    presentation.isStreamReceiver -> UI9TemporalAuthority.STREAM_RECEIVER
    presentation.isRemoteActive -> UI9TemporalAuthority.REMOTE_HOST
    else -> UI9TemporalAuthority.LOCAL_PHONE
}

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
    /** False when the owner snapshot could not be accredited as one consistent capture. */
    val coherent: Boolean = true,
) {
    override fun toString(): String = "UI9PlaybackCapture(redacted)"
}

internal data class UI9TemporalEvidence(
    val accredited: Boolean,
    val identityKey: String,
    val occurrence: String?,
)

private const val MPX_CAPTURE_TIME_UNSET = -9223372036854775807L

internal fun ui9MpxTemporalFractionValid(positionMs: Long?, durationMs: Long?): Boolean {
    if (positionMs == null || durationMs == null) return false
    if (durationMs <= 0L || durationMs == MPX_CAPTURE_TIME_UNSET || durationMs == Long.MAX_VALUE) return false
    if (positionMs < 0L || positionMs == MPX_CAPTURE_TIME_UNSET || positionMs == Long.MAX_VALUE) return false
    return true
}

private fun ui9LocalOrStreamEvidence(
    epoch: Long,
    presentation: ActivePlaybackPresentation,
    authority: UI9TemporalAuthority,
    queueIntent: String?,
): UI9TemporalEvidence {
    val track = presentation.currentTrack
        ?: return UI9TemporalEvidence(false, "none|$authority|$epoch|${presentation.endpoint.id}", null)
    val content = ui9TrackContentKey(track)
    val occurrence = presentation.occurrenceId?.takeIf { it.isNotBlank() }
    val key = listOf(
        "authority=${authority.name}",
        "epoch=$epoch",
        "endpoint=${presentation.endpoint.id}",
        "content=$content",
        "index=${presentation.queueIndex}",
        "occurrence=${occurrence.orEmpty()}",
        "queueIntent=${queueIntent.orEmpty()}",
    ).joinToString("\u001f")
    return UI9TemporalEvidence(accredited = content.isNotEmpty(), identityKey = key, occurrence = occurrence)
}

/**
 * Remote-host temporal identity is built only from evidence that belongs to one
 * coherent host snapshot. A queue vector without aligned, unique occurrence ids
 * (or a valid producer revision) degrades to unknown instead of fabricating a
 * position under an artificial identity.
 */
internal fun ui9RemoteTemporalEvidence(
    epoch: Long,
    sessionState: PlaybackSessionState?,
    presentation: ActivePlaybackPresentation,
    queueIntent: String?,
): UI9TemporalEvidence {
    val track = presentation.currentTrack
    val baseOwner = listOf(
        "authority=${UI9TemporalAuthority.REMOTE_HOST.name}",
        "epoch=$epoch",
        "endpoint=${presentation.endpoint.id}",
        "content=${ui9TrackContentKey(track)}",
    ).joinToString("\u001f")
    if (sessionState == null || track == null || track.id.isBlank()) {
        return UI9TemporalEvidence(false, "$baseOwner\u001findex=${presentation.queueIndex}\u001funaccredited", null)
    }
    val queue = sessionState.queue
    val index = presentation.queueIndex
    val revision = sessionState.ui9QueueRevision
    val itemIds = sessionState.queueItemIds
    val queueAligned = !sessionState.queueDegraded && queue.isNotEmpty() && index in queue.indices &&
        ui9ActionIdentity(queue[index]) == ui9ActionIdentity(track)
    val revisionAligned = revision != null && revision.valid() &&
        queueAligned && revision.trackIds == queue.map { it.id } &&
        revision.itemIds.size == queue.size && index in revision.itemIds.indices &&
        revision.itemIds[index].isNotBlank() &&
        revision.itemIds.distinct().size == revision.itemIds.size &&
        (sessionState.remoteQueueId.isBlank() || sessionState.remoteQueueId == revision.queueId) &&
        (sessionState.remoteServerBootId.isBlank() || sessionState.remoteServerBootId == revision.bootId) &&
        (!sessionState.remoteQueueVersionKnown ||
            sessionState.remoteQueueVersion == revision.version)
    val revisionContradicts = revision != null && !revisionAligned
    val idsAligned = !revisionContradicts && !sessionState.queueDegraded && queueAligned &&
        itemIds.size == queue.size && index in itemIds.indices &&
        itemIds.none { it.isBlank() } && itemIds.distinct().size == itemIds.size
    val occurrence = when {
        revisionAligned -> revision?.itemIds?.getOrNull(index)
        idsAligned -> itemIds.getOrNull(index)
        else -> null
    }
    val queueVersion = when {
        revisionAligned -> revision?.version
        sessionState.remoteQueueVersionKnown -> sessionState.remoteQueueVersion
        else -> null
    }
    val bootId = if (revisionAligned) revision?.bootId.orEmpty() else sessionState.remoteServerBootId
    val queueId = if (revisionAligned) revision?.queueId.orEmpty() else sessionState.remoteQueueId
    val revisionKey = if (revisionAligned) {
        listOf(
            revision?.bootId.orEmpty(),
            revision?.queueId.orEmpty(),
            revision?.version?.toString().orEmpty(),
            revision?.itemIds?.size?.toString().orEmpty(),
        ).joinToString(":")
    } else ""
    val key = listOf(
        baseOwner,
        "index=$index",
        "queueAligned=$queueAligned",
        "queueId=$queueId",
        "boot=$bootId",
        "versionKnown=${queueVersion != null}",
        "version=${queueVersion?.toString().orEmpty()}",
        "generation=${sessionState.remotePlaybackGeneration}",
        "revision=$revisionKey",
        "queueIntent=${queueIntent.orEmpty()}",
        "occurrence=${occurrence.orEmpty()}",
        "accredited=${occurrence != null}",
    ).joinToString("\u001f")
    val accredited = occurrence != null && occurrence.isNotBlank()
    return UI9TemporalEvidence(accredited, key, occurrence)
}

internal fun ui9TemporalEvidence(
    epoch: Long,
    sessionState: PlaybackSessionState?,
    presentation: ActivePlaybackPresentation,
    queueIntent: String? = null,
): UI9TemporalEvidence = when (ui9TemporalAuthority(presentation)) {
    UI9TemporalAuthority.REMOTE_HOST ->
        ui9RemoteTemporalEvidence(epoch, sessionState, presentation, queueIntent)
    UI9TemporalAuthority.LOCAL_PHONE, UI9TemporalAuthority.STREAM_RECEIVER ->
        ui9LocalOrStreamEvidence(epoch, presentation, ui9TemporalAuthority(presentation), queueIntent)
}

/** Stable key for a capture; remote evidence is included only for an accredited host snapshot. */
internal fun ui9MiniPlayerIdentityKey(
    epoch: Long,
    presentation: ActivePlaybackPresentation,
    sessionState: PlaybackSessionState? = null,
    queueIntent: String? = null,
): String = ui9TemporalEvidence(epoch, sessionState, presentation, queueIntent).identityKey

/**
 * Builds the one coherent capture used by chrome, wrapper and tests.
 * Stream receivers keep the phone-owned clock and never require remote queue
 * evidence; remote hosts degrade honestly to unknown when evidence is missing.
 */
internal fun ui9BuildPlaybackCapture(
    epoch: Long,
    sessionState: PlaybackSessionState,
    presentation: ActivePlaybackPresentation,
    forceTemporalInvalid: Boolean = false,
    emptyNotice: String? = null,
    queueIntent: String? = null,
    coherent: Boolean = true,
): UI9PlaybackCapture {
    val authority = ui9TemporalAuthority(presentation)
    val evidence = when (authority) {
        UI9TemporalAuthority.REMOTE_HOST ->
            ui9RemoteTemporalEvidence(epoch, sessionState, presentation, queueIntent)
        UI9TemporalAuthority.LOCAL_PHONE, UI9TemporalAuthority.STREAM_RECEIVER ->
            ui9LocalOrStreamEvidence(epoch, presentation, authority, queueIntent)
    }
    val valid = coherent && !forceTemporalInvalid && evidence.accredited &&
        presentation.currentTrack != null &&
        ui9MpxTemporalFractionValid(presentation.position, presentation.duration)
    val stale = presentation.operationalState.kind == UI9OperationalKind.DISCONNECTED ||
        (authority == UI9TemporalAuthority.REMOTE_HOST &&
            presentation.endpoint.id != PlaybackEndpoint.LocalPhone.id &&
            !presentation.endpoint.isConnected && !presentation.endpoint.isLocal) ||
        (authority == UI9TemporalAuthority.STREAM_RECEIVER &&
            presentation.endpoint.id != PlaybackEndpoint.LocalPhone.id &&
            !presentation.endpoint.isConnected && !presentation.endpoint.isLocal)
    return UI9PlaybackCapture(
        epoch = epoch,
        presentation = presentation,
        identityKey = evidence.identityKey,
        positionMs = presentation.position,
        durationMs = presentation.duration,
        temporalValid = valid,
        stale = stale,
        emptyNotice = emptyNotice,
        coherent = coherent,
    )
}
