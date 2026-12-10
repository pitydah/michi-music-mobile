package org.michimusic.mobile.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.EventClient
import org.michimusic.link.LinkClient
import org.michimusic.link.ConnectionManager
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.errors.LinkException

import org.michimusic.mobile.playback.RemoteCommandStatus

import kotlinx.coroutines.flow.combine

enum class RemoteSourceMode {
    LOCAL,
    REMOTE,
}

enum class RemoteConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    UNAUTHORIZED,
    FORBIDDEN,
    OFFLINE,
    ERROR,
    INCOMPATIBLE,
    ENDPOINT_MISSING,
    CONTRACT_PARTIAL,
}

data class RemoteUiState(
    val mode: RemoteSourceMode = RemoteSourceMode.LOCAL,
    val connState: RemoteConnectionState = RemoteConnectionState.DISCONNECTED,
    val playerState: PlaybackStateDto = PlaybackStateDto(),
    val queue: QueueDto = QueueDto(),
    val connected: Boolean = false,
    val sourceName: String = "Reproductor local",
    val error: String? = null,
    val pendingCommand: Boolean = false,
    val pendingCommandMessage: String? = null,
    val transportStamp: org.michimusic.mobile.playback.UI9RemoteTransportStamp? = null,
    val seekTarget: org.michimusic.mobile.playback.UI9SeekTarget? = null,
    val queueJumpStamp: org.michimusic.mobile.playback.UI9QueueJumpStamp? = null,
)

