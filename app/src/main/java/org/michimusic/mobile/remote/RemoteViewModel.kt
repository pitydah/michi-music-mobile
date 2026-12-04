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
                    val isPending = sState.lastRemoteCommand?.status == RemoteCommandStatus.PENDING ||
                        sState.lastRemoteCommand?.status == RemoteCommandStatus.ACCEPTED
                    val pendingMsg = if (isPending) {
                        sState.lastRemoteCommand?.resultMessage ?: "Orden pendiente; espera confirmación"
                    } else null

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
                        ) else QueueDto(),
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

    fun play() { sessionManager.play() }
    fun pause() { sessionManager.pause() }
    fun togglePlayPause() { sessionManager.playPause() }
    fun next() { sessionManager.skipNext() }
    fun previous() { sessionManager.skipPrevious() }
    fun stop() { sessionManager.stop() }
    fun seek(positionMs: Long) { sessionManager.seekTo(positionMs) }
    
    /** Last non-zero volume actually observed, never a fabricated default. */
    private var lastAudibleVolume: Int? = null

    fun setVolume(volume: Int) {
        if (volume !in 0..100) return
        if (volume > 0) lastAudibleVolume = volume
        val activeEndpoint = sessionManager.sessionState.value.activeEndpoint
        if (!activeEndpoint.isLocal) {
            // Home-bound endpoints keep their client in the Home lease, not in
            // ConnectionManager. The session manager owns endpoint authority.
            sessionManager.setRemoteVolume(volume)
        }
    }

    fun mute() { setVolume(0) }

    fun unmute() {
        val target = lastAudibleVolume
            ?: sessionManager.sessionState.value.remoteVolume.takeIf { it in 1..100 }
            ?: return
        setVolume(target)
    }

    fun handoffToLocal(onResult: (Boolean, String) -> Unit) {
        sessionManager.handoffTo(org.michimusic.mobile.playback.PlaybackEndpoint.LocalPhone, onResult)
    }

    fun queueJump(index: Int) {
        sessionManager.skipToQueueIndex(index)
    }
}
