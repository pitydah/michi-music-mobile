package org.michimusic.mobile.playback

import org.michimusic.core.models.PlaybackTarget
import org.michimusic.core.models.ReceiverDevice
import org.michimusic.core.models.RoomDevice
import org.michimusic.core.models.Track
import org.michimusic.link.rtp.RtpMetrics

enum class EndpointType {
    LOCAL_PHONE,
    DESKTOP_PLAYER,
    SERVER,
    STREAM_RECEIVER,
    ROOM,
    UNKNOWN,
}

enum class StreamErrorReason {
    FORMAT_UNSUPPORTED,
    RECEIVER_NEGOTIATION_FAILED,
    RTP_START_FAILED,
    RTP_BUFFER_OVERFLOW,
    RTP_STREAM_DEGRADED,
    SESSION_EXPIRED,
    NETWORK_LOST,
}

enum class HandoffState {
    IDLE,
    LOCAL_PLAYING,
    REMOTE_PREPARING,
    REMOTE_READY,
    REMOTE_PLAYING_CONFIRMED,
    LOCAL_STOP,
    REMOTE_PLAYING,
    FAILED,
}

enum class PlaybackTransitionIntent {
    USER_HANDOFF_TO_PHONE,
    USER_SWITCH_OUTPUT,
    USER_STOP,
    RTP_FAILURE,
    NETWORK_LOST,
    SESSION_REVOKED,
    FORMAT_FAILURE,
}

data class PlaybackEndpoint(
    val id: String,
    val name: String,
    val type: EndpointType,
    val isLocal: Boolean = false,
    val isConnected: Boolean = false,
    val capabilities: Set<String> = emptySet(),
) {
    companion object {
        val LocalPhone = PlaybackEndpoint(
            id = "local_phone",
            name = "Este teléfono",
            type = EndpointType.LOCAL_PHONE,
            isLocal = true,
            isConnected = true,
            capabilities = setOf("PLAYBACK", "LOCAL_OUTPUT"),
        )
    }
}

data class PlaybackSessionState(
    val activeEndpoint: PlaybackEndpoint = PlaybackEndpoint.LocalPhone,
    val activeTarget: PlaybackTarget = PlaybackTarget.LocalPhone,
    val availableEndpoints: List<PlaybackEndpoint> = listOf(PlaybackEndpoint.LocalPhone),
    val receivers: List<ReceiverDevice> = emptyList(),
    val rooms: List<RoomDevice> = emptyList(),
    val handoffState: HandoffState = HandoffState.IDLE,
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val position: Long = 0L,
    val duration: Long = 0L,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    /** Mega Wave: queue-item instance ids, parallel to [queue]. Empty when unknown. */
    val queueItemIds: List<String> = emptyList(),
    /** Mega Wave: monotonic producer queue version used for stale-update fencing. */
    val remoteQueueVersion: Long = 0L,
    /** Mega Wave: version 0 is a real producer value; absence is a separate fact. */
    val remoteQueueVersionKnown: Boolean = false,
    /** Mega Wave: optimistic precondition identities, never inferred from URL. */
    val remoteQueueId: String = "",
    val remoteServerBootId: String = "",
    val remoteMuted: Boolean = false,
    val remotePreviousVolume: Int? = null,
    val queueDegraded: Boolean = false,
    val queueDegradedReason: String? = null,
    /** Mega Wave: server playback generation; never used to infer a local track. */
    val remotePlaybackGeneration: Long = 0L,
    val remoteLifecycle: String = "",
    val repeatMode: Int = 0, // 0 = off, 1 = all, 2 = one
    val shuffleMode: Int = 0, // 0 = off, 1 = all
    val isRemoteActive: Boolean = false,
    val remoteVolume: Int = 50,
    val statusMessage: String? = null,
    val lastSessionError: StreamErrorReason? = null,
    val lastTransitionIntent: PlaybackTransitionIntent? = null,
    val rtpMetrics: RtpMetrics? = null,
    val lastRemoteCommand: RemoteCommandRecord? = null,
    val ui9QueueRevision: org.michimusic.link.dto.UI9QueueRevision? = null,
    /** MPX-01: correlated result of the last admitted local command, cleared by the owner. */
    val ui9LocalTransportOutcome: UI9LocalTransportOutcome? = null,
)
