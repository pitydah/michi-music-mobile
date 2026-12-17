package org.michimusic.mobile.playback

import org.michimusic.core.models.Track
import org.michimusic.player.PlayerState
import org.michimusic.player.PlaybackStatus

data class ActivePlaybackPresentation(
    val currentTrack: Track?,
    val isPlaying: Boolean,
    val position: Long,
    val duration: Long,
    val queue: List<Track>,
    val queueIndex: Int,
    val repeatMode: Int,
    val shuffleMode: Int,
    val endpoint: PlaybackEndpoint,
    val isRemoteActive: Boolean,
    val isStreamReceiver: Boolean,
    val endpointDescription: String,
    val statusMessage: String? = null,
    val transportLoading: Boolean = false,
    val occurrenceId: String? = null,
    val transportAuthorityReady: Boolean = true,
    val transportNotice: String? = null,
    /** MPX-01 typed operational state; priority is visual only, never authorization. */
    val operationalState: UI9OperationalState = UI9OperationalState(),
    /** Opaque remote owner stamp; changes when host queue occurrence evidence changes. */
    val remoteTransportBinding: String? = null,
) {
    val hasActiveTrack: Boolean get() = currentTrack != null
    val canControlTransport: Boolean get() = hasActiveTrack && transportAuthorityReady &&
        !transportLoading && (!isRemoteActive || endpoint.isConnected)

    val progressFraction: Float
        get() = if (duration > 0) (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
}

/** The phone decoder owns local/receiver media; a remote host owns its own media.
 * Never fill individual null/zero/empty fields from a different snapshot. */
fun resolvePlaybackPresentation(
    sessionState: PlaybackSessionState,
    localState: PlayerState?,
    selectionPending: Boolean = false,
    sessionEpoch: Long? = null,
    queueIntent: String? = null,
    validateQueueIntent: Boolean = false,
): ActivePlaybackPresentation {
    val activeEp = sessionState.activeEndpoint
    val isStream = sessionState.isRemoteActive && !activeEp.isLocal &&
        (activeEp.type == EndpointType.STREAM_RECEIVER || activeEp.capabilities.contains("AUDIO_OUTPUT"))
    val remoteHost = sessionState.isRemoteActive && !isStream
    val commandPending = sessionState.isRemoteActive &&
        sessionState.lastRemoteCommand?.let { it.status == RemoteCommandStatus.PENDING && it.endpointId == activeEp.id } == true
    val remotePending = commandPending && sessionState.lastRemoteCommand?.action?.startsWith("ui9_transport_") != true
    val handoffPending = sessionState.handoffState == HandoffState.REMOTE_PREPARING ||
        sessionState.handoffState == HandoffState.REMOTE_READY
    if (remoteHost) {
        val authorityReady = !activeEp.isLocal &&
            (activeEp.type in setOf(EndpointType.SERVER, EndpointType.DESKTOP_PLAYER) ||
                activeEp.capabilities.contains("REMOTE_CONTROL"))
        val remoteEvidence = ui9RemoteQueueEvidence(
            sessionState, sessionState.currentTrack, sessionState.queueIndex, queueIntent,
        )
        return ActivePlaybackPresentation(
            currentTrack = sessionState.currentTrack,
            isPlaying = sessionState.isPlaying && sessionState.currentTrack != null,
            position = if (sessionState.currentTrack == null) 0L else sessionState.position,
            duration = if (sessionState.currentTrack == null) 0L else sessionState.duration,
            queue = sessionState.queue,
            queueIndex = sessionState.queueIndex,
            repeatMode = sessionState.repeatMode,
            shuffleMode = sessionState.shuffleMode,
            endpoint = activeEp,
            isRemoteActive = true,
            isStreamReceiver = false,
            endpointDescription = activeEp.name,
            statusMessage = sessionState.statusMessage ?: "Controlando ${activeEp.name}",
            transportNotice = ui9TransportNotice(false, handoffPending, false, commandPending, sessionState.statusMessage),
            transportLoading = remotePending || handoffPending,
            occurrenceId = remoteEvidence.occurrence,
            transportAuthorityReady = authorityReady,
            operationalState = ui9ResolveOperationalState(
                hasTrack = sessionState.currentTrack != null,
                activeEndpoint = activeEp,
                isRemoteActive = true,
                handoffPending = handoffPending,
                selectionPending = false,
                commandPending = commandPending,
                buffering = false,
                localError = false,
                transportAuthorityReady = authorityReady,
                localOutcome = null,
                lastRemoteCommand = sessionState.lastRemoteCommand,
                currentEpoch = sessionEpoch,
                targetAccredited = sessionState.currentTrack?.id?.isNotBlank() == true,
            ),
            remoteTransportBinding = remoteEvidence.bindingKey,
        )
    }
    // When an engine snapshot exists, even its empty queue, null track and 0:00
    // are authoritative. The mirror is a presentation-only fallback if absent.
    val track = if (localState != null) localState.currentTrack else sessionState.currentTrack
    val duration = if (localState != null) localState.duration else sessionState.duration
    val index = if (localState != null) localState.queueIndex else sessionState.queueIndex
    val entry = localState?.queueEntries?.getOrNull(index)
    val occurrence = entry?.takeIf {
        track != null && it.entryId.isNotBlank() &&
            ui9ActionFileEvidence(it.track) == ui9ActionFileEvidence(track)
    }?.entryId
    val buffering = localState?.playbackStatus == PlaybackStatus.Buffering || localState?.playbackStatus == PlaybackStatus.Preparing
    val loading = selectionPending || remotePending || handoffPending || buffering
    val localError = localState?.playbackStatus is PlaybackStatus.Error
    val authorityReady = localState != null && (isStream || activeEp.isLocal)
    val endpoint = if (isStream) activeEp else PlaybackEndpoint.LocalPhone
    return ActivePlaybackPresentation(
        currentTrack = track,
        isPlaying = track != null && (localState?.isPlaying ?: sessionState.isPlaying),
        position = if (track == null) 0L else localState?.position ?: sessionState.position,
        duration = if (track == null) 0L else duration.takeIf { it > 0L } ?: track.duration.coerceAtLeast(0L),
        queue = localState?.queue ?: sessionState.queue,
        queueIndex = index,
        repeatMode = localState?.repeatMode ?: sessionState.repeatMode,
        shuffleMode = localState?.let { if (it.shuffleMode) 1 else 0 } ?: sessionState.shuffleMode,
        endpoint = endpoint,
        isRemoteActive = isStream,
        isStreamReceiver = isStream,
        endpointDescription = if (isStream) activeEp.name else "Este teléfono",
        transportNotice = ui9TransportNotice(selectionPending, handoffPending, buffering, commandPending,
            (localState?.playbackStatus as? PlaybackStatus.Error)?.message ?: sessionState.statusMessage),
        statusMessage = sessionState.statusMessage ?: if (isStream)
            "Transmitiendo a ${activeEp.name} (altavoz local silenciado)" else null,
        transportLoading = loading,
        occurrenceId = occurrence,
        transportAuthorityReady = authorityReady,
        operationalState = ui9ResolveOperationalState(
            hasTrack = track != null,
            activeEndpoint = endpoint,
            isRemoteActive = isStream,
            handoffPending = handoffPending,
            selectionPending = selectionPending,
            commandPending = commandPending,
            buffering = buffering,
            localError = localError,
            transportAuthorityReady = authorityReady,
            localOutcome = sessionState.ui9LocalTransportOutcome,
            lastRemoteCommand = sessionState.lastRemoteCommand,
            currentEpoch = sessionEpoch,
            localTrackKey = ui9TrackContentKey(track),
            currentOccurrence = occurrence,
            currentQueueIntent = queueIntent,
            validateQueueIntent = validateQueueIntent,
            targetAccredited = track?.id?.isNotBlank() == true &&
                ui9TrackContentKey(track).isNotEmpty() && occurrence != null,
        ),
    )
}
