package org.michimusic.mobile.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.LinkClient
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.errors.LinkException
import org.michimusic.player.AudioController
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** Endpoint-scoped status, never inferred from the active phone queue. */
data class RemoteEndpointPreview(
    val endpointId: String,
    val title: String?,
    val state: String,
    val fetchedAtMs: Long,
)

class PlaybackSessionManager(
    private val audioController: AudioController? = null,
    private val connectionManager: ConnectionManager,
    private val linkDiscovery: LinkDiscovery,
    private val registry: PairedDeviceRegistry,
    // Master Bunker 02 DI compatibility; modern Home authority is integrated in
    // the subsequent PSM convergence block.
    private val homeTrust: org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider? = null,
    private val homeSession: org.michimusic.mobile.devices.home.HomeSessionAuthority? = null,
    private val homeEndpointRebinder: org.michimusic.mobile.devices.aircat.HomeEndpointRebinder? = null,
    private val endpointIdentityProver:
        (suspend (org.michimusic.mobile.devices.aircat.AirCatHomeAnchor, String) -> Result<Unit>)? = null,
    endpointRebindClock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rtpAndroidContext: android.content.Context? = null,
) {
    private val _sessionState = MutableStateFlow(PlaybackSessionState())
    val sessionState: StateFlow<PlaybackSessionState> = _sessionState.asStateFlow()

    /**
     * Last snapshot of paired devices handed over by the registry flow.
     *
     * Kept here so [updateAvailableEndpoints] stays a pure in-memory computation: it is
     * reached from three collectors on the main dispatcher, and reading the encrypted
     * preferences file there is exactly what StrictMode flagged at every cold start.
     */
    @Volatile
    private var pairedDevicesSnapshot: List<PairedDevice> = emptyList()

    /** Endless observation job; owned explicitly so tests do not inherit it. */
    private var deviceObservation: Job? = null

    private val _controlPreviews = MutableStateFlow<Map<String, RemoteEndpointPreview>>(emptyMap())
    val controlPreviews: StateFlow<Map<String, RemoteEndpointPreview>> = _controlPreviews.asStateFlow()
    private val controlPreviewEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    // Home authority: a Home-enrolled source is reached only through a verified
    // lease; discovery candidates may re-pin the origin after an identity proof.
    private val endpointRebindPolicy = HomeEndpointRebindPolicy(nowMs = endpointRebindClock)
    private val endpointRebindGate = Mutex()
    private var homeRenewalJob: Job? = null
    @Volatile private var boundRemoteDeviceId: String? = null
    @Volatile private var boundHomeGeneration: Long = 0L
    private val remoteSnapshotBarrier = java.util.concurrent.atomic.AtomicLong(0L)
    private data class LegacySeekRequest(
        val endpointId: String,
        val epoch: Long,
        val client: LinkClient,
        val trackId: String?,
        val occurrenceId: String?,
        val sequence: Long,
        val positionMs: Long,
    )

    @Volatile private var pendingLegacySeek: LegacySeekRequest? = null
    private var legacySeekJob: Job? = null
    private val legacySeekLock = Any()
    private val legacySeekSequence = java.util.concurrent.atomic.AtomicLong(0L)

    /** Explicit refresh on opening Michi Control. Bounded, not repeated by recomposition. */
    fun refreshControlPreviews() {
        val epoch = controlPreviewEpoch.incrementAndGet()
        _controlPreviews.value = emptyMap()
        _sessionState.value.availableEndpoints.asSequence()
            .filter { !it.isLocal && it.isConnected &&
                it.type != EndpointType.STREAM_RECEIVER &&
                "AUDIO_OUTPUT" !in it.capabilities && "REMOTE_CONTROL" in it.capabilities }
            .distinctBy { it.id }.take(8).forEach { endpoint ->
                val client = currentClient(endpoint.id) ?: return@forEach
                scope.launch(ioDispatcher) {
                    val state = runCatching { client.getPlaybackState() }.getOrNull()?.getOrNull()
                    withContext(Dispatchers.Main) {
                        if (epoch != controlPreviewEpoch.get() || currentClient(endpoint.id) !== client) return@withContext
                        if (_sessionState.value.availableEndpoints.none {
                            it.id == endpoint.id && it.isConnected }) return@withContext
                        val preview = RemoteEndpointPreview(
                            endpointId = endpoint.id,
                            title = state?.effectiveTitle?.takeIf { it.isNotBlank() },
                            state = state?.effectiveState ?: "unavailable",
                            fetchedAtMs = if (state != null) System.currentTimeMillis() else 0L,
                        )
                        _controlPreviews.value = _controlPreviews.value + (endpoint.id to preview)
                    }
                }
            }
    }

    private val _pendingQueueConfirmation = MutableStateFlow<RemoteQueuePreflightDecision.ConfirmationRequired?>(null)
    val pendingQueueConfirmation: StateFlow<RemoteQueuePreflightDecision.ConfirmationRequired?> = _pendingQueueConfirmation.asStateFlow()

    // K50-02: Authoritative ticket registry and single-use policy managed by session manager
    private val _issuedTickets = java.util.concurrent.ConcurrentHashMap<String, RemoteQueueAuthorizationTicket>()

    @androidx.annotation.VisibleForTesting
    internal fun registerTicketForTesting(ticket: RemoteQueueAuthorizationTicket) {
        val client = currentClient(ticket.endpointId) ?: return
        ui9ConfirmationBinding.issue(ticket, client)
        _issuedTickets[ticket.ticketId] = ticket
    }

    private val _sessionEpoch = java.util.concurrent.atomic.AtomicLong(1L)
    val currentSessionEpoch: Long get() = _sessionEpoch.get()

    private val ui9HandoffReceipts = UI9HandoffReceiptAuthority()
    private val hostTransportLane = UI9HostTransportLane(scope)
    private val receiverTransportMutex = kotlinx.coroutines.sync.Mutex()
    private var receiverRenegotiation: UI9ReceiverSessionOwner? = null
    private var receiverControlGeneration = 0L
    private val receiverIntents = UI9ReceiverIntentLedger()
    private var localModeSequence = 0L
    internal val ui9FeedbackAuthority = UI9FeedbackAuthority()
    private val _ui9SpecializedFeedback = kotlinx.coroutines.flow.MutableSharedFlow<UI9SpecializedFeedbackEvent>(extraBufferCapacity = 8)
    internal val ui9SpecializedFeedback: kotlinx.coroutines.flow.SharedFlow<UI9SpecializedFeedbackEvent> = _ui9SpecializedFeedback
    private var queueEditSequence = 0L
    private val ui9QueueEditNotices = UI9NoticeLease()
    private var ui9QueueEditNoticeJob: Job? = null
    private val _ui9SelectionFeedback = kotlinx.coroutines.flow.MutableSharedFlow<UI9SelectionFeedbackEvent>(extraBufferCapacity = 8)
    internal val ui9SelectionFeedback: kotlinx.coroutines.flow.SharedFlow<UI9SelectionFeedbackEvent> = _ui9SelectionFeedback
    private val _ui9LocalModeFeedback = kotlinx.coroutines.flow.MutableSharedFlow<UI9LocalModeFeedbackEvent>(extraBufferCapacity = 8)
    internal val ui9LocalModeFeedback: kotlinx.coroutines.flow.SharedFlow<UI9LocalModeFeedbackEvent> = _ui9LocalModeFeedback
    private val _ui9VisualNotice = kotlinx.coroutines.flow.MutableSharedFlow<UI9VisualNoticeEvent>(extraBufferCapacity = 8)
    internal val ui9VisualNotice: kotlinx.coroutines.flow.SharedFlow<UI9VisualNoticeEvent> = _ui9VisualNotice
    private val _presentationInvalidation = MutableStateFlow(0L)
    internal val presentationInvalidation: StateFlow<Long> = _presentationInvalidation
    private data class PendingLocalObservation(
        val expected: UI9TransportTarget,
        val operation: UI9TransportAction,
        val sequence: Long,
        val queueIntent: String?,
        val origin: UI9TransportOrigin,
        val expectedPlayWhenReady: Boolean? = null,
        val destinationOccurrence: String? = null,
    )
    private var pendingLocalObservation: PendingLocalObservation? = null
    private val hostTransportFence = java.util.concurrent.atomic.AtomicLong()
    private val remoteObservationGeneration = java.util.concurrent.atomic.AtomicLong()
    private var ui9RemoteCommandGeneration = 0L
    private val ui9RemoteSyncBinding = UI9RemoteSyncBinding()

    private fun ui9RemoteCommandAdmitted() {
        ui9RemoteCommandGeneration++
        remoteObservationGeneration.incrementAndGet()
    }
    private val ui9ConfirmationBinding = UI9ConfirmationBinding<RemoteQueueAuthorizationTicket>()
    private val _ui9Feedback = kotlinx.coroutines.flow.MutableSharedFlow<UI9RemoteFeedbackEvent>(extraBufferCapacity = 8)
    internal val ui9Feedback: kotlinx.coroutines.flow.SharedFlow<UI9RemoteFeedbackEvent> = _ui9Feedback

    /**
     * Keep only the latest waiting seek after the coalescing window. A stamped
     * release may be rejected when its playback authority has changed.
     */
    private data class RemoteSeekRequest(
        val endpointId: String,
        val epoch: Long,
        val positionMs: Long,
        val target: UI9SeekTarget,
        val queueIntent: String?,
        val sequence: Long,
        val client: LinkClient,
        val expectedQueue: List<String>,
        val ticket: UI9FeedbackTicket?,
        val record: RemoteCommandRecord,
    )
    private var pendingRemoteSeek: RemoteSeekRequest? = null

    private val remoteSeekRequests = Channel<RemoteSeekRequest>(Channel.CONFLATED)

    private companion object {
        const val REMOTE_SEEK_COALESCE_MS = 120L

        /**
         * An awaited sensitive-recovery terminal must never leave an indefinite
         * "pendiente" message. The bound is generous on purpose: a recovery that
         * legitimately takes longer is reported as unverifiable rather than being
         * turned into a false claim, and a lost registry entry or a recreated
         * service still resolves immediately as UNKNOWN.
         */
        const val HANDOFF_RECOVERY_TERMINAL_TIMEOUT_MS = 60_000L
    }

    fun nextSessionEpoch(): Long {
        val epoch = _sessionEpoch.incrementAndGet()
        _issuedTickets.clear()
        ui9ConfirmationBinding.clear()
        receiverRenegotiation = null
        receiverControlGeneration++
        ui9RetireLocalQueueNotice()
        ui9FeedbackAuthority.retire()
        pendingRemoteSeek = null
        val live = _sessionState.value
        val old = live.lastRemoteCommand
        pendingLocalObservation = null
        _sessionState.value = live.copy(lastRemoteCommand = old?.copy(
            status = RemoteCommandStatus.OBSOLETE, resultMessage = null), statusMessage = null,
            ui9QueueRevision = null, ui9LocalTransportOutcome = null)
        _presentationInvalidation.value = _presentationInvalidation.value + 1L
        return epoch
    }

    private val _activeQueuePlaybackOp = java.util.concurrent.atomic.AtomicReference<String?>(null)
    @Volatile private var deferredPlaylistCaller: Pair<String, Job>? = null

    private fun isQueuePlaybackCurrent(opId: String, opEpoch: Long, targetEndpointId: String): Boolean {
        return _activeQueuePlaybackOp.get() == opId &&
            _sessionEpoch.get() == opEpoch &&
            _sessionState.value.activeEndpoint.id == targetEndpointId &&
            deferredPlaylistCaller?.let { it.first != opId || it.second.isActive } != false
    }

    private var eventClient: org.michimusic.link.EventClient? = null
    private var eventJob: Job? = null
    private var remotePollingJob: Job? = null
    private var receiverHeartbeatJob: Job? = null
    private var currentReceiverSequence = 1L
    private val rtpAudioSender = org.michimusic.link.rtp.RtpAudioSender()
    /** Bound only after a successful sender start; never derived from packet counters. */
    @Volatile internal var activeRtpSenderGeneration: Long = 0L
        private set
    internal val activeReceiverRtpSsrc: Long? get() = activeReceiverEffective?.ssrc
    @Volatile internal var activeReceiverSessionId: String? = null
    internal var activeReceiverSessionToken: String? = null
    @Volatile internal var activeReceiverEffective: org.michimusic.link.dto.ReceiverSessionEffectiveDto? = null
    private var isRemoteSelected = false
    private var formatObserverJob: Job? = null
    /** Android WifiLock is scoped to the ONE active ReceiverLite sender/session. */
    private val rtpWifiLease = Wave2AndroidRtpWifiLease(rtpAndroidContext)
    private var rtpWifiMonitorJob: Job? = null
    private val rtpWifiLeaseRevision = java.util.concurrent.atomic.AtomicLong(0L)

    init {
        scope.launch {
            sessionState.collect { state ->
                org.michimusic.player.PlayerDependencies.publishOutputAuthority(
                    state.activeEndpoint.id, state.activeEndpoint.isLocal && !state.isRemoteActive
                )
            }
        }
        scope.launch {
            for (first in remoteSeekRequests) {
                delay(REMOTE_SEEK_COALESCE_MS)
                // The first element was removed before the window; prefer a newer release.
                val request = remoteSeekRequests.tryReceive().getOrNull() ?: first
                if (!ui9SeekOwnerCurrent(request)) {
                    ui9RetireRemoteSeek(request, "Desplazamiento sustituido; orden no confirmada")
                    continue
                }
                if (!hostTransportLane.submit { executeRemoteSeek(request) })
                    ui9RetireRemoteSeek(request, "Cola de controles ocupada; desplazamiento no enviado")
            }
        }
        // Observe local AudioController state
        scope.launch {
            audioController?.state?.collect { localState ->
                if (!isRemoteSelected) {
                    _sessionState.value = _sessionState.value.copy(
                        activeEndpoint = PlaybackEndpoint.LocalPhone,
                        currentTrack = localState.currentTrack,
                        isPlaying = localState.isPlaying,
                        position = localState.position,
                        duration = localState.duration,
                        queue = localState.queue,
                        queueIndex = localState.queueIndex,
                        repeatMode = localState.repeatMode,
                        shuffleMode = if (localState.shuffleMode) 1 else 0,
                        isRemoteActive = false,
                    )
                }
                if (pendingLocalObservation != null) ui9ReconcilePendingLocalOutcome()
                ui9RetireStaleLocalOutcome()
            }
        }

        // Observe available peers from ConnectionManager/Registry (active endpoints)
        scope.launch {
            connectionManager.connectionStates.collect { states ->
                updateAvailableEndpoints()
                val activeEndpoint = _sessionState.value.activeEndpoint
                if (!activeEndpoint.isLocal && states[activeEndpoint.id] != SyncConnectionState.CONNECTED) {
                    stopRemoteSync()
                    if (isRemoteSelected) {
                        if (activeEndpoint.type == EndpointType.STREAM_RECEIVER ||
                            "AUDIO_OUTPUT" in activeEndpoint.capabilities) {
                            selectLocalEndpoint() // terminates receiver RTP safely
                        } else {
                            attachLocalControl() // controller-only fallback: do not pause local audio
                        }
                    }
                } else if (!activeEndpoint.isLocal) {
                    val peer = linkDiscovery.peers.value.values.find { it.deviceId == activeEndpoint.id }
                    if (peer != null) startRemoteSync(peer, activeEndpoint.id)
                }
            }
        }

        // Observe discovered peers in LinkDiscovery
        scope.launch {
            linkDiscovery.peers.collect {
                updateAvailableEndpoints()
            }
        }

    }

    /**
     * Starts tracking paired devices. The registry does no work on its own, so collecting
     * is what triggers its single disk read; every later emission comes from a write or
     * from the preference listener, so a revoked device never survives in the endpoint
     * list. This is explicit instead of happening in `init` because the collection is
     * endless: a manager created by a test would otherwise keep dispatching into the test
     * dispatcher after the test ended.
     */
    fun startDeviceObservation() {
        if (deviceObservation?.isActive == true) return
        deviceObservation = scope.launch {
            try {
                registry.observeDevices()
                    .flowOn(ioDispatcher)
                    .collect { snapshot ->
                        pairedDevicesSnapshot = snapshot
                        updateAvailableEndpoints()
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A registry whose storage is unavailable must not take the session
                // manager down with it: the endpoint list just stays peer-only.
            }
        }
    }

    /** Stops tracking paired devices. Safe to call when observation was never started. */
    fun stopDeviceObservation() {
        deviceObservation?.cancel()
        deviceObservation = null
    }

    private fun updateAvailableEndpoints() {
        val discoveredPeers = linkDiscovery.peers.value.values
        // Snapshot only: EncryptedSharedPreferences must never be read from the main
        // thread (StrictMode flagged it at every cold start). Until the first emission
        // lands the list is empty, which can only hide an endpoint, never authorize one.
        val pairedDevices = pairedDevicesSnapshot

        val discoveredEndpoints = discoveredPeers.map { peer ->
            val isConnected = connectionManager.connectionStates.value[peer.deviceId] == SyncConnectionState.CONNECTED
            mapPeerToEndpoint(peer, isConnected = isConnected)
        }
        val endpoints = mutableListOf(PlaybackEndpoint.LocalPhone)
        endpoints.addAll(discoveredEndpoints)
        
        // Add paired devices that might not be discovered via UDP right now
        pairedDevices.forEach { pd ->
            if (endpoints.none { it.id == pd.deviceId }) {
                val isConnected = connectionManager.connectionStates.value[pd.deviceId] == SyncConnectionState.CONNECTED
                val caps = org.michimusic.link.capability.CapabilityResolver.resolve(
                    roles = pd.roles,
                    features = pd.features
                )
                val type = when {
                    caps.isAudioReceiver -> EndpointType.STREAM_RECEIVER
                    caps.isMusicServer -> EndpointType.SERVER
                    caps.isPlaybackHost -> EndpointType.DESKTOP_PLAYER
                    else -> EndpointType.UNKNOWN
                }
                val capSet = mutableSetOf<String>()
                if (caps.isPlaybackHost || caps.isAudioReceiver || caps.isMusicServer) capSet.add("PLAYBACK")
                if (caps.isAudioReceiver) capSet.add("AUDIO_OUTPUT")
                if (caps.isPlaybackHost || caps.isMusicServer) capSet.add("REMOTE_CONTROL")
                if (caps.isLibraryHost) capSet.add("LIBRARY")
                if (caps.isLegacyQueue) capSet.add("LEGACY_QUEUE")

                endpoints.add(PlaybackEndpoint(
                    id = pd.deviceId,
                    name = pd.deviceName,
                    type = type,
                    isLocal = false,
                    isConnected = isConnected,
                    capabilities = capSet
                ))
            }
        }

        _sessionState.value = _sessionState.value.copy(
            availableEndpoints = endpoints.distinctBy { it.id },
        )
    }

    private fun mapPeerToEndpoint(peer: DiscoveredPeer, isConnected: Boolean): PlaybackEndpoint {
        val paired = registry.getDevice(peer.deviceId)
        val caps = if (paired != null) {
            org.michimusic.link.capability.CapabilityResolver.resolve(
                roles = paired.roles,
                features = paired.features
            )
        } else {
            // Unpaired discovered peer without verified ServerInfo is strictly UNKNOWN
            org.michimusic.link.capability.ResolvedCapabilities.UNKNOWN
        }

        val type = when {
            caps.isAudioReceiver -> EndpointType.STREAM_RECEIVER
            caps.isMusicServer -> EndpointType.SERVER
            caps.isPlaybackHost -> EndpointType.DESKTOP_PLAYER
            else -> EndpointType.UNKNOWN
        }
        val capSet = mutableSetOf<String>()
        if (caps.isPlaybackHost || caps.isAudioReceiver || caps.isMusicServer) capSet.add("PLAYBACK")
        if (caps.isAudioReceiver) capSet.add("AUDIO_OUTPUT")
        if (caps.isPlaybackHost || caps.isMusicServer) capSet.add("REMOTE_CONTROL")
        if (caps.isLibraryHost) capSet.add("LIBRARY")
        if (caps.isLegacyQueue) capSet.add("LEGACY_QUEUE")

        return PlaybackEndpoint(
            id = peer.deviceId.ifEmpty { "${peer.ip}:${peer.port}" },
            name = peer.alias.ifEmpty { "Michi Node" },
            type = type,
            isLocal = false,
            isConnected = isConnected,
            capabilities = capSet,
        )
    }

    /**
     * MIM-07/MIM-09: a Home-enrolled endpoint never falls back to a legacy
     * SERVER_CODE token. It uses the one verified Home lease or fails closed.
     */
    private fun homeAnchorFor(deviceId: String): org.michimusic.mobile.devices.aircat.AirCatHomeAnchor? {
        val sourceMichiId = registry.getDevice(deviceId)?.effectiveMichiId
            ?.takeIf { it.isNotBlank() }
            ?: deviceId.takeIf { it.length == 43 }
        return sourceMichiId?.let { homeTrust?.anchorForSource(it) }
    }

    private fun currentHomeLease(): org.michimusic.mobile.devices.home.HomeSessionLease? =
        homeSession?.currentLease(System.nanoTime() / 1_000_000L)

    /**
     * Re-pins an enrolled source to a new origin only after the candidate proves
     * the same TLS SPKI, `michi_id` and `home_id`. A plain discovered IP is never
     * authority: the proof runs against the candidate origin, and the store
     * applies the update only if the exact anchor snapshot is still current.
     */
    suspend fun rebindHomeEndpointIfProven(
        deviceId: String,
        candidateBaseUrl: String,
        ticket: Long? = null,
    ): Result<Unit> = withContext(ioDispatcher) {
        val rebinder = homeEndpointRebinder
            ?: return@withContext Result.failure(IllegalStateException("Home endpoint rebinding is unavailable"))
        val anchor = homeAnchorFor(deviceId)
            ?: run {
                endpointRebindGate.withLock {
                    if (ticket == null || endpointRebindPolicy.isCurrent(deviceId, candidateBaseUrl, ticket)) {
                        endpointRebindPolicy.releaseSource(deviceId)
                    }
                }
                return@withContext Result.failure(
                    IllegalStateException("No enrolled Home source for $deviceId"),
                )
            }
        val candidate = candidateBaseUrl.trimEnd('/')
        val changed = candidate != anchor.pinnedBaseUrl.trimEnd('/')
        // An automatic winner must actually prove reachability and identity;
        // matching the previously persisted address alone is not proof of health.
        if (!changed && ticket == null) return@withContext Result.success(Unit)

        val proof = endpointIdentityProver?.invoke(anchor, candidate)
            ?: proveEndpointIdentity(anchor, candidate)
        if (proof.isFailure) return@withContext proof
        currentCoroutineContext().ensureActive()

        val committed = endpointRebindGate.withLock {
            currentCoroutineContext().ensureActive()
            if (ticket == null) {
                // Explicit rebind keeps the exact-anchor CAS and retires prior
                // automatic candidates only after a successful local commit.
                rebinder.rebindEndpointIfUnchanged(anchor, candidate).also { success ->
                    if (success && changed) endpointRebindPolicy.releaseSource(deviceId)
                }
            } else {
                endpointRebindPolicy.publishIfCurrent(deviceId, candidate, ticket) {
                    rebinder.rebindEndpointIfUnchanged(anchor, candidate)
                }
            }
        }
        if (committed == null) {
            return@withContext Result.failure(
                IllegalStateException("A newer endpoint candidate superseded this proof"),
            )
        }
        if (!committed) {
            return@withContext Result.failure(
                IllegalStateException("The enrolled Home source changed during endpoint verification"),
            )
        }
        if (!changed) return@withContext Result.success(Unit)
        homeSession?.let { session ->
            // Never invalidate a lease already renewed for a newer origin.
            val lease = runCatching { session.currentLease()?.takeIf { it.matches(anchor) } }.getOrNull()
            if (lease != null) {
                session.invalidateIfGeneration(
                    anchor.homeId,
                    lease.generation,
                    "Endpoint Home actualizado",
                )
            }
        }
        Result.success(Unit)
    }

    private suspend fun proveEndpointIdentity(
        anchor: org.michimusic.mobile.devices.aircat.AirCatHomeAnchor,
        candidate: String,
    ): Result<Unit> {
        val probe = LinkClient(candidate, clientDeviceId = "michi-endpoint-proof")
        return try {
            val pinned = probe.pinnedAirCatSession(anchor.tlsSpkiSha256)
            try {
                val info = pinned.getServerInfo().getOrElse { return Result.failure(it) }
                if (info.michiId != anchor.sourceMichiId ||
                    info.michiHomeId != anchor.homeId ||
                    info.tlsReady == false
                ) {
                    Result.failure(
                        IllegalStateException("The candidate origin is not the enrolled Home source"),
                    )
                } else {
                    Result.success(Unit)
                }
            } finally {
                pinned.close()
            }
        } finally {
            probe.close()
        }
    }

    private fun classifyRebindOutcome(
        result: Result<Unit>,
    ): HomeEndpointRebindPolicy.Outcome {
        val error = result.exceptionOrNull() ?: return HomeEndpointRebindPolicy.Outcome.SUCCESS
        return when (error) {
            is LinkException.Revoked,
            is LinkException.MemberRevoked -> HomeEndpointRebindPolicy.Outcome.REVOKED
            is LinkException.Unauthorized,
            is LinkException.Forbidden,
            is LinkException.TlsRequired,
            is LinkException.RevocationStoreUnavailable,
            is SSLException,
            is CertificateException -> HomeEndpointRebindPolicy.Outcome.TRUST
            is IllegalStateException -> HomeEndpointRebindPolicy.Outcome.IDENTITY
            else -> HomeEndpointRebindPolicy.Outcome.TRANSIENT
        }
    }

    private fun currentClient(deviceId: String): LinkClient? {
        val anchor = homeAnchorFor(deviceId)
        if (anchor != null) {
            return currentHomeLease()
                ?.takeIf { it.matches(anchor) }
                ?.client
        }
        return connectionManager.getClient(deviceId)
    }

    private fun startRemoteSync(peer: DiscoveredPeer?, deviceId: String) {
        if (!isRemotePlaybackHost || _sessionState.value.activeEndpoint.id != deviceId) return
        stopRemoteSync()
        val client = currentClient(deviceId) ?: return
        val binding = ui9RemoteSyncBinding.begin()
        val epoch = currentSessionEpoch
        boundRemoteDeviceId = deviceId
        boundHomeGeneration = currentHomeLease()?.generation ?: 0L
        // Called only inside admission/publication on Main.
        fun current() = ui9RemoteSyncBinding.current(binding) && currentSessionEpoch == epoch &&
            isRemotePlaybackHost && _sessionState.value.activeEndpoint.id == deviceId &&
            currentClient(deviceId) === client
        if (peer == null) {
            // A paired host without live mDNS still supports an initial read.
            // Do not install an endless polling job tied to a nonexistent peer.
            scope.launch(ioDispatcher) {
                runCatching { refreshRemotePlayback(client, null, deviceId, allowApply = ::current) }
            }
            return
        }

        // 1. Events-first SSE sync. Every reconnect reads the CURRENT Home lease;
        // a transport rotation rebuilds this whole binding (see homeRenewalJob).
        val token = client.homeSessionBearer()
            ?: client.deviceToken.ifEmpty { client.sessionToken }
        val ec = client.createEventClient(token) {
            currentHomeLease()?.takeIf { boundRemoteDeviceId == deviceId }?.client?.homeSessionBearer()
                ?: if (client.homeSessionBearer() == null && client.homeAnchorRequired) ""
                else client.deviceToken.ifEmpty { client.sessionToken }
        }
        eventClient = ec
        eventJob = scope.launch(ioDispatcher) {
            ec.events.collect { event ->
                if (!isRemoteSelected || !current()) return@collect
                when (event.type) {
                    "playback_state_changed" -> refreshRemotePlayback(client, peer, deviceId, allowApply = ::current)
                    "queue_transferred", "queue_changed" -> refreshRemoteQueue(client, peer, deviceId, ::current)
                }
            }
        }
        ec.connect(scope)

        // 2. A Home reauth publishes a new LinkClient and closes the old one.
        // Rebind exactly once per new generation.
        homeRenewalJob = scope.launch(ioDispatcher) {
            homeSession?.state?.collect { state ->
                if (!isRemoteSelected || !current()) return@collect
                if (state.phase != org.michimusic.mobile.devices.home.HomeSessionPhase.AUTHENTICATED) return@collect
                if (state.generation == boundHomeGeneration) return@collect
                boundHomeGeneration = state.generation
                val currentPeer = peer
                scope.launch(ioDispatcher) {
                    if (isRemoteSelected && boundRemoteDeviceId == deviceId) {
                        startRemoteSync(currentPeer, deviceId)
                    }
                }
            }
        }

        // 3. Initial fetch & Fallback polling (strictly fallback when SSE disconnected)
        remotePollingJob = scope.launch(ioDispatcher) {
            var consecutiveFailures = 0
            if (refreshRemotePlayback(client, peer, deviceId, allowApply = ::current)) consecutiveFailures = 0 else consecutiveFailures++
            while (isActive && connectionManager.connectionStates.value[deviceId] == SyncConnectionState.CONNECTED) {
                if (ec.connectionState.value == org.michimusic.link.EventConnectionState.CONNECTED) {
                    // SSE owns the stream: reset the backoff and wait until it drops.
                    consecutiveFailures = 0
                    ec.connectionState.first { it != org.michimusic.link.EventConnectionState.CONNECTED }
                } else {
                    // Cadence follows playback and health instead of a flat three seconds,
                    // so a paused session and a host that keeps failing cost far less.
                    val delayMs = RemotePollingPolicy.nextDelayMs(
                        isPlaying = _sessionState.value.isPlaying,
                        consecutiveFailures = consecutiveFailures,
                        sseConnected = false,
                        jitter = kotlin.random.Random.nextDouble() * 0.2,
                    ) ?: RemotePollingPolicy.PLAYING_INTERVAL_MS
                    delay(delayMs)
                    if (isRemoteSelected) {
                        if (refreshRemotePlayback(client, peer, deviceId, allowApply = ::current)) consecutiveFailures = 0 else consecutiveFailures++
                    }
                }
            }
        }
    }

    private fun ui9RemoteReadOwner(): UI9RemoteReadOwner {
        val state = _sessionState.value
        return UI9RemoteReadOwner(isRemotePlaybackHost, currentSessionEpoch, state.activeEndpoint.id,
            currentClient(state.activeEndpoint.id), _activeQueuePlaybackOp.get(),
            hostTransportFence.get(), state.lastRemoteCommand?.takeIf {
                it.epoch == currentSessionEpoch && it.endpointId == state.activeEndpoint.id &&
                    it.status == RemoteCommandStatus.PENDING
            }?.commandId)
    }

    private suspend fun ui9BeginRemoteRead(client: LinkClient, deviceId: String,
        commandReadback: Boolean, allowApply: () -> Boolean): UI9RemoteReadLease? =
        withContext(Dispatchers.Main.immediate) {
            val owner = ui9RemoteReadOwner()
            val admits = owner.admits(deviceId, client, commandReadback)
            if (!admits || !allowApply()) null
            else UI9RemoteReadLease(owner, remoteObservationGeneration.incrementAndGet(), commandReadback)
        }

    private fun ui9RemoteReadCurrent(lease: UI9RemoteReadLease, allowApply: () -> Boolean): Boolean =
        lease.current(ui9RemoteReadOwner(), remoteObservationGeneration.get()) && allowApply()

    /** Returns true when the read completed, false when the host could not be reached. */
    private suspend fun refreshRemotePlayback(client: LinkClient, peer: DiscoveredPeer?, deviceId: String,
                                              commandReadback: Boolean = false,
                                              allowApply: () -> Boolean = { true }): Boolean {
        val anchor = homeAnchorFor(deviceId)
        // Read with the supplied transport first: a valid Home lease must be used
        // as-is, and an injected/test client must observe the read. Reauth happens
        // only for an explicit Unauthorized/boot-mismatch response below.
        val refreshEpoch = currentSessionEpoch
        var activeClient = client
        var effectiveAllow = allowApply
        if (anchor != null && homeSession != null) {
            // Establish a Home lease before the read, but keep the supplied
            // transport: the read is the authority probe. A 401 below performs
            // the single renewal.
            homeSession.ensureAuthenticated(anchor)
        }
        var lease = ui9BeginRemoteRead(activeClient, deviceId, commandReadback, allowApply)
        lease = lease ?: return true
        val barrier = remoteSnapshotBarrier.incrementAndGet()
        var stateResult = activeClient.getPlaybackState()
        // R1.6: a server restart/concurrent session rotation can invalidate a
        // token that is still inside Mobile's TTL. The server reports either
        // Unauthorized or a boot-id mismatch; both require one reauthentication.
        // Mutations are never retried here.
        val stateError = stateResult.exceptionOrNull()
        if ((stateError is LinkException.Unauthorized || stateError is LinkException.ServerBootMismatch) &&
            anchor != null && homeSession != null) {
            val previousGeneration = currentHomeLease()?.generation ?: 0L
            homeSession.invalidateIfGeneration(anchor.homeId, previousGeneration, "401 al leer playback")
            val renewed = homeSession.ensureAuthenticated(anchor).getOrNull() ?: return false
            if (renewed.generation <= previousGeneration) return false
            activeClient = renewed.client
            // The intent that launched this read still names the old lease.
            // Preserve its epoch/endpoint/client barriers but bind the renewed
            // client and the read's own snapshot barrier. Never use { true }.
            effectiveAllow = {
                isRemotePlaybackHost && currentSessionEpoch == refreshEpoch &&
                    _sessionState.value.activeEndpoint.id == deviceId &&
                    currentClient(deviceId) === activeClient &&
                    barrier == remoteSnapshotBarrier.get()
            }
            lease = ui9BeginRemoteRead(activeClient, deviceId, commandReadback, effectiveAllow) ?: return true
            stateResult = activeClient.getPlaybackState()
        }
        val stateDto = stateResult.getOrNull() ?: run {
            if (anchor != null && stateResult.exceptionOrNull() is LinkException.NetworkError) {
                scope.launch {
                    val retired = endpointRebindGate.withLock {
                        isRemoteSelected && barrier > 0 && _sessionState.value.activeEndpoint.id == deviceId &&
                            endpointRebindPolicy.reportUnreachable(anchor.sourceMichiId, anchor.pinnedBaseUrl)
                    }
                    if (retired) updateAvailableEndpoints()
                }
            }
            return false
        }
        val stillCurrent = withContext(Dispatchers.Main.immediate) {
            ui9RemoteReadCurrent(lease, effectiveAllow) && barrier == remoteSnapshotBarrier.get()
        }
        if (!stillCurrent) return true
        val queueDto = activeClient.getQueue().getOrNull()
        withContext(Dispatchers.Main.immediate) {
            if (ui9RemoteReadCurrent(lease, effectiveAllow) && barrier == remoteSnapshotBarrier.get() &&
                (anchor == null || currentHomeLease()?.client === activeClient)) {
                applyRemoteState(peer, stateDto, queueDto, deviceId)
            }
        }
        return true
    }

    private suspend fun refreshRemoteQueue(client: LinkClient, peer: DiscoveredPeer?, deviceId: String,
        allowApply: () -> Boolean = { true }) {
        val anchor = homeAnchorFor(deviceId)
        val activeClient = if (anchor != null) {
            homeSession?.ensureAuthenticated(anchor)?.getOrNull()?.client ?: return
        } else client
        val lease = ui9BeginRemoteRead(activeClient, deviceId, false, allowApply) ?: return
        val barrier = remoteSnapshotBarrier.incrementAndGet()
        val queueDto = activeClient.getQueue().getOrNull() ?: return
        if (!withContext(Dispatchers.Main.immediate) {
                ui9RemoteReadCurrent(lease, allowApply) && barrier == remoteSnapshotBarrier.get()
            }) return
        val stateDto = activeClient.getPlaybackState().getOrNull() ?: return
        withContext(Dispatchers.Main.immediate) {
            if (ui9RemoteReadCurrent(lease, allowApply) && barrier == remoteSnapshotBarrier.get() &&
                (anchor == null || currentHomeLease()?.client === activeClient)) {
                applyRemoteState(peer, stateDto, queueDto, deviceId)
            }
        }
    }

    /** Controlled reauth after a 401; no mutation is replayed. */
    private fun recoverHomeAfterUnauthorized(deviceId: String) {
        val anchor = homeAnchorFor(deviceId) ?: return
        if (homeSession == null) return
        scope.launch(ioDispatcher) {
            val previousGeneration = currentHomeLease()?.generation ?: 0L
            homeSession.invalidateIfGeneration(
                anchor.homeId, previousGeneration, "401 remoto",
            )
            val lease = homeSession.ensureAuthenticated(anchor).getOrNull() ?: return@launch
            if (lease.generation <= previousGeneration) return@launch
            if (!isRemoteSelected || _sessionState.value.activeEndpoint.id != deviceId) return@launch
            refreshRemotePlayback(lease.client, null, deviceId)
            refreshRemoteQueue(lease.client, null, deviceId)
        }
    }

    /** Explicit host snapshot refresh after an external change. */
    fun refreshRemoteSnapshotNow() {
        if (!isRemoteSelected) return
        val deviceId = _sessionState.value.activeEndpoint.id
        val client = currentClient(deviceId) ?: return
        scope.launch(ioDispatcher) {
            refreshRemotePlayback(client, null, deviceId)
            refreshRemoteQueue(client, null, deviceId)
        }
    }

    private fun stopRemoteSync() {
        ui9RemoteSyncBinding.retire()
        remoteObservationGeneration.incrementAndGet()
        ui9ConfirmationBinding.clear()
        _pendingQueueConfirmation.value = null
        remoteSnapshotBarrier.incrementAndGet()
        boundRemoteDeviceId = null
        homeRenewalJob?.cancel()
        homeRenewalJob = null
        eventJob?.cancel()
        eventJob = null
        eventClient?.disconnect()
        eventClient = null
        remotePollingJob?.cancel()
        remotePollingJob = null
        receiverHeartbeatJob?.cancel()
        receiverHeartbeatJob = null
    }

    private fun applyRemoteState(peer: DiscoveredPeer?, dto: PlaybackStateDto, queueDto: org.michimusic.link.dto.QueueDto?, deviceId: String) {
        if (!isRemotePlaybackHost || _sessionState.value.activeEndpoint.id != deviceId) return
        val endpoint = peer?.let { mapPeerToEndpoint(it, isConnected = true).copy(id = deviceId) }
            ?: _sessionState.value.activeEndpoint
        val previousRevision = _sessionState.value.ui9QueueRevision
        if (previousRevision != null && !previousRevision.acceptsObservation(queueDto?.ui9Revision)) return
        if (queueDto?.ui9Revision != null && !ui9RemoteQueueCompatible(dto, queueDto)) {
            applyRemoteQueueOnly(queueDto, deviceId)
            return
        }
        val observed = ui9RemoteObservation(dto, queueDto)
        val fields = hostSnapshot(dto)
        val remoteTrack = observed.active?.let {
            Track(id = it.id, title = it.title.ifBlank { "Canción remota" }, artist = it.artist,
                album = it.album, duration = it.duration, coverId = it.coverId,
                source = TrackSource.STREAMING, sourceId = deviceId,
                filepath = ui9HostTrackUri(deviceId, it.id))
        }
        // Use the same queue identity projection as command readback/preflight.
        val tracks = observed.queue.map { ui9HostQueueTrack(it, deviceId) }
        remoteObservationGeneration.incrementAndGet()
        _sessionState.value = _sessionState.value.copy(
            activeEndpoint = endpoint, currentTrack = remoteTrack,
            isPlaying = fields.playing == true && observed.active != null, position = observed.position, duration = observed.duration,
            remoteVolume = dto.effectiveVolume, queue = tracks, queueIndex = observed.index,
            ui9QueueRevision = queueDto?.ui9Revision?.takeIf { it.valid() && it.trackIds == tracks.map { row -> row.id } },
            // Mega Wave queue-instance identity, kept alongside the UI9 revision.
            queueItemIds = queueDto?.effectiveItemIds ?: _sessionState.value.queueItemIds,
            remoteQueueVersion = queueDto?.queueVersion ?: _sessionState.value.remoteQueueVersion,
            remoteQueueVersionKnown = queueDto?.ui9QueueVersionPresent == true ||
                dto.ui9QueueVersionPresent || _sessionState.value.remoteQueueVersionKnown,
            remoteQueueId = queueDto?.queueId?.ifBlank { _sessionState.value.remoteQueueId }
                ?: _sessionState.value.remoteQueueId,
            remoteServerBootId = dto.serverBootId.ifBlank {
                queueDto?.serverBootId.orEmpty()
            }.ifBlank { _sessionState.value.remoteServerBootId },
            remoteMuted = dto.effectiveMuted,
            remotePreviousVolume = dto.previousVolume,
            queueDegraded = queueDto?.queueDegraded ?: _sessionState.value.queueDegraded,
            queueDegradedReason = queueDto?.queueDegradedReason ?: _sessionState.value.queueDegradedReason,
            remotePlaybackGeneration = dto.generationId,
            remoteLifecycle = dto.lifecycle,
            // Unknown fields cannot become a fresh confirmation or erase a prior observation.
            repeatMode = fields.repeat ?: _sessionState.value.repeatMode,
            shuffleMode = fields.value(UI9HostField.SHUFFLE) ?: _sessionState.value.shuffleMode, isRemoteActive = true,
        )
    }

    private fun ui9HostTrackUri(deviceId: String, trackId: String): String =
        currentClient(deviceId)?.baseUrl?.takeIf { it.isNotBlank() }
            ?.let { "$it/api/v1/stream/$trackId" }.orEmpty()

    private fun ui9HostQueueTrack(track: org.michimusic.link.dto.QueueTrackDto, deviceId: String): Track =
        track.toDomainTrack(deviceId).copy(filepath = ui9HostTrackUri(deviceId, track.trackId))

    /** Queue-only telemetry is not a playback observation. Clear dependent fields
     * rather than attributing the previous position or cover to a new index. */
    private fun applyRemoteQueueOnly(queue: org.michimusic.link.dto.QueueDto?, deviceId: String) {
        if (!isRemotePlaybackHost || _sessionState.value.activeEndpoint.id != deviceId) return
        val previousRevision = _sessionState.value.ui9QueueRevision
        if (previousRevision != null && !previousRevision.acceptsObservation(queue?.ui9Revision)) return
        remoteObservationGeneration.incrementAndGet()
        _sessionState.value = _sessionState.value.copy(
            queue = queue?.tracks?.takeIf { rows -> rows.none { it.trackId.isBlank() } }
                ?.map { ui9HostQueueTrack(it, deviceId) }.orEmpty(), queueIndex = -1,
            currentTrack = null, isPlaying = false, position = 0L, duration = 0L,
            ui9QueueRevision = queue?.ui9Revision,
            remoteQueueVersionKnown = queue?.ui9QueueVersionPresent == true ||
                _sessionState.value.remoteQueueVersionKnown,
            queueDegraded = queue?.queueDegraded ?: _sessionState.value.queueDegraded,
            queueDegradedReason = queue?.queueDegradedReason ?: _sessionState.value.queueDegradedReason,
            remoteQueueId = queue?.queueId?.ifBlank { _sessionState.value.remoteQueueId }
                ?: _sessionState.value.remoteQueueId,
            remoteServerBootId = queue?.serverBootId.orEmpty()
                .ifBlank { _sessionState.value.remoteServerBootId },
        )
    }

    private fun ui9EmitSpecialized(ticket: UI9FeedbackTicket?, effect: UI9ResultFeedback?, proof: () -> Boolean) {
        if (ticket == null || effect == null) return
        val event = UI9SpecializedFeedbackEvent(ticket, effect, proof)
        if (event.current(ui9FeedbackAuthority)) _ui9SpecializedFeedback.tryEmit(event)
    }

    private fun ui9RetireLocalQueueNotice() {
        ui9QueueEditNotices.retire()
        ui9QueueEditNoticeJob?.cancel()
        ui9QueueEditNoticeJob = null
        pendingLocalObservation = null
        val live = _sessionState.value
        val clearWaiting = live.statusMessage == UI9_LOCAL_QUEUE_EDIT_WAITING
        if (clearWaiting || live.ui9LocalTransportOutcome != null)
            _sessionState.value = live.copy(
                statusMessage = if (clearWaiting) null else live.statusMessage,
                ui9LocalTransportOutcome = null,
            )
    }

    private fun ui9RetireLocalOutcomeForQueueIntent(operationId: String? = null) {
        val live = _sessionState.value
        val outcome = live.ui9LocalTransportOutcome ?: return
        if (operationId == null || outcome.queueIntent == operationId) {
            _sessionState.value = live.copy(ui9LocalTransportOutcome = null, statusMessage = null)
        }
    }

    /** Retires a result that no longer belongs to the current local occurrence/owner. */
    private fun ui9RetireStaleLocalOutcome() {
        val live = _sessionState.value
        val outcome = live.ui9LocalTransportOutcome ?: return
        val epoch = currentSessionEpoch
        val pending = runCatching { audioController?.selectionPending?.value }.getOrNull() == true
        val queueIntent = _activeQueuePlaybackOp.get()
        val observed = resolvePlaybackPresentation(live, audioController?.state?.value, pending,
            epoch, queueIntent = queueIntent, validateQueueIntent = true)
        if (!ui9LocalOutcomeCurrent(outcome, epoch, live.activeEndpoint.id,
                ui9TrackContentKey(observed.currentTrack), observed.occurrenceId,
                queueIntent, validateQueueIntent = true)) {
            _sessionState.value = live.copy(ui9LocalTransportOutcome = null, statusMessage = null)
        }
    }

    private fun ui9LocalQueueEdit(run: ((org.michimusic.player.UI9QueueEditReceipt) -> Unit) -> Unit) {
        ui9RetireLocalQueueNotice()
        val attempt = ui9QueueEditNotices.begin()
        val sequence = ++queueEditSequence
        val modeSequence = ++localModeSequence
        val epoch = currentSessionEpoch
        val endpoint = _sessionState.value.activeEndpoint.id
        val intent = _activeQueuePlaybackOp.get()
        val ticket = ui9FeedbackAuthority.reserve()
        val controller = audioController
        fun current() = queueEditSequence == sequence && modeSequence == localModeSequence && epoch == currentSessionEpoch &&
            endpoint == _sessionState.value.activeEndpoint.id && intent == _activeQueuePlaybackOp.get() && !isRemotePlaybackHost
        _sessionState.value = _sessionState.value.copy(statusMessage = UI9_LOCAL_QUEUE_EDIT_WAITING)
        if (controller == null) {
            ui9QueueEditNotices.finish(attempt)
            if (current()) _sessionState.value = _sessionState.value.copy(statusMessage = "Reproductor no disponible")
            ui9EmitSpecialized(ticket, UI9ResultFeedback.REJECTED, ::current)
            return
        }
        ui9QueueEditNoticeJob = scope.launch {
            delay(10_000L)
            if (ui9QueueEditNotices.finish(attempt) &&
                _sessionState.value.statusMessage == UI9_LOCAL_QUEUE_EDIT_WAITING) {
                _sessionState.value = _sessionState.value.copy(statusMessage =
                    if (current()) "Cambio de cola no confirmado" else null)
            }
        }
        run finish@{ receipt ->
            if (!ui9QueueEditNotices.finish(attempt)) return@finish
            ui9QueueEditNoticeJob?.cancel()
            ui9QueueEditNoticeJob = null
            if (!current()) {
                if (_sessionState.value.statusMessage == UI9_LOCAL_QUEUE_EDIT_WAITING)
                    _sessionState.value = _sessionState.value.copy(statusMessage = null)
                return@finish
            }
            val exact = receipt.isCurrent()
            val result = if (exact) receipt.result else org.michimusic.player.UI9LocalControlResult.ACCEPTED
            _sessionState.value = _sessionState.value.copy(statusMessage = ui9QueueEditNotice(result))
            val effect = when (result) {
                org.michimusic.player.UI9LocalControlResult.CONFIRMED -> UI9ResultFeedback.CONFIRMED
                org.michimusic.player.UI9LocalControlResult.REJECTED -> UI9ResultFeedback.REJECTED
                else -> null
            }
            ui9EmitSpecialized(ticket, effect) { current() && receipt.isCurrent() }
        }
    }

    private data class UI9EditFeedbackLease(val ticket: UI9FeedbackTicket?, val queueIntent: String?)

    private fun ui9AdmitRemoteEdit(): UI9EditFeedbackLease? {
        val state = _sessionState.value
        if (state.lastRemoteCommand?.let { it.epoch == currentSessionEpoch && it.endpointId == state.activeEndpoint.id &&
                it.status == RemoteCommandStatus.PENDING } == true) return null
        ui9RetireRemoteSeek()
        return UI9EditFeedbackLease(ui9FeedbackAuthority.reserve(), _activeQueuePlaybackOp.get())
    }

    private fun ui9FinishRemoteEdit(record: RemoteCommandRecord, client: LinkClient?, lease: UI9EditFeedbackLease,
        outcome: RemoteCommandRecord, definiteRejection: Boolean = false, verify: () -> Boolean = { false }) {
        if (!ui9RemoteCommandClientCurrent(record, client) || lease.queueIntent != _activeQueuePlaybackOp.get()) return
        val message = outcome.resultMessage ?: when (outcome.status) {
            RemoteCommandStatus.CONFIRMED -> "Cambio remoto observado"
            RemoteCommandStatus.REJECTED -> if (definiteRejection) "Orden remota no autorizada"
                else "Orden rechazada por el host; efecto no verificado"
            else -> "Resultado remoto no confirmado"
        }
        val observation = remoteObservationGeneration.get()
        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome, statusMessage = message)
        val effect = ui9RemoteResultFeedback(outcome.status, definiteRejection)
        ui9EmitSpecialized(lease.ticket, effect) {
            val live = _sessionState.value
            isRemotePlaybackHost && currentSessionEpoch == record.epoch && live.activeEndpoint.id == record.endpointId &&
                live.lastRemoteCommand?.commandId == record.commandId && live.lastRemoteCommand?.status == outcome.status &&
                _activeQueuePlaybackOp.get() == lease.queueIntent && currentClient(record.endpointId) === client &&
                (definiteRejection || (remoteObservationGeneration.get() == observation && verify() &&
                    remoteObservationGeneration.get() == observation))
        }
    }

    private fun ui9RemoteCommandCurrent(record: RemoteCommandRecord): Boolean =
        isRemotePlaybackHost && _sessionEpoch.get() == record.epoch &&
            _sessionState.value.activeEndpoint.id == record.endpointId &&
            _sessionState.value.lastRemoteCommand?.let { it.commandId == record.commandId &&
                it.status == RemoteCommandStatus.PENDING } == true

    private fun ui9RemoteCommandClientCurrent(record: RemoteCommandRecord, client: LinkClient?): Boolean {
        if (!ui9RemoteCommandCurrent(record)) return false
        if (currentClient(record.endpointId) === client) return true
        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = record.copy(
            status = RemoteCommandStatus.OBSOLETE, resultMessage = "La conexión cambió; resultado no confirmado"),
            statusMessage = "La conexión cambió; resultado no confirmado")
        return false
    }

    /** Read actual state after queue mutation; never report confirmation merely
     * because a GET succeeded. A newer command owns publication. */
    private suspend fun ui9ReadQueueCommand(client: LinkClient, record: RemoteCommandRecord): org.michimusic.link.dto.QueueDto? {
        fun current() = ui9RemoteCommandClientCurrent(record, client)
        if (!current()) return null
        val queue = client.getQueue().getOrNull()
        if (!current()) return null
        val state = client.getPlaybackState().getOrNull()
        if (!current()) return null
        if (state != null) applyRemoteState(null, state, queue, record.endpointId)
        else applyRemoteQueueOnly(queue, record.endpointId)
        return queue?.takeIf { state != null && ui9RemoteQueueCompatible(state, it) &&
            (it.ui9Revision?.exact(_sessionState.value.ui9QueueRevision) ?: (_sessionState.value.ui9QueueRevision == null)) }
    }

    private fun ui9StartExistingHostTrack(track: Track, revision: org.michimusic.link.dto.UI9QueueRevision, index: Int) {
        val shown = _sessionState.value
        val endpoint = shown.activeEndpoint
        val client = currentClient(endpoint.id)
        if (client == null || !revision.valid() || index !in revision.trackIds.indices ||
            revision.trackIds[index] != track.id || revision.trackIds.count { it == track.id } != 1) {
            _sessionState.value = shown.copy(statusMessage = "No se puede iniciar esta aparición sin ambigüedad")
            return
        }
        if (shown.lastRemoteCommand?.let { it.status == RemoteCommandStatus.PENDING &&
                it.epoch == currentSessionEpoch && it.endpointId == endpoint.id } == true) {
            _sessionState.value = shown.copy(statusMessage = "Hay una orden remota pendiente; espera su resultado")
            return
        }
        reserveQueuePlayback()
        val feedback = ui9AdmitRemoteEdit() ?: return
        val record = RemoteCommandRecord(endpointId = endpoint.id, epoch = currentSessionEpoch,
            action = "ui9_explicit_play", status = RemoteCommandStatus.PENDING)
        ui9RemoteCommandAdmitted()
        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = record, statusMessage = "Selección remota en curso")
        scope.launch {
            fun current() = ui9RemoteCommandClientCurrent(record, client) && feedback.queueIntent == _activeQueuePlaybackOp.get()
            try {
                val queue = client.getQueue().getOrNull()
                if (!current()) return@launch
                val state = client.getPlaybackState().getOrNull()
                if (!current()) return@launch
                if (queue == null || state == null || !revision.exact(queue.ui9Revision) ||
                    !revision.exact(_sessionState.value.ui9QueueRevision) || !ui9RemoteQueueCompatible(state, queue) ||
                    state.effectiveState !in setOf("paused", "stopped")) {
                    ui9FinishRemoteEdit(record, client, feedback, record.copy(status = RemoteCommandStatus.REJECTED,
                        resultMessage = "La cola o el estado cambió; selección no enviada"), definiteRejection = true)
                    return@launch
                }
                val result = client.ui9PlayExplicitHostTrack(track.id, 0L)
                if (!current()) return@launch
                val observed = ui9ReadQueueCommand(client, record)
                if (!current()) return@launch
                val live = _sessionState.value
                val exact = result.isSuccess && revision.exact(observed?.ui9Revision) &&
                    revision.exact(live.ui9QueueRevision) && live.currentTrack?.id == track.id &&
                    live.queueIndex == index && live.isPlaying
                val message = if (exact) "Canción observada; inicio sin precondición atómica de aparición"
                    else "Inicio remoto no confirmado; revisa la cola antes de repetir"
                ui9FinishRemoteEdit(record, client, feedback, record.copy(
                    status = if (result.isSuccess) RemoteCommandStatus.ACCEPTED else RemoteCommandStatus.FAILED,
                    resultMessage = message))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (current()) ui9FinishRemoteEdit(record, client, feedback, record.copy(status = RemoteCommandStatus.FAILED,
                    resultMessage = "Inicio remoto no confirmado"))
            } finally {
                if (ui9RemoteCommandCurrent(record)) _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = record.copy(status = RemoteCommandStatus.OBSOLETE,
                        resultMessage = "Selección retirada; resultado no confirmado"),
                    statusMessage = "Selección retirada; resultado no confirmado")
            }
        }
    }

    private fun ui9CanSendHostTrack(track: Track, endpoint: PlaybackEndpoint): Boolean {
        if (ui9HostOwnsTrack(ui9ActionIdentity(track), endpoint.id, ui9HostTrackUri(endpoint.id, track.id))) return true
        _sessionState.value = _sessionState.value.copy(
            statusMessage = "La canción no pertenece al catálogo verificable de este host. No se envió la orden.")
        return false
    }

    /** Consume a displayed revision before launching IO. A missing revision is a
     * visible refusal, never permission to dispatch an unconditioned mutation. */
    private fun ui9DispatchVersionedEdit(edit: org.michimusic.link.dto.UI9VersionedQueueMutation): Boolean {
        val displayed = _sessionState.value
        val revision = displayed.ui9QueueRevision ?: run {
            _sessionState.value = displayed.copy(statusMessage = "Este host no ofrece revisión verificable; cambio de cola no enviado")
            return true
        }
        val endpoint = displayed.activeEndpoint
        val client = currentClient(endpoint.id)
        if (!isRemotePlaybackHost || client == null || !revision.valid() || revision.trackIds != displayed.queue.map { it.id }) {
            _sessionState.value = displayed.copy(statusMessage = "La revisión de cola no es verificable; orden no enviada")
            return true
        }
        val feedback = ui9AdmitRemoteEdit() ?: return true
        val cmd = RemoteCommandRecord(endpointId = endpoint.id, epoch = currentSessionEpoch,
            action = "ui9_versioned_queue_edit", status = RemoteCommandStatus.PENDING)
        val currentItem = revision.itemIds.getOrNull(displayed.queueIndex)
        ui9RemoteCommandAdmitted()
        _sessionState.value = displayed.copy(lastRemoteCommand = cmd, statusMessage = "Cambio de cola remoto en curso")
        scope.launch {
            fun current() = ui9RemoteCommandClientCurrent(cmd, client) && feedback.queueIntent == _activeQueuePlaybackOp.get()
            try {
                val outcome = if (edit == org.michimusic.link.dto.UI9VersionedQueueMutation.Clear)
                    ui9ExecuteAtomicClear(revision, ::current, { client.getQueue().getOrNull() },
                        { client.ui9ClearQueueRevision(it).getOrNull() })
                else ui9ExecuteVersionedEdit(revision, currentItem, edit, ::current,
                    read = { client.getQueue().getOrNull() },
                    remove = { r, index -> client.ui9RemoveQueueOccurrence(r, index).isSuccess },
                    reorder = { r, ids -> client.ui9ReorderQueueOccurrences(r, ids).isSuccess },
                    insert = { r, ids, next -> client.ui9InsertQueueOccurrences(r, ids, next,
                        currentItem.takeIf { next }).getOrNull() })
                if (!current()) return@launch
                val observed = if (outcome.status != UI9VersionedEditStatus.OBSOLETE)
                    ui9ReadQueueCommand(client, cmd) else null
                if (!current()) return@launch
                val exact = outcome.status == UI9VersionedEditStatus.CONFIRMED &&
                    outcome.revision?.exact(observed?.ui9Revision) == true &&
                    outcome.revision.exact(_sessionState.value.ui9QueueRevision) &&
                    (edit != org.michimusic.link.dto.UI9VersionedQueueMutation.Clear ||
                        (_sessionState.value.queue.isEmpty() && _sessionState.value.currentTrack == null && !_sessionState.value.isPlaying))
                val status = when {
                    exact -> RemoteCommandStatus.CONFIRMED
                    outcome.status == UI9VersionedEditStatus.REJECTED -> RemoteCommandStatus.REJECTED
                    outcome.status == UI9VersionedEditStatus.OBSOLETE -> RemoteCommandStatus.OBSOLETE
                    outcome.status == UI9VersionedEditStatus.WRITE_UNCERTAIN -> RemoteCommandStatus.FAILED
                    else -> RemoteCommandStatus.ACCEPTED
                }
                val message = when {
                    exact -> "Cambio exacto de cola verificado"
                    outcome.status == UI9VersionedEditStatus.PARTIAL -> "Vaciado interrumpido; revisa la cola actual antes de repetir"
                    outcome.status == UI9VersionedEditStatus.REJECTED -> "La revisión o la aparición cambió; orden no enviada"
                    else -> "Resultado de cola no confirmado; revisa la cola actual"
                }
                ui9FinishRemoteEdit(cmd, client, feedback, cmd.copy(status = status, resultMessage = message),
                    definiteRejection = outcome.status == UI9VersionedEditStatus.REJECTED) {
                    outcome.revision?.exact(_sessionState.value.ui9QueueRevision) == true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) ui9FinishRemoteEdit(cmd, client, feedback, cmd.copy(status = RemoteCommandStatus.FAILED,
                    resultMessage = "Resultado remoto no confirmado; revisa la cola"))
            } finally {
                if (ui9RemoteCommandCurrent(cmd)) _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd.copy(status = RemoteCommandStatus.OBSOLETE, resultMessage = "Operación retirada; resultado no confirmado"),
                    statusMessage = "Operación retirada; resultado no confirmado")
            }
        }
        return true
    }

    private suspend fun ui9RemoteEditPreflight(client: LinkClient?, record: RemoteCommandRecord,
        expected: List<UI9ActionIdentity>, edit: UI9RemoteEdit, feedback: UI9EditFeedbackLease): org.michimusic.link.dto.QueueDto? {
        fun current() = ui9RemoteCommandClientCurrent(record, client) && feedback.queueIntent == _activeQueuePlaybackOp.get()
        if (!current()) return null
        val result = client?.getQueue()
        if (!current()) return null
        val queue = result?.getOrNull()
        val observed = queue?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, record.endpointId)) }
        val live = _sessionState.value.queue.map(::ui9ActionIdentity)
        if (queue?.ui9Revision != null || _sessionState.value.ui9QueueRevision != null) {
            ui9FinishRemoteEdit(record, client, feedback, record.copy(status = RemoteCommandStatus.REJECTED,
                resultMessage = "Esta edición requiere una orden de cola con revisión; no se envió"), definiteRejection = true)
            return null
        }
        if (observed != null && ui9RemoteEditMatches(expected, observed, live, edit)) return queue
        val (status, reason) = if (observed == null) resolveFailureStatus(client, result)
            else RemoteCommandStatus.REJECTED to "La cola cambió o la aparición no es verificable; orden cancelada"
        ui9FinishRemoteEdit(record, client, feedback, record.copy(status = status, resultMessage = reason),
            definiteRejection = status == RemoteCommandStatus.REJECTED)
        return null
    }

    private enum class RemoteQueueAuthority {
        MODERN, MODERN_DEGRADED, LEGACY_DEMONSTRATED, UNKNOWN
    }

    /**
     * Explicit authority classification. A missing revision is never legacy
     * evidence by itself: the endpoint must declare the legacy queue contract,
     * and a Home-anchored endpoint never downgrades.
     */
    private fun remoteQueueAuthority(
        endpoint: PlaybackEndpoint,
        queue: org.michimusic.link.dto.QueueDto?,
        state: org.michimusic.link.dto.PlaybackStateDto? = null,
    ): RemoteQueueAuthority {
        if (queue == null) return RemoteQueueAuthority.UNKNOWN
        if (queue.queueDegraded) return RemoteQueueAuthority.MODERN_DEGRADED
        if (queue.ui9Revision != null) {
            return if (state != null && !ui9RemoteQueueCompatible(state, queue)) {
                RemoteQueueAuthority.MODERN_DEGRADED
            } else RemoteQueueAuthority.MODERN
        }
        if (homeAnchorFor(endpoint.id) != null) return RemoteQueueAuthority.MODERN_DEGRADED
        val noVersionedOccurrences = queue.items.isEmpty() && queue.itemIds.isEmpty()
        val modernSignal = queue.ui9QueueVersionPresent ||
            state?.ui9QueueVersionPresent == true || !noVersionedOccurrences
        if (modernSignal) return RemoteQueueAuthority.MODERN_DEGRADED
        if (endpoint.capabilities.contains("LEGACY_QUEUE")) {
            return RemoteQueueAuthority.LEGACY_DEMONSTRATED
        }
        return RemoteQueueAuthority.UNKNOWN
    }

    /**
     * Legacy queue commands are allowed only for an endpoint that explicitly
     * declared the legacy queue contract, is not Home-anchored, and has no
     * observed modern revision, queue-version evidence or degradation. Any
     * modern evidence outranks the legacy capability declaration.
     */
    internal fun legacyQueueAuthorityAllowed(
        endpoint: PlaybackEndpoint,
        revision: org.michimusic.link.dto.UI9QueueRevision?,
        queueVersionKnown: Boolean = false,
        degraded: Boolean = false,
    ): Boolean = endpoint.capabilities.contains("LEGACY_QUEUE") &&
        homeAnchorFor(endpoint.id) == null && revision == null && !queueVersionKnown && !degraded

    private fun isLegacyQueueEndpoint(
        endpoint: PlaybackEndpoint = _sessionState.value.activeEndpoint,
    ): Boolean {
        val state = _sessionState.value
        return legacyQueueAuthorityAllowed(
            endpoint = endpoint,
            revision = state.ui9QueueRevision,
            queueVersionKnown = state.remoteQueueVersionKnown,
            degraded = state.queueDegraded,
        )
    }

    internal val isRemotePlaybackHost: Boolean
        get() {
            val state = _sessionState.value
            val ep = state.activeEndpoint
            return state.isRemoteActive &&
                !ep.isLocal &&
                ep.type != EndpointType.STREAM_RECEIVER &&
                !ep.capabilities.contains("AUDIO_OUTPUT") &&
                (ep.type in setOf(EndpointType.SERVER, EndpointType.DESKTOP_PLAYER) || ep.capabilities.contains("REMOTE_CONTROL"))
        }

    internal val isStreamReceiver: Boolean
        get() {
            val state = _sessionState.value
            val ep = state.activeEndpoint
            return state.isRemoteActive &&
                !ep.isLocal &&
                (ep.type == EndpointType.STREAM_RECEIVER || ep.capabilities.contains("AUDIO_OUTPUT"))
        }

    fun selectLocalEndpoint(
        intent: PlaybackTransitionIntent = PlaybackTransitionIntent.USER_SWITCH_OUTPUT,
        reason: StreamErrorReason? = null,
        message: String? = null,
        resumePlayback: Boolean = false,
        deferPreparedResume: Boolean = false,
    ) {
        nextSessionEpoch()
        _activeQueuePlaybackOp.set(null)
        _pendingQueueConfirmation.value = null
        val wasRemote = isRemoteSelected
        isRemoteSelected = false
        stopRemoteSync()
        formatObserverJob?.cancel()
        formatObserverJob = null

        // P0 Acoustic Protection: Explicitly pause local controller BEFORE releasing
        // local output mute in RtpPcmAudioTap when not intentionally resuming local playback (K46D-27 / Codex).
        if (!resumePlayback) {
            audioController?.pause()
        }
        org.michimusic.player.PlayerDependencies.stopPcmStreaming()
        val finalMetrics = rtpAudioSender.getMetrics()
        stopRtpWifiLease()
        rtpAudioSender.stop()
        activeRtpSenderGeneration = 0L
        val activeEp = _sessionState.value.activeEndpoint
        if (activeEp.type == EndpointType.STREAM_RECEIVER || activeEp.capabilities.contains("AUDIO_OUTPUT")) {
            val client = currentClient(activeEp.id)
            val sTok = activeReceiverSessionToken
            if (sTok != null) {
                scope.launch(ioDispatcher) {
                    runCatching { client?.deleteReceiverLiteSession(sTok) }
                }
            }
        }
        activeReceiverSessionId = null
        activeReceiverSessionToken = null
        activeReceiverEffective = null

        val local = audioController?.state?.value
        _sessionState.value = _sessionState.value.copy(
            activeEndpoint = PlaybackEndpoint.LocalPhone,
            currentTrack = local?.currentTrack,
            isPlaying = resumePlayback && local?.isPlaying == true,
            position = local?.position ?: 0L,
            duration = local?.duration ?: 0L,
            queue = local?.queue ?: emptyList(),
            queueIndex = local?.queueIndex ?: -1,
            repeatMode = local?.repeatMode ?: 0,
            shuffleMode = if (local?.shuffleMode == true) 1 else 0,
            isRemoteActive = false,
            lastSessionError = reason,
            lastTransitionIntent = intent,
            rtpMetrics = finalMetrics,
            statusMessage = message ?: if (wasRemote) "Reproduciendo en este teléfono" else null
        )
        // The state already asserts this phone owns output; publish it now instead
        // of waiting for the asynchronous sessionState collector. A handoff resume
        // can run in the same dispatcher turn and must observe the local owner.
        org.michimusic.player.PlayerDependencies.publishOutputAuthority("local_phone", true)
        org.michimusic.player.PlayerDependencies.usbDacManager?.onOutputOwnerChanged()
        // A completed local endpoint may now collect NEW listening evidence.
        org.michimusic.core.intelligence.MichiPlaybackIntentFence.confirmedLocalEndpoint()


        if (resumePlayback && !deferPreparedResume) {
            audioController?.resumeAutomatically()
        }
    }

    /** Switch UI authority back without transferring a queue or pausing the local sink. */
    fun attachLocalControl() {
        val old = _sessionState.value.activeEndpoint
        if (old.isLocal) return
        if (old.type == EndpointType.STREAM_RECEIVER || "AUDIO_OUTPUT" in old.capabilities) {
            selectLocalEndpoint() // receiver RTP requires the full safe transition
            return
        }
        nextSessionEpoch()
        _activeQueuePlaybackOp.set(null)
        _pendingQueueConfirmation.value = null
        stopRemoteSync()
        isRemoteSelected = false
        val local = audioController?.state?.value
        _sessionState.value = _sessionState.value.copy(
            activeEndpoint = PlaybackEndpoint.LocalPhone,
            currentTrack = local?.currentTrack,
            isPlaying = local?.isPlaying ?: false,
            position = local?.position ?: 0L,
            duration = local?.duration ?: 0L,
            queue = local?.queue ?: emptyList(),
            queueIndex = local?.queueIndex ?: -1,
            repeatMode = local?.repeatMode ?: 0,
            shuffleMode = if (local?.shuffleMode == true) 1 else 0,
            isRemoteActive = false,
            statusMessage = null,
            lastSessionError = null,
        )
        org.michimusic.core.intelligence.MichiPlaybackIntentFence.confirmedLocalEndpoint()
    }

    fun attachRemote(target: PlaybackEndpoint, onResult: (Boolean, String) -> Unit) {
        if (target.isLocal) {
            val current = _sessionState.value.activeEndpoint
            if (!current.isLocal && (current.type == EndpointType.STREAM_RECEIVER ||
                "AUDIO_OUTPUT" in current.capabilities)) {
                onResult(false, "Detén primero la sesión Michi Stream desde Salida de audio")
                return
            }
            attachLocalControl()
            onResult(true, "Controlando este teléfono")
            return
        }
        // Preserve existing callers that already resolved an authenticated LinkClient:
        // the UI filters capability/connection; the service forbids receiver-only attaches.
        if (target.type == EndpointType.STREAM_RECEIVER ||
            "AUDIO_OUTPUT" in target.capabilities) {
            onResult(false, "Este dispositivo no admite control remoto de reproducción")
            return
        }
        if (_sessionState.value.activeEndpoint.id == target.id && isRemoteSelected) {
            onResult(true, "Ya estás controlando ${target.name}")
            return
        }
        val currentEndpoint = _sessionState.value.activeEndpoint
        if (isRemoteSelected && (currentEndpoint.type == EndpointType.STREAM_RECEIVER ||
            "AUDIO_OUTPUT" in currentEndpoint.capabilities)) {
            onResult(false, "Primero detén la salida Michi Stream desde Salida de audio")
            return
        }

        val client = currentClient(target.id)
        if (client == null) {
            onResult(false, "No hay conexión activa con ${target.name}")
            return
        }

        nextSessionEpoch()
        _activeQueuePlaybackOp.set(null)
        _pendingQueueConfirmation.value = null
        org.michimusic.player.PlayerDependencies.publishOutputAuthority(target.id, false)
        org.michimusic.player.PlayerDependencies.usbDacManager?.onOutputOwnerChanged()
        stopRemoteSync() // Never leave the previous host's SSE/poll active.
        isRemoteSelected = true
        _sessionState.value = _sessionState.value.copy(
            activeEndpoint = target,
            isRemoteActive = true,
            currentTrack = null,
            queue = emptyList(),
            queueIndex = 0,
            isPlaying = false,
            position = 0L,
            duration = 0L,
        )
        // Connected paired hosts work even when multicast discovery is currently silent.
        startRemoteSync(linkDiscovery.peers.value.values.firstOrNull { it.deviceId == target.id }, target.id)
        onResult(true, "Controlando ${target.name}")
    }

    fun handoffTo(target: PlaybackEndpoint, onResult: (Boolean, String) -> Unit) =
        handoffWithReceipt(target) { receipt ->
            // Legacy callers must not close a newer UI on an obsolete callback.
            if (receipt.kind != UI9HandoffKind.OBSOLETE) onResult(receipt.legacySuccess, receipt.message)
        }

    internal fun ui9HandoffReceiptCurrent(receipt: UI9HandoffReceipt): Boolean =
        ui9HandoffReceipts.current(receipt, currentSessionEpoch, _sessionState.value.activeEndpoint.id)

    internal fun ui9HandoffFeedback(receipt: UI9HandoffReceipt): UI9ResultFeedback? =
        UI9ResultFeedback.CONFIRMED.takeIf {
            ui9HandoffReceipts.observedEffect(receipt, currentSessionEpoch, _sessionState.value.activeEndpoint.id) &&
                ui9HandoffReceiptCurrent(receipt)
        }

    internal fun handoffWithReceipt(target: PlaybackEndpoint, onReceipt: (UI9HandoffReceipt) -> Unit) {
        // MI-15: revoke Intelligence at INTENT time, before the asynchronous
        // sessionState collector can publish a new PlayerDependencies authority.
        val intentTicket = org.michimusic.core.intelligence.MichiPlaybackIntentFence.beginTransfer()
        nextSessionEpoch()
        _activeQueuePlaybackOp.set(null)
        val attempt = ui9HandoffReceipts.begin(currentSessionEpoch, _sessionState.value.activeEndpoint.id, target.id)
        var receiptEpoch = attempt.epoch
        fun finishHandoff(kind: UI9HandoffKind, success: Boolean, message: String,
            proof: (() -> Boolean)? = null) {
            val actual = _sessionState.value
            val receipt = ui9HandoffReceipts.finish(attempt, receiptEpoch, currentSessionEpoch,
                actual.activeEndpoint.id, kind, success, message, proof) ?: return
            val localReady = actual.activeEndpoint.id == "local_phone" &&
                actual.activeEndpoint.isLocal && !actual.isRemoteActive && !isRemoteSelected
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.completeTransfer(intentTicket, localReady)
            onReceipt(receipt)
        }
        val onResult: (Boolean, String) -> Unit = { success, message ->
            finishHandoff(UI9HandoffKind.NOT_VERIFIED, success, message)
        }
        if (target.isLocal) {
            // Handoff Remote -> Local (K46D-32)
            val prevEndpoint = _sessionState.value.activeEndpoint
            val client = currentClient(prevEndpoint.id)
            val wasPlaying = _sessionState.value.isPlaying
            val q = _sessionState.value.queue.toList()
            val idx = _sessionState.value.queueIndex
            val pos = _sessionState.value.position
            val transferEpoch = _sessionEpoch.get()
            val token = activeReceiverSessionToken
            fun currentTransfer() = _sessionEpoch.get() == transferEpoch &&
                _sessionState.value.activeEndpoint.id == prevEndpoint.id && activeReceiverSessionToken == token &&
                (prevEndpoint.isLocal || currentClient(prevEndpoint.id) === client) &&
                _activeQueuePlaybackOp.get() == null

            scope.launch {
                if (!currentTransfer() || (wasPlaying && q.isEmpty()) ||
                    (q.isNotEmpty() && (idx !in q.indices || pos < 0L))) {
                    onResult(false, "La cola de origen no se puede verificar")
                    return@launch
                }
                // 1. Pause remote first to avoid two simultaneous audible sources (K46D-38)
                if (_sessionState.value.isRemoteActive) {
                    if (client == null) {
                        onResult(false, "No hay conexión activa con ${prevEndpoint.name}")
                        return@launch
                    }

                    if (prevEndpoint.type == EndpointType.STREAM_RECEIVER || prevEndpoint.capabilities.contains("AUDIO_OUTPUT")) {
                        val tok = token
                        if (tok.isNullOrBlank()) {
                            onResult(false, "La sesión del receptor ya no está disponible")
                            return@launch
                        }
                        val patchResult = runCatching {
                            client.patchReceiverLiteSession(
                                org.michimusic.link.dto.ReceiverSessionPatchRequest(paused = true),
                                sessionToken = tok
                            )
                        }.getOrElse { Result.failure(it) }

                        // A slow pause of A must not transfer the phone queue after B was selected.
                        if (!currentTransfer()) return@launch
                        if (patchResult.isFailure) {
                            onResult(false, "No se pudo pausar el receptor Michi Stream")
                            return@launch
                        }
                    } else {
                        val pauseResult = runCatching {
                            client.sendPlaybackCommand("pause")
                        }.getOrElse { Result.failure(it) }

                        if (!currentTransfer()) return@launch
                        if (pauseResult.isFailure) {
                            onResult(false, "No se pudo pausar la reproducción en ${prevEndpoint.name}")
                            return@launch
                        }
                    }
                }

                // 2. Install the verified queue paused, including the exact position.
                if (!currentTransfer()) {
                    onResult(false, "La sesión cambió durante el traspaso")
                    return@launch
                }
                if (q.isNotEmpty() && audioController?.prepareQueueForHandoff(q, idx, pos, ::currentTransfer) != true) {
                    onResult(false, "No se pudo preparar la cola exacta en el teléfono; el origen queda pausado")
                    return@launch
                }
                if (!currentTransfer()) {
                    onResult(false, "La sesión cambió durante el traspaso")
                    return@launch
                }
                // 3. Only the installed queue can be resumed after changing output authority.
                receiptEpoch = transferEpoch + 1L
                selectLocalEndpoint(
                    intent = PlaybackTransitionIntent.USER_HANDOFF_TO_PHONE,
                    resumePlayback = wasPlaying && q.isNotEmpty(),
                    deferPreparedResume = true,
                    message = "Cola preparada en el teléfono",
                )
                val localEpoch = _sessionEpoch.get()
                val resume = if (wasPlaying && q.isNotEmpty()) audioController?.resumePreparedHandoffResult {
                        _sessionEpoch.get() == localEpoch && _sessionState.value.activeEndpoint.isLocal &&
                            !_sessionState.value.isRemoteActive
                    } else null
                if (wasPlaying && q.isNotEmpty() && (resume == null || !resume.resumed)) {
                    val reason = "La cola preparada cambió; no se reanudó la reproducción"
                    _sessionState.value = _sessionState.value.copy(statusMessage = reason)
                    onResult(false, reason)
                    return@launch
                }
                if (resume?.recoveryPending == true) {
                    val message = "Cola preparada; recuperación sensible pendiente " +
                        "(tx ${resume.transactionId}); reproducción no certificada"
                    _sessionState.value = _sessionState.value.copy(statusMessage = message)
                    finishHandoff(UI9HandoffKind.LOCAL_PREPARED, true, message)
                    val transactionId = resume.transactionId
                    val awaited = UI9RecoveryConsumptionContext.capture(
                        _sessionState.value, _sessionEpoch.get(), resume.selectionGeneration)
                    val pendingMessage = message
                    fun retireIfOwned(text: String) {
                        if (_sessionState.value.statusMessage == pendingMessage) {
                            _sessionState.value = _sessionState.value.copy(statusMessage = text)
                        }
                    }
                    if (transactionId != null) {
                        val generation = resume.selectionGeneration
                        scope.launch {
                            // A lost, expired or interrupted await must retire the pending
                            // message; silence is not a terminal and not a certification.
                            val terminal = try {
                                withTimeoutOrNull(HANDOFF_RECOVERY_TERMINAL_TIMEOUT_MS) {
                                    audioController?.awaitHandoffRecoveryTerminal(transactionId)
                                } ?: org.michimusic.player.HandoffRecoveryState.UNKNOWN
                            } catch (cancelled: CancellationException) {
                                retireIfOwned("Recuperación sensible interrumpida; reproducción no certificada")
                                throw cancelled
                            }
                            if (terminal == org.michimusic.player.HandoffRecoveryState.UNKNOWN) {
                                // No verifiable terminal (registry expired or the service was
                                // recreated). Resolve the pending message instead of claiming.
                                retireIfOwned("Recuperación sensible sin resultado verificable; reproducción no certificada")
                                return@launch
                            }
                            // A new selection, authority or route generation owns the session
                            // now; the old terminal must not describe it.
                            if (!awaited.stillDescribes(_sessionState.value, _sessionEpoch.get(),
                                    audioController?.isSelectionCurrent(awaited.selectionGeneration ?: -1L) == true)) {
                                retireIfOwned("Selección sustituida; recuperación sensible no certificada")
                                return@launch
                            }
                            // Only the owning selection may be opened, and only by a
                            // Play the transaction really dispatched: a rejected,
                            // revoked, cancelled or failed recovery is not a resume.
                            if (generation != null &&
                                terminal == org.michimusic.player.HandoffRecoveryState.DISPATCHED) {
                                audioController?.onHandoffRecoveryDispatched(generation)
                            }
                            val suffix = when (terminal) {
                                org.michimusic.player.HandoffRecoveryState.DISPATCHED ->
                                    "Play despachado por la transacción autorizada; reproducción no certificada"
                                org.michimusic.player.HandoffRecoveryState.CANCELLED ->
                                    "Recuperación sensible cancelada; no se reprodujo"
                                org.michimusic.player.HandoffRecoveryState.REVOKED ->
                                    "Recuperación sensible revocada; no se reprodujo"
                                org.michimusic.player.HandoffRecoveryState.FAILED ->
                                    "Recuperación sensible fallida; no se reprodujo"
                                org.michimusic.player.HandoffRecoveryState.REJECTED ->
                                    "Recuperación sensible rechazada; no se reprodujo"
                                org.michimusic.player.HandoffRecoveryState.UNKNOWN -> return@launch
                            }
                            // Owned write: never clobber a newer status that no longer
                            // belongs to this pending transaction.
                            retireIfOwned("tx $transactionId · $suffix")
                        }
                    }
                    return@launch
                }
                finishHandoff(UI9HandoffKind.LOCAL_PREPARED, true, "Cola preparada en el teléfono; reproducción no certificada")
            }
        } else if (target.type == EndpointType.STREAM_RECEIVER || target.capabilities.contains("AUDIO_OUTPUT")) {
            // Handoff Local -> Remote
            val prevEp = _sessionState.value.activeEndpoint
            if (prevEp.id != target.id && (prevEp.type == EndpointType.STREAM_RECEIVER || prevEp.capabilities.contains("AUDIO_OUTPUT"))) {
                val prevClient = currentClient(prevEp.id)
                val prevTok = activeReceiverSessionToken
                scope.launch(ioDispatcher) {
                    prevClient?.deleteReceiverLiteSession(prevTok)
                }
                stopRtpWifiLease()
                rtpAudioSender.stop()
                activeRtpSenderGeneration = 0L
                activeReceiverSessionId = null
                activeReceiverSessionToken = null
                activeReceiverEffective = null
                receiverHeartbeatJob?.cancel()
                formatObserverJob?.cancel()
                formatObserverJob = null
            }

            // Canonical ReceiverLite protocol for Michi Stream
            val client = currentClient(target.id)
            if (client == null) {
                onResult(false, "No hay conexión activa con ${target.name}")
                return
            }

            val receiverTransfer = UI9RemoteOperationOwner(currentSessionEpoch, prevEp.id, client, _activeQueuePlaybackOp.get())
            fun receiverTransferCurrent() = receiverTransfer.current(currentSessionEpoch,
                _sessionState.value.activeEndpoint.id, currentClient(target.id), _activeQueuePlaybackOp.get())
            scope.launch {
                if (!receiverTransferCurrent()) {
                    finishHandoff(UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; sesión no instalada")
                    return@launch
                }
                val targetHost = client.baseUrl.substringAfter("://").substringBefore(":")
                val sInfo = runCatching { client.getServerInfo().getOrNull() }.getOrNull()
                if (!receiverTransferCurrent()) {
                    finishHandoff(UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; negociación retirada")
                    return@launch
                }
                
                val sourceFormat = org.michimusic.player.PlayerDependencies.getActivePcmFormat()
                if (sourceFormat == null) {
                    onResult(false, "Esperando formato de audio del reproductor local")
                    return@launch
                }

                val req = org.michimusic.link.audio.AudioProfileNegotiator.negotiate(
                    capabilities = sInfo?.audio,
                    sourceFormat = sourceFormat,
                    preferredVolume = _sessionState.value.remoteVolume
                )

                if (req == null) {
                    onResult(false, "Formato de audio (${sourceFormat.codec} ${sourceFormat.sampleRate}Hz/${sourceFormat.bitDepth}bit/${sourceFormat.channels}ch) no soportado por el receptor")
                    return@launch
                }

                if (!receiverTransferCurrent()) {
                    finishHandoff(UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; sesión no instalada")
                    return@launch
                }
                client.createReceiverLiteSessionOwned(req, ::receiverTransferCurrent).onSuccess { sessionResp ->
                    if (!receiverTransferCurrent()) {
                        // Do not install PCM or issue a cleanup through a retired connection.
                        // The remote lease expires according to the existing protocol.
                        finishHandoff(UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; sesión no instalada")
                        return@onSuccess
                    }
                    val eff = sessionResp.effective
                    // Strict verification: effective parameters must match real audio source format
                    if (eff.sampleRate != sourceFormat.sampleRate ||
                        eff.bitDepth != sourceFormat.bitDepth ||
                        eff.channels != sourceFormat.channels ||
                        !eff.codec.equals(sourceFormat.codec, ignoreCase = true)) {
                        scope.launch(ioDispatcher) {
                            client.deleteReceiverLiteSession(sessionResp.sessionToken)
                        }
                        onResult(false, "Incompatibilidad de formato: receptor requiere ${eff.codec} ${eff.sampleRate}Hz/${eff.bitDepth}bit")
                        return@onSuccess
                    }

                    if (sessionResp.sessionId.isBlank() || sessionResp.sessionToken.isBlank()) {
                        onResult(false, "El receptor no devolvió una sesión verificable")
                        return@onSuccess
                    }
                    val rtpOwner = UI9ReceiverSessionOwner(currentSessionEpoch, target.id, client,
                        sessionResp.sessionId, sessionResp.sessionToken)
                    ui9BindReceiverRtpError(rtpOwner)
                    // 1. Start and verify RTP sender before activating PCM tap
                    rtpAudioSender.start(
                        targetHost = targetHost,
                        effective = sessionResp.effective,
                        scope = scope
                    )
                    val senderGeneration = rtpAudioSender.currentSenderGeneration

                    if (!rtpAudioSender.isActive || senderGeneration <= 0L) {
                        rtpAudioSender.stop()
                        scope.launch(ioDispatcher) {
                            client.deleteReceiverLiteSession(sessionResp.sessionToken)
                        }
                        onResult(false, "No se pudo inicializar la transmisión RTP hacia $targetHost:${eff.streamPort}")
                        return@onSuccess
                    }
                    activeRtpSenderGeneration = senderGeneration

                    activeReceiverSessionId = sessionResp.sessionId
                    activeReceiverSessionToken = sessionResp.sessionToken
                    activeReceiverEffective = sessionResp.effective
                    currentReceiverSequence = 1L
                    beginRtpWifiLease(target.id, sessionResp.sessionId)

                    // 2. Only once RTP is active, start PCM tap
                    val pcmSenderGeneration = activeRtpSenderGeneration
                    org.michimusic.player.PlayerDependencies.startPcmStreaming(
                        listener = rtpAudioSender.capturePcmSink(),
                        sessionToken = sessionResp.sessionToken,
                    )

                    // If queue is populated and not playing, start local playback pipeline so PCM flows
                    if (audioController?.state?.value?.isPlaying == false && _sessionState.value.queue.isNotEmpty()) {
                        audioController.resumeAutomatically()
                    }

                    isRemoteSelected = true
                    _sessionState.value = _sessionState.value.copy(
                        activeEndpoint = target,
                        isRemoteActive = true,
                    )

                    val installedEpoch = currentSessionEpoch
                    fun installedReceiverCurrent() = receiverRenegotiation == null && isRemoteSelected && currentSessionEpoch == installedEpoch &&
                        _sessionState.value.activeEndpoint.id == target.id && activeReceiverSessionId == sessionResp.sessionId &&
                        activeReceiverSessionToken == sessionResp.sessionToken && currentClient(target.id) === client
                    receiverHeartbeatJob?.cancel()
                    val intervalMs = (sessionResp.leaseSeconds / 3).coerceAtLeast(1) * 1000L
                    receiverHeartbeatJob = scope.launch(ioDispatcher) {
                        while (isActive) {
                            delay(intervalMs)
                            val sequence = withContext(Dispatchers.Main.immediate) {
                                if (installedReceiverCurrent()) currentReceiverSequence++ else null
                            } ?: break
                            val hbResult = client.sendReceiverLiteHeartbeat(
                                sessionId = sessionResp.sessionId,
                                sequence = sequence,
                                sessionToken = sessionResp.sessionToken
                            )
                            if (hbResult.isFailure) {
                                val err = hbResult.exceptionOrNull()
                                if (err is org.michimusic.link.errors.LinkException.Unauthorized ||
                                    err is org.michimusic.link.errors.LinkException.Revoked ||
                                    err is org.michimusic.link.errors.LinkException.SessionConflict ||
                                    err is org.michimusic.link.errors.LinkException.ServerError) {
                                    withContext(Dispatchers.Main.immediate) {
                                        if (installedReceiverCurrent()) selectLocalEndpoint()
                                    }
                                    break
                                }
                            }
                        }
                    }

                    // 3. Observe runtime PCM format changes during live session
                    formatObserverJob?.cancel()
                    formatObserverJob = scope.launch {
                        org.michimusic.player.PlayerDependencies.pcmFormatFlow.collect { newFormat ->
                            if (newFormat == null || receiverRenegotiation != null || !isRemoteSelected ||
                                _sessionState.value.activeEndpoint.id != target.id ||
                                activeReceiverSessionId != sessionResp.sessionId ||
                                activeReceiverSessionToken != sessionResp.sessionToken) return@collect
                            val currentEffective = activeReceiverEffective ?: return@collect
                            val matches = newFormat.sampleRate == currentEffective.sampleRate &&
                                newFormat.bitDepth == currentEffective.bitDepth &&
                                newFormat.channels == currentEffective.channels &&
                                newFormat.codec.equals(currentEffective.codec, ignoreCase = true)
                            if (!matches) {
                                handleDynamicReceiverFormatChange(target, client, targetHost, newFormat)
                            } else {
                                // Processor reset or track transition re-negotiating identical PCM format.
                                // The active receiver session remains valid; unlock tap and resume transmission.
                                org.michimusic.player.PlayerDependencies.resumePcmStreaming(
                                    format = org.michimusic.core.models.PcmFormat(
                                        sampleRate = currentEffective.sampleRate,
                                        channels = currentEffective.channels,
                                        bitDepth = currentEffective.bitDepth,
                                        codec = currentEffective.codec,
                                    ),
                                    sessionToken = activeReceiverSessionToken,
                                )
                            }
                        }
                    }

                    finishHandoff(UI9HandoffKind.RECEIVER_STARTED, true,
                        "Sesión RTP iniciada en ${target.name}; salida física no confirmada")
                }.onFailure { err ->
                    if (!receiverTransferCurrent()) {
                        finishHandoff(UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; fallo anterior retirado")
                        return@onFailure
                    }
                    // Honest UI & Sink safety: Do not leave local audio in an inconsistent state on failure
                    org.michimusic.player.PlayerDependencies.stopPcmStreaming()
                    onResult(false, "Fallo al crear sesión ReceiverLite en ${target.name}: ${err.message}")
                }
            }
        } else {
            // Handoff Local -> Remote Playback Host (SERVER / DESKTOP_PLAYER)
            val client = currentClient(target.id)

            if (client == null) {
                onResult(false, "No hay conexión activa con ${target.name}")
                return
            }

            fun handoffPresentation(): ActivePlaybackPresentation {
                val live = currentTransportPresentation()
                return if (live.queueIndex !in live.queue.indices && live.queue.isNotEmpty() && live.currentTrack == null)
                    live.copy(queueIndex = 0, currentTrack = live.queue.first()) else live
            }
            val origin = handoffPresentation()
            val snapshot = UI9HandoffSource.capture(origin)
            if (snapshot == null || origin.transportLoading || origin.isStreamReceiver ||
                (origin.isRemoteActive && origin.isPlaying)) {
                onResult(false, "El origen no está preparado para un traspaso verificable; detén la salida remota activa primero")
                return
            }
            val intent = reserveQueuePlayback()
            val q = origin.queue.toList()
            val idx = snapshot.index
            val sourceModeSequence = localModeSequence
            fun currentIntent() = isQueuePlaybackCurrent(intent.operationId, intent.epoch, intent.endpointId) &&
                sourceModeSequence == localModeSequence &&
                (!origin.isRemoteActive || intent.remoteCurrent(ui9RemoteCommandGeneration))
            fun current() = currentIntent() && currentClient(target.id) === client
            fun exactSource() = current() && snapshot.matches(handoffPresentation())
            // Obsolete callbacks must not close a newer dialog. Finish the intelligence
            // fence without publishing a result to the retired UI owner.
            fun abandoned() {
                if (currentIntent()) {
                    onResult(false, "El origen o la conexión cambió; vuelve a iniciar el traspaso")
                    return
                }
                finishHandoff(UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; resultado anterior retirado")
            }
            scope.launch {
                if (!exactSource()) { abandoned(); return@launch }
                val probeSt = runCatching { client.getPlaybackState().getOrNull() }.getOrNull()
                if (!current()) { abandoned(); return@launch }
                val probeQ = runCatching { client.getQueue().getOrNull() }.getOrNull()
                if (!exactSource()) { abandoned(); return@launch }
                if (probeQ == null) {
                    onResult(false, "No se pudo verificar la cola de ${target.name}; no se modificó su estado")
                    return@launch
                }
                val probeAuthority = remoteQueueAuthority(target, probeQ, probeSt)
                when (probeAuthority) {
                    RemoteQueueAuthority.MODERN_DEGRADED -> {
                        onResult(false, "El host declara una cola degradada o contradictoria; no se modificó su estado")
                        return@launch
                    }
                    RemoteQueueAuthority.UNKNOWN -> {
                        onResult(false, "El host no acreditó una autoridad de cola moderna ni legacy; no se transfirió la cola")
                        return@launch
                    }
                    else -> Unit
                }
                if (probeAuthority == RemoteQueueAuthority.LEGACY_DEMONSTRATED) {
                    // Legacy host: no versioned queue identity is available. Map each
                    // source row by streaming id or a unique catalog match, then require
                    // the server ACK and any preflight confirmation. Never claim exact
                    // readback or physical playback that the host cannot prove.
                    val legacyMapped = ArrayList<Track>(q.size)
                    for (track in q) {
                        if (!current()) { abandoned(); return@launch }
                        val direct = ui9HostOwnsTrack(
                            ui9ActionIdentity(track), target.id, ui9HostTrackUri(target.id, track.id),
                        )
                        val candidates = if (direct || !ui9HasHandoffDigest(track.contentHash)) emptyList()
                            else client.search(track.title).getOrNull().orEmpty()
                        if (!current()) { abandoned(); return@launch }
                        val remoteId = ui9HandoffCatalogId(
                            track, target.id, ui9HostTrackUri(target.id, track.id), candidates,
                        )
                        if (remoteId == null) {
                            onResult(false, "No se pudo verificar una canción del catálogo de ${target.name}; no se transfirió la cola")
                            return@launch
                        }
                        legacyMapped.add(track.copy(id = remoteId, source = TrackSource.STREAMING,
                            sourceId = target.id, filepath = ui9HostTrackUri(target.id, remoteId)))
                    }
                    val remoteOccupied = probeQ.tracks.isNotEmpty() || probeSt?.playing == true ||
                        probeSt?.effectiveState == "playing"
                    if (remoteOccupied) {
                        if (origin.isPlaying) {
                            onResult(false, "El host ya tiene una cola. Pausa el origen antes de confirmar el reemplazo")
                            return@launch
                        }
                        var attached = false
                        val attachEpoch = currentSessionEpoch
                        receiptEpoch = attachEpoch + if (_sessionState.value.activeEndpoint.id == target.id && isRemoteSelected) 0L else 1L
                        attachRemote(target) { success, _ -> attached = success }
                        if (!attached && currentSessionEpoch == attachEpoch) receiptEpoch = attachEpoch
                        if (!attached || _sessionState.value.activeEndpoint.id != target.id) {
                            onResult(false, "No se pudo abrir la confirmación del host")
                            return@launch
                        }
                        val decision = RemoteQueuePreflightPolicy.evaluate(
                            destinationId = target.id, destinationName = target.name,
                            remoteQueueSize = probeQ.tracks.size,
                            remoteActiveTrackTitle = probeQ.tracks.getOrNull(probeSt?.queueIndex ?: -1)?.title
                                ?: probeSt?.trackId,
                            remotePlaying = probeSt?.effectiveState == "playing" || probeSt?.playing == true,
                            proposedTracks = legacyMapped, proposedStartIndex = idx,
                            sessionEpoch = _sessionEpoch.get(), snapshotFingerprint = ui9HostQueueFingerprint(probeQ))
                        if (decision is RemoteQueuePreflightDecision.ConfirmationRequired) {
                            _issuedTickets.values.removeIf { it.endpointId == target.id }
                            if (currentClient(target.id) !== client) {
                                onResult(false, "La conexión del host cambió; vuelve a iniciar el traspaso")
                                return@launch
                            }
                            ui9ConfirmationBinding.issue(decision.ticket, client)
                            _issuedTickets[decision.ticket.ticketId] = decision.ticket
                            _pendingQueueConfirmation.value = decision
                            finishHandoff(UI9HandoffKind.CONFIRMATION_REQUIRED, true,
                                "Control del host abierto; transferencia pendiente de confirmación")
                        } else onResult(false, "No se pudo preparar la confirmación del host")
                        return@launch
                    }
                    val request = org.michimusic.link.dto.QueueTransferRequest(
                        trackIds = legacyMapped.map { it.id }, currentIndex = idx,
                        positionMs = currentTransportPresentation().position, source = "local",
                        queueId = probeQ.queueId.ifBlank { null },
                        expectedQueueVersion = probeQ.queueVersion,
                        serverBootId = probeQ.serverBootId.ifBlank { null },
                    )
                    val sent = client.transferQueue(request)
                    val accepted = sent.getOrNull()?.let { it.success && it.accepted != false } == true
                    if (!accepted) {
                        onResult(false, "No se confirmó la transferencia a ${target.name}")
                        return@launch
                    }
                    // G3/K35: an ACK is not transfer proof. Read the installed queue,
                    // then require the destination to play it before interrupting the
                    // source. A readback without playback is not a completed handoff.
                    var readQueue = runCatching { client.getQueue().getOrNull() }.getOrNull()
                    if (!current()) { abandoned(); return@launch }
                    val queueExact = readQueue != null &&
                        readQueue.effectiveTracks.map { it.trackId } == legacyMapped.map { it.id } &&
                        readQueue.currentIndex == idx && idx in legacyMapped.indices
                    if (!queueExact) {
                        onResult(false, "El host no acreditó la cola transferida; el origen permanece activo")
                        return@launch
                    }
                    if (origin.isPlaying) {
                        val play = client.sendPlaybackCommand("play")
                        if (!current()) { abandoned(); return@launch }
                        if (play.isFailure) {
                            onResult(false, "El host no confirmó la reproducción; el origen permanece activo")
                            return@launch
                        }
                    }
                    var readState = runCatching { client.getPlaybackState().getOrNull() }.getOrNull()
                    if (!current()) { abandoned(); return@launch }
                    readQueue = runCatching { client.getQueue().getOrNull() }.getOrNull()
                    if (!current()) { abandoned(); return@launch }
                    val readTracks = readQueue?.effectiveTracks?.map { it.trackId }.orEmpty()
                    // K40: an unknown index or blank active identity is not a
                    // verified occurrence. Use the canonical observed index and
                    // require the destination's active row, position and state.
                    val readIndex = if (readState != null && readQueue != null) {
                        ui9RemoteObservedIndex(readState, readQueue)
                    } else -1
                    val readCurrent = readState?.effectiveTrackId.orEmpty()
                    val destinationPlaying = readState?.effectiveState == "playing" || readState?.playing == true
                    val readPosition = readState?.effectivePosition ?: -1L
                    val positionWithinTolerance = readPosition >= 0L && origin.position >= 0L &&
                        kotlin.math.abs(readPosition - origin.position) <= 3_000L
                    val destinationProven = readState != null && readQueue != null &&
                        readTracks == legacyMapped.map { it.id } &&
                        readIndex == idx &&
                        readCurrent == legacyMapped[idx].id &&
                        (!origin.isPlaying || destinationPlaying) && positionWithinTolerance
                    if (!destinationProven) {
                        onResult(false, "El host no acreditó la reproducción transferida; el origen permanece activo")
                        return@launch
                    }
                    if (origin.endpoint.isLocal) audioController?.pause()
                    var attached = false
                    val attachEpoch = currentSessionEpoch
                    receiptEpoch = attachEpoch + if (_sessionState.value.activeEndpoint.id == target.id && isRemoteSelected) 0L else 1L
                    attachRemote(target) { success, _ -> attached = success }
                    if (!attached && currentSessionEpoch == attachEpoch) receiptEpoch = attachEpoch
                    if (!attached || _sessionState.value.activeEndpoint.id != target.id) {
                        if (origin.endpoint.isLocal && origin.isPlaying) audioController?.resumeAutomatically()
                        onResult(false, "La cola se transfirió, pero no se pudo seleccionar ${target.name}")
                        return@launch
                    }
                    finishHandoff(UI9HandoffKind.NOT_VERIFIED, true,
                        "Cola transferida a ${target.name}; confirmación exacta no disponible")
                    return@launch
                }
                val mapped = ArrayList<Track>(q.size)
                for (track in q) {
                    if (!current()) { abandoned(); return@launch }
                    val direct = ui9HostOwnsTrack(ui9ActionIdentity(track), target.id, ui9HostTrackUri(target.id, track.id))
                    // No title-only authorization, no extra scan or hashing of local media.
                    val candidates = if (direct || !ui9HasHandoffDigest(track.contentHash)) emptyList()
                        else client.search(track.title).getOrNull().orEmpty()
                    if (!current()) { abandoned(); return@launch }
                    val id = ui9HandoffCatalogId(track, target.id, ui9HostTrackUri(target.id, track.id), candidates)
                    if (id == null) {
                        onResult(false, "No se pudo verificar una canción del catálogo de ${target.name}; no se transfirió la cola")
                        return@launch
                    }
                    // A confirmation must authorize the target identity, not a local URI
                    // with a substituted ID. Local metadata is retained only for display.
                    mapped.add(track.copy(id = id, source = TrackSource.STREAMING,
                        sourceId = target.id, filepath = ui9HostTrackUri(target.id, id)))
                }
                if (!exactSource()) { abandoned(); return@launch }
                val remoteSt = client.getPlaybackState().getOrNull()
                if (!current()) { abandoned(); return@launch }
                val remoteQ = client.getQueue().getOrNull()
                if (!exactSource()) { abandoned(); return@launch }
                if (remoteSt == null || remoteQ == null || !ui9RemoteQueueCompatible(remoteSt, remoteQ) ||
                    remoteSt.effectiveState !in setOf("playing", "paused", "stopped")) {
                    onResult(false, "No se pudo comprobar el estado de ${target.name}; no se modificó su cola")
                    return@launch
                }
                val destinationRevision = remoteQ.ui9Revision
                if (destinationRevision?.valid() != true) {
                    onResult(false, "El destino no ofrece revisión verificable; no se transfirió la cola")
                    return@launch
                }
                val remoteOccupied = remoteQ.tracks.isNotEmpty() || remoteSt.effectiveState == "playing" || remoteSt.playing
                if (remoteOccupied) {
                    if (origin.isPlaying) {
                        onResult(false, "El host ya tiene una cola. Pausa el origen antes de confirmar el reemplazo")
                        return@launch
                    }
                    // The existing dialog is host-scoped. Attach control first, so the
                    // ticket belongs to the actual new epoch; no transfer is performed.
                    var attached = false
                    val attachEpoch = currentSessionEpoch
                    receiptEpoch = attachEpoch + if (_sessionState.value.activeEndpoint.id == target.id && isRemoteSelected) 0L else 1L
                    attachRemote(target) { success, _ -> attached = success }
                    if (!attached && currentSessionEpoch == attachEpoch) receiptEpoch = attachEpoch
                    if (!attached || _sessionState.value.activeEndpoint.id != target.id) {
                        onResult(false, "No se pudo abrir la confirmación del host")
                        return@launch
                    }
                    val decision = RemoteQueuePreflightPolicy.evaluate(
                        destinationId = target.id, destinationName = target.name,
                        remoteQueueSize = remoteQ.tracks.size,
                        remoteActiveTrackTitle = remoteQ.tracks.getOrNull(remoteSt.queueIndex)?.title ?: remoteSt.trackId,
                        remotePlaying = remoteSt.effectiveState == "playing" || remoteSt.playing,
                        proposedTracks = mapped, proposedStartIndex = idx,
                        sessionEpoch = _sessionEpoch.get(), snapshotFingerprint = ui9HostQueueFingerprint(remoteQ))
                    if (decision is RemoteQueuePreflightDecision.ConfirmationRequired) {
                        _issuedTickets.values.removeIf { it.endpointId == target.id }
                        if (currentClient(target.id) !== client) {
                            onResult(false, "La conexión del host cambió; vuelve a iniciar el traspaso")
                            return@launch
                        }
                        ui9ConfirmationBinding.issue(decision.ticket, client)
                        _issuedTickets[decision.ticket.ticketId] = decision.ticket
                        _pendingQueueConfirmation.value = decision
                        finishHandoff(UI9HandoffKind.CONFIRMATION_REQUIRED, true,
                            "Control del host abierto; transferencia pendiente de confirmación")
                    } else onResult(false, "No se pudo preparar la confirmación del host")
                    return@launch
                }
                // Recheck the exact destination revision; the producer enforces it atomically.
                val liveSt = client.getPlaybackState().getOrNull()
                if (!current()) { abandoned(); return@launch }
                val liveQ = client.getQueue().getOrNull()
                if (!exactSource()) { abandoned(); return@launch }
                if (liveSt == null || liveQ == null || !ui9HandoffTargetIdle(liveSt, liveQ) ||
                    !destinationRevision.exact(liveQ.ui9Revision) || !ui9RemoteQueueCompatible(liveSt, liveQ) ||
                    ui9HostQueueFingerprint(liveQ) != ui9HostQueueFingerprint(remoteQ)) {
                    onResult(false, "La cola del host cambió; vuelve a iniciar el traspaso")
                    return@launch
                }
                val pos = currentTransportPresentation().position
                if (pos < 0L || !exactSource()) { abandoned(); return@launch }
                val req = org.michimusic.link.dto.QueueTransferRequest(
                    trackIds = mapped.map { it.id }, currentIndex = idx, positionMs = pos,
                    source = "local", queueId = destinationRevision.queueId,
                    expectedQueueVersion = destinationRevision.version, serverBootId = destinationRevision.bootId)
                val sent = client.transferQueue(req)
                if (!current()) { abandoned(); return@launch }
                if (!ui9TransferAccepted(sent.getOrNull())) {
                    onResult(false, "No se confirmó la transferencia a ${target.name}")
                    return@launch
                }
                val observedSt = client.getPlaybackState().getOrNull()
                if (!current()) { abandoned(); return@launch }
                val observedQ = client.getQueue().getOrNull()
                if (!exactSource()) { abandoned(); return@launch }
                if (observedSt == null || observedQ == null ||
                    !ui9HandoffReadbackMatches(mapped.map { it.id }, idx, observedSt, observedQ) ||
                    !org.michimusic.link.dto.ui9TransferRevision(destinationRevision, sent.getOrNull(),
                        mapped.map { row -> row.id }, idx, pos, observedQ.ui9Revision)) {
                    onResult(false, "Cola enviada, pero la pista seleccionada no está confirmada; origen sin cambios")
                    return@launch
                }
                // Keep the previous audio path until an exact destination observation.
                // Do not call play on an arbitrary queue or report physical audio.
                if ((observedSt.effectiveState == "playing") != origin.isPlaying ||
                    observedSt.effectiveState !in setOf("playing", "paused", "stopped")) {
                    onResult(false, "Cola exacta preparada en ${target.name}; estado de reproducción diferente al solicitado")
                    return@launch
                }
                if (origin.endpoint.isLocal) audioController?.pause()
                var attached = false
                val attachEpoch = currentSessionEpoch
                receiptEpoch = attachEpoch + if (_sessionState.value.activeEndpoint.id == target.id && isRemoteSelected) 0L else 1L
                attachRemote(target) { success, _ -> attached = success }
                if (!attached && currentSessionEpoch == attachEpoch) receiptEpoch = attachEpoch
                if (attached) {
                    applyRemoteState(null, observedSt, observedQ, target.id)
                    val ids = mapped.map { it.id }
                    val explicit = observedQ.queueId.isNotBlank() && observedQ.queueId == observedSt.queueId &&
                        observedQ.currentIndex == idx && observedSt.queueIndex == idx &&
                        ids.count { it == ids[idx] } == 1 && observedSt.positionMs == pos &&
                        observedSt.ui9Fields?.playing == origin.isPlaying
                    val intentAtReadback = _activeQueuePlaybackOp.get()
                    val sequenceAtReadback = localModeSequence
                    finishHandoff(UI9HandoffKind.HOST_OBSERVED, true,
                        "Cola y canción verificadas en ${target.name}; salida física no confirmada") {
                        val actual = _sessionState.value
                        explicit && currentClient(target.id) === client &&
                            _activeQueuePlaybackOp.get() == intentAtReadback && localModeSequence == sequenceAtReadback &&
                            actual.isRemoteActive && actual.activeEndpoint.id == target.id && actual.queueIndex == idx &&
                            actual.queue.map { it.id } == ids && actual.currentTrack?.id == ids[idx] &&
                            actual.isPlaying == origin.isPlaying
                    }
                } else onResult(false, "Cola enviada, pero no se pudo asumir el control de ${target.name}")
            }
        }
    }

    private fun receiverCommandStamp(): UI9ReceiverCommandStamp = UI9ReceiverCommandStamp(
        _sessionEpoch.get(), _sessionState.value.activeEndpoint.id, activeReceiverSessionToken,
    )

    private fun isReceiverCommandCurrent(stamp: UI9ReceiverCommandStamp): Boolean =
        stamp.matches(receiverCommandStamp(), _sessionState.value.isRemoteActive)

    private fun hostTransportCurrent(stamp: UI9HostStamp): Boolean =
        isRemotePlaybackHost && _sessionEpoch.get() == stamp.epoch &&
            _sessionState.value.activeEndpoint.id == stamp.endpointId

    private fun hostSnapshot(dto: PlaybackStateDto): UI9HostSnapshot = UI9HostSnapshot(
        playing = dto.ui9Fields?.playing, shuffle = dto.ui9Fields?.shuffle, repeat = dto.ui9Fields?.repeat,
    )

    private fun ui9EmitRemoteVisualNotice(origin: UI9TransportOrigin, record: RemoteCommandRecord,
        status: RemoteCommandStatus, action: UI9TransportAction?) {
        if (origin != UI9TransportOrigin.MINI_PLAYER) return
        val kind = when (status) {
            RemoteCommandStatus.REJECTED, RemoteCommandStatus.FAILED,
            RemoteCommandStatus.UNSUPPORTED, RemoteCommandStatus.DISCONNECTED -> UI9VisualNoticeKind.REJECTED_REMOTE
            RemoteCommandStatus.ACCEPTED, RemoteCommandStatus.UNKNOWN_OUTCOME,
            RemoteCommandStatus.TIMED_OUT, RemoteCommandStatus.CONFLICT -> UI9VisualNoticeKind.UNVERIFIED_REMOTE
            else -> return
        }
        val eventKey = ui9RemoteVisualEventKey(record.copy(status = status))
        _ui9VisualNotice.tryEmit(UI9VisualNoticeEvent(eventKey, sessionOwner = record.epoch,
            epoch = record.epoch, endpointId = record.endpointId, kind = kind, action = action,
            sequence = localModeSequence))
    }

    private fun enqueueHostTransport(action: UI9HostAction, value: Int? = null, feedbackTicket: UI9FeedbackTicket? = null,
                                     origin: UI9TransportOrigin = UI9TransportOrigin.OTHER,
                                     transportAction: UI9TransportAction? = null): Boolean {
        val endpointId = _sessionState.value.activeEndpoint.id
        val client = currentClient(endpointId)
        val stamp = UI9HostStamp(_sessionEpoch.get(), endpointId, client)
        if (!hostTransportCurrent(stamp) || client == null) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "Control remoto no disponible")
            return false
        }
        // Do not race a command already dispatched by a different operation.
        // FIFO transport commands still share their lane.
        if (_sessionState.value.lastRemoteCommand?.let { it.status == RemoteCommandStatus.PENDING &&
                it.epoch == stamp.epoch && it.endpointId == stamp.endpointId &&
                !it.action.startsWith("ui9_transport_") } == true) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "Espera a que termine la operación remota activa")
            return false
        }
        ui9RetireRemoteSeek()
        val queueIntent = _activeQueuePlaybackOp.get()
        val admitted = hostTransportLane.submit(onAdmitted = ::ui9RemoteCommandAdmitted) { batch ->
            if (ui9TransportLeaseCurrent(stamp, _sessionEpoch.get(), _sessionState.value.activeEndpoint.id,
                    currentClient(endpointId), queueIntent, _activeQueuePlaybackOp.get()))
                executeHostTransport(stamp, action, value, batch, feedbackTicket, queueIntent, client,
                    origin, transportAction)
            else if (hostTransportCurrent(stamp) && queueIntent == _activeQueuePlaybackOp.get()) {
                _sessionState.value = _sessionState.value.copy(statusMessage = "La conexión cambió; orden no enviada")
            }
        }
        if (!admitted && hostTransportCurrent(stamp)) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "Cola de controles ocupada; vuelve a intentarlo")
        }
        return admitted
    }

    private suspend fun executeHostTransport(stamp: UI9HostStamp, action: UI9HostAction, value: Int?, batch: UI9HostBatch, feedbackTicket: UI9FeedbackTicket?, queueIntent: String?, client: LinkClient,
        origin: UI9TransportOrigin = UI9TransportOrigin.OTHER, transportAction: UI9TransportAction? = null) {
        if (!hostTransportCurrent(stamp) || !ui9TransportLeaseCurrent(stamp, _sessionEpoch.get(),
                _sessionState.value.activeEndpoint.id, currentClient(stamp.endpointId),
                queueIntent, _activeQueuePlaybackOp.get())) return
        // Do not steal the command record from a pending queue mutation.
        if (_sessionState.value.lastRemoteCommand?.let {
                it.epoch == stamp.epoch && it.endpointId == stamp.endpointId && it.status == RemoteCommandStatus.PENDING
            } == true) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "Espera a que termine la operación remota activa")
            return
        }
        val record = RemoteCommandRecord(endpointId = stamp.endpointId, epoch = stamp.epoch,
            action = "ui9_transport_${action.name.lowercase()}", status = RemoteCommandStatus.PENDING)
        ui9RemoteCommandAdmitted()
        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = record, statusMessage = "Orden de reproducción en curso")
        fun current() = hostTransportCurrent(stamp) && ui9RemoteCommandCurrent(record) &&
            ui9TransportLeaseCurrent(stamp, _sessionEpoch.get(), _sessionState.value.activeEndpoint.id,
                currentClient(stamp.endpointId), queueIntent, _activeQueuePlaybackOp.get())
        fun finish(status: RemoteCommandStatus, message: String? = null, param: String? = null,
                   definiteRejection: Boolean = false) {
            if (current()) {
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = record.copy(status = status, resultMessage = message, param = param),
                    statusMessage = message,
                )
                val observation = remoteObservationGeneration.get()
                if (ui9FeedbackAuthority.current(feedbackTicket)) ui9RemoteResultFeedback(status, definiteRejection)?.let { feedback ->
                    _ui9Feedback.tryEmit(UI9RemoteFeedbackEvent(record.commandId, stamp.epoch, stamp.endpointId, feedback,
                        feedbackTicket, queueIntent, proof = {
                            hostTransportCurrent(stamp) && currentClient(stamp.endpointId) === client &&
                                (definiteRejection || remoteObservationGeneration.get() == observation)
                        }))
                }
                ui9EmitRemoteVisualNotice(origin, record, status, transportAction)
                org.michimusic.player.UI9LocalDiagnostics.record(when (status) {
                    RemoteCommandStatus.CONFIRMED -> org.michimusic.player.UI9DiagnosticEvent.REMOTE_CONFIRMED
                    RemoteCommandStatus.ACCEPTED -> org.michimusic.player.UI9DiagnosticEvent.REMOTE_ACCEPTED
                    else -> org.michimusic.player.UI9DiagnosticEvent.REMOTE_UNCONFIRMED
                })
            }
        }
        hostTransportFence.incrementAndGet()
        try {
            val before = if (action.relativeField() != null) client.getPlaybackState().getOrNull()?.let(::hostSnapshot) else null
            if (!current()) return
            val command = batch.resolve(stamp, action, value, before)
            if (command == null) {
                finish(RemoteCommandStatus.REJECTED, "Estado remoto insuficiente o cambio previo aún no observado", definiteRejection = true)
                return
            }
            // Record the uncertain target before transport, including exceptions/timeouts.
            batch.finished(stamp, command, null)
            val result: Result<Any?> = when (command.wire) {
                "set_shuffle_mode" -> client.setQueueShuffle(command.value == 1)
                "set_repeat_mode" -> client.setQueueRepeatMode(ui9RepeatWire(requireNotNull(command.value)))
                else -> client.sendPlaybackCommand(command.wire)
            }
            if (!current()) return
            if (result.isFailure) {
                val (status, reason) = resolveFailureStatus(client, result)
                finish(status, reason, command.value?.toString())
                return
            }
            // Canonical mutation responses are causal evidence for absolute fields.
            // A contradictory readback still wins: never confirm a value the host
            // later reports differently.
            val responseField = when (val body = result.getOrNull()) {
                is org.michimusic.link.dto.QueueShuffleResponseDto ->
                    if (body.effectiveShuffle) 1 else 0
                is org.michimusic.link.dto.QueueRepeatResponseDto -> when (body.effectiveMode.trim().lowercase()) {
                    "off" -> 0
                    "one" -> 1
                    "all" -> 2
                    else -> null
                }
                else -> null
            }
            if (isLegacyQueueEndpoint()) {
                when (command.wire) {
                    "play" -> _sessionState.value = _sessionState.value.copy(
                        isPlaying = true,
                        statusMessage = "Orden de reproducción aceptada; confirmación exacta no disponible",
                    )
                    "pause" -> _sessionState.value = _sessionState.value.copy(
                        isPlaying = false,
                        statusMessage = "Pausa aceptada; confirmación exacta no disponible",
                    )
                }
            }
            // Readback is evidence of observed fields, not proof of physical audio or a unique skip.
            // Reuse the existing state/queue refresh for next/previous/stop, including paired hosts without SSE.
            if (command.field == null) {
                refreshRemotePlayback(client, null, stamp.endpointId, commandReadback = true, allowApply = ::current)
                if (!current()) return
                finish(RemoteCommandStatus.ACCEPTED, "Orden recibida; ejecución exacta no confirmada")
                return
            }
            val observedDto = client.getPlaybackState().getOrNull()
            if (!current()) return
            val observed = observedDto?.let(::hostSnapshot)
            batch.finished(stamp, command, observed, responseField)
            val readbackField = command.field?.let { observed?.value(it) }
            val confirmed = when {
                responseField != null -> responseField == command.value &&
                    (readbackField == null || readbackField == responseField)
                else -> command.observed(observed)
            }
            // Publish a coherent track/queue snapshot, never a play flag attributed to stale art.
            val queue = if (observedDto != null) client.getQueue().getOrNull() else null
            if (!current()) return
            if (observedDto != null) applyRemoteState(null, observedDto, queue, stamp.endpointId)
            finish(if (confirmed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                if (confirmed) "Estado del control verificado" else "Orden recibida; cambio todavía no observado", command.value?.toString())
        } catch (cancelled: CancellationException) {
            finish(RemoteCommandStatus.OBSOLETE, "Operación cancelada; estado remoto no confirmado")
            throw cancelled
        } catch (error: Exception) {
            val (status, reason) = resolveFailureStatus(client, Result.failure<Any?>(error))
            finish(status, reason)
        } finally {
            // A lost client/intent must not strand PENDING, nor overwrite a newer record.
            if (ui9RemoteCommandCurrent(record)) {
                _sessionState.value = _sessionState.value.copy(lastRemoteCommand = record.copy(
                    status = RemoteCommandStatus.OBSOLETE, resultMessage = "La autoridad cambió; resultado no confirmado"),
                    statusMessage = "La autoridad cambió; resultado no confirmado")
            }
            hostTransportFence.incrementAndGet()
        }
    }

    private fun receiverAuthority(): UI9ReceiverAuthority = UI9ReceiverAuthority(
        receiverCommandStamp(), activeReceiverSessionId.orEmpty(), _activeQueuePlaybackOp.get(),
    )

    private fun enqueueReceiverTransport(action: UI9ReceiverAction, feedbackTicket: UI9FeedbackTicket? = null,
                                         origin: UI9TransportOrigin = UI9TransportOrigin.OTHER): Boolean {
        receiverControlGeneration++
        // A command cannot be applied to a token being replaced. Even a rejected
        // press revokes automatic resume from the earlier format negotiation.
        if (receiverRenegotiation != null) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "Michi Stream está renegociando el formato; vuelve a pulsar al finalizar")
            return false
        }
        val queueIntent = _activeQueuePlaybackOp.get()
        val authority = receiverAuthority()
        if (!scope.isActive || !isStreamReceiver || !authority.valid || !isReceiverCommandCurrent(authority.stamp)) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "La sesión del receptor ya no está disponible")
            return false
        }
        val client = currentClient(authority.stamp.endpointId)
        val live = currentTransportPresentation()
        val observed = audioController?.verifiedPlayWhenReady(live.occurrenceId)
        val intent = receiverIntents.reserve(authority, action, observed, live.occurrenceId)
        if (intent == null) {
            _sessionState.value = _sessionState.value.copy(statusMessage = "Cola de controles ocupada o estado del motor no verificable")
            return false
        }
        // Enqueue on Main before returning from the gesture. Mutex waiters are FIFO;
        // a bounded ledger limits the number of waiting jobs. No persistent worker.
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withContext(Dispatchers.Main.immediate) {
                receiverTransportMutex.lock()
                try {
                    executeReceiverTransport(intent, client, feedbackTicket, queueIntent, origin)
                } finally {
                    receiverIntents.finish(intent)
                    receiverTransportMutex.unlock()
                }
            }
        }
        // Also release the receipt if cancelled before acquiring the mutex.
        job.invokeOnCompletion { receiverIntents.finish(intent) }
        return !job.isCancelled
    }

    private suspend fun executeReceiverTransport(intent: UI9ReceiverIntent, client: LinkClient?,
        feedbackTicket: UI9FeedbackTicket?, queueIntent: String?,
        origin: UI9TransportOrigin = UI9TransportOrigin.OTHER) {
        val authority = intent.authority
        fun ownerCurrent() = isStreamReceiver && authority == receiverAuthority() &&
            isReceiverCommandCurrent(authority.stamp) && currentClient(authority.stamp.endpointId) === client
        fun occurrenceCurrent() = intent.occurrence != null &&
            currentTransportPresentation().occurrenceId == intent.occurrence
        if (!intent.paused && !occurrenceCurrent()) {
            if (ownerCurrent()) _sessionState.value = _sessionState.value.copy(statusMessage = "La canción cambió; orden no enviada")
            return
        }
        if (!ownerCurrent()) return
        val state = _sessionState.value
        val active = state.lastRemoteCommand
        if (active?.status == RemoteCommandStatus.PENDING && active.epoch == authority.stamp.epoch &&
            active.endpointId == authority.stamp.endpointId) {
            _sessionState.value = state.copy(statusMessage = "Espera a que termine la operación remota activa")
            return
        }
        val record = RemoteCommandRecord(endpointId = authority.stamp.endpointId, epoch = authority.stamp.epoch,
            sessionId = authority.sessionId, action = "ui9_transport_receiver_${intent.action.name.lowercase()}",
            param = intent.paused.toString())
        ui9RemoteCommandAdmitted()
        _sessionState.value = state.copy(lastRemoteCommand = record, statusMessage = "Orden al receptor en curso")
        fun current() = ownerCurrent() && _sessionState.value.lastRemoteCommand?.let {
            it.commandId == record.commandId && it.status == RemoteCommandStatus.PENDING
        } == true
        fun finish(status: RemoteCommandStatus, message: String?) {
            if (current()) {
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = record.copy(status = status, resultMessage = message), statusMessage = message)
                if (ui9FeedbackAuthority.current(feedbackTicket)) ui9RemoteResultFeedback(status, false)?.let { feedback ->
                    _ui9Feedback.tryEmit(UI9RemoteFeedbackEvent(record.commandId, record.epoch, record.endpointId, feedback,
                        feedbackTicket, queueIntent, proof = { ownerCurrent() && occurrenceCurrent() &&
                            audioController?.verifiedPlayWhenReady(intent.occurrence) == !intent.paused }))
                }
                ui9EmitRemoteVisualNotice(origin, record, status, UI9TransportAction.PLAY_PAUSE)
            }
        }
        try {
            // Pause the decoder/PCM locally even if the remote acknowledgement is lost.
            // Stop keeps the negotiated PCM transport alive so a later Play can resume it.
            val controller = audioController
            var reset = intent.action != UI9ReceiverAction.STOP
            if (intent.paused) {
                org.michimusic.player.PlayerDependencies.pausePcmStreaming()
                controller?.pause()
                if (intent.action == UI9ReceiverAction.STOP && current()) {
                    reset = intent.occurrence?.let { controller?.seekToOccurrence(it, 0L) } == true
                }
            }
            if (!current()) return
            if (client == null) {
                finish(RemoteCommandStatus.DISCONNECTED, "Receptor no conectado; estado remoto no verificado")
                return
            }
            val response = client.patchReceiverLiteSession(
                org.michimusic.link.dto.ReceiverSessionPatchRequest(paused = intent.paused),
                sessionToken = requireNotNull(authority.stamp.token),
            )
            if (!current()) return
            if (response.isFailure) {
                val (status, reason) = resolveFailureStatus(client, response)
                finish(status, reason)
                return
            }
            val observed = response.getOrNull()
            if (observed == null || !ui9ReceiverAckMatches(intent, observed.sessionId, observed.ui9PausedObserved)) {
                finish(RemoteCommandStatus.ACCEPTED, "Orden recibida; sesión o estado del receptor no confirmados")
                return
            }
            if (!intent.paused) {
                if (!occurrenceCurrent()) {
                    finish(RemoteCommandStatus.ACCEPTED, "Receptor respondió; la canción cambió y el motor no se reanudó")
                    return
                }
                val format = activeReceiverEffective?.let { eff ->
                    org.michimusic.core.models.PcmFormat(sampleRate = eff.sampleRate, bitDepth = eff.bitDepth,
                        channels = eff.channels, codec = eff.codec)
                } ?: org.michimusic.player.PlayerDependencies.getActivePcmFormat()
                if (format == null || controller == null || !org.michimusic.player.PlayerDependencies.resumePcmStreaming(
                        format = format, sessionToken = authority.stamp.token)) {
                    finish(RemoteCommandStatus.FAILED, "No se pudo reanudar el transporte PCM; reproducción no confirmada")
                    return
                }
                if (!current()) return
                if (!occurrenceCurrent() || !controller.resumeVerifiedOutput(intent.occurrence)) {
                    if (current()) org.michimusic.player.PlayerDependencies.pausePcmStreaming()
                    finish(RemoteCommandStatus.FAILED, "El motor no autorizó reanudar la canción vigente")
                    return
                }
            }
            // The remote ACK names this session and its explicit paused field. Require
            // decoder readback of the same occurrence too; this is intent, NOT audible audio.
            val decoderIntent = controller?.verifiedPlayWhenReady(intent.occurrence)
            val confirmed = reset && occurrenceCurrent() && decoderIntent == !intent.paused
            finish(if (confirmed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                if (confirmed) "Intención de reproducción verificada en receptor y motor"
                else if (reset) "Orden aplicada al receptor; estado del motor por observar"
                else "Receptor pausado; no se verificó la posición inicial de la canción")
        } catch (cancelled: CancellationException) {
            finish(RemoteCommandStatus.OBSOLETE, "Orden al receptor cancelada; estado no confirmado")
            throw cancelled
        } catch (error: Exception) {
            finish(RemoteCommandStatus.FAILED, error.message ?: "Error de control del receptor")
        } finally {
            val last = _sessionState.value.lastRemoteCommand
            if (_sessionEpoch.get() == record.epoch && _sessionState.value.activeEndpoint.id == record.endpointId &&
                last?.commandId == record.commandId && last.status == RemoteCommandStatus.PENDING) {
                _sessionState.value = _sessionState.value.copy(lastRemoteCommand = record.copy(
                    status = RemoteCommandStatus.OBSOLETE, resultMessage = "Sesión cambiada; resultado no confirmado"),
                    statusMessage = "Sesión cambiada; resultado no confirmado")
            }
        }
    }

    fun play() {
        ui9RetireLocalQueueNotice()
        localModeSequence++
        ui9FeedbackAuthority.retire()
        when {
            isRemotePlaybackHost -> enqueueHostTransport(UI9HostAction.PLAY)
            isStreamReceiver -> enqueueReceiverTransport(UI9ReceiverAction.PLAY)
            _sessionState.value.isRemoteActive -> _sessionState.value = _sessionState.value.copy(
                statusMessage = "Destino de reproducción no verificable")
            else -> audioController?.play()
        }
    }

    fun pause() {
        // Absolute Pause supersedes a deferred selection before any IO resumes.
        // It cannot recall a mutation already dispatched to an external host.
        reserveQueuePlayback()
        localModeSequence++
        when {
            isRemotePlaybackHost -> enqueueHostTransport(UI9HostAction.PAUSE)
            isStreamReceiver -> enqueueReceiverTransport(UI9ReceiverAction.PAUSE)
            _sessionState.value.isRemoteActive -> _sessionState.value = _sessionState.value.copy(
                statusMessage = "Destino de reproducción no verificable")
            else -> audioController?.pause()
        }
    }

    fun stop() {
        reserveQueuePlayback()
        when {
            isRemotePlaybackHost -> enqueueHostTransport(UI9HostAction.STOP)
            isStreamReceiver -> enqueueReceiverTransport(UI9ReceiverAction.STOP)
            _sessionState.value.isRemoteActive -> _sessionState.value = _sessionState.value.copy(
                statusMessage = "Destino de reproducción no verificable")
            else -> {
                val occurrence = currentTransportPresentation().occurrenceId
                audioController?.pause()
                occurrence?.let { audioController?.seekToOccurrence(it, 0L) }
            }
        }
    }

    internal fun currentTransportPresentation(): ActivePlaybackPresentation = resolvePlaybackPresentation(
        _sessionState.value, audioController?.state?.value,
        runCatching { audioController?.selectionPending?.value }.getOrNull() == true,
        currentSessionEpoch,
        queueIntent = _activeQueuePlaybackOp.get(),
        validateQueueIntent = true,
    )

    private data class UI9OwnerSnapshot(
        val epoch: Long,
        val state: PlaybackSessionState,
        val local: org.michimusic.player.PlayerState?,
        val pending: Boolean,
        val queueIntent: String?,
    )

    private fun ui9CaptureOwnerOnce(): UI9OwnerSnapshot = UI9OwnerSnapshot(
        epoch = currentSessionEpoch,
        state = _sessionState.value,
        local = audioController?.state?.value,
        pending = runCatching { audioController?.selectionPending?.value }.getOrNull() == true,
        queueIntent = _activeQueuePlaybackOp.get(),
    )

    /**
     * One coherent publication point for MPX chrome/wrapper. Takes two complete
     * owner reads and requires epoch, both flows' references, pending state and
     * queue intent to agree; a capture crossing any owner change is discarded.
     */
    internal fun ui9CapturePlaybackPresentation(): UI9PlaybackCapture {
        repeat(3) {
            val before = ui9CaptureOwnerOnce()
            val after = ui9CaptureOwnerOnce()
            val epochAfter = currentSessionEpoch
            val stable = before.epoch == after.epoch && epochAfter == before.epoch &&
                before.state === after.state && before.local === after.local &&
                before.pending == after.pending && before.queueIntent == after.queueIntent
            if (stable) {
                val presentation = resolvePlaybackPresentation(
                    before.state, before.local, before.pending, before.epoch,
                    queueIntent = before.queueIntent, validateQueueIntent = true,
                )
                val emptyNotice = ui9EmptyPlaybackNotice(presentation.hasActiveTrack,
                    presentation.isRemoteActive, before.pending,
                    (before.local?.playbackStatus as? org.michimusic.player.PlaybackStatus.Error)?.message)
                val signalQueueEntryId = SignalTruthSurfaceReader.visibleQueueEntryId(
                    isRemoteHost = presentation.isRemoteActive && !presentation.isStreamReceiver,
                    currentTrackId = presentation.currentTrack?.id,
                    entries = before.local?.queueEntries.orEmpty(),
                    queueIndex = before.local?.queueIndex ?: -1,
                )
                return ui9BuildPlaybackCapture(before.epoch, before.state, presentation,
                    emptyNotice = emptyNotice, queueIntent = before.queueIntent, coherent = true,
                    seekTarget = ui9SeekTarget(before.epoch, before.state, before.local),
                    signalQueueEntryId = signalQueueEntryId)
            }
        }
        val snapshot = ui9CaptureOwnerOnce()
        val presentation = resolvePlaybackPresentation(
            snapshot.state, snapshot.local, snapshot.pending, snapshot.epoch,
            queueIntent = snapshot.queueIntent, validateQueueIntent = true,
        )
        val emptyNotice = ui9EmptyPlaybackNotice(presentation.hasActiveTrack,
            presentation.isRemoteActive, snapshot.pending,
            (snapshot.local?.playbackStatus as? org.michimusic.player.PlaybackStatus.Error)?.message)
        return ui9BuildPlaybackCapture(snapshot.epoch, snapshot.state, presentation,
            forceTemporalInvalid = true, emptyNotice = emptyNotice,
            queueIntent = snapshot.queueIntent, coherent = false, seekTarget = null,
            signalQueueEntryId = null)
    }

    internal fun dispatchTransportIfCurrent(expected: UI9TransportTarget?, action: UI9TransportAction,
                                            displayedPlaying: Boolean? = null,
                                            origin: UI9TransportOrigin = UI9TransportOrigin.OTHER): Boolean {
        val live = currentTransportPresentation()
        val liveTarget = ui9TransportTarget(currentSessionEpoch, live)
        val targetCurrent = expected != null && expected == liveTarget &&
            (if (action == UI9TransportAction.PLAY_PAUSE) displayedPlaying == live.isPlaying else true)
        if (!targetCurrent || !ui9TransportActionAuthorized(live, liveTarget, action)) {
            org.michimusic.player.UI9LocalDiagnostics.record(org.michimusic.player.UI9DiagnosticEvent.TRANSPORT_TARGET_REJECTED)
            // Only the same live target receives a notice; stale screens cannot publish.
            if (expected != null && expected == liveTarget) {
                _sessionState.value = _sessionState.value.copy(statusMessage = "El estado cambió; vuelve a pulsar el control")
            }
            return false
        }
        ui9RetireLocalQueueNotice()
        pendingLocalObservation = null
        val feedbackTicket = ui9FeedbackAuthority.reserve()
        if (isRemotePlaybackHost) return enqueueHostTransport(when (action) {
            UI9TransportAction.PLAY_PAUSE -> UI9HostAction.TOGGLE_PLAY
            UI9TransportAction.NEXT -> UI9HostAction.NEXT
            UI9TransportAction.PREVIOUS -> UI9HostAction.PREVIOUS
            UI9TransportAction.SHUFFLE -> UI9HostAction.TOGGLE_SHUFFLE
            UI9TransportAction.REPEAT -> UI9HostAction.CYCLE_REPEAT
        }, feedbackTicket = feedbackTicket, origin = origin, transportAction = action)
        if (isStreamReceiver && action == UI9TransportAction.PLAY_PAUSE)
            return enqueueReceiverTransport(UI9ReceiverAction.TOGGLE, feedbackTicket = feedbackTicket, origin = origin)
        if (action == UI9TransportAction.SHUFFLE || action == UI9TransportAction.REPEAT) {
            val repeat = action == UI9TransportAction.REPEAT
            val queueIntent = _activeQueuePlaybackOp.get()
            val sequence = localModeSequence + 1L
            val result = ui9LocalMode(repeat)
            if (sequence != localModeSequence || queueIntent != _activeQueuePlaybackOp.get() ||
                expected != ui9TransportTarget(currentSessionEpoch, currentTransportPresentation())) return false
            ui9ReportLocalControl(result)
            val effect = when (result) {
                org.michimusic.player.UI9LocalControlResult.CONFIRMED -> UI9ResultFeedback.CONFIRMED
                org.michimusic.player.UI9LocalControlResult.REJECTED -> UI9ResultFeedback.REJECTED
                else -> null
            }
            if (effect != null && ui9FeedbackAuthority.current(feedbackTicket)) {
                val observed = currentTransportPresentation()
                _ui9LocalModeFeedback.tryEmit(UI9LocalModeFeedbackEvent(sequence, expected,
                    queueIntent, repeat, if (repeat) observed.repeatMode else observed.shuffleMode, effect, ticket = feedbackTicket))
            }
            return result != org.michimusic.player.UI9LocalControlResult.REJECTED
        }
        val queueIntent = _activeQueuePlaybackOp.get()
        if (action == UI9TransportAction.PLAY_PAUSE) {
            val occurrence = live.occurrenceId
            val requestedPlaying = !live.isPlaying
            val sequence = localModeSequence + 1L
            val result = ui9ToggleLocalPlayback(occurrence)
            if (sequence != localModeSequence || queueIntent != _activeQueuePlaybackOp.get()) {
                // Superseded by another local operation: never publish a late result for the older one.
                return result != org.michimusic.player.UI9LocalControlResult.REJECTED
            }
            val observed = currentTransportPresentation()
            if (expected.epoch != currentSessionEpoch ||
                expected.endpointId != observed.endpoint.id) {
                return result != org.michimusic.player.UI9LocalControlResult.REJECTED
            }
            val observation = ui9TransportObservation(currentSessionEpoch, observed)
            val sameOccurrence = occurrence != null && observation?.occurrence == occurrence &&
                observation.endpointId == expected.endpointId
            if (!sameOccurrence) {
                // Queue/occurrence authority moved while the toggle ran; superseded without a false result.
                return result != org.michimusic.player.UI9LocalControlResult.REJECTED
            }
            val verified = audioController?.verifiedPlayWhenReady(occurrence)
            val outcome = when (result) {
                org.michimusic.player.UI9LocalControlResult.CONFIRMED -> when {
                    verified == null -> UI9CommandObservation.UNKNOWN
                    verified == requestedPlaying -> null // confirmed, no persistent alert
                    else -> UI9CommandObservation.UNKNOWN
                }
                org.michimusic.player.UI9LocalControlResult.REJECTED -> UI9CommandObservation.REJECTED
                org.michimusic.player.UI9LocalControlResult.ACCEPTED -> UI9CommandObservation.UNKNOWN
            }
            if (outcome == null) {
                ui9ReportLocalControl(result, playIntent = true)
                val liveState = _sessionState.value
                _sessionState.value = liveState.copy(ui9LocalTransportOutcome = null)
            } else {
                val status = if (outcome == UI9CommandObservation.REJECTED) {
                    audioController?.lastLocalPlayRejectionReason()?.userMessageEs
                        ?: "El motor no autorizó el cambio de reproducción"
                } else {
                    "No se pudo confirmar el cambio de reproducción"
                }
                ui9PublishLocalOutcome(expected, action, sequence, queueIntent, occurrence, outcome, origin, status)
                if (result == org.michimusic.player.UI9LocalControlResult.CONFIRMED && verified == null)
                    pendingLocalObservation = PendingLocalObservation(expected, action, sequence, queueIntent,
                        origin, expectedPlayWhenReady = requestedPlaying)
            }
            if ((outcome == null || outcome == UI9CommandObservation.REJECTED) &&
                ui9FeedbackAuthority.current(feedbackTicket)) {
                val after = ui9TransportTarget(currentSessionEpoch, currentTransportPresentation())
                val effect = if (outcome == null) UI9ResultFeedback.CONFIRMED else UI9ResultFeedback.REJECTED
                if (after != null && (effect == UI9ResultFeedback.REJECTED || verified == requestedPlaying)) {
                    _ui9LocalModeFeedback.tryEmit(UI9LocalModeFeedbackEvent(sequence, after, queueIntent, false,
                        verified?.let { if (it) 1 else 0 }, effect, playIntent = true, ticket = feedbackTicket))
                }
            }
            return result != org.michimusic.player.UI9LocalControlResult.REJECTED
        }
        // Relative navigation is confirmed against the service's exact destination,
        // not against the ID or index captured before the jump.
        val sequence = ++localModeSequence
        val receipt = live.occurrenceId?.let { occurrence ->
            audioController?.skipRelativeVerified(occurrence, action == UI9TransportAction.NEXT)
        } ?: org.michimusic.player.UI9RelativeControlReceipt(org.michimusic.player.UI9LocalControlResult.REJECTED)
        if (sequence != localModeSequence || queueIntent != _activeQueuePlaybackOp.get()) {
            return receipt.result != org.michimusic.player.UI9LocalControlResult.REJECTED
        }
        val observed = currentTransportPresentation()
        if (expected.epoch != currentSessionEpoch ||
            expected.endpointId != observed.endpoint.id) {
            return receipt.result != org.michimusic.player.UI9LocalControlResult.REJECTED
        }
        val observation = ui9TransportObservation(currentSessionEpoch, observed)
        val sameExpected = expected.matchesObservation(observation)
        val outcome = when (receipt.result) {
            org.michimusic.player.UI9LocalControlResult.CONFIRMED ->
                if (receipt.occurrence != null && observation?.occurrence == receipt.occurrence)
                    null // confirmed with exact destination occurrence, even if buffering blocks new controls
                else UI9CommandObservation.UNKNOWN
            org.michimusic.player.UI9LocalControlResult.REJECTED ->
                if (sameExpected) UI9CommandObservation.REJECTED else null
            else -> UI9CommandObservation.UNKNOWN
        }
        if (outcome == null && receipt.result == org.michimusic.player.UI9LocalControlResult.CONFIRMED) {
            val liveState = _sessionState.value
            _sessionState.value = liveState.copy(statusMessage = "Destino del salto verificado",
                ui9LocalTransportOutcome = null)
        } else if (outcome != null) {
            val status = when (outcome) {
                UI9CommandObservation.REJECTED -> "El motor no autorizó el salto solicitado"
                UI9CommandObservation.UNKNOWN -> "Salto aún no verificado"
            }
            ui9PublishLocalOutcome(expected, action, sequence, queueIntent, expected.occurrence,
                outcome, origin, status)
            if (outcome == UI9CommandObservation.UNKNOWN &&
                receipt.result == org.michimusic.player.UI9LocalControlResult.CONFIRMED &&
                receipt.occurrence != null) {
                pendingLocalObservation = PendingLocalObservation(expected, action, sequence, queueIntent,
                    origin, destinationOccurrence = receipt.occurrence)
            }
        }
        if ((outcome == null || outcome == UI9CommandObservation.REJECTED) &&
            receipt.result != org.michimusic.player.UI9LocalControlResult.ACCEPTED &&
            ui9FeedbackAuthority.current(feedbackTicket)) {
            val after = ui9TransportTarget(currentSessionEpoch, currentTransportPresentation())
            val effect = if (outcome == null) UI9ResultFeedback.CONFIRMED else UI9ResultFeedback.REJECTED
            if (after != null && (effect == UI9ResultFeedback.REJECTED || receipt.occurrence == after.occurrence)) {
                _ui9LocalModeFeedback.tryEmit(UI9LocalModeFeedbackEvent(sequence, after, queueIntent, false, null,
                    effect, ticket = feedbackTicket, relative = true))
            }
        }
        return receipt.result != org.michimusic.player.UI9LocalControlResult.REJECTED
    }

    private fun ui9PublishLocalOutcome(expected: UI9TransportTarget, action: UI9TransportAction,
        sequence: Long, queueIntent: String?, occurrence: String?, result: UI9CommandObservation,
        origin: UI9TransportOrigin, statusMessage: String) {
        val epoch = currentSessionEpoch
        if (expected.epoch != epoch || expected.endpointId != _sessionState.value.activeEndpoint.id) return
        val eventKey = "local:$epoch:${expected.endpointId}:$sequence:${action.name}:${result.name}"
        val outcome = UI9LocalTransportOutcome(epoch = epoch, endpointId = expected.endpointId,
            operation = action, sequence = sequence, queueIntent = queueIntent, occurrence = occurrence,
            result = result, eventKey = eventKey, origin = origin, trackKey = expected.contentKey())
        _sessionState.value = _sessionState.value.copy(ui9LocalTransportOutcome = outcome, statusMessage = statusMessage)
        if (origin == UI9TransportOrigin.MINI_PLAYER) {
            _ui9VisualNotice.tryEmit(UI9VisualNoticeEvent(eventKey, sessionOwner = epoch, epoch = epoch,
                endpointId = expected.endpointId, kind = ui9VisualNoticeKind(origin, action, result),
                action = action, sequence = sequence))
        }
    }

    /** Reconciles a lagging local snapshot without re-executing or creating a late haptic/toast. */
    private fun ui9ReconcilePendingLocalOutcome() {
        val pending = pendingLocalObservation ?: return
        fun clearOutcome(message: String?) {
            val live = _sessionState.value
            if (live.ui9LocalTransportOutcome?.sequence == pending.sequence) {
                _sessionState.value = live.copy(ui9LocalTransportOutcome = null,
                    statusMessage = message)
            }
        }
        if (pending.sequence != localModeSequence || pending.queueIntent != _activeQueuePlaybackOp.get() ||
            pending.expected.epoch != currentSessionEpoch ||
            pending.expected.endpointId != _sessionState.value.activeEndpoint.id) {
            pendingLocalObservation = null
            clearOutcome(null)
            return
        }
        val observed = currentTransportPresentation()
        val observation = ui9TransportObservation(currentSessionEpoch, observed) ?: return
        if (observation.endpointId != pending.expected.endpointId) {
            pendingLocalObservation = null
            clearOutcome(null)
            return
        }
        val destination = pending.destinationOccurrence
        if (destination != null) {
            if (observation.occurrence == destination) {
                pendingLocalObservation = null
                clearOutcome("Destino del salto verificado")
            } else if (observation.occurrence != null && observation.occurrence != pending.expected.occurrence) {
                pendingLocalObservation = null
                clearOutcome(null)
            }
            return
        }
        val expectedPlaying = pending.expectedPlayWhenReady ?: return
        if (observation.occurrence != pending.expected.occurrence) {
            pendingLocalObservation = null
            clearOutcome(null)
            return
        }
        val verified = audioController?.verifiedPlayWhenReady(pending.expected.occurrence) ?: return
        pendingLocalObservation = null
        if (verified == expectedPlaying) clearOutcome("Intención de reproducción verificada")
    }

    private fun ui9ToggleLocalPlayback(occurrence: String?): org.michimusic.player.UI9LocalControlResult {
        ui9RetireLocalQueueNotice()
        localModeSequence++
        if (_sessionState.value.isRemoteActive || occurrence == null)
            return org.michimusic.player.UI9LocalControlResult.REJECTED
        return audioController?.togglePlaybackVerified(occurrence)
            ?: org.michimusic.player.UI9LocalControlResult.REJECTED
    }

    /** Resume-only intent for USB post-detach recovery. Never toggles playing -> paused. */
    internal fun resumeAfterUsbRecovery(
        expected: UI9TransportTarget?,
        origin: UI9TransportOrigin = UI9TransportOrigin.OTHER,
    ): Boolean {
        val live = currentTransportPresentation()
        val liveTarget = ui9TransportTarget(currentSessionEpoch, live)
        val localOwner = !isRemotePlaybackHost && !isStreamReceiver && live.endpoint.isLocal &&
            live.endpoint.id == "local_phone"
        if (!localOwner || expected == null || expected != liveTarget || live.isPlaying) {
            org.michimusic.player.UI9LocalDiagnostics.record(org.michimusic.player.UI9DiagnosticEvent.TRANSPORT_TARGET_REJECTED)
            return false
        }
        val usb = org.michimusic.player.PlayerDependencies.usbDacManager
        if (usb != null && usb.isRecoveryDestinationRemoved) {
            val msg = org.michimusic.player.LocalPlayRejectionReason.DESTINATION_REMOVED.userMessageEs
            _sessionState.value = _sessionState.value.copy(statusMessage = msg)
            return false
        }
        ui9RetireLocalQueueNotice()
        localModeSequence++
        val accepted = audioController?.playFromUserGesture() == true
        if (!accepted) {
            val msg = audioController?.lastLocalPlayRejectionReason()?.userMessageEs
                ?: "No se pudo reanudar. Selecciona una salida de audio disponible."
            _sessionState.value = _sessionState.value.copy(statusMessage = msg)
        }
        return accepted
    }

    /** Only a direct UI action may clear the USB output-recovery latch. */
    fun playFromUserGesture() {
        ui9RetireLocalQueueNotice()
        localModeSequence++
        if (_sessionState.value.isRemoteActive) {
            play()
        } else if (audioController?.playFromUserGesture() != true) {
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "No se pudo reanudar. Selecciona una salida de audio disponible.")
        }
    }

    fun playPause() {
        if (isRemotePlaybackHost) {
            ui9RetireLocalQueueNotice()
            localModeSequence++
            enqueueHostTransport(UI9HostAction.TOGGLE_PLAY)
            return
        }
        if (isStreamReceiver) {
            ui9RetireLocalQueueNotice()
            localModeSequence++
            enqueueReceiverTransport(UI9ReceiverAction.TOGGLE)
            return
        }
        ui9ReportLocalControl(ui9ToggleLocalPlayback(currentTransportPresentation().occurrenceId), playIntent = true)
    }

    fun skipNext() {
        ui9RetireLocalQueueNotice()
        localModeSequence++
        ui9FeedbackAuthority.retire()
        if (isRemotePlaybackHost) {
            enqueueHostTransport(UI9HostAction.NEXT)
        } else {
            audioController?.skipNext()
        }
    }

    fun skipPrevious() {
        ui9RetireLocalQueueNotice()
        localModeSequence++
        ui9FeedbackAuthority.retire()
        if (isRemotePlaybackHost) {
            enqueueHostTransport(UI9HostAction.PREVIOUS)
        } else {
            audioController?.skipPrevious()
        }
    }

    private fun ui9ReportPositionOutcome(result: org.michimusic.player.UI9LocalControlResult, sequence: Long,
        queueIntent: String?, ticket: UI9FeedbackTicket?, occurrence: String?) {
        val observed = currentTransportPresentation()
        val target = ui9TransportTarget(currentSessionEpoch, observed)
        if (sequence != localModeSequence || queueIntent != _activeQueuePlaybackOp.get()) return
        val effect = when (result) {
            org.michimusic.player.UI9LocalControlResult.CONFIRMED -> UI9ResultFeedback.CONFIRMED
            org.michimusic.player.UI9LocalControlResult.REJECTED -> UI9ResultFeedback.REJECTED
            else -> null
        }
        _sessionState.value = _sessionState.value.copy(statusMessage = when (effect) {
            UI9ResultFeedback.CONFIRMED -> "Posición musical verificada"
            UI9ResultFeedback.REJECTED -> "El motor no autorizó el desplazamiento"
            null -> "Posición pendiente de verificar"
        })
        if (effect != null && target != null && target.occurrence == occurrence && ui9FeedbackAuthority.current(ticket))
            _ui9LocalModeFeedback.tryEmit(UI9LocalModeFeedbackEvent(sequence, target, queueIntent, false, null,
                effect, ticket = ticket, relative = true))
    }

    private fun ui9SeekOwnerCurrent(request: RemoteSeekRequest): Boolean =
        pendingRemoteSeek === request && isRemotePlaybackHost && request.epoch == currentSessionEpoch &&
            request.endpointId == _sessionState.value.activeEndpoint.id &&
            request.sequence == localModeSequence && request.queueIntent == _activeQueuePlaybackOp.get() &&
            currentClient(request.endpointId) === request.client

    private fun ui9SeekTargetCurrent(request: RemoteSeekRequest): Boolean =
        ui9SeekOwnerCurrent(request) && currentSeekTarget() == request.target &&
            _sessionState.value.queue.map { ui9ActionIdentity(it).stableKey() } == request.expectedQueue

    private fun ui9RetireRemoteSeek(request: RemoteSeekRequest? = pendingRemoteSeek,
        message: String = "Desplazamiento sustituido; resultado no confirmado") {
        if (request == null || pendingRemoteSeek !== request) return
        pendingRemoteSeek = null
        val live = _sessionState.value
        val sameSession = live.activeEndpoint.id == request.endpointId && currentSessionEpoch == request.epoch
        val record = live.lastRemoteCommand
        if (record?.commandId == request.record.commandId && record.status == RemoteCommandStatus.PENDING) {
            _sessionState.value = live.copy(lastRemoteCommand = record.copy(status = RemoteCommandStatus.OBSOLETE,
                resultMessage = message), statusMessage = if (sameSession) message else
                live.statusMessage.takeUnless { it == UI9_REMOTE_SEEK_WAITING })
        } else if (live.statusMessage == UI9_REMOTE_SEEK_WAITING) {
            _sessionState.value = live.copy(statusMessage = if (sameSession) message else null)
        }
    }

    private fun ui9SeekSample(state: PlaybackStateDto?, queue: org.michimusic.link.dto.QueueDto?,
        endpoint: String): UI9RemoteSeekSample? {
        if (state == null || queue == null || !ui9RemoteQueueCompatible(state, queue)) return null
        val index = ui9RemoteObservedIndex(state, queue)
        if (index !in queue.tracks.indices) return null
        val keys = queue.tracks.map { ui9ActionIdentity(ui9HostQueueTrack(it, endpoint)).stableKey() }
        return UI9RemoteSeekSample(keys, index, keys[index], ui9RemoteObservation(state, queue).duration,
            queue.queueId, state.queueId, queue.currentIndex, state.positionMs.takeIf { it >= 0L },
            state.ui9Fields?.playing)
    }

    /** Serialize the coalesced absolute seek with other host transports. Only the
     * latest request may publish a result; an already sent command cannot be undone. */
    private suspend fun executeRemoteSeek(request: RemoteSeekRequest) {
        if (!ui9SeekTargetCurrent(request)) {
            ui9RetireRemoteSeek(request, "La canción cambió; desplazamiento no enviado")
            return
        }
        val record = request.record
        val live = _sessionState.value
        if (live.lastRemoteCommand?.let { it.epoch == request.epoch && it.endpointId == request.endpointId &&
                it.status == RemoteCommandStatus.PENDING } == true) {
            ui9RetireRemoteSeek(request, "Espera a que termine la operación remota activa")
            return
        }
        val client = request.client
        ui9RemoteCommandAdmitted()
        _sessionState.value = live.copy(lastRemoteCommand = record, statusMessage = UI9_REMOTE_SEEK_WAITING)
        fun ownerCurrent() = ui9SeekOwnerCurrent(request) && ui9RemoteCommandClientCurrent(record, client)
        fun finish(status: RemoteCommandStatus, message: String, definiteRejection: Boolean = false,
                   verify: () -> Boolean = { false }) {
            if (ownerCurrent()) ui9FinishRemoteEdit(record, client, UI9EditFeedbackLease(request.ticket, request.queueIntent),
                record.copy(status = status, resultMessage = message), definiteRejection, verify)
        }
        hostTransportFence.incrementAndGet()
        try {
            val beforeAt = System.nanoTime()
            val beforeQueue = client.getQueue().getOrNull()
            if (!ownerCurrent() || !ui9SeekTargetCurrent(request)) return
            val beforeState = client.getPlaybackState().getOrNull()
            if (!ownerCurrent() || !ui9SeekTargetCurrent(request)) return
            val before = ui9SeekSample(beforeState, beforeQueue, request.endpointId)
            val revision = request.target.remoteRevision
            if ((revision != null && (!revision.exact(beforeQueue?.ui9Revision) ||
                    beforeQueue?.ui9CurrentItemId != request.target.occurrence)) ||
                (revision == null && beforeQueue?.ui9Revision != null) ||
                !ui9RemoteSeekPreflight(request.expectedQueue, request.target.index, request.target.trackKey,
                    request.target.durationMs, request.positionMs, before)) {
                finish(RemoteCommandStatus.REJECTED, "La cola o posición remota no es verificable; orden no enviada", true)
                return
            }
            // No suspension between final authority check and dispatch. The wire
            // protocol still has no compare-and-seek operation on the host.
            if (!ownerCurrent() || !ui9SeekTargetCurrent(request)) return
            val result = client.sendSeek(request.positionMs)
            if (!ownerCurrent() || !ui9SeekTargetCurrent(request)) return
            if (result.isFailure) {
                val (status, reason) = resolveFailureStatus(client, result)
                finish(status, reason)
                return
            }
            val afterQueue = client.getQueue().getOrNull()
            if (!ownerCurrent() || !ui9SeekTargetCurrent(request)) return
            val afterState = client.getPlaybackState().getOrNull()
            if (!ownerCurrent() || !ui9SeekTargetCurrent(request)) return
            val after = ui9SeekSample(afterState, afterQueue, request.endpointId)
            val elapsedMs = ((System.nanoTime() - beforeAt) / 1_000_000L).coerceAtLeast(0L)
            // Legacy seek has no producer CAS; a revision/occurrence change cannot confirm.
            val confirmed = (if (revision != null) revision.exact(afterQueue?.ui9Revision) &&
                afterQueue?.ui9CurrentItemId == request.target.occurrence else afterQueue?.ui9Revision == null) &&
                ui9RemoteSeekConfirmed(before, after, request.positionMs, elapsedMs)
            if (afterState != null) applyRemoteState(null, afterState, afterQueue, request.endpointId)
            else if (afterQueue != null) applyRemoteQueueOnly(afterQueue, request.endpointId)
            finish(if (confirmed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                if (confirmed) "Posición remota observada" else "Orden enviada; posición remota no confirmada") {
                currentSeekTarget() == request.target &&
                    _sessionState.value.queue.map { ui9ActionIdentity(it).stableKey() } == request.expectedQueue &&
                    _sessionState.value.position == request.positionMs && localModeSequence == request.sequence
            }
        } catch (cancelled: CancellationException) {
            finish(RemoteCommandStatus.OBSOLETE, "Desplazamiento cancelado; resultado no confirmado")
            throw cancelled
        } catch (error: Exception) {
            // No retry: a failed transport may already have modified the host.
            finish(RemoteCommandStatus.FAILED, "No se pudo verificar el desplazamiento remoto")
        } finally {
            ui9RetireRemoteSeek(request)
            hostTransportFence.incrementAndGet()
        }
    }

    internal fun currentSeekTarget(): UI9SeekTarget? =
        ui9SeekTarget(currentSessionEpoch, _sessionState.value, audioController?.state?.value)

    internal fun seekToIfCurrent(target: UI9SeekTarget?, positionMs: Long): Boolean {
        if (target == null || target != currentSeekTarget() || positionMs !in 0L..target.durationMs) return false
        ui9RetireLocalQueueNotice()
        val sequence = ++localModeSequence
        val queueIntent = _activeQueuePlaybackOp.get()
        val ticket = ui9FeedbackAuthority.reserve()
        if (target.remoteHost) {
            val client = currentClient(target.endpointId)
            val live = _sessionState.value
            if (client == null || live.lastRemoteCommand?.let { it.epoch == target.epoch &&
                    it.endpointId == target.endpointId && it.status == RemoteCommandStatus.PENDING &&
                    it.commandId != pendingRemoteSeek?.record?.commandId } == true) {
                ui9RetireRemoteSeek()
                _sessionState.value = _sessionState.value.copy(statusMessage = "Control remoto no disponible u ocupado")
                return false
            }
            ui9RetireRemoteSeek()
            val request = RemoteSeekRequest(target.endpointId, target.epoch, positionMs, target, queueIntent, sequence,
                client, live.queue.map { ui9ActionIdentity(it).stableKey() }, ticket,
                RemoteCommandRecord(endpointId = target.endpointId, epoch = target.epoch, action = "seek",
                    param = positionMs.toString(), status = RemoteCommandStatus.PENDING))
            pendingRemoteSeek = request
            _sessionState.value = _sessionState.value.copy(statusMessage = UI9_REMOTE_SEEK_WAITING)
            val sent = remoteSeekRequests.trySend(request).isSuccess
            if (sent) ui9RemoteCommandAdmitted()
            else ui9RetireRemoteSeek(request, "No se pudo admitir el desplazamiento remoto")
            return sent
        }
        val result = audioController?.seekOccurrenceVerified(target.occurrence ?: return false, positionMs)
            ?: org.michimusic.player.UI9LocalControlResult.REJECTED
        if (sequence == localModeSequence && queueIntent == _activeQueuePlaybackOp.get() && target == currentSeekTarget()) {
            ui9ReportPositionOutcome(result, sequence, queueIntent, ticket, target.occurrence)
        }
        return result != org.michimusic.player.UI9LocalControlResult.REJECTED
    }

    fun seekTo(positionMs: Long) {
        if (isRemotePlaybackHost) {
            val state = _sessionState.value
            if (isLegacyQueueEndpoint(state.activeEndpoint)) {
                val endpoint = state.activeEndpoint
                val client = currentClient(endpoint.id) ?: return
                val request = LegacySeekRequest(
                    endpointId = endpoint.id,
                    epoch = _sessionEpoch.get(),
                    client = client,
                    trackId = state.currentTrack?.id,
                    occurrenceId = state.queueItemIds.getOrNull(state.queueIndex),
                    sequence = legacySeekSequence.incrementAndGet(),
                    positionMs = positionMs,
                )
                synchronized(legacySeekLock) {
                    pendingLegacySeek = request
                    if (legacySeekJob?.isActive == true) return
                    legacySeekJob = scope.launch { drainLegacySeeks() }
                }
            } else {
                seekToIfCurrent(currentSeekTarget(), positionMs)
            }
        } else {
            audioController?.seekTo(positionMs)
        }
    }

    /**
     * Legacy hosts do not expose a versioned seek. Coalesce a burst to the last
     * requested position without dropping a request that arrives while the
     * previous send is in flight, and never retry an ambiguous mutation.
     */
    private suspend fun drainLegacySeeks() {
        // K42: an exit must not orphan a request that arrived while the previous
        // send was in flight. Under the lock either keep the worker alive for the
        // pending request or clear it only when nothing is queued.
        fun continueIfPending(): Boolean = synchronized(legacySeekLock) {
            if (pendingLegacySeek != null) true else {
                legacySeekJob = null
                false
            }
        }
        while (true) {
            val request = synchronized(legacySeekLock) {
                val next = pendingLegacySeek
                pendingLegacySeek = null
                if (next == null) {
                    legacySeekJob = null
                    return
                }
                next
            }
            val live = _sessionState.value
            val occurrenceCurrent = request.occurrenceId == null ||
                live.queueItemIds.getOrNull(live.queueIndex) == request.occurrenceId
            val trackCurrent = request.trackId == null || live.currentTrack?.id == request.trackId
            if (!isRemoteSelected || !isRemotePlaybackHost ||
                _sessionEpoch.get() != request.epoch ||
                live.activeEndpoint.id != request.endpointId ||
                currentClient(request.endpointId) !== request.client ||
                !occurrenceCurrent || !trackCurrent) {
                // A request for a superseded authority is never sent to a new host.
                if (continueIfPending()) continue
                return
            }
            val result = withContext(ioDispatcher) { request.client.sendSeek(request.positionMs) }
            if (!isRemoteSelected || _sessionEpoch.get() != request.epoch ||
                _sessionState.value.activeEndpoint.id != request.endpointId ||
                currentClient(request.endpointId) !== request.client) {
                if (continueIfPending()) continue
                return
            }
            if (result.isFailure) {
                val (status, message) = resolveFailureStatus(request.client, result)
                withContext(Dispatchers.Main.immediate) {
                    if (isRemoteSelected && _sessionEpoch.get() == request.epoch &&
                        _sessionState.value.activeEndpoint.id == request.endpointId &&
                        currentClient(request.endpointId) === request.client) {
                        _sessionState.value = _sessionState.value.copy(
                            lastRemoteCommand = RemoteCommandRecord(
                                endpointId = request.endpointId,
                                epoch = request.epoch,
                                action = "seek",
                                param = request.positionMs.toString(),
                                status = status,
                                resultMessage = message,
                            ),
                            statusMessage = message,
                        )
                    }
                }
                if (continueIfPending()) continue
                return
            }
        }
    }

    internal fun skipToQueueIndexIfCurrent(index: Int, expected: UI9QueueActionStamp): Boolean {
        val session = _sessionState.value
        val local = audioController?.state?.value
        val presentation = resolvePlaybackPresentation(session, local, runCatching { audioController?.selectionPending?.value }.getOrNull() == true)
        val remote = isRemotePlaybackHost
        val actual = ui9QueueActionStamp(currentSessionEpoch, presentation.endpoint.id, remote, presentation.queue,
            if (remote) emptyList() else ui9LocalEntryIds(presentation.queue, local?.queueEntries.orEmpty()), session.ui9QueueRevision)
        if (!expected.matches(actual) || index !in actual.identities.indices || presentation.transportLoading ||
            !presentation.transportAuthorityReady || (remote && !presentation.endpoint.isConnected)) {
            if (expected.epoch == currentSessionEpoch && expected.endpointId == presentation.endpoint.id)
                _sessionState.value = session.copy(statusMessage = "La cola cambió; selecciona nuevamente la canción")
            return false
        }
        if (remote && actual.remoteRevision == null) {
            _sessionState.value = session.copy(statusMessage = "El host no identifica la aparición; salto no enviado")
            return false
        }
        skipToQueueIndex(index)
        return true
    }

    fun skipToQueueIndex(index: Int) {
        if (isRemotePlaybackHost) {
            val state = _sessionState.value
            if (index !in state.queue.indices) return
            val targetEndpoint = state.activeEndpoint
            val selectedId = state.queue[index].id
            val client = currentClient(targetEndpoint.id)
            val expected = state.queue.map(::ui9ActionIdentity)
            val revision = state.ui9QueueRevision
            if (revision == null) {
                // Mega Wave compatibility: a host without a UI9 revision may still
                // expose stable queue-item instances. Never use the legacy index.
                val itemId = state.queueItemIds.getOrNull(index)
                if (itemId.isNullOrBlank()) {
                    _sessionState.value = state.copy(
                        lastRemoteCommand = RemoteCommandRecord(
                            endpointId = targetEndpoint.id,
                            epoch = _sessionEpoch.get(),
                            action = "jump_queue_index",
                            param = index.toString(),
                            status = RemoteCommandStatus.UNSUPPORTED,
                            resultMessage = "El host no informa un queue_item_id estable; no se usa el índice legado",
                        ),
                    )
                } else {
                    skipToQueueItem(itemId, selectedId)
                }
                return
            }
            fun matches(actual: List<UI9ActionIdentity>): Boolean =
                revision.valid() && revision.trackIds == expected.map { it.id } && actual == expected && index in revision.itemIds.indices
            if (!matches(expected)) {
                _sessionState.value = state.copy(statusMessage = "El host no identifica esta aparición de forma inequívoca")
                return
            }
            val opEpoch = _sessionEpoch.get()
            // Never race two destructive/positional operations from the same UI session.
            if (state.lastRemoteCommand?.let {
                    it.endpointId == targetEndpoint.id && it.status == RemoteCommandStatus.PENDING
                } == true) return
            reserveQueuePlayback()
            val jumpIntent = _activeQueuePlaybackOp.get()
            val feedback = ui9AdmitRemoteEdit() ?: return // observation, not an atomic host receipt
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "jump_queue_index",
                param = index.toString(),
                status = RemoteCommandStatus.PENDING,
            )
            ui9RemoteCommandAdmitted()
            _sessionState.value = state.copy(lastRemoteCommand = cmd)
            scope.launch {
                fun stillCurrent(): Boolean = opEpoch == _sessionEpoch.get() &&
                    _sessionState.value.activeEndpoint.id == targetEndpoint.id &&
                    jumpIntent == _activeQueuePlaybackOp.get() && ui9RemoteCommandClientCurrent(cmd, client)
                try {
                if (!stillCurrent()) return@launch
                val preflight = client?.getQueue()
                if (!stillCurrent()) return@launch
                if (preflight?.isSuccess != true) {
                    val (failure, reason) = resolveFailureStatus(client, preflight)
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd.copy(
                        status = failure, resultMessage = reason))
                    return@launch
                }
                val before = preflight.getOrNull()
                val beforeIdentities = before?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                if (beforeIdentities == null || !matches(beforeIdentities) ||
                    !matches(_sessionState.value.queue.map(::ui9ActionIdentity)) ||
                    !revision.exact(before?.ui9Revision) || !revision.exact(_sessionState.value.ui9QueueRevision)) {
                    ui9FinishRemoteEdit(cmd, client, feedback, cmd.copy(
                        status = RemoteCommandStatus.REJECTED, resultMessage = "La cola del host cambió o no pudo verificarse; salto cancelado"),
                        definiteRejection = true)
                    return@launch
                }
                val result = client?.ui9JumpQueueRevision(revision, index)
                if (!stillCurrent()) return@launch
                val outcome = if (result?.isSuccess == true) {
                    // Read both observations; never attach old timing to a new item.
                    val observed = client?.let { ui9ReadQueueCommand(it, cmd) }
                    if (!stillCurrent()) return@launch
                    if (observed != null) {
                        val tracks = observed.tracks.map { ui9HostQueueTrack(it, targetEndpoint.id) }
                        val observedIndex = _sessionState.value.queueIndex
                        if (remoteQueueJumpWasObserved(index, selectedId, observedIndex, tracks.getOrNull(observedIndex)?.id) &&
                            matches(tracks.map(::ui9ActionIdentity)) &&
                            revision.jumpObserved(observed.ui9Revision, index, observedIndex, observed.ui9CurrentItemId) &&
                            observed.ui9Revision?.exact(_sessionState.value.ui9QueueRevision) == true) {
                            cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                        } else {
                            cmd.copy(
                                status = RemoteCommandStatus.ACCEPTED,
                                epoch = opEpoch,
                                resultMessage = "El host aceptó el salto, pero informó otra posición; se muestra la cola observada",
                            )
                        }
                    } else {
                        cmd.copy(
                            status = RemoteCommandStatus.ACCEPTED,
                            epoch = opEpoch,
                            resultMessage = "Salto aceptado; no se pudo confirmar el índice remoto",
                        )
                    }
                } else {
                    val (failure, reason) = resolveFailureStatus(client, result)
                    cmd.copy(status = failure, epoch = opEpoch, resultMessage = reason)
                }
                if (stillCurrent()) {
                    ui9FinishRemoteEdit(cmd, client, feedback, outcome) {
                        val live = _sessionState.value
                        live.queueIndex == index && live.queue.map(::ui9ActionIdentity) == expected &&
                            live.currentTrack?.let(::ui9ActionIdentity) == expected.getOrNull(index) &&
                            revision.jumpObserved(live.ui9QueueRevision, index, live.queueIndex,
                                live.ui9QueueRevision?.itemIds?.getOrNull(live.queueIndex))
                    }
                }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (stillCurrent()) ui9FinishRemoteEdit(cmd, client, feedback, cmd.copy(
                        status = RemoteCommandStatus.FAILED, resultMessage = "Salto no confirmado; revisa la cola"))
                } finally {
                    if (ui9RemoteCommandCurrent(cmd)) _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(status = RemoteCommandStatus.OBSOLETE,
                            resultMessage = "Salto retirado; resultado no confirmado"),
                        statusMessage = "Salto retirado; resultado no confirmado")
                }
            }
        } else {
            audioController?.skipToQueueIndex(index)
            val state = audioController?.state?.value ?: return
            val selected = state.queueEntries.getOrNull(index)?.entryId ?: return
            reserveQueuePlayback()
            val sequence = ++localModeSequence
            val intent = _activeQueuePlaybackOp.get()
            val epoch = currentSessionEpoch
            val endpoint = _sessionState.value.activeEndpoint.id
            val ticket = ui9FeedbackAuthority.reserve()
            val result = audioController?.jumpQueueVerified(index, selected)
                ?: org.michimusic.player.UI9RelativeControlReceipt(org.michimusic.player.UI9LocalControlResult.REJECTED)
            val occurrence = if (result.result == org.michimusic.player.UI9LocalControlResult.CONFIRMED)
                result.occurrence else state.queueEntries.getOrNull(state.queueIndex)?.entryId
            if (epoch == currentSessionEpoch && endpoint == _sessionState.value.activeEndpoint.id)
                ui9ReportPositionOutcome(result.result, sequence, intent, ticket, occurrence)
        }
    }

    private fun resolveFailureStatus(client: LinkClient?, result: Result<Any?>?): Pair<RemoteCommandStatus, String> {
        if (client == null) {
            return RemoteCommandStatus.DISCONNECTED to "Cliente no disponible o desconectado"
        }
        val ex = result?.exceptionOrNull()
        val msg = ex?.message ?: "Comando rechazado por el endpoint"
        if (ex is LinkException.Unauthorized) {
            // Controlled single-flight reauth; the failed mutation is not
            // replayed because its outcome is unknown.
            recoverHomeAfterUnauthorized(_sessionState.value.activeEndpoint.id)
            return RemoteCommandStatus.REJECTED to
                "La sesión Home expiró o el servidor reinició; se está reautenticando. Revisá el estado antes de repetir la acción."
        }
        if (ex is LinkException.QueueDegraded) {
            refreshRemoteSnapshotNow()
            return RemoteCommandStatus.REJECTED to
                (msg + " · reconciliá la cola antes de volver a intentar")
        }
        return when {
            ex is LinkException.ServerBootMismatch ||
            ex is LinkException.QueueIdMismatch ||
            ex is LinkException.QueueVersionConflict -> {
                refreshRemoteSnapshotNow()
                RemoteCommandStatus.CONFLICT to (msg + " · actualizá la cola antes de reintentar")
            }
            ex is LinkException.QueueItemNotFound ||
            ex is LinkException.ConflictingSelectors -> {
                RemoteCommandStatus.REJECTED to msg
            }
            ex is java.net.SocketTimeoutException ||
            ex is java.util.concurrent.TimeoutException ||
            msg.contains("timeout", ignoreCase = true) -> {
                RemoteCommandStatus.TIMED_OUT to msg
            }
            ex is java.io.IOException ||
            msg.contains("connect", ignoreCase = true) ||
            msg.contains("broken pipe", ignoreCase = true) -> {
                RemoteCommandStatus.DISCONNECTED to msg
            }
            else -> {
                RemoteCommandStatus.REJECTED to msg
            }
        }
    }

    fun setRemoteVolume(volume: Int) {
        if (volume !in 0..100) return
        val activeEp = _sessionState.value.activeEndpoint
        if (activeEp.isLocal) return
        val client = currentClient(activeEp.id) ?: return
        val opEpoch = _sessionEpoch.get()
        scope.launch(ioDispatcher) {
            val result = client.sendSetVolume(volume)
            if (opEpoch != _sessionEpoch.get() ||
                _sessionState.value.activeEndpoint.id != activeEp.id
            ) return@launch
            if (result.isSuccess) {
                _sessionState.value = _sessionState.value.copy(
                    remoteVolume = volume,
                    statusMessage = null,
                )
            } else {
                val errMsg = result.exceptionOrNull()?.message ?: "Cliente remoto no conectado"
                _sessionState.value = _sessionState.value.copy(
                    statusMessage = "Error al enviar volume: $errMsg",
                )
            }
        }
    }

    fun removeQueueItem(itemId: String, expectedTrackId: String) {
        if (!isRemotePlaybackHost) return
        val targetEndpoint = _sessionState.value.activeEndpoint
        val gesture = _sessionState.value
        val opEpoch = _sessionEpoch.get()
        val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
        val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
        val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
        val cmd = RemoteCommandRecord(
            endpointId = targetEndpoint.id,
            epoch = opEpoch,
            action = "remove_queue_item",
            param = itemId,
            status = RemoteCommandStatus.PENDING,
            serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
            queueId = capturedQueueId,
            expectedQueueVersion = expectedVersion,
            serverBootId = capturedBootId,
            expectedTrackId = expectedTrackId,
            sessionGeneration = opEpoch,
        )
        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
        scope.launch {
            val client = currentClient(targetEndpoint.id)
            val snapshot = client?.getQueue()?.getOrNull()
            if (snapshot == null || snapshot.queueDegraded || !snapshot.hasStableItemIds()) {
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd.copy(
                        status = RemoteCommandStatus.UNSUPPORTED,
                        resultMessage = when {
                            snapshot == null -> "No se pudo leer la cola remota; no se eliminó nada"
                            snapshot.queueDegraded -> "Cola remota degradada; no se eliminó nada"
                            else -> "El servidor no informa IDs únicos de elemento; no se eliminó nada"
                        },
                    ),
                )
                return@launch
            }
            val index = snapshot.itemIds.indexOf(itemId)
            val observedTrackId = snapshot.effectiveTracks.getOrNull(index)?.trackId
            val gestureUnchanged = (gesture.queueItemIds.isEmpty() ||
                snapshot.itemIds == gesture.queueItemIds) &&
                (!gesture.remoteQueueVersionKnown ||
                    snapshot.queueVersion == gesture.remoteQueueVersion) &&
                (capturedQueueId == null || snapshot.queueId == capturedQueueId)
            if (!gestureUnchanged || index < 0 || observedTrackId != expectedTrackId ||
                snapshot.itemIds.count { it == itemId } != 1) {
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd.copy(
                        status = RemoteCommandStatus.CONFLICT,
                        resultMessage = "La cola remota ya no contiene esa instancia; no se eliminó nada",
                    ),
                )
                return@launch
            }
            val result = client.removeQueueItem(
                queueItemId = itemId,
                queueId = capturedQueueId,
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
            )
            if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
            val outcome = if (result.isSuccess) {
                val fresh = client.getQueue().getOrNull()
                if (fresh == null) {
                    cmd.copy(
                        status = RemoteCommandStatus.UNKNOWN_OUTCOME,
                        epoch = opEpoch,
                        resultMessage = "El host aceptó el borrado pero no se pudo releer la cola",
                    )
                } else {
                    val tracks = fresh.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                    _sessionState.value = _sessionState.value.copy(
                        queue = tracks,
                        queueIndex = fresh.currentIndex,
                        queueItemIds = fresh.itemIds,
                        remoteQueueVersion = fresh.queueVersion,
                        queueDegraded = fresh.queueDegraded,
                        queueDegradedReason = fresh.queueDegradedReason,
                    )
                    if (itemId !in fresh.itemIds) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(
                            status = RemoteCommandStatus.CONFLICT,
                            epoch = opEpoch,
                            resultMessage = "El host respondió OK pero la instancia sigue en la cola",
                        )
                    }
                }
            } else {
                val (failure, reason) = resolveFailureStatus(client, result)
                cmd.copy(status = failure, epoch = opEpoch, resultMessage = reason)
            }
            if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
            }
        }
    }

    fun skipToQueueItem(itemId: String, expectedTrackId: String) {
        if (!isRemotePlaybackHost) return
        val state = _sessionState.value
        val targetEndpoint = state.activeEndpoint
        if (itemId.isBlank() || expectedTrackId.isBlank()) return
        if (state.queueItemIds.count { it == itemId } != 1) {
            _sessionState.value = state.copy(
                lastRemoteCommand = RemoteCommandRecord(
                    endpointId = targetEndpoint.id,
                    epoch = _sessionEpoch.get(),
                    action = "jump_queue_item",
                    param = itemId,
                    status = RemoteCommandStatus.CONFLICT,
                    resultMessage = "El elemento ya no pertenece a esta cola; no se saltó",
                ),
            )
            return
        }
        val opEpoch = _sessionEpoch.get()
        if (state.lastRemoteCommand?.let {
                it.endpointId == targetEndpoint.id && it.status == RemoteCommandStatus.PENDING
            } == true) return
        val expectedVersion = state.remoteQueueVersion.takeIf { state.remoteQueueVersionKnown }
        val capturedQueueId = state.remoteQueueId.ifBlank { null }
        val capturedBootId = state.remoteServerBootId.ifBlank { null }
        val capturedServerId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId
            ?.takeIf { it.isNotBlank() }
        val cmd = RemoteCommandRecord(
            endpointId = targetEndpoint.id,
            epoch = opEpoch,
            action = "jump_queue_item",
            param = itemId,
            status = RemoteCommandStatus.PENDING,
            serverMichiId = capturedServerId,
            queueId = capturedQueueId,
            expectedQueueVersion = expectedVersion,
            serverBootId = capturedBootId,
            expectedTrackId = expectedTrackId,
            sessionGeneration = opEpoch,
        )
        _sessionState.value = state.copy(lastRemoteCommand = cmd)
        scope.launch {
            fun stillCurrent(): Boolean = opEpoch == _sessionEpoch.get() &&
                _sessionState.value.activeEndpoint.id == targetEndpoint.id &&
                _sessionState.value.lastRemoteCommand?.commandId == cmd.commandId
            if (!stillCurrent()) return@launch
            val client = currentClient(targetEndpoint.id)
            val result = client?.jumpQueueToItem(
                itemId = itemId,
                expectedQueueVersion = expectedVersion,
                queueId = capturedQueueId,
                serverBootId = capturedBootId,
            )
            if (!stillCurrent()) return@launch
            val outcome = if (result?.isSuccess == true) {
                val observed = runCatching { client?.getQueue()?.getOrNull() }.getOrNull()
                if (!stillCurrent()) return@launch
                if (observed == null) {
                    cmd.copy(
                        status = RemoteCommandStatus.ACCEPTED,
                        epoch = opEpoch,
                        resultMessage = "Salto aceptado; no se pudo confirmar la instancia remota",
                    )
                } else {
                    val tracks = observed.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                    val observedIndex = observed.currentIndex.takeIf { it in tracks.indices } ?: -1
                    _sessionState.value = _sessionState.value.copy(
                        queue = tracks,
                        queueIndex = observedIndex,
                        queueItemIds = observed.itemIds,
                        remoteQueueVersion = observed.queueVersion,
                        queueDegraded = observed.queueDegraded,
                        queueDegradedReason = observed.queueDegradedReason,
                        currentTrack = tracks.getOrNull(observedIndex),
                    )
                    val observedItem = observed.itemIds.getOrNull(observedIndex)
                    val observedTrack = tracks.getOrNull(observedIndex)?.id
                    if (observedItem == itemId && observedTrack == expectedTrackId) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(
                            status = RemoteCommandStatus.CONFLICT,
                            epoch = opEpoch,
                            resultMessage = "El host informó otra instancia; la cola observada reemplazó el snapshot",
                        )
                    }
                }
            } else {
                val (failure, reason) = resolveFailureStatus(client, result)
                cmd.copy(status = failure, epoch = opEpoch, resultMessage = reason)
            }
            if (stillCurrent()) {
                _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
            }
        }
    }

    fun reconcileRemoteQueue() {
        if (!isRemoteSelected || !isRemotePlaybackHost) return
        val deviceId = _sessionState.value.activeEndpoint.id
        val client = currentClient(deviceId) ?: return
        val epoch = _sessionEpoch.get()
        scope.launch(ioDispatcher) {
            val result = client.reconcileQueue()
            if (epoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != deviceId) return@launch
            if (result.isSuccess) {
                refreshRemotePlayback(client, null, deviceId)
                refreshRemoteQueue(client, null, deviceId)
            } else {
                val message = result.exceptionOrNull()?.message ?: "El host rechazó la reconciliación"
                withContext(Dispatchers.Main) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = RemoteCommandRecord(
                            endpointId = deviceId,
                            epoch = epoch,
                            action = "reconcile_queue",
                            status = RemoteCommandStatus.REJECTED,
                            resultMessage = message,
                        ),
                    )
                }
            }
        }
    }

    fun removeFromQueue(index: Int) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val currentQ = _sessionState.value.queue
            if (index in currentQ.indices) {
                val item = currentQ[index]
                if (isLegacyQueueEndpoint(targetEndpoint)) {
                    val queueItemId = _sessionState.value.queueItemIds.getOrNull(index) ?: item.id
                    removeFromQueueLegacy(index, queueItemId, _sessionState.value)
                    return
                }
                if (ui9DispatchVersionedEdit(org.michimusic.link.dto.UI9VersionedQueueMutation.Remove(index))) return
                if (!remoteQueueRemovalUnambiguous(currentQ.map { it.id }, index)) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = RemoteCommandRecord(
                            endpointId = targetEndpoint.id,
                            epoch = opEpoch,
                            action = "remove_queue_item",
                            param = item.id,
                            status = RemoteCommandStatus.UNSUPPORTED,
                            resultMessage = "No se puede eliminar una aparición repetida: el servidor no informa un ID único de elemento",
                        ),
                    )
                    return
                }
                val cmd = RemoteCommandRecord(
                    endpointId = targetEndpoint.id,
                    epoch = opEpoch,
                    action = "remove_queue_item",
                    param = item.id,
                    status = RemoteCommandStatus.PENDING,
                )
                val expected = currentQ.map(::ui9ActionIdentity)
                val feedback = ui9AdmitRemoteEdit() ?: return
                ui9RemoteCommandAdmitted()
                _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd, statusMessage = "Cambio de cola remoto en curso")
                scope.launch {
                    if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                    val before = ui9RemoteEditPreflight(client, cmd, expected, UI9RemoteEdit.Remove(index), feedback) ?: return@launch
                    val wanted = expected.toMutableList().apply { removeAt(index) }
                    val result = client?.removeQueueItem(item.id)
                    if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                    val outcome = if (result != null && result.isSuccess) {
                        val queue = client?.let { ui9ReadQueueCommand(it, cmd) }
                        if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                        val actual = queue?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                        val observed = ui9ObservedQueueEdit(expected, wanted, actual, before.queueId, queue?.queueId)
                        cmd.copy(status = if (observed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                            resultMessage = if (observed) "Cambio de cola remoto observado" else "Orden recibida; modificación exacta de cola no confirmada")
                    } else {
                        val (failStatus, failMsg) = resolveFailureStatus(client, result)
                        cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                    }
                    if (ui9RemoteCommandClientCurrent(cmd, client)) {
                        ui9FinishRemoteEdit(cmd, client, feedback, outcome) {
                            _sessionState.value.queue.map(::ui9ActionIdentity) == wanted
                        }
                    }
                }
            }
        } else {
            ui9LocalQueueEdit { finish -> audioController?.removeQueueWithReceipt(index)?.let(finish) }
        }
    }

    private fun playNowLegacy(track: Track, state: PlaybackSessionState) {
        val endpoint = state.activeEndpoint
        val epoch = _sessionEpoch.get()
        val client = currentClient(endpoint.id)
        val base = RemoteCommandRecord(
            endpointId = endpoint.id, epoch = epoch, action = "play_track", param = track.id,
            status = if (client == null) RemoteCommandStatus.DISCONNECTED else RemoteCommandStatus.PENDING,
            resultMessage = if (client == null) "Cliente no disponible o desconectado" else "",
        )
        _sessionState.value = _sessionState.value.copy(
            lastRemoteCommand = base,
            statusMessage = if (client == null) base.resultMessage else "Selección remota en curso",
        )
        if (client == null) return
        ui9RemoteCommandAdmitted()
        scope.launch(ioDispatcher) {
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            val result = client.sendPlaybackCommand("play", "", track.id)
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            if (result.isFailure) {
                val (status, message) = resolveFailureStatus(client, result)
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = base.copy(status = status, resultMessage = message),
                    statusMessage = message,
                )
                return@launch
            }
            val playback = client.getPlaybackState().getOrNull()
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            val queue = client.getQueue().getOrNull()
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (!ui9RemoteCommandClientCurrent(base, client)) return@withContext
                if (playback == null) {
                    val message = "Comando aceptado; sincronización de estado pendiente"
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = base.copy(status = RemoteCommandStatus.ACCEPTED, resultMessage = message),
                        statusMessage = message,
                    )
                    return@withContext
                }
                applyRemoteState(null, playback, queue, endpoint.id)
                if (queue != null && _sessionState.value.currentTrack == null) {
                    val index = playback.queueIndex?.takeIf { it in queue.effectiveTracks.indices }
                        ?: queue.currentIndex?.takeIf { it in queue.effectiveTracks.indices }
                    val row = index?.let { queue.effectiveTracks.getOrNull(it) }
                    if (row != null) {
                        _sessionState.value = _sessionState.value.copy(
                            currentTrack = ui9HostQueueTrack(row, endpoint.id),
                            queueIndex = index,
                            isPlaying = playback.playing,
                        )
                    }
                }
                // K28: an ACK plus a generic GET is not proof of the requested
                // song. Confirmation requires the host to report the exact
                // requested track as the active occurrence, not merely playing.
                val activeIndex = playback.queueIndex?.takeIf { it in (queue?.effectiveTracks?.indices ?: IntRange.EMPTY) }
                    ?: queue?.currentIndex?.takeIf { it in queue.effectiveTracks.indices }
                val activeQueueTrackId = activeIndex?.let { queue?.effectiveTracks?.getOrNull(it)?.trackId }
                val occurrenceAgrees = activeQueueTrackId == null ||
                    playback.effectiveTrackId.isBlank() || activeQueueTrackId == playback.effectiveTrackId
                val activeTrackId = playback.effectiveTrackId.ifBlank { activeQueueTrackId.orEmpty() }
                val confirmed = playback.playing && queue != null &&
                    activeTrackId == track.id && occurrenceAgrees
                val message = if (confirmed) {
                    "Reproducción confirmada por ${endpoint.name}"
                } else {
                    "Comando aceptado; sincronización de estado pendiente"
                }
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = base.copy(
                        status = if (confirmed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = message,
                    ),
                    statusMessage = message,
                )
            }
        }
    }

    private fun removeFromQueueLegacy(index: Int, queueItemId: String, state: PlaybackSessionState) {
        val endpoint = state.activeEndpoint
        val epoch = _sessionEpoch.get()
        val client = currentClient(endpoint.id)
        val base = RemoteCommandRecord(
            endpointId = endpoint.id, epoch = epoch, action = "remove_queue_item", param = queueItemId,
            status = if (client == null) RemoteCommandStatus.DISCONNECTED else RemoteCommandStatus.PENDING,
            resultMessage = if (client == null) "Cliente no disponible o desconectado" else "",
        )
        _sessionState.value = _sessionState.value.copy(
            lastRemoteCommand = base,
            statusMessage = if (client == null) base.resultMessage else "Cambio de cola remoto en curso",
        )
        if (client == null) return
        scope.launch(ioDispatcher) {
            // K37: exact remove needs the pre-delete occurrence and order.
            val before = client.getQueue().getOrNull()
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            val beforeItems = before?.effectiveItemIds
            val beforeTracks = before?.effectiveTracks?.map { it.trackId }
            val occurrence = beforeItems?.getOrNull(index)
            val expectedTracks = state.queue.map { it.id }
            val occurrenceUnique = occurrence != null && beforeItems.count { it == occurrence } == 1
            val idWasItem = occurrence != null && occurrence == queueItemId
            val idWasTrackWithUniqueOccurrence = occurrenceUnique &&
                queueItemId == state.queue.getOrNull(index)?.id
            val exactBaseline = before != null && before.hasStableItemIds() &&
                occurrence != null && (idWasItem || idWasTrackWithUniqueOccurrence) &&
                beforeTracks == expectedTracks && index in expectedTracks.indices
            if (!exactBaseline) {
                val message = "La ocurrencia a eliminar no es verificable; no se envió la eliminación"
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = base.copy(
                        status = RemoteCommandStatus.REJECTED, resultMessage = message),
                    statusMessage = message)
                return@launch
            }
            val actualItemId = requireNotNull(occurrence)
            val command = base.copy(param = actualItemId)
            if (!ui9RemoteCommandClientCurrent(command, client)) return@launch
            val result = client.removeQueueItem(actualItemId)
            if (!ui9RemoteCommandClientCurrent(command, client)) return@launch
            if (result.isFailure) {
                val (status, message) = resolveFailureStatus(client, result)
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = command.copy(status = status, resultMessage = message),
                    statusMessage = message,
                )
                return@launch
            }
            val playback = client.getPlaybackState().getOrNull()
            // K50: the client/authority may change across the first suspension.
            // Do not spend another request on a retired transport.
            if (!ui9RemoteCommandClientCurrent(command, client)) return@launch
            val queue = client.getQueue().getOrNull()
            if (!ui9RemoteCommandClientCurrent(command, client)) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (!ui9RemoteCommandClientCurrent(command, client)) return@withContext
                if (playback != null) {
                    applyRemoteState(null, playback, queue, endpoint.id)
                } else if (queue != null) {
                    applyRemoteQueueOnly(queue, endpoint.id)
                }
                val afterItems = queue?.effectiveItemIds
                val afterTracks = queue?.effectiveTracks?.map { it.trackId }
                val expectedItems = requireNotNull(beforeItems).filterIndexed { i, _ -> i != index }
                val expectedAfterTracks = expectedTracks.filterIndexed { i, _ -> i != index }
                val removed = queue != null && queue.hasStableItemIds() &&
                    afterItems == expectedItems && afterTracks == expectedAfterTracks
                val message = if (removed) "Elemento eliminado de la cola remota"
                    else "Comando aceptado; eliminación exacta no confirmada"
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = command.copy(
                        status = if (removed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = message,
                    ),
                    statusMessage = message,
                )
            }
        }
    }

    private fun setRepeatModeLegacy(mode: Int, state: PlaybackSessionState) {
        val endpoint = state.activeEndpoint
        val epoch = _sessionEpoch.get()
        val client = currentClient(endpoint.id)
        val wire = when (mode) {
            1 -> "one"
            2 -> "all"
            else -> "off"
        }
        val base = RemoteCommandRecord(
            endpointId = endpoint.id, epoch = epoch, action = "set_repeat_mode", param = wire,
            status = if (client == null) RemoteCommandStatus.DISCONNECTED else RemoteCommandStatus.PENDING,
            resultMessage = if (client == null) "Cliente no disponible o desconectado" else "",
        )
        _sessionState.value = _sessionState.value.copy(
            lastRemoteCommand = base,
            statusMessage = if (client == null) base.resultMessage else "Cambio de repetición remoto en curso",
        )
        if (client == null) return
        ui9RemoteCommandAdmitted()
        scope.launch(ioDispatcher) {
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            val result = client.setQueueRepeatMode(wire, null, null)
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            if (result.isFailure) {
                val (status, message) = resolveFailureStatus(client, result)
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = base.copy(status = status, resultMessage = message),
                    statusMessage = message,
                )
                return@launch
            }
            val response = result.getOrNull()
            val responseMode = when (response?.effectiveMode?.trim()?.lowercase()) {
                "off" -> 0
                "one" -> 1
                "all" -> 2
                else -> null
            }
            val stateMode = if (responseMode == null) {
                client.getPlaybackState().getOrNull()?.ui9Fields?.repeat
            } else null
            val observedMode = responseMode ?: stateMode
            if (!ui9RemoteCommandClientCurrent(base, client)) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (!ui9RemoteCommandClientCurrent(base, client)) return@withContext
                val confirmed = observedMode == mode
                val message = if (confirmed) {
                    "Repetición remota confirmada"
                } else {
                    "Comando aceptado; repetición exacta no confirmada por el host"
                }
                _sessionState.value = _sessionState.value.copy(
                    repeatMode = if (confirmed) mode else _sessionState.value.repeatMode,
                    lastRemoteCommand = base.copy(
                        status = if (confirmed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = message,
                    ),
                    statusMessage = message,
                )
            }
        }
    }

    fun playNow(track: Track) {
        if (isRemotePlaybackHost) {
            val state = _sessionState.value
            val revision = state.ui9QueueRevision
            if (isLegacyQueueEndpoint(state.activeEndpoint)) {
                playNowLegacy(track, state)
                return
            }
            if (revision == null) {
                _sessionState.value = state.copy(
                    statusMessage = "El host no acreditó autoridad de cola; selección no enviada")
                return
            }
            if (!ui9CanSendHostTrack(track, state.activeEndpoint)) return
            if (revision.valid() != true || revision.trackIds != state.queue.map { it.id }) {
                _sessionState.value = state.copy(statusMessage = "La revisión de cola no es verificable; selección no enviada")
                return
            }
            // Play Now is explicit selection, not permission to replace a different queue.
            when (val decision = ui9RemotePlayNowDecision(state.queue, track, revision, state.activeEndpoint.id,
                ui9HostTrackUri(state.activeEndpoint.id, track.id))) {
                is UI9PlayNowDecision.Existing -> {
                    if (state.isPlaying) skipToQueueIndex(decision.index)
                    else ui9StartExistingHostTrack(track, revision, decision.index)
                }
                UI9PlayNowDecision.NewQueue -> playQueue(listOf(track), 0)
                UI9PlayNowDecision.Rejected -> _sessionState.value = state.copy(
                    statusMessage = "Hay varias apariciones posibles; selecciona la fila exacta de la cola")
            }
        } else {
            val q = currentTransportPresentation().queue
            when (ui9PlayNowDecision(q, track)) {
                is UI9PlayNowDecision.Existing -> skipToQueueIndex((ui9PlayNowDecision(q, track) as UI9PlayNowDecision.Existing).index)
                UI9PlayNowDecision.NewQueue -> audioController?.playQueue(listOf(track), 0)
                UI9PlayNowDecision.Rejected -> _sessionState.value = _sessionState.value.copy(
                    statusMessage = "La canción o su revisión no es inequívoca. Vuelve a seleccionarla en la biblioteca.",
                )
            }
        }
    }

    /**
     * Authoritative queue playback coordinator (Gate 0 / K46D-33 / K46D-34).
     *
     * Authority 1: STREAM_RECEIVER (Michi Stream ReceiverLite)
     *   Mobile is the decoder and sends PCM RTP to Michi Stream with phone speaker muted.
     *   Local and streaming tracks are fully supported through the local engine.
     * Authority 2: REMOTE_PLAYBACK_HOST (Server / Desktop Player)
     *   Remote host decodes from its own music catalog. Full queue semantics via transferQueue,
     *   or honest warning if local files cannot be decoded by the remote host.
     * Authority 3: Local Phone
     *   Dispatched directly to AudioController.
     */
    /**
     * MI-16: last-mile queue authorization INSIDE the active session owner.
     * The caller captures a ticket BEFORE availability IO. This method never
     * delegates to the generic remote-capable playQueue() fallback.
     */
    private val intelligenceTickets =
        org.michimusic.core.intelligence.MichiIntelligenceQueueTicketLedger()

    data class IntelligenceQueueTicket(
        val sessionEpoch: Long,
        val intentGeneration: Long,
        val outputRevision: Long,
        /** Unique click receipt: later requests invalidate earlier IO responses. */
        val requestId: Long,
    )

    fun intelligenceQueueTicket(): IntelligenceQueueTicket? {
        val state = _sessionState.value
        val output = org.michimusic.player.PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        val stable = state.handoffState == HandoffState.IDLE ||
            state.handoffState == HandoffState.LOCAL_PLAYING
        if (!intent.localAllowed || intent.pending || isRemoteSelected ||
            !org.michimusic.core.intelligence.MichiLocalPlaybackGate.permits(
                state.activeEndpoint.id, state.activeEndpoint.isLocal,
                state.isRemoteActive, stable) ||
            output.endpointId != "local_phone" || !output.isLocal) return null
        val requestId = intelligenceTickets.issue()
        return IntelligenceQueueTicket(_sessionEpoch.get(), intent.generation, output.revision, requestId)
    }

    fun playIntelligenceQueue(
        tracks: List<Track>, startIndex: Int, ticket: IntelligenceQueueTicket,
    ): Boolean {
        val state = _sessionState.value
        val output = org.michimusic.player.PlayerDependencies.outputAuthority.value
        val stable = state.handoffState == HandoffState.IDLE ||
            state.handoffState == HandoffState.LOCAL_PLAYING
        if (!org.michimusic.core.intelligence.MichiIntelligenceQueuePolicy.permits(
            tracks, startIndex, ticket.sessionEpoch, _sessionEpoch.get(),
            ticket.intentGeneration, ticket.outputRevision, output.revision,
            state.activeEndpoint.id, state.activeEndpoint.isLocal,
            state.isRemoteActive, stable, isRemoteSelected,
            output.endpointId, output.isLocal,
        )) return false
        val localController = audioController ?: return false
        // One-shot and last-click-wins: a slow, earlier availability result can
        // never override the latest user action. No timer, lock or background job.
        if (!intelligenceTickets.consume(ticket.requestId)) return false
        // This is a bounded, already-verified local selection (max six tracks).
        // No suspending work or owner-routing branch occurs between gate and command.
        localController.playQueue(tracks.toList(), startIndex)
        return true
    }

    /** Local-only CUE session dispatch. Never routes virtual clips to Michi Stream
     * or borrows stale local authority during a pending handoff.
     * The UI/library must supply separately authorized physical Track rows.
     */
    fun playCueProgram(
        cueText: String, verifiedLocalFiles: Map<String, Track>, startIndex: Int = 0,
    ): Boolean {
        val state = _sessionState.value
        val output = org.michimusic.player.PlayerDependencies.outputAuthority.value
        val intent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
        val stable = state.handoffState == HandoffState.IDLE ||
            state.handoffState == HandoffState.LOCAL_PLAYING
        if (!intent.localAllowed || intent.pending || isRemoteSelected ||
            !org.michimusic.core.intelligence.MichiLocalPlaybackGate.permits(
                state.activeEndpoint.id, state.activeEndpoint.isLocal,
                state.isRemoteActive, stable,
            ) || output.endpointId != "local_phone" || !output.isLocal) return false
        val result = audioController?.playCueProgram(
            cueText, verifiedLocalFiles, startIndex,
        ) == true
        if (result) intelligenceTickets.cancel()
        return result
    }

    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        confirmedAction: RemoteQueueAction? = null
    ) {
        if (confirmedAction != null) {
            // This compatibility overload cannot carry a ticket. Never reserve or play
            // locally as a side effect of a stale confirmation.
            _sessionState.value = _sessionState.value.copy(statusMessage = "La confirmación requiere un ticket vigente")
            return
        }
        val intent = reserveQueuePlayback() // capture destination and supersede before coroutine launch
        val feedback = if (!isRemotePlaybackHost) selectionFeedback(intent) else null
        if (tracks.isEmpty()) return
        if (startIndex !in tracks.indices) {
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "La canción seleccionada ya no está disponible en esta cola."
            )
            return
        }
        val validIndex = startIndex
        if (!isRemotePlaybackHost) {
            if (feedback == null) audioController?.playQueue(tracks, validIndex)
            else audioController?.playQueueWithFeedback(tracks, validIndex, feedback)
            return
        }
        val localFileOnRemoteHost = tracks.any { track ->
            track.source == TrackSource.LOCAL &&
                (track.filepath.startsWith("/") || track.filepath.startsWith("file://"))
        }
        if (localFileOnRemoteHost) {
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "Pista local no disponible en ${_sessionState.value.activeEndpoint.name}; cambia la salida a 'Este teléfono'.",
            )
            return
        }
        val snapshot = tracks.toList()
        scope.launch {
            requestReservedQueuePlayback(snapshot, startIndex, confirmedAction, null, intent)
        }
    }

    /** Reserve before playlist IO, using the same queue authority as direct selection. */
    internal suspend fun requestDeferredPlaylistPlayback(load: suspend () -> List<Track>): QueuePlaybackOutcome =
        withContext(Dispatchers.Main.immediate) {
            val intent = reserveQueuePlayback()
            val feedback = if (!isRemotePlaybackHost) selectionFeedback(intent) else null
            val caller = kotlinx.coroutines.currentCoroutineContext()[Job]
            if (caller != null) deferredPlaylistCaller = intent.operationId to caller
            fun current() = caller?.isActive != false &&
                isQueuePlaybackCurrent(intent.operationId, intent.epoch, intent.endpointId) &&
                (!isRemotePlaybackHost || intent.remoteCurrent(ui9RemoteCommandGeneration))
            var count = 0
            suspend fun loadSnapshot(): List<Track> {
                if (!current()) return emptyList()
                val result = load().toList()
                if (!current()) return emptyList()
                count = result.size
                return result
            }
            fun obsolete() = QueuePlaybackOutcome.Obsolete(intent.operationId, intent.endpointId, count, 0,
                intent.epoch, "La selección de playlist fue reemplazada")
            var displayedConfirmation: RemoteQueuePreflightDecision.ConfirmationRequired? = null
            try {
                if (isRemotePlaybackHost) {
                    val snapshot = loadSnapshot()
                    if (!current()) return@withContext obsolete()
                    val outcome = requestReservedQueuePlayback(snapshot, 0, null, null, intent)
                    if (outcome is QueuePlaybackOutcome.PendingConfirmation)
                        displayedConfirmation = outcome.confirmation
                    return@withContext outcome
                }
                val installed = if (feedback == null) audioController?.requestDeferredPlaylistQueue(::loadSnapshot, ::current) == true
                else audioController?.requestDeferredPlaylistQueueWithFeedback(::loadSnapshot,
                    { isQueuePlaybackCurrent(intent.operationId, intent.epoch, intent.endpointId) }, feedback) == true
                if (!current()) return@withContext obsolete()
                if (installed) QueuePlaybackOutcome.Accepted(intent.operationId, intent.endpointId, count, 0,
                    intent.epoch, "Cola verificada e instalada; inicio de audio pendiente de confirmación")
                else QueuePlaybackOutcome.Rejected(intent.operationId, intent.endpointId, count, 0,
                    intent.epoch, "No se pudo verificar la playlist seleccionada")
            } finally {
                if (caller?.isActive == false) {
                    if (_activeQueuePlaybackOp.compareAndSet(intent.operationId, null))
                        ui9RetireLocalOutcomeForQueueIntent(intent.operationId)
                    displayedConfirmation?.let { shown ->
                        ui9ClaimDisplayedConfirmation(_pendingQueueConfirmation, shown)?.let {
                            _issuedTickets.remove(it.ticket.ticketId, it.ticket)
                            ui9ConfirmationBinding.retire(it.ticket)
                        }
                    }
                }
                if (deferredPlaylistCaller?.first == intent.operationId) deferredPlaylistCaller = null
            }
        }

    private fun reserveQueuePlayback(confirmedTicket: RemoteQueueAuthorizationTicket? = null): UI9QueueLaunchStamp {
        intelligenceTickets.cancel()
        ui9RetireLocalQueueNotice()
        ui9RetireRemoteSeek()
        _sessionState.value = _sessionState.value.copy(statusMessage = null)
        ui9FeedbackAuthority.retire()
        val stamp = UI9QueueLaunchStamp(java.util.UUID.randomUUID().toString(), _sessionEpoch.get(),
            _sessionState.value.activeEndpoint.id, if (isRemotePlaybackHost) ui9FeedbackAuthority.reserve() else null,
            ui9RemoteCommandGeneration.takeIf { isRemotePlaybackHost })
        _activeQueuePlaybackOp.set(stamp.operationId)
        remoteObservationGeneration.incrementAndGet()
        // Retire an older pending command before another proposal can publish.
        val oldCommand = _sessionState.value.lastRemoteCommand
        if (oldCommand != null && oldCommand.status != RemoteCommandStatus.OBSOLETE) {
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = oldCommand.copy(
                status = RemoteCommandStatus.OBSOLETE, resultMessage = null))
        }
        // Any previously issued ticket for this endpoint loses authority, even when
        // its modal has already been claimed and is no longer visible.
        ui9ConfirmationBinding.retainOnly(confirmedTicket)
        _issuedTickets.values.removeIf { it.endpointId == stamp.endpointId && it !== confirmedTicket }
        val pending = _pendingQueueConfirmation.value
        if (pending != null && pending.ticket !== confirmedTicket) {
            ui9ClaimDisplayedConfirmation(_pendingQueueConfirmation, pending)?.let {
                _issuedTickets.remove(it.ticket.ticketId, it.ticket)
                ui9ConfirmationBinding.retire(it.ticket)
            }
        }
        return stamp
    }

    suspend fun requestQueuePlayback(
        tracks: List<Track>,
        startIndex: Int = 0,
        confirmedAction: RemoteQueueAction? = null,
        confirmedTicket: RemoteQueueAuthorizationTicket? = null,
    ): QueuePlaybackOutcome = withContext(Dispatchers.Main.immediate) {
        val snapshot = tracks.toList()
        val endpoint = _sessionState.value.activeEndpoint.id
        val epochNow = _sessionEpoch.get()
        if (!ui9ConfirmationArgumentsValid(confirmedAction, confirmedTicket != null)) {
            return@withContext QueuePlaybackOutcome.Rejected(java.util.UUID.randomUUID().toString(),
                endpoint, snapshot.size, startIndex, epochNow, "La acción y su ticket deben corresponder")
        }
        // An old/replayed ticket must not supersede a newer valid intent or fall through to local playback.
        if (confirmedTicket != null) {
            val live = _sessionState.value.activeEndpoint
            val epoch = _sessionEpoch.get()
            if (!isRemotePlaybackHost || confirmedTicket.sessionEpoch != epoch || confirmedTicket.endpointId != live.id) {
                return@withContext QueuePlaybackOutcome.Obsolete(java.util.UUID.randomUUID().toString(),
                    confirmedTicket.endpointId, tracks.size, startIndex, confirmedTicket.sessionEpoch,
                    "El destino o la sesión cambiaron durante la confirmación")
            }
            if (_issuedTickets[confirmedTicket.ticketId] !== confirmedTicket ||
                !ui9ConfirmationBinding.matches(confirmedTicket, currentClient(live.id))) {
                return@withContext QueuePlaybackOutcome.Rejected(java.util.UUID.randomUUID().toString(),
                    live.id, tracks.size, startIndex, epoch,
                    "El ticket de confirmación no fue emitido por esta sesión o ya ha sido consumido")
            }
            if (confirmedTicket.isExpired) {
                _issuedTickets.remove(confirmedTicket.ticketId, confirmedTicket)
                ui9ConfirmationBinding.retire(confirmedTicket)
                ui9ClaimTicketConfirmation(_pendingQueueConfirmation, confirmedTicket) { it.ticket }
                return@withContext QueuePlaybackOutcome.Cancelled(java.util.UUID.randomUUID().toString(),
                    live.id, snapshot.size, startIndex, epoch, "La confirmación de cola caducó. Vuelve a intentarlo")
            }
            confirmedTicket.ui9ProposalRejection(snapshot, startIndex)?.let { reason ->
                return@withContext QueuePlaybackOutcome.Rejected(java.util.UUID.randomUUID().toString(),
                    live.id, snapshot.size, startIndex, epoch, reason)
            }
        }
        if (confirmedAction == RemoteQueueAction.CANCEL && confirmedTicket != null) {
            _issuedTickets.remove(confirmedTicket.ticketId, confirmedTicket)
            ui9ConfirmationBinding.retire(confirmedTicket)
            ui9ClaimTicketConfirmation(_pendingQueueConfirmation, confirmedTicket) { it.ticket }
            return@withContext QueuePlaybackOutcome.Cancelled(java.util.UUID.randomUUID().toString(),
                endpoint, snapshot.size, startIndex, epochNow)
        }
        requestReservedQueuePlayback(snapshot, startIndex, confirmedAction, confirmedTicket,
            reserveQueuePlayback(confirmedTicket))
    }

    private suspend fun requestReservedQueuePlayback(
        tracks: List<Track>, startIndex: Int, confirmedAction: RemoteQueueAction?,
        confirmedTicket: RemoteQueueAuthorizationTicket?, intent: UI9QueueLaunchStamp,
    ): QueuePlaybackOutcome {
        val opId = intent.operationId
        val opEpoch = intent.epoch
        val activeEp = _sessionState.value.activeEndpoint
        if (!intent.matches(_activeQueuePlaybackOp.get(), _sessionEpoch.get(), activeEp.id) ||
            (isRemotePlaybackHost && !intent.remoteCurrent(ui9RemoteCommandGeneration))) {
            confirmedTicket?.let {
                _issuedTickets.remove(it.ticketId, it)
                ui9ConfirmationBinding.retire(it)
            }
            return QueuePlaybackOutcome.Obsolete(opId, intent.endpointId, tracks.size, startIndex, opEpoch,
                "La solicitud fue reemplazada antes de iniciar")
        }

        if (tracks.isEmpty()) {
            return QueuePlaybackOutcome.Rejected(
                operationId = opId,
                endpointId = activeEp.id,
                requestedTrackCount = 0,
                requestedIndex = startIndex,
                epoch = opEpoch,
                reason = "La lista de reproducción está vacía"
            )
        }

        if (startIndex !in tracks.indices) {
            val reason = "La canción seleccionada ya no está disponible en esta cola."
            _sessionState.value = _sessionState.value.copy(statusMessage = reason)
            return QueuePlaybackOutcome.Rejected(
                operationId = opId,
                endpointId = activeEp.id,
                requestedTrackCount = tracks.size,
                requestedIndex = startIndex,
                epoch = opEpoch,
                reason = reason,
            )
        }
        val validIndex = startIndex
        val selectedTrack = tracks[validIndex]

        // Authority 1: Michi Stream Receiver
        if (isStreamReceiver) {
            return requestLocalVerifiedQueue(tracks, validIndex, opId, opEpoch, activeEp.id)
        }

        // Authority 2: Remote Playback Host
        if (isRemotePlaybackHost) {
            val client = currentClient(activeEp.id)
            if (client == null) {
                val cmd = RemoteCommandRecord(
                    commandId = opId,
                    endpointId = activeEp.id,
                    epoch = opEpoch,
                    action = "play_queue",
                    param = selectedTrack.id,
                    status = RemoteCommandStatus.DISCONNECTED,
                    resultMessage = "No hay conexión activa con ${activeEp.name}"
                )
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd,
                    statusMessage = "No hay conexión activa con ${activeEp.name}"
                )
                return QueuePlaybackOutcome.Disconnected(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = tracks.size,
                    requestedIndex = validIndex,
                    epoch = opEpoch,
                    reason = "No hay conexión activa con ${activeEp.name}"
                )
            }

            var commandGeneration = requireNotNull(intent.remoteCommandGeneration)
            fun currentRemote(): Boolean {
                if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) return false
                if (commandGeneration != ui9RemoteCommandGeneration) return false
                val activeCommand = _sessionState.value.lastRemoteCommand
                if (activeCommand?.status == RemoteCommandStatus.PENDING && activeCommand.commandId != opId) return false
                if (isRemotePlaybackHost && currentClient(activeEp.id) === client) return true
                val state = _sessionState.value
                val pending = state.lastRemoteCommand
                if (pending?.commandId == opId && pending.status == RemoteCommandStatus.PENDING) {
                    val message = "La conexión cambió; resultado de cola no confirmado"
                    _sessionState.value = state.copy(lastRemoteCommand = pending.copy(
                        status = RemoteCommandStatus.OBSOLETE, resultMessage = message), statusMessage = message)
                }
                return false
            }
            // A confirmation may have been accepted before the coroutine was scheduled.
            if (confirmedTicket != null && !ui9ConfirmationBinding.matches(confirmedTicket, client)) {
                _issuedTickets.remove(confirmedTicket.ticketId, confirmedTicket)
                ui9ConfirmationBinding.retire(confirmedTicket)
                return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La conexión que emitió la confirmación ya no está disponible")
            }
            // A UI9 revision host must prove every occurrence. A legacy host is
            // admitted only when its own queue payload demonstrated the legacy
            // tracks-only shape; missing evidence is UNKNOWN, never legacy.
            var legacyHost = false
            val allRemotePlayable = tracks.all { t ->
                ui9HostOwnsTrack(ui9ActionIdentity(t), activeEp.id, ui9HostTrackUri(activeEp.id, t.id))
            }

            // K49-03: Pre-dispatch authorization evaluation before issuing destructive remote queue replacements.
            if (confirmedAction == RemoteQueueAction.CANCEL) {
                _pendingQueueConfirmation.value = null
                return QueuePlaybackOutcome.Cancelled(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = tracks.size,
                    requestedIndex = validIndex,
                    epoch = opEpoch,
                    reason = "Transferencia de cola cancelada por el usuario"
                )
            }

            var initialRemoteFingerprint: String? = null
            var initialRemoteSize = 0
            var initialRemotePlaying = false

            if (confirmedAction == null) {
                // M50: Unknown host state must NEVER be interpreted as an empty queue.
                val freshSt = runCatching { client.getPlaybackState().getOrNull() }.getOrNull()
                if (!currentRemote()) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El destino cambió mientras se consultaba su reproducción")
                }
                val freshQ = runCatching { client.getQueue().getOrNull() }.getOrNull()
                if (!currentRemote()) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El destino cambió mientras se consultaba su cola")
                }
                if (freshSt == null || freshQ == null) {
                    return QueuePlaybackOutcome.Failed(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "No se pudo comprobar el estado actual de la cola remota; no se ha enviado ninguna modificación")
                }
                when (remoteQueueAuthority(activeEp, freshQ, freshSt)) {
                    RemoteQueueAuthority.LEGACY_DEMONSTRATED -> legacyHost = true
                    RemoteQueueAuthority.MODERN -> Unit
                    RemoteQueueAuthority.MODERN_DEGRADED -> return QueuePlaybackOutcome.Rejected(
                        opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El host declara una cola degradada o contradictoria; no se modificó su estado")
                    RemoteQueueAuthority.UNKNOWN -> return QueuePlaybackOutcome.Rejected(
                        opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El host no acreditó una autoridad de cola moderna ni legacy; no se envió ninguna modificación")
                }
                if (!legacyHost && (freshQ.ui9Revision?.valid() != true || !ui9RemoteQueueCompatible(freshSt, freshQ))) {
                    return QueuePlaybackOutcome.Rejected(
                        opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "Estado y revisión de cola no coinciden; vuelve a seleccionar")
                }
                if (!legacyHost && !allRemotePlayable) {
                    val reasonMsg = "La cola incluye canciones sin identidad verificable en ${activeEp.name}. Selecciona ese catálogo o cambia la salida a 'Este teléfono'."
                    _sessionState.value = _sessionState.value.copy(statusMessage = reasonMsg)
                    return QueuePlaybackOutcome.Rejected(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = tracks.size,
                        requestedIndex = validIndex,
                        epoch = opEpoch,
                        reason = reasonMsg
                    )
                }
                applyRemoteState(null, freshSt, freshQ, activeEp.id)
                val remoteFingerprint = ui9HostQueueFingerprint(freshQ)
                initialRemoteFingerprint = remoteFingerprint
                initialRemoteSize = freshQ.tracks.size
                initialRemotePlaying = freshSt.playing

                val preflightDecision = RemoteQueuePreflightPolicy.evaluate(
                    destinationId = activeEp.id,
                    destinationName = activeEp.name,
                    remoteQueueSize = freshQ.tracks.size,
                    remoteActiveTrackTitle = freshQ.tracks.getOrNull(freshSt.queueIndex)?.title,
                    remotePlaying = freshSt.playing,
                    proposedTracks = tracks,
                    proposedStartIndex = validIndex,
                    sessionEpoch = opEpoch,
                    snapshotFingerprint = remoteFingerprint,
                )
                if (preflightDecision is RemoteQueuePreflightDecision.ConfirmationRequired) {
                    // K52-03: Invalidate prior unconsumed tickets for this endpoint to prevent ticket accumulation
                    _issuedTickets.values.removeIf { it.endpointId == activeEp.id }
                    // K50-02: Register issued ticket in authoritative manager registry
                    ui9ConfirmationBinding.issue(preflightDecision.ticket, client)
                    _issuedTickets[preflightDecision.ticket.ticketId] = preflightDecision.ticket
                    _pendingQueueConfirmation.value = preflightDecision
                    return QueuePlaybackOutcome.PendingConfirmation(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = tracks.size,
                        requestedIndex = validIndex,
                        epoch = opEpoch,
                        confirmation = preflightDecision
                    )
                }
            }

            _pendingQueueConfirmation.value = null

            // M50: Explicit user action requires a valid ticket. No implicit bypass.
            if (confirmedAction != null && confirmedTicket == null) {
                return QueuePlaybackOutcome.Rejected(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La modificación de cola requiere una confirmación válida")
            }
            if (confirmedTicket != null) {
                // K50-02: Validate ticket against issued registry and consume it (single-use policy)
                val recordedTicket = _issuedTickets.remove(confirmedTicket.ticketId)
                ui9ConfirmationBinding.retire(confirmedTicket)
                if (recordedTicket !== confirmedTicket) {
                    return QueuePlaybackOutcome.Rejected(
                        opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El ticket de confirmación no fue emitido por esta sesión o ya ha sido consumido"
                    )
                }
                if (confirmedTicket.isExpired) {
                    return QueuePlaybackOutcome.Cancelled(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "La confirmación de cola caducó. Vuelve a intentarlo")
                }
                if (confirmedTicket.sessionEpoch != opEpoch || confirmedTicket.endpointId != activeEp.id) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El destino o la sesión cambiaron durante la confirmación")
                }
                // Recheck the exact authorized identity vector and occurrence after registry consumption.
                confirmedTicket.ui9ProposalRejection(tracks, validIndex)?.let { reason ->
                    return QueuePlaybackOutcome.Rejected(opId, activeEp.id, tracks.size, validIndex, opEpoch, reason)
                }
            }

            // Never mutate a host on an unknown state or after an obsolete network response.
            val liveSt = runCatching { client.getPlaybackState().getOrNull() }.getOrNull()
            if (!currentRemote()) {
                return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La reproducción cambió durante la comprobación final")
            }
            val liveQ = runCatching { client.getQueue().getOrNull() }.getOrNull()
            if (!currentRemote()) {
                return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La cola cambió de destino durante la comprobación final")
            }
            if (liveSt == null || liveQ == null) {
                return QueuePlaybackOutcome.Failed(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "No se pudo verificar la cola del host; modificación no enviada")
            }

            when (remoteQueueAuthority(activeEp, liveQ, liveSt)) {
                RemoteQueueAuthority.LEGACY_DEMONSTRATED -> legacyHost = true
                RemoteQueueAuthority.MODERN -> legacyHost = false
                RemoteQueueAuthority.MODERN_DEGRADED -> return QueuePlaybackOutcome.Rejected(
                    opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "El host declara una cola degradada o contradictoria; no se modificó su estado")
                RemoteQueueAuthority.UNKNOWN -> return QueuePlaybackOutcome.Rejected(
                    opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "El host no acreditó una autoridad de cola moderna ni legacy; no se modificó la cola")
            }
            val authorizedRevision = liveQ.ui9Revision
            if (!legacyHost && (authorizedRevision?.valid() != true || !ui9RemoteQueueCompatible(liveSt, liveQ))) {
                return QueuePlaybackOutcome.Rejected(
                    opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "El host no ofrece revisión verificable o cambió su estado; no se modificó la cola")
            }
            val liveFingerprint = ui9HostQueueFingerprint(liveQ)
            if (confirmedAction == null) {
                // K50-01: An initially empty/idle queue must NOT become occupied without explicit user confirmation!
                if (liveQ.tracks.isNotEmpty() || liveSt.playing ||
                    liveQ.tracks.size != initialRemoteSize || liveFingerprint != initialRemoteFingerprint) {
                    val newDecision = RemoteQueuePreflightPolicy.evaluate(
                        destinationId = activeEp.id,
                        destinationName = activeEp.name,
                        remoteQueueSize = liveQ.tracks.size,
                        remoteActiveTrackTitle = liveQ.tracks.getOrNull(liveSt.queueIndex)?.title,
                        remotePlaying = liveSt.playing,
                        proposedTracks = tracks,
                        proposedStartIndex = validIndex,
                        sessionEpoch = opEpoch,
                        snapshotFingerprint = liveFingerprint,
                    )
                    if (newDecision is RemoteQueuePreflightDecision.ConfirmationRequired) {
                        ui9ConfirmationBinding.issue(newDecision.ticket, client)
                        _issuedTickets[newDecision.ticket.ticketId] = newDecision.ticket
                        _pendingQueueConfirmation.value = newDecision
                        return QueuePlaybackOutcome.PendingConfirmation(
                            operationId = opId,
                            endpointId = activeEp.id,
                            requestedTrackCount = tracks.size,
                            requestedIndex = validIndex,
                            epoch = opEpoch,
                            confirmation = newDecision
                        )
                    } else {
                        return QueuePlaybackOutcome.Cancelled(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                            "La cola remota cambió antes de transferir; operación detenida")
                    }
                }
            } else if (confirmedTicket != null) {
                if (confirmedTicket.snapshotTrackCount != liveQ.tracks.size ||
                    confirmedTicket.snapshotTrackFingerprint == null ||
                    confirmedTicket.snapshotTrackFingerprint != liveFingerprint) {
                    return QueuePlaybackOutcome.Cancelled(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "La cola remota cambió desde la confirmación; vuelve a revisarla")
                }
            }

            val isAppend = confirmedAction == RemoteQueueAction.APPEND
            if (isAppend && (liveSt.queueIndex !in liveQ.tracks.indices || liveSt.effectivePosition < 0L)) {
                return QueuePlaybackOutcome.Rejected(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La posición actual de la cola remota no es verificable; no se añadieron canciones")
            }
            val finalTracks = if (isAppend) liveQ.tracks.map { ui9HostQueueTrack(it, activeEp.id) } + tracks else tracks
            val finalIndex = if (isAppend) liveSt.queueIndex else validIndex
            val finalPos = if (isAppend) liveSt.effectivePosition else 0L
            val transferSource = if (isAppend) "mobile_queue_append" else "mobile_queue"

            val trackIds = finalTracks.map { it.id }
            val cmd = RemoteCommandRecord(
                commandId = opId,
                endpointId = activeEp.id,
                epoch = opEpoch,
                action = if (isAppend) "append_queue" else "play_queue",
                param = selectedTrack.id,
                status = RemoteCommandStatus.PENDING,
            )
            if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(opId, activeEp.id,
                finalTracks.size, finalIndex, opEpoch, "Otra orden sustituyó la selección antes del despacho")
            ui9RemoteCommandAdmitted()
            commandGeneration = ui9RemoteCommandGeneration
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            try {

            // Append to a versioned host without rebuilding its queue, changing the
            // current occurrence, or sending Play. The server owns the active track.
            val appendRevision = authorizedRevision
            if (isAppend && appendRevision != null) {
                val addedIds = tracks.map { it.id }
                try {
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch)
                    val receipt = client.ui9InsertQueueOccurrences(appendRevision, addedIds, false)
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch)
                    val observed = ui9ReadQueueCommand(client, cmd)
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch)
                    val proof = receipt.getOrNull()?.let { ack ->
                        org.michimusic.link.dto.ui9AppendObserved(appendRevision, observed?.ui9Revision, ack, addedIds)
                    } == true && observed?.ui9Revision?.exact(_sessionState.value.ui9QueueRevision) == true
                    val message = if (proof) "Canciones añadidas a la cola remota sin ordenar otro inicio de reproducción"
                        else "Adición remota no confirmada; revisa la cola antes de repetir"
                    val status = when { proof -> RemoteCommandStatus.CONFIRMED
                        receipt.isFailure -> RemoteCommandStatus.FAILED
                        else -> RemoteCommandStatus.ACCEPTED }
                    ui9FinishRemoteEdit(cmd, client, UI9EditFeedbackLease(intent.feedbackTicket, opId),
                        cmd.copy(status = status, resultMessage = message)) {
                        observed?.ui9Revision?.exact(_sessionState.value.ui9QueueRevision) == true
                    }
                    // This is a queue edit, not proof that the selected new song plays.
                    return if (receipt.isFailure) QueuePlaybackOutcome.Failed(opId, activeEp.id, tracks.size, validIndex, opEpoch, message)
                    else QueuePlaybackOutcome.Accepted(opId, activeEp.id, tracks.size, validIndex, opEpoch, message)
                } finally {
                    if (ui9RemoteCommandCurrent(cmd)) _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(status = RemoteCommandStatus.OBSOLETE, resultMessage = "Adición retirada; resultado no confirmado"),
                        statusMessage = "Adición retirada; resultado no confirmado")
                }
            }

            val req = org.michimusic.link.dto.QueueTransferRequest(
                trackIds = trackIds,
                currentIndex = finalIndex,
                positionMs = finalPos,
                source = transferSource,
                queueId = liveQ.queueId.ifBlank { null }
            )

            // Operation check before transferQueue
            if (!currentRemote()) {
                return QueuePlaybackOutcome.Obsolete(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = finalTracks.size,
                    requestedIndex = finalIndex,
                    epoch = opEpoch,
                    reason = "Sesión invalidada antes de transferir cola"
                )
            }

            val guardedReq = if (authorizedRevision != null && authorizedRevision.valid()) {
                req.copy(queueId = authorizedRevision.queueId,
                    expectedQueueVersion = authorizedRevision.version,
                    serverBootId = authorizedRevision.bootId)
            } else {
                req.copy(queueId = liveQ.queueId.ifBlank { null },
                    expectedQueueVersion = liveQ.queueVersion,
                    serverBootId = liveQ.serverBootId.ifBlank { null })
            }
            val transferRes = client.transferQueue(guardedReq)

            // Epoch & operation guard after transferQueue
            if (!currentRemote()) {
                return QueuePlaybackOutcome.Obsolete(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = finalTracks.size,
                    requestedIndex = finalIndex,
                    epoch = opEpoch,
                    reason = "Sesión invalidada durante la transferencia de cola"
                )
            }

            if (ui9TransferAccepted(transferRes.getOrNull())) {
                // A transfer ACK alone is not authorization to play a possibly substituted queue.
                val installedQ = client.getQueue().getOrNull()
                if (!currentRemote()) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                }
                val installedSt = client.getPlaybackState().getOrNull()
                if (!currentRemote()) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                }
                val transferExact = legacyHost ||
                    (authorizedRevision != null && org.michimusic.link.dto.ui9TransferRevision(
                        authorizedRevision, transferRes.getOrNull(),
                        trackIds, finalIndex, finalPos, installedQ?.ui9Revision))
                if (!legacyHost && (installedQ == null || installedSt == null ||
                    !ui9HandoffReadbackMatches(trackIds, finalIndex, installedSt, installedQ) ||
                    !transferExact)) {
                    if (installedSt != null) applyRemoteState(null, installedSt, installedQ, activeEp.id)
                    else applyRemoteQueueOnly(installedQ, activeEp.id)
                    val reason = when {
                        installedQ != null && installedQ.tracks.size != finalTracks.size ->
                            "Transferencia recibida; la longitud de cola no coincide con la solicitada. No se envió Play."
                        installedSt != null && installedQ != null &&
                            installedSt.effectiveTrackId.isNotBlank() &&
                            installedSt.effectiveTrackId != selectedTrack.id ->
                            "Transferencia recibida; la pista activa no coincide con pista solicitada. No se envió Play."
                        else -> "Transferencia recibida; la cola exacta no está confirmada. No se envió Play."
                    }
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(status = RemoteCommandStatus.ACCEPTED, resultMessage = reason),
                        statusMessage = reason)
                    return QueuePlaybackOutcome.Accepted(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch, reason)
                }
                val installedRevision = installedQ?.ui9Revision
                if (installedRevision == null) {
                    // K33: a transfer ACK is not permission to play. Verify the installed
                    // queue occurrence first; only then send Play, then read the result.
                    val installedExact = installedQ != null && installedSt != null &&
                        installedQ.effectiveTracks.map { it.trackId } == finalTracks.map { it.id } &&
                        ui9HandoffReadbackMatches(trackIds, finalIndex, installedSt, installedQ)
                    if (!installedExact) {
                        if (installedSt != null) applyRemoteState(null, installedSt, installedQ, activeEp.id)
                        else if (installedQ != null) applyRemoteQueueOnly(installedQ, activeEp.id)
                        val sizeMismatch = installedQ != null &&
                            installedQ.effectiveTracks.size != finalTracks.size
                        val trackMismatch = installedSt != null &&
                            installedSt.effectiveTrackId.isNotBlank() &&
                            installedSt.effectiveTrackId != finalTracks[finalIndex].id
                        val reason = when {
                            sizeMismatch ->
                                "Transferencia recibida; la longitud de cola no coincide con la solicitada. No se envió Play."
                            trackMismatch ->
                                "Transferencia recibida; la pista activa no coincide con pista solicitada. No se envió Play."
                            else ->
                                "Transferencia recibida; la cola instalada no acredita identidad, orden y ocurrencia. No se envió Play."
                        }
                        _sessionState.value = _sessionState.value.copy(
                            lastRemoteCommand = cmd.copy(
                                status = RemoteCommandStatus.ACCEPTED, resultMessage = reason),
                            statusMessage = reason)
                        return QueuePlaybackOutcome.Accepted(
                            opId, activeEp.id, finalTracks.size, finalIndex, opEpoch, reason)
                    }
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(
                        opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                    val playRes = client.sendPlaybackCommand("play")
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(
                        opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                    if (playRes.isFailure) {
                        val (status, reason) = resolveFailureStatus(client, playRes)
                        _sessionState.value = _sessionState.value.copy(
                            lastRemoteCommand = cmd.copy(status = status, resultMessage = reason),
                            statusMessage = reason)
                        return QueuePlaybackOutcome.Failed(opId, activeEp.id, finalTracks.size,
                            finalIndex, opEpoch, "$status: $reason")
                    }
                    val observedQ = client.getQueue().getOrNull()
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(
                        opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                    val observedSt = client.getPlaybackState().getOrNull()
                    if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(
                        opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                    if (observedSt != null) applyRemoteState(null, observedSt, observedQ, activeEp.id)
                    else if (observedQ != null) applyRemoteQueueOnly(observedQ, activeEp.id)
                    // K33: only the post-command readback can confirm Play.
                    val observedExact = observedQ != null && observedSt != null &&
                        observedQ.effectiveTracks.map { it.trackId } == finalTracks.map { it.id } &&
                        ui9HandoffReadbackMatches(trackIds, finalIndex, observedSt, observedQ)
                    val playingConfirmed = observedSt?.effectiveState == "playing" && observedExact
                    val message = when {
                        playingConfirmed ->
                            "Cola transferida y reproducción confirmada por ${activeEp.name}"
                        observedSt?.playing == false ||
                            observedSt?.effectiveState == "paused" ->
                            "Play enviado; ${activeEp.name} quedó en pausa y no confirma reproducción activa"
                        else ->
                            "Play enviado; ${activeEp.name} no acreditó reproducción de la pista y ocurrencia solicitadas"
                    }
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = if (playingConfirmed) RemoteCommandStatus.CONFIRMED
                                else RemoteCommandStatus.ACCEPTED,
                            resultMessage = message), statusMessage = message)
                    return if (playingConfirmed)
                        QueuePlaybackOutcome.Confirmed(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch, message)
                    else QueuePlaybackOutcome.Accepted(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch, message)
                }
                val finalState = installedSt ?: return QueuePlaybackOutcome.Accepted(
                    opId, activeEp.id, finalTracks.size, finalIndex, opEpoch,
                    "Cola transferida; el estado de reproducción del host no se pudo verificar")
                val startPlan = ui9RemoteStartPlan(installedRevision, finalIndex, finalState.effectiveState,
                    ui9HandoffReadbackMatches(trackIds, finalIndex, finalState, installedQ))
                if (startPlan == UI9RemoteStartPlan.REJECT) {
                    val reason = "Cola preparada; el host no permite iniciar esa aparición sin ambigüedad"
                    ui9FinishRemoteEdit(cmd, client, UI9EditFeedbackLease(intent.feedbackTicket, opId),
                        cmd.copy(status = RemoteCommandStatus.ACCEPTED, resultMessage = reason))
                    return QueuePlaybackOutcome.Accepted(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch, reason)
                }
                if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, finalTracks.size, finalIndex, opEpoch)
                val playRes = when (startPlan) {
                    UI9RemoteStartPlan.OBSERVED -> Result.success("already_playing")
                    UI9RemoteStartPlan.JUMP -> client.ui9JumpQueueRevision(installedRevision, finalIndex, finalPos)
                    UI9RemoteStartPlan.EXPLICIT_TRACK -> client.ui9PlayExplicitHostTrack(trackIds[finalIndex], finalPos)
                    UI9RemoteStartPlan.REJECT -> error("Unreachable rejected start")
                }

                // Epoch & operation guard after play command
                if (!currentRemote()) {
                    return QueuePlaybackOutcome.Obsolete(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        reason = "Sesión invalidada durante la orden play"
                    )
                }

                if (playRes.isFailure) {
                    val (playFailStatus, playFailMsg) = resolveFailureStatus(client, playRes)
                    val outcome = cmd.copy(
                        status = playFailStatus,
                        epoch = opEpoch,
                        resultMessage = "Cola transferida pero falló orden play: $playFailMsg"
                    )
                    if (currentRemote()) {
                        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                    }
                    return QueuePlaybackOutcome.Failed(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        error = "Cola transferida pero falló orden play en ${activeEp.name}: $playFailMsg"
                    )
                }

                val stRes = client.getPlaybackState()
                if (!currentRemote()) return QueuePlaybackOutcome.Obsolete(opId, activeEp.id,
                    finalTracks.size, finalIndex, opEpoch, "La conexión cambió durante la lectura de estado")
                val qRes = client.getQueue()

                // Epoch & operation guard after query state
                if (!currentRemote()) {
                    return QueuePlaybackOutcome.Obsolete(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        reason = "Sesión invalidada durante la confirmación de estado"
                    )
                }

                val st = stRes.getOrNull()
                val q = qRes.getOrNull()

                if (currentRemote()) {
                    if (st != null) applyRemoteState(null, st, q, activeEp.id)
                    else applyRemoteQueueOnly(q, activeEp.id)
                }

                // Check both observed queue and playback telemetry.
                val verification = RemoteQueueConfirmation.verify(
                    requestedTracks = finalTracks,
                    requestedIndex = finalIndex,
                    remoteQueueTracks = q?.tracks,
                    remotePlaybackState = st,
                    remoteQueue = q,
                )
                val exactStarted = if (startPlan == UI9RemoteStartPlan.JUMP)
                    installedRevision.jumpObserved(q?.ui9Revision, finalIndex, q?.currentIndex ?: -1, q?.ui9CurrentItemId)
                else installedRevision.exact(q?.ui9Revision)
                // Explicit play names the file, but the current producer has no
                // CAS for the occurrence at start; do not certify its causality.
                val isFullyConfirmed = startPlan != UI9RemoteStartPlan.EXPLICIT_TRACK &&
                    verification.isFullyConfirmed && exactStarted &&
                    q?.ui9Revision?.exact(_sessionState.value.ui9QueueRevision) == true
                val verificationNote = if (startPlan == UI9RemoteStartPlan.EXPLICIT_TRACK)
                    "Inicio solicitado para canción exacta; el host no ofrece CAS de aparición" else verification.note

                val outcome = if (isFullyConfirmed) {
                    cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch, resultMessage = verificationNote)
                } else {
                    cmd.copy(
                        status = RemoteCommandStatus.ACCEPTED,
                        epoch = opEpoch,
                        resultMessage = "Cola transferida; $verificationNote"
                    )
                }

                if (currentRemote()) {
                    ui9FinishRemoteEdit(cmd, client, UI9EditFeedbackLease(intent.feedbackTicket, opId), outcome) {
                        val live = _sessionState.value
                        live.isPlaying && live.queueIndex == finalIndex && live.queue.map { it.id } == trackIds &&
                            live.currentTrack?.id == trackIds.getOrNull(finalIndex) && live.currentTrack?.sourceId == activeEp.id &&
                            q?.ui9Revision?.exact(live.ui9QueueRevision) == true
                    }
                }

                return if (isFullyConfirmed) {
                    QueuePlaybackOutcome.Confirmed(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        message = "Cola completa confirmada en ${activeEp.name}"
                    )
                } else {
                    QueuePlaybackOutcome.Accepted(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        message = "Cola transferida a ${activeEp.name}; $verificationNote"
                    )
                }
            } else {
                // Honest error reporting: do NOT secretly fall back to play_track (K46D-39)
                val (failStatus, failMsg) = resolveFailureStatus(client, transferRes)
                val outcome = cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                if (currentRemote()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
                return when (failStatus) {
                    RemoteCommandStatus.DISCONNECTED -> QueuePlaybackOutcome.Disconnected(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        reason = failMsg
                    )
                    RemoteCommandStatus.REJECTED -> QueuePlaybackOutcome.Rejected(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        reason = failMsg
                    )
                    else -> QueuePlaybackOutcome.Failed(
                        operationId = opId,
                        endpointId = activeEp.id,
                        requestedTrackCount = finalTracks.size,
                        requestedIndex = finalIndex,
                        epoch = opEpoch,
                        error = failMsg
                    )
                }
            }
            } finally {
                if (ui9RemoteCommandCurrent(cmd)) _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd.copy(status = RemoteCommandStatus.OBSOLETE,
                        resultMessage = "Selección retirada; resultado no confirmado"),
                    statusMessage = "Selección retirada; resultado no confirmado")
            }
        }

        // Authority 3: Local Phone
        return requestLocalVerifiedQueue(tracks, validIndex, opId, opEpoch, activeEp.id)
    }

    private suspend fun requestLocalVerifiedQueue(tracks: List<Track>, index: Int, opId: String,
                                                   epoch: Long, endpointId: String): QueuePlaybackOutcome {
        fun current() = isQueuePlaybackCurrent(opId, epoch, endpointId)
        val feedback = selectionFeedback(UI9QueueLaunchStamp(opId, epoch, endpointId))
        val installed = if (feedback == null) audioController?.requestVerifiedQueue(tracks, index, ::current) == true
        else audioController?.requestVerifiedQueueWithFeedback(tracks, index, feedback, ::current) == true
        if (!current()) return QueuePlaybackOutcome.Obsolete(opId, endpointId, tracks.size, index, epoch)
        if (!installed) {
            val reason = "No se pudo verificar la cola seleccionada"
            _sessionState.value = _sessionState.value.copy(statusMessage = reason)
            return QueuePlaybackOutcome.Rejected(opId, endpointId, tracks.size, index, epoch, reason)
        }
        return QueuePlaybackOutcome.Accepted(opId, endpointId, tracks.size, index, epoch,
            "Cola verificada e instalada; inicio de audio pendiente de confirmación")
    }

    /**
     * Resolves an interactive preflight queue confirmation prompt (K49-03).
     * If CANCEL, dismisses without issuing destructive mutations.
     * If REPLACE or APPEND, executes remote queue transfer with chosen policy.
     */
    fun resolvePendingQueueConfirmation(action: RemoteQueueAction,
        expected: RemoteQueuePreflightDecision.ConfirmationRequired) {
        val conf = ui9ClaimDisplayedConfirmation(_pendingQueueConfirmation, expected) ?: return
        if (action == RemoteQueueAction.CANCEL) {
            _issuedTickets.remove(conf.ticket.ticketId, conf.ticket)
            ui9ConfirmationBinding.retire(conf.ticket)
            return
        }
        if (conf.ticket.isExpired) {
            _issuedTickets.remove(conf.ticket.ticketId, conf.ticket)
            ui9ConfirmationBinding.retire(conf.ticket)
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "La confirmación de cola caducó; por favor, confirma nuevamente."
            )
            return
        }
        if (!isRemotePlaybackHost || _sessionEpoch.get() != conf.ticket.sessionEpoch || _sessionState.value.activeEndpoint.id != conf.ticket.endpointId) {
            _issuedTickets.remove(conf.ticket.ticketId, conf.ticket)
            ui9ConfirmationBinding.retire(conf.ticket)
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "El destino de reproducción cambió durante la confirmación."
            )
            return
        }
        val snapshot = conf.proposedTracks.toList()
        val reason = conf.ticket.ui9ProposalRejection(snapshot, conf.proposedStartIndex)
        if (_issuedTickets[conf.ticket.ticketId] !== conf.ticket || reason != null ||
            !ui9ConfirmationBinding.matches(conf.ticket, currentClient(conf.ticket.endpointId))) {
            _issuedTickets.remove(conf.ticket.ticketId, conf.ticket)
            ui9ConfirmationBinding.retire(conf.ticket)
            _sessionState.value = _sessionState.value.copy(statusMessage = reason ?: "La confirmación ya no está vigente")
            return
        }
        val intent = reserveQueuePlayback(conf.ticket)
        scope.launch {
            requestReservedQueuePlayback(
                tracks = snapshot,
                startIndex = conf.proposedStartIndex,
                confirmedAction = action,
                confirmedTicket = conf.ticket,
                intent = intent,
            )
        }
    }

    fun dismissPendingQueueConfirmation(expected: RemoteQueuePreflightDecision.ConfirmationRequired) {
        resolvePendingQueueConfirmation(RemoteQueueAction.CANCEL, expected)
    }

    fun playNext(track: Track) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            if (!ui9CanSendHostTrack(track, targetEndpoint)) return
            if (ui9DispatchVersionedEdit(org.michimusic.link.dto.UI9VersionedQueueMutation.Insert(track.id, true))) return
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "play_next",
                param = track.id,
                status = RemoteCommandStatus.PENDING,
            )
            val feedback = ui9AdmitRemoteEdit() ?: return
            val expected = _sessionState.value.queue.map(::ui9ActionIdentity)
            ui9RemoteCommandAdmitted()
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd, statusMessage = "Cambio de cola remoto en curso")
            scope.launch {
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val before = client?.getQueue()?.getOrNull()
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val baseline = before?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                val added = UI9ActionIdentity(track.id, targetEndpoint.id, TrackSource.STREAMING.name, ui9HostTrackUri(targetEndpoint.id, track.id))
                val insertIndex = before?.currentIndex?.takeIf { it in expected.indices && it == _sessionState.value.queueIndex }?.plus(1)
                    ?: 0.takeIf { expected.isEmpty() && before?.currentIndex == -1 }
                val wanted = if (baseline == expected && _sessionState.value.queue.map(::ui9ActionIdentity) == expected &&
                    insertIndex != null && insertIndex in 0..expected.size) expected.toMutableList().apply { add(insertIndex, added) } else null
                if (before == null || before.ui9Revision != null || _sessionState.value.ui9QueueRevision != null ||
                    !isLegacyQueueEndpoint(targetEndpoint) || wanted == null) {
                    ui9FinishRemoteEdit(cmd, client, feedback, cmd.copy(status = RemoteCommandStatus.REJECTED,
                        resultMessage = "La edición necesita una revisión de cola verificable; no se envió"), definiteRejection = true)
                    return@launch
                }
                val result = client?.sendPlaybackCommand("play_next", track.id)
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    val queue = client?.let { ui9ReadQueueCommand(it, cmd) }
                    if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                    val actual = queue?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                    val observed = ui9ObservedQueueEdit(expected, wanted, actual, before?.queueId, queue?.queueId)
                    cmd.copy(status = if (observed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = if (observed) "Cambio de cola remoto observado" else "Orden recibida; modificación exacta de cola no confirmada")
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (ui9RemoteCommandClientCurrent(cmd, client)) {
                    ui9FinishRemoteEdit(cmd, client, feedback, outcome) {
                        wanted != null && _sessionState.value.queue.map(::ui9ActionIdentity) == wanted
                    }
                }
            }
        } else {
            audioController?.playNext(track)
        }
    }

    fun addToQueue(track: Track) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            if (!ui9CanSendHostTrack(track, targetEndpoint)) return
            if (ui9DispatchVersionedEdit(org.michimusic.link.dto.UI9VersionedQueueMutation.Insert(track.id, false))) return
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "add_to_queue",
                param = track.id,
                status = RemoteCommandStatus.PENDING,
            )
            val feedback = ui9AdmitRemoteEdit() ?: return
            val expected = _sessionState.value.queue.map(::ui9ActionIdentity)
            ui9RemoteCommandAdmitted()
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd, statusMessage = "Cambio de cola remoto en curso")
            scope.launch {
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val before = client?.getQueue()?.getOrNull()
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val baseline = before?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                val added = UI9ActionIdentity(track.id, targetEndpoint.id, TrackSource.STREAMING.name, ui9HostTrackUri(targetEndpoint.id, track.id))
                val insertIndex = expected.size
                val wanted = if (baseline == expected && _sessionState.value.queue.map(::ui9ActionIdentity) == expected &&
                    insertIndex != null && insertIndex in 0..expected.size) expected.toMutableList().apply { add(insertIndex, added) } else null
                if (before == null || before.ui9Revision != null || _sessionState.value.ui9QueueRevision != null ||
                    !isLegacyQueueEndpoint(targetEndpoint) || wanted == null) {
                    ui9FinishRemoteEdit(cmd, client, feedback, cmd.copy(status = RemoteCommandStatus.REJECTED,
                        resultMessage = "La edición necesita una revisión de cola verificable; no se envió"), definiteRejection = true)
                    return@launch
                }
                val result = client?.sendPlaybackCommand("add_to_queue", track.id)
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    val queue = client?.let { ui9ReadQueueCommand(it, cmd) }
                    if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                    val actual = queue?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                    val observed = ui9ObservedQueueEdit(expected, wanted, actual, before?.queueId, queue?.queueId)
                    cmd.copy(status = if (observed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = if (observed) "Cambio de cola remoto observado" else "Orden recibida; modificación exacta de cola no confirmada")
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (ui9RemoteCommandClientCurrent(cmd, client)) {
                    ui9FinishRemoteEdit(cmd, client, feedback, outcome) {
                        wanted != null && _sessionState.value.queue.map(::ui9ActionIdentity) == wanted
                    }
                }
            }
        } else {
            audioController?.addToQueue(track)
        }
    }

    fun moveQueueItem(itemId: String, direction: Int) {
        if (!isRemotePlaybackHost) return
        if (direction !in -1..1) return
        val targetEndpoint = _sessionState.value.activeEndpoint
        val gesture = _sessionState.value
        val opEpoch = _sessionEpoch.get()
        val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
        val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
        val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
        val cmd = RemoteCommandRecord(
            endpointId = targetEndpoint.id,
            epoch = opEpoch,
            action = "reorder_queue",
            param = "$itemId:${if (direction < 0) "up" else "down"}",
            status = RemoteCommandStatus.PENDING,
            serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
            queueId = capturedQueueId,
            expectedQueueVersion = expectedVersion,
            serverBootId = capturedBootId,
            sessionGeneration = opEpoch,
        )
        _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
        scope.launch {
            val client = currentClient(targetEndpoint.id)
            val snapshot = client?.getQueue()?.getOrNull()
            if (snapshot == null || snapshot.queueDegraded || !snapshot.hasStableItemIds()) {
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd.copy(
                        status = RemoteCommandStatus.UNSUPPORTED,
                        resultMessage = "La cola remota no expone IDs de elemento estables; no se reordenó",
                    ),
                )
                return@launch
            }
            val gestureUnchanged = (gesture.queueItemIds.isEmpty() ||
                snapshot.itemIds == gesture.queueItemIds) &&
                (expectedVersion == null || snapshot.queueVersion == expectedVersion) &&
                (capturedQueueId == null || snapshot.queueId == capturedQueueId)
            val from = snapshot.itemIds.indexOf(itemId)
            val to = from + direction
            if (!gestureUnchanged || from < 0 || to !in snapshot.itemIds.indices) {
                _sessionState.value = _sessionState.value.copy(
                    lastRemoteCommand = cmd.copy(
                        status = RemoteCommandStatus.CONFLICT,
                        resultMessage = "La instancia ya no está en esa posición; no se reordenó",
                    ),
                )
                return@launch
            }
            val order = snapshot.itemIds.toMutableList().apply {
                val moved = removeAt(from)
                add(to, moved)
            }
            val result = client.reorderQueueItems(
                order,
                queueId = capturedQueueId ?: snapshot.queueId.ifBlank { null },
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
            )
            if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
            val outcome = if (result.isSuccess) {
                val fresh = client.getQueue().getOrNull()
                if (fresh == null) {
                    cmd.copy(
                        status = RemoteCommandStatus.UNKNOWN_OUTCOME,
                        epoch = opEpoch,
                        resultMessage = "El host aceptó el reorden pero no se pudo releer la cola",
                    )
                } else {
                    val tracks = fresh.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                    _sessionState.value = _sessionState.value.copy(
                        queue = tracks,
                        queueIndex = fresh.currentIndex,
                        queueItemIds = fresh.itemIds,
                        remoteQueueVersion = fresh.queueVersion,
                        queueDegraded = fresh.queueDegraded,
                        queueDegradedReason = fresh.queueDegradedReason,
                    )
                    if (fresh.itemIds == order) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(
                            status = RemoteCommandStatus.CONFLICT,
                            epoch = opEpoch,
                            resultMessage = "El host respondió OK pero la secuencia observada difiere",
                        )
                    }
                }
            } else {
                val (failure, reason) = resolveFailureStatus(client, result)
                cmd.copy(status = failure, epoch = opEpoch, resultMessage = reason)
            }
            if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "reorder_queue",
                param = "$fromIndex->$toIndex",
                status = RemoteCommandStatus.PENDING,
            )
            if (ui9DispatchVersionedEdit(org.michimusic.link.dto.UI9VersionedQueueMutation.Move(fromIndex, toIndex))) return
            val expected = _sessionState.value.queue.map(::ui9ActionIdentity)
            val feedback = ui9AdmitRemoteEdit() ?: return
            ui9RemoteCommandAdmitted()
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd, statusMessage = "Cambio de cola remoto en curso")
            scope.launch {
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val before = ui9RemoteEditPreflight(client, cmd, expected, UI9RemoteEdit.Move(fromIndex, toIndex), feedback) ?: return@launch
                val wanted = expected.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
                val result = client?.reorderQueueItems(wanted.map { it.id })
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    val queue = client?.let { ui9ReadQueueCommand(it, cmd) }
                    if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                    val actual = queue?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                    val observed = ui9ObservedQueueEdit(expected, wanted, actual, before.queueId, queue?.queueId)
                    cmd.copy(status = if (observed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = if (observed) "Cambio de cola remoto observado" else "Orden recibida; modificación exacta de cola no confirmada")
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (ui9RemoteCommandClientCurrent(cmd, client)) {
                    ui9FinishRemoteEdit(cmd, client, feedback, outcome) {
                        _sessionState.value.queue.map(::ui9ActionIdentity) == wanted
                    }
                }
            }
        } else {
            audioController?.moveQueueItem(fromIndex, toIndex)
        }
    }

    fun clearQueue() {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "clear_queue",
                status = RemoteCommandStatus.PENDING,
            )
            if (ui9DispatchVersionedEdit(org.michimusic.link.dto.UI9VersionedQueueMutation.Clear)) return
            val expected = _sessionState.value.queue.map(::ui9ActionIdentity)
            val feedback = ui9AdmitRemoteEdit() ?: return
            ui9RemoteCommandAdmitted()
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd, statusMessage = "Cambio de cola remoto en curso")
            scope.launch {
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val before = ui9RemoteEditPreflight(client, cmd, expected, UI9RemoteEdit.Clear, feedback) ?: return@launch
                val wanted = emptyList<UI9ActionIdentity>()
                val result = client?.sendPlaybackCommand("clear_queue")
                if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    val queue = client?.let { ui9ReadQueueCommand(it, cmd) }
                    if (!ui9RemoteCommandClientCurrent(cmd, client)) return@launch
                    val actual = queue?.tracks?.map { ui9ActionIdentity(ui9HostQueueTrack(it, targetEndpoint.id)) }
                    val observed = ui9ObservedQueueEdit(expected, wanted, actual, before.queueId, queue?.queueId) &&
                        _sessionState.value.currentTrack == null && !_sessionState.value.isPlaying
                    cmd.copy(status = if (observed) RemoteCommandStatus.CONFIRMED else RemoteCommandStatus.ACCEPTED,
                        resultMessage = if (observed) "Cambio de cola remoto observado" else "Orden recibida; modificación exacta de cola no confirmada")
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (ui9RemoteCommandClientCurrent(cmd, client)) {
                    ui9FinishRemoteEdit(cmd, client, feedback, outcome) {
                        _sessionState.value.queue.map(::ui9ActionIdentity) == wanted &&
                            _sessionState.value.currentTrack == null && !_sessionState.value.isPlaying
                    }
                }
            }
        } else {
            audioController?.clearQueue()
        }
    }

    private fun ui9ReportLocalControl(result: org.michimusic.player.UI9LocalControlResult, playIntent: Boolean = false) {
        val message = when (result) {
            org.michimusic.player.UI9LocalControlResult.CONFIRMED -> if (playIntent) "Intención de reproducción verificada" else "Modo de reproducción verificado"
            org.michimusic.player.UI9LocalControlResult.REJECTED -> "El motor no autorizó el control sobre la cola vigente"
            org.michimusic.player.UI9LocalControlResult.ACCEPTED -> "Orden enviada; el cambio aún no se ha verificado"
        }
        _sessionState.value = _sessionState.value.copy(statusMessage = message)
    }

    private fun selectionFeedback(intent: UI9QueueLaunchStamp): ((org.michimusic.player.UI9SelectionPlaybackReceipt) -> Unit)? {
        if (!isQueuePlaybackCurrent(intent.operationId, intent.epoch, intent.endpointId)) return null
        val ticket = ui9FeedbackAuthority.reserve() ?: return null
        val sequence = localModeSequence
        return { receipt ->
            if (sequence == localModeSequence &&
                isQueuePlaybackCurrent(intent.operationId, intent.epoch, intent.endpointId) && receipt.isCurrent()) {
                _sessionState.value = _sessionState.value.copy(statusMessage = ui9SelectionReceiptNotice(receipt.result))
                val effect = ui9SelectionReceiptFeedback(receipt.result)
                if (effect != null && ui9FeedbackAuthority.current(ticket))
                    _ui9SelectionFeedback.tryEmit(UI9SelectionFeedbackEvent(intent, ticket, effect,
                        { sequence == localModeSequence && receipt.isCurrent() }))
            }
        }
    }

    internal fun ui9SelectionFeedbackEventCurrent(event: UI9SelectionFeedbackEvent): Boolean =
        ui9FeedbackAuthority.current(event.ticket) && ui9SelectionFeedbackCurrent(event,
            _activeQueuePlaybackOp.get(), currentSessionEpoch, _sessionState.value.activeEndpoint.id)

    internal fun ui9RemoteFeedbackEventCurrent(event: UI9RemoteFeedbackEvent): Boolean {
        val state = _sessionState.value
        val record = state.lastRemoteCommand
        return ui9FeedbackAuthority.current(event.ticket) && ui9RemoteFeedbackCurrent(event, record?.commandId,
            currentSessionEpoch, state.activeEndpoint.id, record?.status, _activeQueuePlaybackOp.get())
    }

    internal fun ui9LocalModeFeedbackCurrent(event: UI9LocalModeFeedbackEvent): Boolean {
        val observed = currentTransportPresentation()
        return ui9FeedbackAuthority.current(event.ticket) && !isRemotePlaybackHost && event.sequence == localModeSequence &&
            event.queueIntent == _activeQueuePlaybackOp.get() && event.target == ui9TransportTarget(currentSessionEpoch, observed) &&
            (if (event.relative) observed.occurrenceId != null &&
                (event.feedback == UI9ResultFeedback.REJECTED || audioController?.verifiedPlayWhenReady(observed.occurrenceId) != null)
            else event.observedValue == (if (event.playIntent) audioController?.verifiedPlayWhenReady(observed.occurrenceId)?.let { if (it) 1 else 0 }
                else if (event.repeat) observed.repeatMode else observed.shuffleMode))
    }

    private fun ui9LocalMode(repeat: Boolean, value: Int? = null): org.michimusic.player.UI9LocalControlResult {
        ui9RetireLocalQueueNotice()
        localModeSequence++
        val rejected = org.michimusic.player.UI9LocalControlResult.REJECTED
        if (_sessionState.value.isRemoteActive && !isStreamReceiver) return rejected
        val controller = audioController ?: return rejected
        return if (repeat) controller.changeRepeatVerified(value, oneFirst = true)
        else controller.changeShuffleVerified(value)
    }

    fun setRepeatMode(mode: Int) {
        if (isRemotePlaybackHost) {
            val state = _sessionState.value
            if (isLegacyQueueEndpoint(state.activeEndpoint)) setRepeatModeLegacy(mode, state)
            else enqueueHostTransport(UI9HostAction.SET_REPEAT, mode)
        } else {
            _sessionState.value = _sessionState.value.copy(repeatMode = mode)
            audioController?.setRepeatMode(mode)
            ui9ReportLocalControl(ui9LocalMode(repeat = true, value = mode))
        }
    }

    fun cycleRepeatMode() {
        if (isRemotePlaybackHost) enqueueHostTransport(UI9HostAction.CYCLE_REPEAT)
        else ui9ReportLocalControl(ui9LocalMode(repeat = true))
    }

    fun setShuffleMode(mode: Int) {
        if (isRemotePlaybackHost) enqueueHostTransport(UI9HostAction.SET_SHUFFLE, mode)
        else {
            _sessionState.value = _sessionState.value.copy(shuffleMode = mode)
            audioController?.setShuffleMode(mode == 1)
            ui9ReportLocalControl(ui9LocalMode(repeat = false, value = mode))
        }
    }

    fun toggleShuffle() {
        if (isRemotePlaybackHost) enqueueHostTransport(UI9HostAction.TOGGLE_SHUFFLE)
        else ui9ReportLocalControl(ui9LocalMode(repeat = false))
    }

    private fun ui9BindReceiverRtpError(owner: UI9ReceiverSessionOwner) {
        rtpAudioSender.onError = { ex ->
            val (reason, intent) = when {
                ex is IllegalStateException && ex.message?.contains("Sustained RTP buffer overflow", ignoreCase = true) == true ->
                    StreamErrorReason.RTP_BUFFER_OVERFLOW to PlaybackTransitionIntent.RTP_FAILURE
                ex is java.net.SocketException || ex is java.io.IOException ->
                    StreamErrorReason.NETWORK_LOST to PlaybackTransitionIntent.NETWORK_LOST
                else ->
                    StreamErrorReason.RTP_START_FAILED to PlaybackTransitionIntent.RTP_FAILURE
            }
            val msg = when (reason) {
                StreamErrorReason.RTP_BUFFER_OVERFLOW ->
                    "Sobrecarga en la transmisión de audio hacia Michi Stream; reproducción pausada por seguridad"
                StreamErrorReason.NETWORK_LOST ->
                    "Se perdió la conexión con Michi Stream; reproducción pausada por seguridad"
                else ->
                    "Error en la transmisión hacia Michi Stream; reproducción pausada por seguridad"
            }
            scope.launch(Dispatchers.Main) {
                if (receiverRenegotiation == null && ui9ReceiverSessionCurrent(owner))
                    selectLocalEndpoint(intent = intent, reason = reason, message = msg, resumePlayback = false)
            }
        }
    }

    private fun ui9InstalledReceiverOwner(client: LinkClient): UI9ReceiverSessionOwner? {
        val id = activeReceiverSessionId ?: return null
        val token = activeReceiverSessionToken ?: return null
        val endpoint = _sessionState.value.activeEndpoint.id
        return UI9ReceiverSessionOwner(currentSessionEpoch, endpoint, client, id, token).takeIf {
            it.valid && ui9ReceiverSessionCurrent(it)
        }
    }

    private fun ui9ReceiverSessionCurrent(owner: UI9ReceiverSessionOwner): Boolean =
        owner.current(isStreamReceiver, currentSessionEpoch, _sessionState.value.activeEndpoint.id,
            currentClient(owner.endpoint), activeReceiverSessionId, activeReceiverSessionToken)

    private suspend fun handleDynamicReceiverFormatChange(
        target: PlaybackEndpoint,
        client: LinkClient,
        targetHost: String,
        newFormat: org.michimusic.core.models.PcmFormat
    ) {
        val owner = ui9InstalledReceiverOwner(client)?.takeIf { it.endpoint == target.id } ?: return
        // No overlapping transport ACK may mutate PCM while the old token is retired.
        val caller = kotlinx.coroutines.currentCoroutineContext()[Job]
        var installedOwner: UI9ReceiverSessionOwner? = null
        receiverTransportMutex.lock()
        try {
            if (caller?.isActive == false || !ui9ReceiverSessionCurrent(owner) || receiverRenegotiation != null) return
            // The PCM flow is the announced successor format; require it again at commit.
            receiverRenegotiation = owner
            val controller = audioController
            val occurrence = currentTransportPresentation().occurrenceId
            val resume = UI9ReceiverResumeOwner(_activeQueuePlaybackOp.get(), localModeSequence,
                receiverControlGeneration, occurrence, controller?.verifiedPlayWhenReady(occurrence) == true)
            fun current() = caller?.isActive != false && receiverRenegotiation === owner && ui9ReceiverSessionCurrent(owner)
            fun resumeCurrent() = resume.canResume(_activeQueuePlaybackOp.get(), localModeSequence,
                receiverControlGeneration, currentTransportPresentation().occurrenceId)
            fun fail(intent: PlaybackTransitionIntent, reason: StreamErrorReason, message: String) {
                val shouldResume = _sessionState.value.isPlaying ||
                    runCatching { controller?.state?.value?.isPlaying }.getOrNull() == true
                if (current()) selectLocalEndpoint(intent = intent, reason = reason, message = message,
                    resumePlayback = shouldResume)
            }
            // Pause before network IO, retain the old identity as the ownership proof.
            // It is no longer a usable control token while this lease is active.
            controller?.pause()
            if (!current()) return
            val decoderResume = controller?.capturePausedOutputResume(occurrence)
            org.michimusic.player.PlayerDependencies.pausePcmStreaming()
            if (!current()) return
            receiverHeartbeatJob?.cancel()
            stopRtpWifiLease()
            rtpAudioSender.stop()
            activeRtpSenderGeneration = 0L
            if (!current()) return
            val deleted = client.deleteReceiverLiteSession(owner.token)
            if (!current()) return
            if (deleted.isFailure) {
                fail(PlaybackTransitionIntent.SESSION_REVOKED, StreamErrorReason.RECEIVER_NEGOTIATION_FAILED,
                    "No se verificó el cierre de la sesión anterior; reproducción pausada")
                return
            }
            val sInfo = client.getServerInfo().getOrNull()
            if (!current()) return
            val newReq = org.michimusic.link.audio.AudioProfileNegotiator.negotiate(
                capabilities = sInfo?.audio, sourceFormat = newFormat,
                preferredVolume = _sessionState.value.remoteVolume,
            )
            if (newReq == null) {
                fail(PlaybackTransitionIntent.FORMAT_FAILURE, StreamErrorReason.FORMAT_UNSUPPORTED,
                    "El formato de audio cambió o no es compatible; reproducción pausada")
                return
            }
            if (!current()) return
            val result = client.createReceiverLiteSessionOwned(newReq, ::current)
            if (!current()) return // The uninstalled remote lease expires; do not clean up through a retired connection.
            val sessionResp = result.getOrNull()
            if (sessionResp == null) {
                fail(PlaybackTransitionIntent.SESSION_REVOKED, StreamErrorReason.RECEIVER_NEGOTIATION_FAILED,
                    "No se pudo renegociar la sesión con Michi Stream; reproducción pausada")
                return
            }
            val eff = sessionResp.effective
            if (sessionResp.sessionId.isBlank() || sessionResp.sessionToken.isBlank() ||
                eff.sampleRate != newFormat.sampleRate || eff.bitDepth != newFormat.bitDepth ||
                eff.channels != newFormat.channels || !eff.codec.equals(newFormat.codec, ignoreCase = true)) {
                fail(PlaybackTransitionIntent.FORMAT_FAILURE, StreamErrorReason.FORMAT_UNSUPPORTED,
                    "La sesión nueva no coincide con el formato vigente; reproducción pausada")
                return
            }
            if (!current()) return
            activeReceiverSessionId = sessionResp.sessionId
            activeReceiverSessionToken = sessionResp.sessionToken
            activeReceiverEffective = eff
            currentReceiverSequence = 1L
            val installed = UI9ReceiverSessionOwner(owner.epoch, owner.endpoint, client,
                sessionResp.sessionId, sessionResp.sessionToken)
            installedOwner = installed
            fun installedCurrent() = caller?.isActive != false && receiverRenegotiation === owner && ui9ReceiverSessionCurrent(installed)
            fun installedFailure(message: String) {
                if (installedCurrent()) selectLocalEndpoint(intent = PlaybackTransitionIntent.RTP_FAILURE,
                    reason = StreamErrorReason.RTP_START_FAILED, message = message, resumePlayback = false)
            }
            ui9BindReceiverRtpError(installed)
            rtpAudioSender.start(targetHost = targetHost, effective = eff, scope = scope)
            if (!installedCurrent()) return
            val senderGeneration = rtpAudioSender.currentSenderGeneration
            if (!rtpAudioSender.isActive || senderGeneration <= 0L) {
                rtpAudioSender.stop()
                installedFailure("No se pudo iniciar la transmisión de audio; reproducción pausada")
                return
            }
            activeRtpSenderGeneration = senderGeneration
            beginRtpWifiLease(installed.endpoint, installed.sessionId)
            org.michimusic.player.PlayerDependencies.startPcmStreaming(
                listener = rtpAudioSender.capturePcmSink(),
                sessionToken = installed.token,
            )
            if (!installedCurrent()) return
            val resumed = org.michimusic.player.PlayerDependencies.resumePcmStreaming(
                format = org.michimusic.core.models.PcmFormat(sampleRate = eff.sampleRate,
                    bitDepth = eff.bitDepth, channels = eff.channels, codec = eff.codec),
                sessionToken = installed.token,
            )
            if (!installedCurrent()) return
            if (!resumed) {
                installedFailure("Fallo al reactivar flujo de audio con Michi Stream; reproducción pausada")
                return
            }
            // Reinstalling transport is not authorization to play a newer occurrence.
            val wasPlaying = _sessionState.value.isPlaying ||
                runCatching { controller?.state?.value?.isPlaying }.getOrNull() == true
            val decoderOk = runCatching { decoderResume?.invoke() }.getOrNull() != false
            val canResume = wasPlaying && decoderOk && controller != null
            if (canResume) {
                // Mega Wave resume path: the format flow already announced this track.
                // It is an automatic resume, never a human in-app gesture.
                controller?.resumeAutomatically()
                _sessionState.value = _sessionState.value.copy(statusMessage = "Formato de Michi Stream renegociado")
            } else {
                // A new selection may already have started playback independently;
                // do not pause or start it using the stale resume permission.
                _sessionState.value = _sessionState.value.copy(statusMessage = "Formato renegociado; reanudación anterior no autorizada")
            }
            val intervalMs = (sessionResp.leaseSeconds / 3).coerceAtLeast(1) * 1000L
            receiverHeartbeatJob = scope.launch(ioDispatcher) {
                while (isActive) {
                    delay(intervalMs)
                    val sequence = withContext(Dispatchers.Main.immediate) {
                        if (receiverRenegotiation == null && ui9ReceiverSessionCurrent(installed)) currentReceiverSequence++ else null
                    } ?: break
                    val hbResult = client.sendReceiverLiteHeartbeat(sessionId = installed.sessionId,
                        sequence = sequence, sessionToken = installed.token)
                    if (hbResult.isFailure) {
                        withContext(Dispatchers.Main.immediate) {
                            if (receiverRenegotiation == null && ui9ReceiverSessionCurrent(installed)) selectLocalEndpoint(
                                intent = PlaybackTransitionIntent.SESSION_REVOKED,
                                reason = StreamErrorReason.SESSION_EXPIRED,
                                message = "Se perdió la sesión con Michi Stream; reproducción pausada por seguridad",
                                resumePlayback = false)
                        }
                        break
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            // Never mutate a replacement endpoint on cancellation.
            throw cancelled
        } catch (error: Exception) {
            if (caller?.isActive != false && receiverRenegotiation === owner && ui9ReceiverSessionCurrent(installedOwner ?: owner))
                selectLocalEndpoint(intent = PlaybackTransitionIntent.SESSION_REVOKED,
                    reason = StreamErrorReason.RECEIVER_NEGOTIATION_FAILED,
                    message = "Renegociación interrumpida; reproducción pausada", resumePlayback = false)
        } finally {
            if (receiverRenegotiation === owner) receiverRenegotiation = null
            receiverTransportMutex.unlock()
        }
    }

    fun getRtpMetrics(): org.michimusic.link.rtp.RtpMetrics = rtpAudioSender.getMetrics()

    /** Active RTP sender is the sole lease authority, never remote-control host or local PCM. */
    private fun beginRtpWifiLease(endpointId: String, sessionId: String) {
        if (!rtpWifiLease.hasAndroidContext || sessionId.isBlank()) return
        val generation = activeRtpSenderGeneration.takeIf { it > 0L } ?: return
        val binding = RtpLeaseBinding(sessionId, generation, _sessionEpoch.get(), endpointId)
        val revision = rtpWifiLeaseRevision.incrementAndGet()
        rtpWifiMonitorJob?.cancel()
        rtpWifiLease.begin(binding)
        rtpWifiMonitorJob = scope.launch {
            try {
                // A handshake can finish before the activeEndpoint StateFlow is committed.
                delay(250L)
                while (isActive && rtpWifiLeaseRevision.get() == revision) {
                    val state = _sessionState.value
                    val stillCurrent = isRemoteSelected && state.isRemoteActive &&
                        (state.activeEndpoint.type == EndpointType.STREAM_RECEIVER ||
                            "AUDIO_OUTPUT" in state.activeEndpoint.capabilities) &&
                        state.activeEndpoint.id == endpointId &&
                        _sessionEpoch.get() == binding.ownerEpoch &&
                        activeReceiverSessionId == sessionId &&
                        activeRtpSenderGeneration == generation && rtpAudioSender.isActive
                    val outcome = rtpWifiLease.tick(binding.takeIf { stillCurrent },
                        sending = stillCurrent, playing = audioController?.state?.value?.isPlaying == true)
                    if (outcome == RtpLeaseResult.NETWORK_CHANGED_REQUIRES_SAFE_PAUSE ||
                        outcome == RtpLeaseResult.NETWORK_OUTAGE_REQUIRES_SAFE_PAUSE) {
                        // No transparent rebind: the receiver's prior UDP 5-tuple is obsolete.
                        if (stillCurrent) selectLocalEndpoint(
                            intent = PlaybackTransitionIntent.NETWORK_LOST,
                            reason = StreamErrorReason.NETWORK_LOST,
                            message = "La red RTP cambió; sesión pausada para evitar doble audio",
                            resumePlayback = false)
                        break
                    }
                    if (!stillCurrent) break
                    delay(1_000L)
                }
            } finally {
                if (rtpWifiLeaseRevision.get() == revision) rtpWifiLease.end()
            }
        }
    }

    private fun stopRtpWifiLease() {
        rtpWifiLeaseRevision.incrementAndGet()
        rtpWifiMonitorJob?.cancel()
        rtpWifiMonitorJob = null
        rtpWifiLease.end()
    }
}

private fun org.michimusic.link.dto.QueueTrackDto.toDomainTrack(sourceId: String = ""): Track {
    return Track(
        id = trackId,
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        coverId = coverId,
        source = TrackSource.STREAMING,
        sourceId = sourceId,
    )
}