class RemoteViewModel(
    private val sessionManager: PlaybackSessionManager,
    private val connectionManager: ConnectionManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RemoteUiState())
    val uiState: StateFlow<RemoteUiState> = _uiState.asStateFlow()

    init {
        // Observe authoritative PlaybackSessionManager and ConnectionManager states reactively
        viewModelScope.launch {
            combine(
                sessionManager.sessionState,
                connectionManager.connectionStates,
            ) { sState, connStates ->
                val ep = sState.activeEndpoint
                if (ep.isLocal) {
                    RemoteUiState(
                        mode = RemoteSourceMode.LOCAL,
                        connState = RemoteConnectionState.DISCONNECTED,
                        connected = false,
                        sourceName = "Reproductor local",
                        pendingCommand = false,
                        pendingCommandMessage = null,
                    )
                } else {
                    // K47-04: Exhaustive mapping from SyncConnectionState; unmapped/absent must be DISCONNECTED and connected = false
                    val syncState = connStates[ep.id]
                    val connState = when (syncState) {
                        SyncConnectionState.CONNECTED -> RemoteConnectionState.CONNECTED
                        SyncConnectionState.CONNECTING,
                        SyncConnectionState.DISCOVERING,
                        SyncConnectionState.PAIRING,
                        SyncConnectionState.PAIRED -> RemoteConnectionState.CONNECTING
                        SyncConnectionState.PAIRING_REQUIRED,
                        SyncConnectionState.UNAUTHORIZED,
                        SyncConnectionState.AUTH_ERROR -> RemoteConnectionState.UNAUTHORIZED
                        SyncConnectionState.REVOKED -> RemoteConnectionState.FORBIDDEN
                        SyncConnectionState.OFFLINE -> RemoteConnectionState.OFFLINE
                        SyncConnectionState.ERROR -> RemoteConnectionState.ERROR
                        SyncConnectionState.DISCONNECTED, null -> RemoteConnectionState.DISCONNECTED
                    }
                    val isConnected = connState == RemoteConnectionState.CONNECTED
                    val record = sState.lastRemoteCommand?.takeIf {
                        it.endpointId == ep.id && it.epoch == sessionManager.currentSessionEpoch
                    }
                    val isPending = record?.status == RemoteCommandStatus.PENDING
                    val pendingMsg = if (isPending) "Orden pendiente; espera confirmación"
                        else sState.statusMessage ?: record?.takeUnless { it.status == RemoteCommandStatus.OBSOLETE }?.resultMessage

                    RemoteUiState(
                        mode = RemoteSourceMode.REMOTE,
                        connState = connState,
                        connected = isConnected,
                        sourceName = ep.name,
                        playerState = if (isConnected) PlaybackStateDto(
                            state = if (sState.isPlaying) "playing" else "paused",
                            positionMs = sState.position,
                            durationMs = sState.duration,
                            volume = sState.remoteVolume,
                            trackId = sState.currentTrack?.id ?: "",
                            title = sState.currentTrack?.title ?: "",
                            artist = sState.currentTrack?.artist ?: "",
                            album = sState.currentTrack?.album ?: "",
                            repeat = when (sState.repeatMode) { 1 -> "one"; 2 -> "all"; else -> "off" },
                            shuffle = sState.shuffleMode == 1,
                        ) else PlaybackStateDto(),
                        queue = if (isConnected) QueueDto(
                            tracks = sState.queue.map { t ->
                                org.michimusic.link.dto.QueueTrackDto(
                                    trackId = t.id,
                                    title = t.title,
                                    artist = t.artist,
                                    album = t.album,
                                    duration = t.duration,
                                    coverId = t.coverId ?: "",
                                )
                            },
                            currentIndex = sState.queueIndex,
                            queueId = sState.ui9QueueRevision?.queueId.orEmpty(),
                            ui9Revision = sState.ui9QueueRevision,
                            ui9CurrentItemId = sState.ui9QueueRevision?.itemIds?.getOrNull(sState.queueIndex),
                        ) else QueueDto(),
                        queueJumpStamp = if (isConnected && sState.isRemoteActive &&
                            ep.type != org.michimusic.mobile.playback.EndpointType.STREAM_RECEIVER && "AUDIO_OUTPUT" !in ep.capabilities) {
                            org.michimusic.mobile.playback.ui9QueueActionStamp(sessionManager.currentSessionEpoch,
                                ep.id, true, sState.queue, emptyList(), sState.ui9QueueRevision)
                                .takeIf { it.valid() }?.let { org.michimusic.mobile.playback.UI9QueueJumpStamp(it) }
                        } else null,
                        transportStamp = if (isConnected) {
                            val live = sessionManager.currentTransportPresentation()
                            org.michimusic.mobile.playback.ui9TransportTarget(sessionManager.currentSessionEpoch, live)
                                ?.takeIf { target -> target.endpointId == ep.id && target.index == sState.queueIndex &&
                                    sState.currentTrack?.let { org.michimusic.mobile.playback.ui9ActionIdentity(it) } == target.identity }
                                ?.let { org.michimusic.mobile.playback.UI9RemoteTransportStamp(it) }
                        } else null,
                        seekTarget = if (isConnected) sessionManager.currentSeekTarget()?.takeIf { target ->
                            target.endpointId == ep.id && target.durationMs == sState.duration && target.index == sState.queueIndex &&
                                sState.currentTrack?.let { org.michimusic.mobile.playback.ui9ActionIdentity(it).stableKey() } == target.trackKey
                        } else null,
                        error = when (connState) {
                            RemoteConnectionState.UNAUTHORIZED -> "Autenticación requerida con el host remoto"
                            RemoteConnectionState.FORBIDDEN -> "Acceso revocado por el host remoto"
                            RemoteConnectionState.OFFLINE -> "Host remoto fuera de línea"
                            RemoteConnectionState.ERROR -> "Error de comunicación con el host remoto"
                            else -> null
                        },
                        pendingCommand = isPending,
                        pendingCommandMessage = pendingMsg,
                    )
                }
            }.collect { newState ->
                _uiState.value = newState
            }
        }
    }

    fun connectIfNeeded() {
        // No-op: PlaybackSessionManager manages endpoint attachment and lifecycle
    }

    fun disconnect() {
        sessionManager.selectLocalEndpoint()
    }

    fun clearError() { _uiState.value = _uiState.value.copy(error = null) }

    fun retry() {
        val activeEndpoint = sessionManager.sessionState.value.activeEndpoint
        if (!activeEndpoint.isLocal) {
            connectionManager.connect(activeEndpoint.id)
        }
    }

    fun play() { sessionManager.playFromUserGesture() }
    fun pause() { sessionManager.pause() }
    fun togglePlayPause() { sessionManager.playPause() }
    fun next() { sessionManager.skipNext() }
    fun previous() { sessionManager.skipPrevious() }
    fun stop() { sessionManager.stop() }
    fun seek(positionMs: Long) { sessionManager.seekTo(positionMs) }
    internal fun transportIfCurrent(stamp: org.michimusic.mobile.playback.UI9RemoteTransportStamp?,
        action: org.michimusic.mobile.playback.UI9TransportAction, displayedPlaying: Boolean? = null) {
        sessionManager.dispatchTransportIfCurrent(stamp?.target, action, displayedPlaying)
    }
    internal fun seekIfCurrent(target: org.michimusic.mobile.playback.UI9SeekTarget?, seconds: Float) {
        target?.positionForSeconds(seconds)?.let { sessionManager.seekToIfCurrent(target, it) }
    }
    
    fun setVolume(volume: Int) {
        val activeEndpoint = sessionManager.sessionState.value.activeEndpoint
        if (!activeEndpoint.isLocal) {
            // Home-enrolled endpoints are reachable only through the session
            // manager's current lease, never a stale raw connection client.
            sessionManager.setRemoteVolume(volume.coerceIn(0, 100))
        }
    }

    fun mute() { setVolume(0) }
    fun unmute() { setVolume(70) }

    fun handoffToLocal(onResult: (Boolean, String) -> Unit) {
        sessionManager.handoffTo(org.michimusic.mobile.playback.PlaybackEndpoint.LocalPhone, onResult)
    }

    internal fun handoffToLocalWithReceipt(onReceipt: (org.michimusic.mobile.playback.UI9HandoffReceipt) -> Unit) {
        sessionManager.handoffWithReceipt(org.michimusic.mobile.playback.PlaybackEndpoint.LocalPhone, onReceipt)
    }
    internal fun handoffEpoch(): Long = sessionManager.currentSessionEpoch
    internal fun handoffReceiptCurrent(receipt: org.michimusic.mobile.playback.UI9HandoffReceipt): Boolean =
        sessionManager.ui9HandoffReceiptCurrent(receipt)
    internal fun handoffReceiptFeedback(receipt: org.michimusic.mobile.playback.UI9HandoffReceipt) =
        sessionManager.ui9HandoffFeedback(receipt)

    fun queueJump(index: Int, displayed: org.michimusic.mobile.playback.UI9QueueJumpStamp? = null) {
        if (displayed != null && displayed == _uiState.value.queueJumpStamp)
            sessionManager.skipToQueueIndexIfCurrent(index, displayed.evidence)
    }
}
