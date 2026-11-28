package org.michimusic.core.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceInfo(
    val alias: String,
    val device: String = "android",
    @SerialName("device_model") val deviceModel: String = "",
    val port: Int = 0,
    val version: String = "1.0",
)

@Serializable
data class SessionToken(
    val token: String,
    val createdAt: Long = 0L,
    @SerialName("device_alias") val deviceAlias: String = "",
    @SerialName("device_type") val deviceType: String = "",
    @SerialName("expires_in") val expiresIn: Long = 3600L,
)

@Serializable
data class RegisterRequest(
    val alias: String,
    val device: String = "android",
    @SerialName("device_model") val deviceModel: String = "",
    val port: Int = 0,
    @SerialName("client_device_id") val clientDeviceId: String = "",
)

@Serializable
data class RegisterResponse(
    @SerialName("session_token") val sessionToken: String,
    @SerialName("server_device_id") val serverDeviceId: String,
    @SerialName("client_device_id") val clientDeviceId: String,
    @SerialName("library_size") val librarySize: Int,
    val version: String = "1.0",
)

@Serializable
data class LibraryResponse(
    val tracks: List<TrackDto>,
    val total: Int,
    val artists: Int = 0,
    val albums: Int = 0,
)


data class UnifiedDevice(
    val id: String, // PairedDevice deviceId or DiscoveredPeer deviceId
    val name: String,
    val ip: String,
    val port: Int,
    val connectionState: SyncConnectionState,
    val isPaired: Boolean,
    val deviceType: String,
    val roles: List<String> = emptyList(),
    val features: List<String> = emptyList(),
    val isRevoked: Boolean = false,
    // Michi Link canonical identity verified from the trusted pairing registry.
    // Never infer it from id, IP, name or an unsigned discovery announce.
    val canonicalMichiId: String? = null,
    /** Raw discovery trust (`VERIFIED`, `SERVER_VERIFIED`, `PROVISIONAL`, mismatch). */
    val discoveryTrust: String = "",
    val discoverySources: List<String> = emptyList(),
    val endpoints: List<MichiEndpointHint> = emptyList(),
    val lastSeenMs: Long = 0L,
    val possessionProven: Boolean = false,
    val serverTlsReady: Boolean? = null,
    val serverTlsPort: Int? = null,
    val serverReady: Boolean? = null,
    val deploymentPlatform: String? = null,
    val discoveryStatus: MichiDiscoveryStatus? = null,
    /** MIM-03: availability/auth/capabilities are never inferred from each other. */
    val accessState: DeviceAccessState = DeviceAccessState(),
)

@Serializable
data class TrackDto(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val duration: Int = 0,
    val size: Long = 0,
    val format: String = "",
    val bitrate: Int = 0,
    @SerialName("sample_rate") val sampleRate: Int = 0,
    val channels: Int = 0,
    @SerialName("cover_id") val coverId: String = "",
    @SerialName("track_number") val trackNumber: Int = 0,
    val year: Int = 0,
    val genre: String = "",
)

@Serializable
data class SyncStateEntry(
    @SerialName("track_id") val trackId: String,
    @SerialName("play_count") val playCount: Int = 0,
    @SerialName("last_played") val lastPlayed: Long = 0L,
    val favorite: Boolean = false,
)

@Serializable
data class AnnounceMessage(
    val type: String = "announce",
    val alias: String = "",
    val device: String = "desktop",
    val port: Int = 53318,
    val version: String = "1.0",
    @SerialName("device_model") val deviceModel: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("auth_required") val authRequired: Boolean = true,
    // The signed Michi Link v1/v1-lite announce group is all-or-nothing.
    // Legacy `alias/device/version` is retained for unsigned compatibility.
    val name: String = "",
    val service: String = "",
    val roles: List<String> = emptyList(),
    @SerialName("api_version") val apiVersion: String = "",
    val host: String = "",
    val features: Map<String, Boolean> = emptyMap(),
    @SerialName("michi_id") val michiId: String = "",
    @SerialName("public_key") val publicKey: String = "",
    val signature: String = "",
    @SerialName("timestamp_ms") val timestampMs: Long? = null,
    val nonce: String = "",
    @SerialName("michi_home_id") val michiHomeId: String = "",
    @SerialName("membership_fingerprint") val membershipFingerprint: String = "",
)

