package org.michimusic.mobile.playback

enum class UI9TransportAction { PLAY_PAUSE, NEXT, PREVIOUS, SHUFFLE, REPEAT }

internal data class UI9TransportTarget(
    val epoch: Long, val endpointId: String, val remote: Boolean,
    val identity: UI9ActionIdentity, val index: Int, val occurrence: String?,
    val fileEvidence: UI9ActionFileEvidence? = null,
) {
    override fun toString(): String = "UI9TransportTarget(redacted)"
}

internal fun ui9TransportTarget(epoch: Long, presentation: ActivePlaybackPresentation): UI9TransportTarget? {
    val track = presentation.currentTrack ?: return null
    if (!presentation.canControlTransport || track.id.isBlank()) return null
    return UI9TransportTarget(epoch, presentation.endpoint.id, presentation.isRemoteActive,
        ui9ActionIdentity(track), presentation.queueIndex, presentation.occurrenceId, ui9ActionFileEvidence(track))
}

/** Observation of an already admitted command: independent from new-command authorization. */
internal data class UI9TransportObservation(
    val epoch: Long, val endpointId: String, val remote: Boolean,
    val identity: UI9ActionIdentity, val index: Int, val occurrence: String?,
    val fileEvidence: UI9ActionFileEvidence?,
) {
    override fun toString(): String = "UI9TransportObservation(redacted)"
}

internal fun ui9TransportObservation(epoch: Long, presentation: ActivePlaybackPresentation): UI9TransportObservation? {
    val track = presentation.currentTrack ?: return null
    if (track.id.isBlank()) return null
    return UI9TransportObservation(epoch, presentation.endpoint.id, presentation.isRemoteActive,
        ui9ActionIdentity(track), presentation.queueIndex, presentation.occurrenceId, ui9ActionFileEvidence(track))
}

internal fun UI9TransportTarget.matchesObservation(observation: UI9TransportObservation?): Boolean =
    observation != null && epoch == observation.epoch && endpointId == observation.endpointId &&
        remote == observation.remote && identity == observation.identity &&
        index == observation.index && occurrence == observation.occurrence &&
        fileEvidence == observation.fileEvidence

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
    // Stream receiver toggle has an explicit output path; skipRelativeVerified
    // only accepts local_phone output, so Next must not look enabled there.
    return UI9TransportCapabilities(canPlayPause = true, canNext = !presentation.isStreamReceiver)
}
