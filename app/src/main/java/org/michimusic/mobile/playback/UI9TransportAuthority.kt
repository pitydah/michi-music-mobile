package org.michimusic.mobile.playback

enum class UI9TransportAction { PLAY_PAUSE, NEXT, PREVIOUS, SHUFFLE, REPEAT }

internal data class UI9TransportTarget(
    val epoch: Long, val endpointId: String, val remote: Boolean,
    val identity: UI9ActionIdentity, val index: Int, val occurrence: String?,
    val fileEvidence: UI9ActionFileEvidence? = null,
    val remoteBinding: String? = null,
    val queueBinding: String? = null,
) {
    override fun toString(): String = "UI9TransportTarget(redacted)"
}

private fun ActivePlaybackPresentation.isRemoteHostRoute(): Boolean =
    isRemoteActive && !isStreamReceiver

internal fun ui9QueueTransportBinding(queue: List<org.michimusic.core.models.Track>): String? =
    if (queue.isEmpty()) null else queue.joinToString("\u001f") { ui9TrackContentKey(it) }

internal fun ui9TransportTarget(epoch: Long, presentation: ActivePlaybackPresentation): UI9TransportTarget? {
    val track = presentation.currentTrack ?: return null
    if (!presentation.canControlTransport || track.id.isBlank()) return null
    val remoteHost = presentation.isRemoteHostRoute()
    val occurrence = presentation.occurrenceId?.takeIf { it.isNotBlank() }
    // Local/Stream commands are verified against an exact engine occurrence.
    // A remote host may legitimately expose no local occurrence id; its owner
    // binding still pins the target to the live host queue/generation evidence.
    if (!remoteHost && occurrence == null) return null
    return UI9TransportTarget(
        epoch = epoch,
        endpointId = presentation.endpoint.id,
        remote = presentation.isRemoteActive,
        identity = ui9ActionIdentity(track),
        index = presentation.queueIndex,
        occurrence = occurrence,
        fileEvidence = ui9ActionFileEvidence(track),
        remoteBinding = if (remoteHost) presentation.remoteTransportBinding else null,
        queueBinding = ui9QueueTransportBinding(presentation.queue),
    )
}

/** Observation of an already admitted command: independent from new-command authorization. */
internal data class UI9TransportObservation(
    val epoch: Long, val endpointId: String, val remote: Boolean,
    val identity: UI9ActionIdentity, val index: Int, val occurrence: String?,
    val fileEvidence: UI9ActionFileEvidence?,
    val remoteBinding: String? = null,
    val queueBinding: String? = null,
) {
    override fun toString(): String = "UI9TransportObservation(redacted)"
}

internal fun ui9TransportObservation(epoch: Long, presentation: ActivePlaybackPresentation): UI9TransportObservation? {
    val track = presentation.currentTrack ?: return null
    if (track.id.isBlank()) return null
    val remoteHost = presentation.isRemoteHostRoute()
    val occurrence = presentation.occurrenceId?.takeIf { it.isNotBlank() }
    if (!remoteHost && occurrence == null) return null
    return UI9TransportObservation(epoch, presentation.endpoint.id, presentation.isRemoteActive,
        ui9ActionIdentity(track), presentation.queueIndex, occurrence, ui9ActionFileEvidence(track),
        remoteBinding = if (remoteHost) presentation.remoteTransportBinding else null,
        queueBinding = ui9QueueTransportBinding(presentation.queue))
}

internal fun UI9TransportTarget.matchesObservation(observation: UI9TransportObservation?): Boolean =
    observation != null && epoch == observation.epoch && endpointId == observation.endpointId &&
        remote == observation.remote && identity == observation.identity &&
        index == observation.index && occurrence == observation.occurrence &&
        fileEvidence == observation.fileEvidence && remoteBinding == observation.remoteBinding &&
        queueBinding == observation.queueBinding

internal fun ui9TransportAllowed(expected: UI9TransportTarget?, epoch: Long,
                                 live: ActivePlaybackPresentation, displayedPlaying: Boolean? = null): Boolean =
    expected != null && expected == ui9TransportTarget(epoch, live) &&
        (displayedPlaying == null || displayedPlaying == live.isPlaying)

/** Public view state wraps an internal target without exposing its file identity. */
class UI9RemoteTransportStamp internal constructor(internal val target: UI9TransportTarget) {
    override fun equals(other: Any?): Boolean = other is UI9RemoteTransportStamp && other.target == target
    override fun hashCode(): Int = target.hashCode()
    override fun toString(): String = "UI9RemoteTransportStamp(redacted)"
}

internal data class UI9TransportCapabilities(val canPlayPause: Boolean, val canNext: Boolean)

/**
 * Interactive availability derived from the accredited target and the real
 * execution routes. Never infer Next from queue length/index arithmetic:
 * shuffle/repeat/duplicate occurrences remain an engine decision.
 */
internal fun ui9TransportCapabilities(
    presentation: ActivePlaybackPresentation,
    target: UI9TransportTarget?,
): UI9TransportCapabilities {
    if (target == null) return UI9TransportCapabilities(false, false)
    val track = presentation.currentTrack ?: return UI9TransportCapabilities(false, false)
    val remoteHost = presentation.isRemoteHostRoute()
    val expectedOccurrence = presentation.occurrenceId?.takeIf { it.isNotBlank() }
    val routeMatches = target.remote == presentation.isRemoteActive &&
        target.endpointId == presentation.endpoint.id &&
        target.index == presentation.queueIndex &&
        target.occurrence == expectedOccurrence &&
        target.fileEvidence == ui9ActionFileEvidence(track) &&
        target.queueBinding == ui9QueueTransportBinding(presentation.queue)
    if (!routeMatches) return UI9TransportCapabilities(false, false)
    if (remoteHost) {
        if (target.remoteBinding != presentation.remoteTransportBinding) {
            return UI9TransportCapabilities(false, false)
        }
        return UI9TransportCapabilities(canPlayPause = true, canNext = true)
    }
    if (expectedOccurrence == null || target.remoteBinding != null) {
        return UI9TransportCapabilities(false, false)
    }
    // Stream receiver toggle has an explicit output path; skipRelativeVerified
    // only accepts local_phone output, so Next must not look enabled there.
    return UI9TransportCapabilities(canPlayPause = true, canNext = !presentation.isStreamReceiver)
}

/** Action-level authority revalidated at dispatch, including non-MPX actions. */
internal fun ui9TransportActionAuthorized(
    presentation: ActivePlaybackPresentation,
    target: UI9TransportTarget?,
    action: UI9TransportAction,
): Boolean {
    if (target == null) return false
    val remoteHost = presentation.isRemoteHostRoute()
    val capabilities = ui9TransportCapabilities(presentation, target)
    return when (action) {
        UI9TransportAction.PLAY_PAUSE -> capabilities.canPlayPause
        UI9TransportAction.NEXT -> capabilities.canNext
        UI9TransportAction.PREVIOUS -> when {
            remoteHost -> true
            presentation.isStreamReceiver -> false
            else -> capabilities.canPlayPause
        }
        UI9TransportAction.SHUFFLE, UI9TransportAction.REPEAT -> when {
            remoteHost -> true
            else -> capabilities.canPlayPause
        }
    }
}
