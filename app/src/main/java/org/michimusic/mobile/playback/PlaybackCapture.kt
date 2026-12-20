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
    /** Seek target built from the same owner snapshot, never from a second read. */
    val seekTarget: UI9SeekTarget? = null,
    /** Local decoder queue entry id resolved from the exact same owner snapshot. */
    val signalQueueEntryId: String? = null,
) {
    override fun toString(): String = "UI9PlaybackCapture(redacted)"
}

internal data class UI9TemporalEvidence(
    val accredited: Boolean,
    val identityKey: String,
    val occurrence: String?,
)

private const val MPX_CAPTURE_TIME_UNSET = -9223372036854775807L

internal fun ui9DurationValid(durationMs: Long?): Boolean =
    durationMs != null && durationMs > 0L && durationMs != MPX_CAPTURE_TIME_UNSET &&
        durationMs != Long.MAX_VALUE

internal fun ui9MpxTemporalFractionValid(positionMs: Long?, durationMs: Long?): Boolean =
    ui9AccreditedTemporalPair(positionMs, durationMs) != null

/** Validates both Long values before any Float conversion or slider geometry. */
internal fun ui9AccreditedTemporalPair(positionMs: Long?, durationMs: Long?): Pair<Long, Long>? {
    if (positionMs == null || durationMs == null) return null
    if (!ui9DurationValid(durationMs)) return null
    if (positionMs < 0L || positionMs == MPX_CAPTURE_TIME_UNSET || positionMs == Long.MAX_VALUE) return null
    return positionMs to durationMs
}

/** Null means unknown; a valid sample above duration is clamped only to the visible end. */
internal fun ui9TemporalFraction(positionMs: Long?, durationMs: Long?): Float? {
    val (safePosition, safeDuration) = ui9AccreditedTemporalPair(positionMs, durationMs) ?: return null
    val fraction = safePosition.toDouble() / safeDuration.toDouble()
    if (!fraction.isFinite()) return null
    return fraction.coerceIn(0.0, 1.0).toFloat()
}

/** Honest Now Playing / seeker projection: unknown and stale are distinct from zero. */
internal data class UI9TemporalReading(
    val positionMs: Long?,
    val durationMs: Long?,
    val fraction: Float?,
    val positionKnown: Boolean,
    val durationKnown: Boolean,
    val stale: Boolean,
)

/**
 * Resolves a display reading from one coherent capture. When the authority is
 * stale, only a previously accredited sample of the exact same identity may be
 * frozen; a new identity never inherits it. No interpolation is performed.
 */
internal fun ui9TemporalReading(
    capture: UI9PlaybackCapture,
    lastAccredited: Pair<String, Pair<Long, Long>>? = null,
): UI9TemporalReading {
    val durationKnown = capture.coherent && ui9DurationValid(capture.durationMs)
    val fresh = if (capture.coherent && capture.temporalValid) {
        ui9AccreditedTemporalPair(capture.positionMs, capture.durationMs)
    } else null
    val frozen = if (capture.coherent && capture.stale && lastAccredited?.first == capture.identityKey) {
        ui9AccreditedTemporalPair(lastAccredited.second.first, lastAccredited.second.second)
    } else null
    val effective = when {
        capture.stale -> frozen
        else -> fresh
    }
    val positionKnown = effective != null
    val visibleDuration = effective?.second ?: capture.durationMs?.takeIf { durationKnown }
    val visiblePosition = effective?.first?.coerceIn(0L, effective.second)
    return UI9TemporalReading(
        positionMs = visiblePosition,
        durationMs = visibleDuration,
        fraction = effective?.let { ui9TemporalFraction(it.first, it.second) },
        positionKnown = positionKnown,
        durationKnown = durationKnown,
        stale = capture.stale,
    )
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
    seekTarget: UI9SeekTarget? = null,
    signalQueueEntryId: String? = null,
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
        seekTarget = seekTarget,
        signalQueueEntryId = signalQueueEntryId,
    )
}