@Serializable
data class DiscoveredPeer(
    val alias: String,
    val ip: String,
    val port: Int = 53318,
    @SerialName("device_type") val deviceType: String = "desktop",
    @SerialName("device_id") val deviceId: String = "",
    val version: String = "1.0",
    @SerialName("auth_required") val authRequired: Boolean = true,
    // VERIFIED means Ed25519 identity only; NEVER Home permission or pairing.
    val identityTrust: String = "UNTRUSTED",
    val michiId: String = "",
    val service: String = "",
    /** Advertised roles, only from a signed announce or a verified server/info. */
    val roles: List<String> = emptyList(),
    /** Advertised capability hints; never authorization. */
    @SerialName("advertised_features") val advertisedFeatures: Map<String, Boolean> = emptyMap(),
    @SerialName("michi_home_id") val michiHomeId: String = "",
    @SerialName("api_version") val apiVersion: String = "",
    /** `whisker`, `mdns`, or `manual`; convergence is by michi_id, never endpoint. */
    @SerialName("discovery_source") val discoverySource: String = "whisker",
    @SerialName("last_seen_ms") val lastSeenMs: Long = 0L,
    /** Advertised API port transport; Home/AirCat still require the pinned HTTPS URL. */
    val transport: String = "http",
    /** Identity domains are deliberately distinct and never aliased. */
    @SerialName("server_id") val serverId: String = "",
    @SerialName("server_boot_id") val serverBootId: String = "",
    @SerialName("verified_home_id") val verifiedHomeId: String = "",
    @SerialName("receiver_id") val receiverId: String = "",
    val endpoints: List<MichiEndpointHint> = emptyList(),
    /** R1.6 mDNS-only diagnostics; never transport authority. */
    @SerialName("tls_ready") val tlsReady: Boolean = false,
    @SerialName("tls_port") val tlsPort: Int? = null,
    @SerialName("capabilities_hint") val capabilitiesHint: List<String> = emptyList(),
    /** R1.6 server/info tri-state: null means the producer did not declare it. */
    /** R1.6 announced public key; an unsigned hint, never possession proof. */
    @SerialName("public_key_hint") val publicKeyHint: String = "",
    @SerialName("possession_proven") val possessionProven: Boolean = false,
    @SerialName("server_tls_ready") val serverTlsReady: Boolean? = null,
    @SerialName("server_tls_port") val serverTlsPort: Int? = null,
    @SerialName("server_ready") val serverReady: Boolean? = null,
    @SerialName("deployment_platform") val deploymentPlatform: String? = null,
    @SerialName("discovery_status") val discoveryStatus: MichiDiscoveryStatus? = null,
)

@Serializable
data class MichiEndpointHint(
    val host: String,
    val port: Int,
    val transport: String = "http",
    val source: String = "whisker",
    @SerialName("last_seen_ms") val lastSeenMs: Long = 0L,
)

enum class SyncConnectionState {
    DISCONNECTED,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    PAIRING_REQUIRED,
    PAIRING,
    PAIRED,
    AUTH_ERROR,
    REVOKED,
    UNAUTHORIZED,
    OFFLINE,
    ERROR,
}

@Serializable
data class ManifestTrack(
    @SerialName("track_id") val trackId: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val size: Long = 0,
    val format: String = "",
    val duration: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    @SerialName("cover_id") val coverId: String = "",
    val checksum: String = "",
    @SerialName("download_path") val downloadPath: String = "",
)

@Serializable
data class ManifestPlaylist(
    @SerialName("playlist_id") val playlistId: String,
    val name: String,
    @SerialName("track_ids") val trackIds: List<String> = emptyList(),
    @SerialName("updated_at") val updatedAt: Long = 0L,
)

@Serializable
data class SyncProfile(
    val audio: String = "original",
    val artwork: String = "embedded",
    val lyrics: Boolean = false,
    val replaygain: Boolean = true,
)

@Serializable
data class SyncManifest(
    val schema: String = "michi.sync.manifest",
    val version: Int = 1,
    @SerialName("manifest_id") val manifestId: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val mode: String = "",
    val profile: SyncProfile = SyncProfile(),
    val tracks: List<ManifestTrack> = emptyList(),
    val playlists: List<ManifestPlaylist> = emptyList(),
    val removed: List<String> = emptyList(),
    @SerialName("total_tracks") val totalTracks: Int = 0,
    @SerialName("total_size") val totalSize: Long = 0L,
)

@Serializable
data class FavoritesResponse(
    val tracks: List<String> = emptyList(),
)

@Serializable
data class HistoryEntry(
    @SerialName("track_id") val trackId: String,
    @SerialName("played_at") val playedAt: Long = 0L,
)

@Serializable
data class HistoryResponse(
    val entries: List<HistoryEntry> = emptyList(),
)

// --- Pairing flow models ---

@Serializable
data class PairStartRequest(
    val alias: String,
    @SerialName("device_model") val deviceModel: String,
    @SerialName("client_device_id") val clientDeviceId: String,
    val capabilities: List<String> = emptyList(),
)

