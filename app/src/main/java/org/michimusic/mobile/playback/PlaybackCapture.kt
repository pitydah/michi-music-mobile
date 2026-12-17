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
    val accredited = track.id.isNotBlank() && content.isNotEmpty() && occurrence != null
    return UI9TemporalEvidence(accredited = accredited, identityKey = key, occurrence = occurrence)
}

internal data class UI9RemoteQueueEvidence(
    val queueAligned: Boolean,
    val conflict: Boolean,
    val occurrence: String?,
    val queueVersion: Long?,
    val bootId: String,
    val queueId: String,
    val revisionKey: String,
    val bindingKey: String,
    val accredited: Boolean,
)

/**
 * One owner-evidence resolver shared by Aero Pulse identity and the remote
 * transport binding. A revision and a queue-item vector both describe the same
 * live queue: if both are present they must agree in exact order. Any malformed
 * or contradictory source degrades to unaccredited instead of choosing the one
 * that happens to allow progress.
 */
internal fun ui9RemoteQueueEvidence(
    sessionState: PlaybackSessionState?,
    track: Track?,
    queueIndex: Int,
    queueIntent: String? = null,
): UI9RemoteQueueEvidence {
    if (sessionState == null) {
        return UI9RemoteQueueEvidence(false, false, null, null, "", "", "", "", false)
    }
    val queue = sessionState.queue
    val itemIds = sessionState.queueItemIds
    val revision = sessionState.ui9QueueRevision
    val queueAligned = track != null && track.id.isNotBlank() &&
        !sessionState.queueDegraded && queue.isNotEmpty() && queueIndex in queue.indices &&
        ui9ActionFileEvidence(queue[queueIndex]) == ui9ActionFileEvidence(track)
    val revisionAligned = revision != null && revision.valid() &&
        queueAligned && revision.trackIds == queue.map { it.id } &&
        revision.itemIds.size == queue.size && queueIndex in revision.itemIds.indices &&
        revision.itemIds[queueIndex].isNotBlank() &&
        revision.itemIds.distinct().size == revision.itemIds.size &&
        (sessionState.remoteQueueId.isBlank() || sessionState.remoteQueueId == revision.queueId) &&
        (sessionState.remoteServerBootId.isBlank() || sessionState.remoteServerBootId == revision.bootId) &&
        (!sessionState.remoteQueueVersionKnown ||
            sessionState.remoteQueueVersion == revision.version)
    val itemVectorPresent = itemIds.isNotEmpty()
    val itemVectorAligned = !sessionState.queueDegraded && queueAligned &&
        itemIds.size == queue.size && queueIndex in itemIds.indices &&
        itemIds.none { it.isBlank() } && itemIds.distinct().size == itemIds.size
    val revisionConflict = revision != null && !revisionAligned
    val vectorConflict = itemVectorPresent && !itemVectorAligned
    val crossConflict = revisionAligned && itemVectorPresent &&
        itemIds != revision?.itemIds
    val conflict = revisionConflict || vectorConflict || crossConflict
    val occurrence = when {
        conflict -> null
        revisionAligned -> revision?.itemIds?.getOrNull(queueIndex)?.takeIf { it.isNotBlank() }
        itemVectorAligned -> itemIds.getOrNull(queueIndex)?.takeIf { it.isNotBlank() }
        else -> null
    }
    val accredited = !conflict && occurrence != null
    val queueVersion = when {
        conflict -> null
        revisionAligned -> revision?.version
        itemVectorAligned && sessionState.remoteQueueVersionKnown -> sessionState.remoteQueueVersion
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
    val revisionFingerprint = revision?.let { r ->
        listOf(
            r.bootId,
            r.queueId,
            r.version.toString(),
            r.itemIds.joinToString(","),
            r.trackIds.joinToString(","),
        ).joinToString(":")
    }.orEmpty()
    val bindingKey = listOf(
        "generation=${sessionState.remotePlaybackGeneration}",
        "queueDegraded=${sessionState.queueDegraded}",
        "queueId=${sessionState.remoteQueueId}",
        "boot=${sessionState.remoteServerBootId}",
        "versionKnown=${sessionState.remoteQueueVersionKnown}",
        "version=${sessionState.remoteQueueVersion}",
        "revision=$revisionFingerprint",
        "items=${itemIds.joinToString(",")}",
        "tracks=${queue.joinToString(",") { ui9TrackContentKey(it) }}",
        "index=$queueIndex",
        "content=${ui9TrackContentKey(track)}",
    ).joinToString("\u001f")
    return UI9RemoteQueueEvidence(
        queueAligned = queueAligned,
        conflict = conflict,
        occurrence = occurrence.takeIf { accredited },
        queueVersion = queueVersion,
        bootId = bootId,
        queueId = queueId,
        revisionKey = revisionKey,
        bindingKey = bindingKey,
        accredited = accredited,
    )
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
    val index = presentation.queueIndex
    val evidence = ui9RemoteQueueEvidence(sessionState, track, index, queueIntent)
    val key = listOf(
        baseOwner,
        "index=$index",
        "queueAligned=${evidence.queueAligned}",
        "queueId=${evidence.queueId}",
        "boot=${evidence.bootId}",
        "versionKnown=${evidence.queueVersion != null}",
        "version=${evidence.queueVersion?.toString().orEmpty()}",
        "generation=${sessionState.remotePlaybackGeneration}",
        "revision=${evidence.revisionKey}",
        "queueIntent=${queueIntent.orEmpty()}",
        "occurrence=${evidence.occurrence.orEmpty()}",
        "accredited=${evidence.accredited}",
        "conflict=${evidence.conflict}",
    ).joinToString("\u001f")
    return UI9TemporalEvidence(evidence.accredited, key, evidence.occurrence)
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
