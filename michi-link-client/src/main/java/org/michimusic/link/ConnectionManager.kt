package org.michimusic.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.link.identity.MichiIdentityAuthority
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

open class ConnectionManager(
    private val registry: PairedDeviceRegistry,
    private val identityAuthority: MichiIdentityAuthority,
    coroutineContext: kotlin.coroutines.CoroutineContext = Dispatchers.IO,
    /**
     * Deterministic seam for rotation/recovery tests. Production leaves it null
     * and every transport is built from the current [PairedDevice.lastUrl].
     */
    private val clientFactory: ((PairedDevice, org.michimusic.link.identity.MichiIdentity) -> LinkClient)? = null,
) {

    private val _connectionStates = MutableStateFlow<Map<String, SyncConnectionState>>(emptyMap())
    val connectionStates: StateFlow<Map<String, SyncConnectionState>> = _connectionStates.asStateFlow()

    protected val clients = ConcurrentHashMap<String, LinkClient>()
    /** MIM05-08: app-owned Home session usability, never a link-layer token. */
    @Volatile private var sessionUsability: ((String) -> Boolean)? = null
    private val scope = CoroutineScope(coroutineContext)
    private val epochs = ConcurrentHashMap<String, AtomicLong>()
    private val connectionJobs = ConcurrentHashMap<String, Job>()
    private fun nextEpoch(id: String) = epochs.computeIfAbsent(id) { AtomicLong() }.incrementAndGet()
    private fun current(id: String, epoch: Long) = epochs[id]?.get() == epoch

    open fun getClient(deviceId: String): LinkClient? {
        return clients[deviceId]
    }

    fun setSessionUsabilityProvider(provider: ((String) -> Boolean)?) {
        sessionUsability = provider
    }

    fun connect(deviceId: String) {
        val epoch = nextEpoch(deviceId)
        connectionJobs.remove(deviceId)?.cancel()
        // KR-27: a historical snapshot cannot authorize a new connection.
        val device = registry.getAuthorizedDevice(deviceId) ?: return
        if (device.lastUrl.isEmpty()) {
            updateState(deviceId, SyncConnectionState.OFFLINE)
            return
        }

        updateState(deviceId, SyncConnectionState.CONNECTING)

        connectionJobs[deviceId] = scope.launch {
            // Resolving the identity opens the Keystore, so it happens here on the IO
            // scope instead of blocking the caller of connect() on the main thread.
            // Without a ready identity there is nothing to authenticate with.
            val identity = identityAuthority.await()
            if (identity == null) {
                updateState(deviceId, SyncConnectionState.UNAUTHORIZED)
                return@launch
            }
            if (!isActive || !current(deviceId, epoch)) return@launch

            val existing = clients[deviceId]
            val client = if (existing != null &&
                existing.baseUrl == LinkClientConfig.normalizeBaseUrl(device.lastUrl) &&
                existing.deviceToken == device.deviceToken &&
                existing.pairedClientDeviceId == device.pairedClientDeviceId) existing else {
                existing?.close()
                val fresh = clientFactory?.invoke(device, identity) ?: LinkClient(
                    baseUrl = device.lastUrl,
                    deviceToken = device.deviceToken,
                    sessionToken = device.deviceToken,
                    clientDeviceId = device.pairedClientDeviceId.ifEmpty { identity.michiId },
                    pairedClientDeviceId = device.pairedClientDeviceId,
                )
                fresh.also {
                    it.tokenRefreshSupported = device.tokenRefreshSupported
                    clients[deviceId] = it
                }
            }

            val result = client.getServerInfo()
            if (!isActive || !current(deviceId, epoch)) return@launch
            if (result.isSuccess) {
                val info = result.getOrNull()
                // Validate pinned identity on reconnect
                if (info != null) {
                    val pinnedMichiId = device.michiId
                    val pinnedServerId = device.serverId
                    val pinnedPublicKey = device.publicKey
                    val remoteMichiId = info.michiId.orEmpty()
                    val remoteServerId = info.effectiveServerId
                    val remotePublicKey = info.publicKey.orEmpty()

                    // If device was paired with canonical identity, omitting it on reconnect is a violation
                    if (pinnedMichiId.isNotEmpty() && remoteMichiId.isEmpty()) {
                        updateState(deviceId, SyncConnectionState.UNAUTHORIZED)
                        return@launch
                    }
                    if (pinnedMichiId.isNotEmpty() && pinnedMichiId != remoteMichiId) {
                        updateState(deviceId, SyncConnectionState.UNAUTHORIZED)
                        return@launch
                    }
                    if (pinnedServerId.isNotEmpty() && remoteServerId.isNotEmpty() && pinnedServerId != remoteServerId) {
                        updateState(deviceId, SyncConnectionState.UNAUTHORIZED)
                        return@launch
                    }
                    if (pinnedPublicKey.isNotEmpty() && remotePublicKey.isNotEmpty() && pinnedPublicKey != remotePublicKey) {
                        updateState(deviceId, SyncConnectionState.UNAUTHORIZED)
                        return@launch
                    }
                    if (remoteMichiId.isNotEmpty() && remotePublicKey.isNotEmpty()) {
                        if (!identity.verifyServerIdentity(remoteMichiId, remotePublicKey)) {
                            updateState(deviceId, SyncConnectionState.UNAUTHORIZED)
                            return@launch
                        }
                    }

                    // Update fresh metadata while preserving pinned tokens
                    val updated = device.copy(
                        michiId = if (device.michiId.isEmpty()) remoteMichiId else device.michiId,
                        serverId = if (device.serverId.isEmpty()) remoteServerId else device.serverId,
                        publicKey = if (device.publicKey.isEmpty()) remotePublicKey else device.publicKey,
                        identityScheme = info.identityScheme ?: device.identityScheme.ifEmpty { "ed25519-blake3-v1" },
                        // MIM-03: absent features preserves the historical cache;
                        // an explicit empty/false map is authoritative and clears it.
                        features = mergeServerFeatures(device.features, info),
                        roles = info.roles.ifEmpty { device.roles },
                    )
                    if (!isActive || !current(deviceId, epoch)) return@launch
                    registry.saveDevice(updated)
                }
                if (!isActive || !current(deviceId, epoch)) return@launch
                if (sessionUsability?.invoke(deviceId) == false) {
                    // A Home-anchored device without a verified lease is never
                    // reported as connected merely because /server/info answered.
                    updateState(deviceId, SyncConnectionState.AUTH_ERROR)
                    return@launch
                }
                updateState(deviceId, SyncConnectionState.CONNECTED)
            } else {
                val errorMsg = result.exceptionOrNull()?.message ?: ""
                val state = when {
                    errorMsg.contains("401") || errorMsg.contains("403") -> SyncConnectionState.UNAUTHORIZED
                    errorMsg.contains("Connect") || errorMsg.contains("Timeout") || errorMsg.contains("UnknownHost") -> SyncConnectionState.OFFLINE
                    else -> SyncConnectionState.ERROR
                }
                updateState(deviceId, state)
            }
        }
    }

    fun updateState(deviceId: String, state: SyncConnectionState) {
        _connectionStates.update { it + (deviceId to state) }
    }

    fun disconnect(deviceId: String) {
        nextEpoch(deviceId)
        connectionJobs.remove(deviceId)?.cancel()
        clients.remove(deviceId)?.close()
        updateState(deviceId, SyncConnectionState.DISCONNECTED)
    }

    fun disconnectDevice(deviceId: String) {
        disconnect(deviceId)
    }

    fun disconnectAll() {
        epochs.values.forEach { it.incrementAndGet() }
        connectionJobs.values.forEach { it.cancel() }
        connectionJobs.clear()
        clients.values.forEach { it.close() }
        clients.clear()
        _connectionStates.value = emptyMap()
    }
}


/** MIM-03: only a missing `features` field falls back to historical capabilities. */
internal fun mergeServerFeatures(
    historical: List<String>,
    info: org.michimusic.link.dto.ServerInfoDto,
): List<String> = info.verifiedFeatures ?: historical