@Serializable
data class PairStartResponse(
    @SerialName("pairing_id") val pairingId: String = "",
    @SerialName("auth_methods") val authMethods: List<String> = emptyList(),
    @SerialName("server_alias") val serverAlias: String = "",
    @SerialName("auth_required") val authRequired: Boolean = true,
    @SerialName("server_device_id") val serverDeviceId: String = "",
)

@Serializable
data class PairConfirmRequest(
    @SerialName("pairing_id") val pairingId: String,
    val username: String = "",
    val password: String = "",
    val pin: String = "",
    @SerialName("client_device_id") val clientDeviceId: String,
    val alias: String = "",
    @SerialName("device_model") val deviceModel: String = "",
    val port: Int = 0,
    @SerialName("client_version") val clientVersion: String = "",
)

@Serializable
data class PairConfirmResponse(
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_token") val deviceToken: String = "",
    @SerialName("session_token") val sessionToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
    val permissions: List<String> = emptyList(),
    @SerialName("server_device_id") val serverDeviceId: String = "",
    @SerialName("server_alias") val serverAlias: String = "",
)

@Serializable
data class DiscoveryInfo(
    val server: String = "",
    @SerialName("server_alias") val serverAlias: String = "",
    val version: String = "1.0",
    @SerialName("requires_pairing") val requiresPairing: Boolean = true,
    @SerialName("auth_methods") val authMethods: List<String> = emptyList(),
    @SerialName("server_device_id") val serverDeviceId: String = "",
)

@Serializable
data class SearchResponse(
    val results: List<TrackDto> = emptyList(),
    val query: String = "",
)

data class DownloadItem(
    val trackId: String,
    val title: String,
    val format: String,
    val checksum: String = "",
    val size: Long = 0L,
    val downloadPath: String = "",
    val remoteDeviceId: String = "",
    val destinationLibraryId: String = "",
    val transferKey: String = "",
    val planId: String = "",
    val representationId: String = "",
    // Local library identity and source API identity may legitimately differ.
    // Appended with a default for legacy callers and persisted local keys.
    val remoteTrackId: String = trackId,
    // Only AirCat managed transfers defer completed status until Room+checkpoint receipt.
    val requiresLibraryCommit: Boolean = false,
) {
    val effectiveTransferKey: String
        get() = transferKey.ifEmpty {
            TransferFileIdentity.buildTransferKey(
                remoteDeviceId = remoteDeviceId,
                destinationLibraryId = destinationLibraryId,
                trackId = trackId,
                planId = planId,
                representationId = representationId,
            )
        }
}

// --- Strongly-typed Identity Domain Wrappers ---

@JvmInline
value class LocalMichiId(val value: String) {
    init { require(value.isNotEmpty()) { "LocalMichiId no puede ser vacío" } }
}

@JvmInline
value class RemoteMichiId(val value: String) {
    init { require(value.isNotEmpty()) { "RemoteMichiId no puede ser vacío" } }
}

@JvmInline
value class RemoteServerId(val value: String) {
    init { require(value.isNotEmpty()) { "RemoteServerId no puede ser vacío" } }
}

@JvmInline
value class PairedClientDeviceId(val value: String) {
    init { require(value.isNotEmpty()) { "PairedClientDeviceId no puede ser vacío" } }
}

@JvmInline
value class AuthorizedEndpoint(val url: String) {
    init { require(url.startsWith("http://") || url.startsWith("https://")) { "AuthorizedEndpoint inválido: $url" } }
}

@JvmInline
value class SyncProfileId(val value: String)

// --- Persistent Transfer Checkpoint Domain Model ---

enum class TransferStatus {
    PENDING,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    COMMITTING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class PersistentCheckpoint(
    val transferKey: String, // composite stable key: "$remoteDeviceId:$destinationLibraryId:$trackId"
    val transferId: String,
    val remoteDeviceId: String,
    val sourceLibraryId: String,
    val destinationLibraryId: String,
    val trackId: String,
    val remoteTrackId: String,
    val tempFilePath: String,
    val finalFilePath: String,
    val expectedSize: Long,
    val receivedBytes: Long = 0L,
    val verifiedBytes: Long = 0L,
    val expectedSha256: String = "",
    val etag: String = "",
    val transferState: TransferStatus = TransferStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

interface TransferCheckpointRepository {
    suspend fun getCheckpoint(transferKey: String): PersistentCheckpoint?
    suspend fun getLatestCheckpointForTrack(trackId: String): PersistentCheckpoint? = null
    suspend fun getCheckpointsForDevice(remoteDeviceId: String): List<PersistentCheckpoint>
    suspend fun saveCheckpoint(checkpoint: PersistentCheckpoint)
    suspend fun updateProgress(transferKey: String, receivedBytes: Long, verifiedBytes: Long, state: TransferStatus)
    suspend fun deleteCheckpoint(transferKey: String)
    suspend fun clearCompletedCheckpoints(remoteDeviceId: String)
}
