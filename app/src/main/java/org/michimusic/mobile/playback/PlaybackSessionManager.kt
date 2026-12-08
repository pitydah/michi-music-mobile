package org.michimusic.mobile.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.LinkClient
import org.michimusic.mobile.devices.aircat.HomeEndpointRebinder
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
    private val homeTrust: org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider? = null,
    private val homeSession: org.michimusic.mobile.devices.home.HomeSessionAuthority? = null,
    private val homeEndpointRebinder: HomeEndpointRebinder? = null,
    private val endpointIdentityProver:
        (suspend (org.michimusic.mobile.devices.aircat.AirCatHomeAnchor, String) -> Result<Unit>)? = null,
    endpointRebindClock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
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

    /** Discovery churn must not replay the same identity proof for one origin. */
    private val endpointRebindPolicy = HomeEndpointRebindPolicy(nowMs = endpointRebindClock)

    // Owned by the same scope dispatcher as the discovery collectors. Tokens
    // keep late completion/cancellation from removing a replacement worker.
    private data class EndpointRebindWork(val ticket: Long, val retry: Boolean, val job: Job)
    private val endpointRebindWork = mutableMapOf<Pair<String, String>, EndpointRebindWork>()
    // The local CAS may block on encrypted preferences. Every manager-side
    // policy operation takes this suspending gate first, so Main never waits
    // on the policy monitor while an IO coroutine is committing to disk.
    private val endpointRebindGate = Mutex()
    private val endpointDiscoveryEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    /** Endless observation job; owned explicitly so tests do not inherit it. */
    private var deviceObservation: Job? = null

    private val _controlPreviews = MutableStateFlow<Map<String, RemoteEndpointPreview>>(emptyMap())
    val controlPreviews: StateFlow<Map<String, RemoteEndpointPreview>> = _controlPreviews.asStateFlow()
    private val controlPreviewEpoch = java.util.concurrent.atomic.AtomicLong(0L)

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
                        if (epoch != controlPreviewEpoch.get()) return@withContext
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
        _issuedTickets[ticket.ticketId] = ticket
    }

    private val _sessionEpoch = java.util.concurrent.atomic.AtomicLong(1L)
    val currentSessionEpoch: Long get() = _sessionEpoch.get()

    /**
     * Remote scrub events are coalesced into at most one HTTP command per
     * [REMOTE_SEEK_COALESCE_MS]. The channel is conflated, so only the latest
     * position survives and the final release position is always sent.
     */
    private data class RemoteSeekRequest(
        val endpointId: String,
        val epoch: Long,
        val positionMs: Long,
    )

    private val remoteSeekRequests = Channel<RemoteSeekRequest>(Channel.CONFLATED)

    private companion object {
        const val REMOTE_SEEK_COALESCE_MS = 120L
    }

    fun nextSessionEpoch(): Long {
        _issuedTickets.clear()
        return _sessionEpoch.incrementAndGet()
    }

    private val _activeQueuePlaybackOp = java.util.concurrent.atomic.AtomicReference<String?>(null)

    private fun isQueuePlaybackCurrent(opId: String, opEpoch: Long, targetEndpointId: String): Boolean {
        return _activeQueuePlaybackOp.get() == opId &&
            _sessionEpoch.get() == opEpoch &&
            _sessionState.value.activeEndpoint.id == targetEndpointId
    }

    private var eventClient: org.michimusic.link.EventClient? = null
    private var eventJob: Job? = null
    private var connectionJob: Job? = null
    private var homeRenewalJob: Job? = null
    @Volatile private var remoteBindingEpoch = 0L
    @Volatile private var boundRemoteDeviceId: String? = null
    @Volatile private var boundHomeGeneration: Long = 0L
    private val remoteSnapshotBarrier = java.util.concurrent.atomic.AtomicLong(0L)
    private var remotePollingJob: Job? = null
    private var receiverHeartbeatJob: Job? = null
    private var currentReceiverSequence = 1L
    private val rtpAudioSender = org.michimusic.link.rtp.RtpAudioSender()
    internal var activeReceiverSessionId: String? = null
    internal var activeReceiverSessionToken: String? = null
    internal var activeReceiverEffective: org.michimusic.link.dto.ReceiverSessionEffectiveDto? = null
    private var isRemoteSelected = false
    private var formatObserverJob: Job? = null

    init {
        scope.launch {
            sessionState.collect { state ->
                org.michimusic.player.PlayerDependencies.publishOutputAuthority(
                    state.activeEndpoint.id, state.activeEndpoint.isLocal && !state.isRemoteActive
                )
            }
        }
        scope.launch {
            for (request in remoteSeekRequests) {
                delay(REMOTE_SEEK_COALESCE_MS)
                if (!isRemotePlaybackHost) continue
                if (request.epoch != _sessionEpoch.get() ||
                    _sessionState.value.activeEndpoint.id != request.endpointId
                ) continue
                currentClient(request.endpointId)?.sendSeek(request.positionMs)
            }
        }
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
                selectLocalEndpoint(intent = intent, reason = reason, message = msg, resumePlayback = false)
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
        if (homeEndpointRebinder != null && homeSession != null) {
            val candidates = discoveredPeers.mapNotNull { peer ->
                val source = peer.michiId
                val port = peer.tlsPort?.takeIf { it > 0 }
                    ?: peer.serverTlsPort?.takeIf { it > 0 }
                val tlsReady = peer.tlsReady || peer.serverTlsReady == true
                if (source.length == 43 && tlsReady && port != null) {
                    val host = if (peer.ip.contains(':')) "[${peer.ip.trim('[', ']')}]" else peer.ip
                    source to "https://$host:$port"
                } else {
                    null
                }
            }
            val discoveryEpoch = endpointDiscoveryEpoch.incrementAndGet()
            scope.launch {
                endpointRebindGate.withLock {
                    if (discoveryEpoch == endpointDiscoveryEpoch.get()) {
                        reconcileEndpointRebindWork(candidates.distinct())
                    }
                }
            }
        }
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

    private fun reconcileEndpointRebindWork(candidates: List<Pair<String, String>>) {
        val wanted = candidates.toSet()
        endpointRebindPolicy.retainDiscoveredCandidates(
            candidates.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() },
        )
        pruneEndpointRebindWork(wanted)
        candidates.forEach { (source, candidate) ->
            val key = source to candidate
            if (endpointRebindWork[key]?.job?.isActive == true) return@forEach
            val ticket = endpointRebindPolicy.tryClaimTicket(source, candidate)
            if (ticket == null) {
                scheduleEndpointRetryIfNeeded(source, candidate)
                return@forEach
            }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = try {
                        rebindHomeEndpointIfProven(source, candidate, ticket)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    val scheduled = endpointRebindGate.withLock {
                        val outcome = if (endpointRebindPolicy.isCurrent(source, candidate, ticket)) {
                            classifyRebindOutcome(result)
                        } else {
                            HomeEndpointRebindPolicy.Outcome.SUPERSEDED
                        }
                        endpointRebindPolicy.complete(source, candidate, outcome, ticket)
                        removeEndpointRebindWork(key, ticket, retry = false)
                        scheduleEndpointRetryIfNeeded(source, candidate)
                    }
                    // A failed selected proof may leave another announced
                    // candidate ready. Its own backoff is preserved.
                    if (scheduled && isActive) updateAvailableEndpoints()
                } finally {
                    withContext(NonCancellable) {
                        endpointRebindGate.withLock {
                            // Only clean up work still owned by this exact job.
                            if (endpointRebindWork[key]?.let { !it.retry && it.ticket == ticket } == true) {
                                endpointRebindPolicy.cancel(source, candidate, ticket)
                                removeEndpointRebindWork(key, ticket, retry = false)
                            }
                        }
                    }
                }
            }
            endpointRebindWork[key] = EndpointRebindWork(ticket, retry = false, job = job)
            job.start()
        }
        // A newly claimed candidate can retire a proof/timer started earlier
        // in this same discovery snapshot.
        pruneEndpointRebindWork(wanted)
    }

    private fun pruneEndpointRebindWork(wanted: Set<Pair<String, String>>) {
        endpointRebindWork.toMap().forEach { (key, work) ->
            val (source, candidate) = key
            val valid = key in wanted && if (work.retry) {
                endpointRebindPolicy.isRetryCurrent(source, candidate, work.ticket)
            } else {
                endpointRebindPolicy.isCurrent(source, candidate, work.ticket)
            }
            if (!valid) {
                endpointRebindWork.remove(key)
                work.job.cancel()
            }
        }
    }

    private fun removeEndpointRebindWork(key: Pair<String, String>, ticket: Long, retry: Boolean) {
        val work = endpointRebindWork[key]
        if (work?.ticket == ticket && work.retry == retry) endpointRebindWork.remove(key)
    }

    private fun scheduleEndpointRetryIfNeeded(source: String, candidate: String): Boolean {
        val key = source to candidate
        if (endpointRebindWork[key]?.job?.isActive == true) return false
        val claim = endpointRebindPolicy.scheduleRetryClaim(source, candidate) ?: return false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                delay(claim.delayMs)
                val ready = endpointRebindGate.withLock {
                    val valid = endpointRebindPolicy.retryStarted(source, candidate, claim.ticket)
                    removeEndpointRebindWork(key, claim.ticket, retry = true)
                    valid
                }
                if (ready && isActive) updateAvailableEndpoints()
            } finally {
                withContext(NonCancellable) {
                    endpointRebindGate.withLock {
                        if (endpointRebindWork[key]?.let { it.retry && it.ticket == claim.ticket } == true) {
                            endpointRebindPolicy.retryStarted(source, candidate, claim.ticket)
                            removeEndpointRebindWork(key, claim.ticket, retry = true)
                        }
                    }
                }
            }
        }
        endpointRebindWork[key] = EndpointRebindWork(claim.ticket, retry = true, job = job)
        job.start()
        return true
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
     * authority: the proof runs against the pinned HTTPS origin, and the store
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
        stopRemoteSync()
        val client = currentClient(deviceId) ?: return
        val binding = remoteBindingEpoch
        boundRemoteDeviceId = deviceId
        boundHomeGeneration = currentHomeLease()?.generation ?: 0L
        if (peer == null) {
            // A paired host without live mDNS still supports an initial read.
            // Do not install an endless polling job tied to a nonexistent peer.
            scope.launch(ioDispatcher) {
                runCatching { refreshRemotePlayback(client, null, deviceId) }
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
        connectionJob = scope.launch(ioDispatcher) {
            ec.connectionState.collect { state ->
                // A reconnected transport is a new generation: resync the
                // authoritative snapshot before applying later events.
                if (state == org.michimusic.link.EventConnectionState.CONNECTED &&
                    isRemoteSelected && binding == remoteBindingEpoch &&
                    boundRemoteDeviceId == deviceId
                ) {
                    refreshRemotePlayback(client, peer, deviceId)
                    refreshRemoteQueue(client, peer, deviceId)
                }
            }
        }
        eventJob = scope.launch(ioDispatcher) {
            ec.events.collect { event ->
                // Late event from an older transport generation is not applied.
                if (!isRemoteSelected || binding != remoteBindingEpoch ||
                    boundRemoteDeviceId != deviceId
                ) return@collect
                when (event.type) {
                    "playback_state_changed" -> refreshRemotePlayback(client, peer, deviceId)
                    // The definitive Micro queue-transfer route publishes
                    // queue_transferred; queue_changed remains the client fixture
                    // type. Both invalidate the cached queue. Playback state is
                    // refreshed through its own event or the reconnect resync.
                    "queue_transferred", "queue_changed" -> refreshRemoteQueue(client, peer, deviceId)
                }
            }
        }
        ec.connect(scope)

        // 2. Initial fetch & Fallback polling (strictly fallback when SSE disconnected)
        remotePollingJob = scope.launch(ioDispatcher) {
            var consecutiveFailures = 0
            if (refreshRemotePlayback(client, peer, deviceId)) consecutiveFailures = 0 else consecutiveFailures++
            // A transport rotation must not leave a stale queue snapshot.
            refreshRemoteQueue(client, peer, deviceId)
            while (isActive && binding == remoteBindingEpoch &&
                connectionManager.connectionStates.value[deviceId] == SyncConnectionState.CONNECTED
            ) {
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
                    if (isRemoteSelected && binding == remoteBindingEpoch &&
                        ec.connectionState.value != org.michimusic.link.EventConnectionState.CONNECTED
                    ) {
                        if (refreshRemotePlayback(client, peer, deviceId)) consecutiveFailures = 0
                        else consecutiveFailures++
                    }
                }
            }
        }

        // 3. A Home reauth publishes a new LinkClient and closes the old one.
        // Rebind exactly once per new generation: stop old listeners, take the
        // current transport, reconnect SSE and refresh the snapshot.
        homeRenewalJob = scope.launch(ioDispatcher) {
            homeSession?.state?.collect { state ->
                if (!isRemoteSelected || binding != remoteBindingEpoch) return@collect
                if (state.phase != org.michimusic.mobile.devices.home.HomeSessionPhase.AUTHENTICATED) return@collect
                if (state.generation == boundHomeGeneration) return@collect
                boundHomeGeneration = state.generation
                val currentPeer = peer
                // Rebinding deliberately stops the old collectors before the
                // new client is used, so no late event can be applied twice.
                scope.launch(ioDispatcher) {
                    if (isRemoteSelected && boundRemoteDeviceId == deviceId) {
                        startRemoteSync(currentPeer, deviceId)
                    }
                }
            }
        }
    }

    /** Returns true when the read completed, false when the host could not be reached. */
    private suspend fun refreshRemotePlayback(client: LinkClient, peer: DiscoveredPeer?, deviceId: String): Boolean {
        val opEpoch = _sessionEpoch.get()
        val binding = remoteBindingEpoch
        val snapshotBarrier = remoteSnapshotBarrier.incrementAndGet()
        // MIM-07: polling is the reauth tick for a Home endpoint. If the lease
        // expired, renew it through the single authority before reading state.
        val anchor = homeAnchorFor(deviceId)
        var activeClient = if (anchor != null) {
            homeSession?.ensureAuthenticated(anchor)?.getOrNull()?.client ?: return false
        } else {
            client
        }
        var stateResult = activeClient.getPlaybackState()
        // R1.6: a server restart/concurrent session rotation can invalidate a
        // token that is still inside Mobile's TTL. The server reports either
        // Unauthorized or a boot-id mismatch; both require one reauthentication.
        // Mutations are never retried here.
        val stateError = stateResult.exceptionOrNull()
        if ((stateError is org.michimusic.link.errors.LinkException.Unauthorized ||
                stateError is org.michimusic.link.errors.LinkException.ServerBootMismatch) &&
            anchor != null && homeSession != null
        ) {
            val previousGeneration = currentHomeLease()?.generation ?: 0L
            homeSession.invalidateIfGeneration(
                anchor.homeId, previousGeneration, "401 al leer playback",
            )
            val renewed = homeSession.ensureAuthenticated(anchor).getOrNull() ?: return false
            if (renewed.generation <= previousGeneration) return false
            activeClient = renewed.client
            stateResult = activeClient.getPlaybackState()
        }
        val stateDto = stateResult.getOrNull() ?: run {
            if (anchor != null && stateResult.exceptionOrNull() is LinkException.NetworkError) {
                scope.launch {
                    val retired = endpointRebindGate.withLock {
                        isRemoteSelected && opEpoch == _sessionEpoch.get() &&
                            binding == remoteBindingEpoch && _sessionState.value.activeEndpoint.id == deviceId &&
                            endpointRebindPolicy.reportUnreachable(anchor.sourceMichiId, anchor.pinnedBaseUrl)
                    }
                    if (retired) updateAvailableEndpoints()
                }
            }
            return false
        }
        if (!isRemoteSelected || opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != deviceId) {
            // A stale read is not a network failure; it was already replaced.
            return true
        }
        if (snapshotBarrier != remoteSnapshotBarrier.get()) return true
        val queueDto = activeClient.getQueue().getOrNull()
        if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != deviceId) return true
        if (snapshotBarrier != remoteSnapshotBarrier.get()) return true
        withContext(Dispatchers.Main) {
            if (isRemoteSelected && opEpoch == _sessionEpoch.get() &&
                binding == remoteBindingEpoch && _sessionState.value.activeEndpoint.id == deviceId &&
                snapshotBarrier == remoteSnapshotBarrier.get() &&
                (anchor == null || currentHomeLease()?.client === activeClient)
            ) {
                applyRemoteState(peer, stateDto, queueDto, deviceId)
            }
        }
        return true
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
            // The next safe read uses the new transport; the failed mutation is
            // reported, never re-issued with an unknown outcome.
            refreshRemotePlayback(lease.client, null, deviceId)
            refreshRemoteQueue(lease.client, null, deviceId)
        }
    }

    private suspend fun refreshRemoteQueue(client: LinkClient, peer: DiscoveredPeer?, deviceId: String) {
        val opEpoch = _sessionEpoch.get()
        val binding = remoteBindingEpoch
        val homeBound = client.homeAnchorRequired || client.homeSessionBearer() != null
        val snapshotBarrier = remoteSnapshotBarrier.incrementAndGet()
        client.getQueue().onSuccess { queueDto ->
            if (isRemoteSelected && opEpoch == _sessionEpoch.get() && _sessionState.value.activeEndpoint.id == deviceId &&
                snapshotBarrier == remoteSnapshotBarrier.get()
            ) {
                client.getPlaybackState().onSuccess { stateDto ->
                    if (opEpoch == _sessionEpoch.get() && _sessionState.value.activeEndpoint.id == deviceId &&
                        snapshotBarrier == remoteSnapshotBarrier.get()
                    ) {
                        withContext(Dispatchers.Main) {
                            if (isRemoteSelected && opEpoch == _sessionEpoch.get() &&
                                binding == remoteBindingEpoch && _sessionState.value.activeEndpoint.id == deviceId &&
                                snapshotBarrier == remoteSnapshotBarrier.get() &&
                                (!homeBound || currentHomeLease()?.client === client)
                            ) {
                                applyRemoteState(peer, stateDto, queueDto, deviceId)
                            }
                        }
                    }
                }
            }
        }
    }

    /** MIM04-06/08: explicit authoritative refresh after a 409/degraded state. */
    fun refreshRemoteSnapshotNow() {
        if (!isRemoteSelected) return
        val deviceId = _sessionState.value.activeEndpoint.id
        val client = currentClient(deviceId) ?: return
        scope.launch(ioDispatcher) {
            refreshRemotePlayback(client, null, deviceId)
            refreshRemoteQueue(client, null, deviceId)
        }
    }

    /**
     * R1.5 explicit `POST /queue/reconcile` with `{}`. This is a recovery
     * action, not an automatic retry: a conflict refreshed the snapshot first.
     */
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

    private fun stopRemoteSync() {
        remoteBindingEpoch++
        remoteSnapshotBarrier.incrementAndGet()
        boundRemoteDeviceId = null
        _pendingQueueConfirmation.value = null
        homeRenewalJob?.cancel()
        homeRenewalJob = null
        connectionJob?.cancel()
        connectionJob = null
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
        // Never apply an old host's response after a controller switch.
        if (!isRemoteSelected || _sessionState.value.activeEndpoint.id != deviceId) return
        val endpoint = peer?.let { mapPeerToEndpoint(it, isConnected = true).copy(id = deviceId) }
            ?: _sessionState.value.activeEndpoint
        val remoteTrack = if (dto.effectiveTitle.isNotEmpty()) {
            Track(
                id = dto.effectiveTrackId.ifEmpty { "remote_${dto.effectiveTitle}" },
                title = dto.effectiveTitle,
                artist = dto.effectiveArtist,
                album = dto.album,
                duration = dto.effectiveDuration,
                coverId = dto.effectiveCoverId,
                source = TrackSource.STREAMING,
                sourceId = deviceId,
            )
        } else null

        val baseUrl = currentClient(deviceId)?.baseUrl ?: ""
        val qTracks = queueDto?.effectiveTracks?.map { qt ->
            Track(
                id = qt.trackId,
                title = qt.title,
                artist = qt.artist,
                album = qt.album,
                duration = qt.duration,
                filepath = if (baseUrl.isNotEmpty()) "$baseUrl/api/v1/stream/${qt.trackId}" else "",
                source = TrackSource.STREAMING,
                sourceId = deviceId,
            )
        } ?: emptyList()

        if (isRemoteSelected) {
            _sessionState.value = _sessionState.value.copy(
                activeEndpoint = endpoint,
                // attachRemote already cleared the previous host's track, and the guard
                // above pins this read to the host we are controlling. A status payload
                // without a title therefore cannot borrow another host's song, but it
                // must not erase the track this same host just confirmed either.
                currentTrack = when {
                    remoteTrack != null -> remoteTrack
                    dto.effectiveState in setOf("stopped", "ended") && dto.effectiveTrackId.isBlank() -> null
                    else -> _sessionState.value.currentTrack
                },
                isPlaying = dto.effectiveState == "playing",
                position = dto.effectivePosition,
                duration = dto.effectiveDuration,
                remoteVolume = dto.effectiveVolume,
                // An explicitly empty remote queue must clear the previous host's queue.
                queue = if (queueDto != null) qTracks else _sessionState.value.queue,
                queueIndex = queueDto?.currentIndex?.takeIf { it >= 0 }
                    ?: dto.effectiveIndex.takeIf { it >= 0 }
                    ?: _sessionState.value.queueIndex,
                queueItemIds = queueDto?.effectiveItemIds ?: _sessionState.value.queueItemIds,
                remoteQueueVersion = queueDto?.queueVersion ?: _sessionState.value.remoteQueueVersion,
                remoteQueueVersionKnown = queueDto != null || _sessionState.value.remoteQueueVersionKnown,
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
                repeatMode = when (dto.effectiveRepeatMode) {
                    "one" -> 1
                    "all" -> 2
                    else -> 0
                },
                shuffleMode = if (dto.effectiveShuffle) 1 else 0,
                isRemoteActive = true,
            )
        }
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
        resumePlayback: Boolean = false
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
        rtpAudioSender.stop()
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
            isPlaying = if (resumePlayback) true else false,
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
        // A completed local endpoint may now collect NEW listening evidence.
        org.michimusic.core.intelligence.MichiPlaybackIntentFence.confirmedLocalEndpoint()


        if (resumePlayback) {
            audioController?.play()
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

    fun attachRemote(target: PlaybackEndpoint, onResult: (Boolean, String) -> Unit) =
        attachRemote(target, null, onResult)

    internal fun attachRemote(
        target: PlaybackEndpoint,
        peerOverride: DiscoveredPeer?,
        onResult: (Boolean, String) -> Unit,
    ) {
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
        startRemoteSync(
            peerOverride ?: linkDiscovery.peers.value.values.firstOrNull { it.deviceId == target.id },
            target.id,
        )
        onResult(true, "Controlando ${target.name}")
    }

    fun handoffTo(target: PlaybackEndpoint, onResult: (Boolean, String) -> Unit) {
        // MI-15: revoke Intelligence at INTENT time, before the asynchronous
        // sessionState collector can publish a new PlayerDependencies authority.
        val intentTicket = org.michimusic.core.intelligence.MichiPlaybackIntentFence.beginTransfer()
        val originalResult = onResult
        @Suppress("NAME_SHADOWING")
        val onResult: (Boolean, String) -> Unit = { success, message ->
            val actual = _sessionState.value
            val localReady = actual.activeEndpoint.id == "local_phone" &&
                actual.activeEndpoint.isLocal && !actual.isRemoteActive && !isRemoteSelected
            org.michimusic.core.intelligence.MichiPlaybackIntentFence.completeTransfer(
                intentTicket, localReady)
            originalResult(success, message)
        }
        val handoffEpoch = nextSessionEpoch()
        // The gesture owns this snapshot. A later refresh cannot silently
        // substitute a different queue or position during the transfer.
        val handoffQueue = _sessionState.value.queue
        val handoffIndex = _sessionState.value.queueIndex
        val handoffPosition = _sessionState.value.position
        _activeQueuePlaybackOp.set(null)
        if (target.isLocal) {
            // Handoff Remote -> Local (K46D-32)
            val prevEndpoint = _sessionState.value.activeEndpoint
            val client = currentClient(prevEndpoint.id)
            val wasPlaying = _sessionState.value.isPlaying
            // If the audio collector has not published the queue yet, take the
            // first snapshot before any suspend point. Never replace a snapshot
            // that was already available at the gesture.
            val q = handoffQueue.ifEmpty { _sessionState.value.queue }
            val idx = if (handoffQueue.isEmpty()) _sessionState.value.queueIndex else handoffIndex
            val pos = if (handoffQueue.isEmpty()) _sessionState.value.position else handoffPosition

            scope.launch {
                // 1. Pause remote first to avoid two simultaneous audible sources (K46D-38)
                if (_sessionState.value.isRemoteActive) {
                    if (client == null) {
                        onResult(false, "No hay conexión activa con ${prevEndpoint.name}")
                        return@launch
                    }

                    if (prevEndpoint.type == EndpointType.STREAM_RECEIVER || prevEndpoint.capabilities.contains("AUDIO_OUTPUT")) {
                        val tok = activeReceiverSessionToken
                        val patchResult = runCatching {
                            client.patchReceiverLiteSession(
                                org.michimusic.link.dto.ReceiverSessionPatchRequest(paused = true),
                                sessionToken = tok
                            )
                        }.getOrElse { Result.failure(it) }

                        if (patchResult.isFailure) {
                            onResult(false, "No se pudo pausar el receptor Michi Stream")
                            return@launch
                        }
                    } else {
                        val pauseResult = runCatching {
                            client.sendPlaybackCommand("pause")
                        }.getOrElse { Result.failure(it) }

                        if (pauseResult.isFailure) {
                            onResult(false, "No se pudo pausar la reproducción en ${prevEndpoint.name}")
                            return@launch
                        }
                    }
                }

                if (handoffEpoch != _sessionEpoch.get()) {
                    onResult(false, "El control cambió durante la transferencia")
                    return@launch
                }

                // 2. Prepare local playback queue and position
                if (q.isNotEmpty()) {
                    audioController?.playQueue(q, idx.coerceAtLeast(0))
                    if (pos > 0) audioController?.seekTo(pos)
                }

                // 3. Switch to local endpoint preserving playback intent
                selectLocalEndpoint(
                    intent = PlaybackTransitionIntent.USER_HANDOFF_TO_PHONE,
                    resumePlayback = wasPlaying
                )
                onResult(true, "Reproducción transferida al teléfono")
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
                rtpAudioSender.stop()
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

            scope.launch {
                val targetHost = client.baseUrl.substringAfter("://").substringBefore(":")
                val sInfo = runCatching { client.getServerInfo().getOrNull() }.getOrNull()
                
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

                client.createReceiverLiteSession(req).onSuccess { sessionResp ->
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

                    // 1. Start and verify RTP sender before activating PCM tap
                    rtpAudioSender.start(
                        targetHost = targetHost,
                        effective = sessionResp.effective,
                        scope = scope
                    )

                    if (!rtpAudioSender.isActive) {
                        scope.launch(ioDispatcher) {
                            client.deleteReceiverLiteSession(sessionResp.sessionToken)
                        }
                        onResult(false, "No se pudo inicializar la transmisión RTP hacia $targetHost:${eff.streamPort}")
                        return@onSuccess
                    }

                    activeReceiverSessionId = sessionResp.sessionId
                    activeReceiverSessionToken = sessionResp.sessionToken
                    activeReceiverEffective = sessionResp.effective
                    currentReceiverSequence = 1L

                    // 2. Only once RTP is active, start PCM tap
                    org.michimusic.player.PlayerDependencies.startPcmStreaming(
                        listener = { pcmChunk ->
                            rtpAudioSender.sendPcmChunk(pcmChunk)
                        },
                        sessionToken = sessionResp.sessionToken,
                    )

                    // If queue is populated and not playing, start local playback pipeline so PCM flows
                    if (audioController?.state?.value?.isPlaying == false && _sessionState.value.queue.isNotEmpty()) {
                        audioController.play()
                    }

                    isRemoteSelected = true
                    _sessionState.value = _sessionState.value.copy(
                        activeEndpoint = target,
                        isRemoteActive = true,
                    )

                    receiverHeartbeatJob?.cancel()
                    val intervalMs = (sessionResp.leaseSeconds / 3).coerceAtLeast(1) * 1000L
                    receiverHeartbeatJob = scope.launch(ioDispatcher) {
                        while (isActive && isRemoteSelected && activeReceiverSessionId == sessionResp.sessionId) {
                            delay(intervalMs)
                            val hbResult = client.sendReceiverLiteHeartbeat(
                                sessionId = sessionResp.sessionId,
                                sequence = currentReceiverSequence++,
                                sessionToken = sessionResp.sessionToken
                            )
                            if (hbResult.isFailure) {
                                val err = hbResult.exceptionOrNull()
                                if (err is org.michimusic.link.errors.LinkException.Unauthorized ||
                                    err is org.michimusic.link.errors.LinkException.Forbidden ||
                                    err is org.michimusic.link.errors.LinkException.Revoked ||
                                    err is org.michimusic.link.errors.LinkException.MemberRevoked ||
                                    err is org.michimusic.link.errors.LinkException.HomeSessionRequired ||
                                    err is org.michimusic.link.errors.LinkException.SessionConflict ||
                                    err is org.michimusic.link.errors.LinkException.ServerError) {
                                    withContext(Dispatchers.Main) {
                                        selectLocalEndpoint()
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
                            if (newFormat == null || !isRemoteSelected) return@collect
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

                    onResult(true, "Sesión de audio y transmisión RTP activa en ${target.name}")
                }.onFailure { err ->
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

            scope.launch {
                val q = handoffQueue.ifEmpty { _sessionState.value.queue }
                val idx = if (handoffQueue.isEmpty()) _sessionState.value.queueIndex else handoffIndex
                val pos = if (handoffQueue.isEmpty()) _sessionState.value.position else handoffPosition
                
                if (q.isNotEmpty()) {
                    // Resolve/map track IDs to server catalog via multi-criteria. Must abort if unmapped tracks exist!
                    var hasUnresolvableLocalTrack = false
                    val resolvedTrackIds = mutableListOf<String>()

                    for (track in q) {
                        // Ya pertenece al catálogo remoto (id de servidor, no un id local).
                        // A MediaStore/SAF id is never promoted to a server track id.
                        if (track.source == TrackSource.STREAMING && isCanonicalServerTrackId(track.id)) {
                            resolvedTrackIds.add(track.id)
                            continue
                        }

                        // Pista local: resolver contra catálogo remoto
                        val searchResult = client.search(track.title).getOrNull()
                        val match = searchResult?.firstOrNull { candidate ->
                            // 1. Match by canonical content hash if available
                            val hashMatch = track.contentHash.isNotEmpty() &&
                                candidate.contentHash.isNotEmpty() &&
                                track.contentHash.equals(candidate.contentHash, ignoreCase = true)
                            if (hashMatch) return@firstOrNull true

                            // 2. Exact normalized metadata signature. A weak
                            // title-only "looks similar" match is forbidden for
                            // a control handoff: the wrong track is silent data
                            // corruption, not a cosmetic mismatch.
                            track.metadataFallbackIdentity.isNotBlank() &&
                                track.metadataFallbackIdentity.equals(
                                    candidate.metadataFallbackIdentity,
                                    ignoreCase = true,
                                )
                        }

                        if (match != null && match.effectiveId.isNotEmpty()) {
                            resolvedTrackIds.add(match.effectiveId)
                        } else {
                            hasUnresolvableLocalTrack = true
                            break
                        }
                    }

                    if (hasUnresolvableLocalTrack || resolvedTrackIds.size != q.size) {
                        onResult(false, "No se pudo transferir: algunas pistas locales no existen en el servidor ${target.name}")
                        return@launch
                    }

                    val targetIndex = idx.coerceAtLeast(0)
                    val resolvedTracks = q.mapIndexed { i, t -> t.copy(id = resolvedTrackIds[i]) }
                    val remoteSt = client.getPlaybackState().getOrNull()
                    val remoteQ = client.getQueue().getOrNull()
                    val remoteSize = remoteQ?.effectiveTracks?.size ?: 0
                    val remotePlaying = remoteSt?.playing == true

                    // K52-01: Preflight evaluation before destructive queue transfer during handoff
                    val preflight = RemoteQueuePreflightPolicy.evaluate(
                        destinationId = target.id,
                        destinationName = target.name,
                        remoteQueueSize = remoteSize,
                        remoteActiveTrackTitle = remoteQ?.effectiveTracks?.getOrNull(remoteSt?.queueIndex ?: -1)?.title ?: remoteSt?.effectiveTrackId,
                        remotePlaying = remotePlaying,
                        proposedTracks = resolvedTracks,
                        proposedStartIndex = targetIndex,
                        sessionEpoch = _sessionEpoch.get(),
                        snapshotFingerprint = remoteQ?.effectiveTracks?.joinToString(",") { it.trackId }
                    )

                    if (preflight is RemoteQueuePreflightDecision.ConfirmationRequired) {
                        _issuedTickets.values.removeIf { it.endpointId == target.id }
                        _issuedTickets[preflight.ticket.ticketId] = preflight.ticket
                        _pendingQueueConfirmation.value = preflight

                        isRemoteSelected = true
                        _sessionState.value = _sessionState.value.copy(
                            activeEndpoint = target,
                            isRemoteActive = true
                        )
                        onResult(true, "Confirmación requerida para transferir cola a ${target.name}")
                        return@launch
                    }

                    val req = org.michimusic.link.dto.QueueTransferRequest(
                        trackIds = resolvedTrackIds,
                        currentIndex = targetIndex,
                        positionMs = pos,
                        source = "local",
                        queueId = remoteQ?.queueId?.ifBlank { null }
                    )
                    // MIM-09/MIM05-10: the HTTP 200 is not proof of playback.
                    // Keep the local source audible until the destination
                    // reports the exact track and a playing lifecycle. If it
                    // never confirms, pause the orphaned remote and keep local
                    // playback: no double audio, no silent loss of the source.
                    scope.launch {
                        if (handoffEpoch != _sessionEpoch.get()) {
                            onResult(false, "El control cambió antes de transferir")
                            return@launch
                        }
                        val transfer = client.transferQueue(req)
                        if (transfer.isFailure) {
                            // The mutation outcome is unknown. Best-effort
                            // pause prevents an orphan playback while local
                            // audio remains the authoritative source.
                            rollbackOrphanedRemotePlayback(client, target.id, true)
                            onResult(false, "Error al transferir cola a ${target.name}")
                            return@launch
                        }
                        val expectedTrack = resolvedTrackIds.getOrNull(targetIndex)
                        if (handoffEpoch != _sessionEpoch.get()) {
                            rollbackOrphanedRemotePlayback(client, target.id, false)
                            onResult(false, "El control cambió antes de iniciar la reproducción")
                            return@launch
                        }
                        val play = client.sendPlaybackCommand("play")
                        if (play.isFailure) {
                            rollbackOrphanedRemotePlayback(client, target.id, true)
                            onResult(false, "La cola se transfirió pero el host no inició la reproducción")
                            return@launch
                        }
                        val confirmed = awaitRemotePlaybackConfirmation(
                            client = client,
                            expectedTrackId = expectedTrack,
                        )
                        val stillCurrent = handoffEpoch == _sessionEpoch.get()
                        if (!stillCurrent) {
                            rollbackOrphanedRemotePlayback(client, target.id, stillCurrent)
                            onResult(false, "El control cambió durante la confirmación")
                            return@launch
                        }
                        if (!confirmed) {
                            rollbackOrphanedRemotePlayback(client, target.id, stillCurrent)
                            onResult(
                                false,
                                "El host aceptó la cola pero no confirmó la reproducción; el audio local sigue activo",
                            )
                            return@launch
                        }
                        audioController?.pause()
                        isRemoteSelected = true
                        _sessionState.value = _sessionState.value.copy(
                            activeEndpoint = target,
                            isRemoteActive = true,
                        )
                        onResult(true, "Reproduciendo en ${target.name}")
                    }
                } else {
                    if (handoffEpoch != _sessionEpoch.get()) {
                        onResult(false, "El control cambió antes de iniciar el host")
                        return@launch
                    }
                    val play = client.sendPlaybackCommand("play")
                    if (play.isFailure) {
                        onResult(false, "Error al iniciar reproducción en ${target.name}")
                        return@launch
                    }
                    val confirmed = awaitRemotePlaybackConfirmation(
                        client = client,
                        expectedTrackId = null,
                    )
                    val stillCurrent = handoffEpoch == _sessionEpoch.get()
                    if (!stillCurrent) {
                        rollbackOrphanedRemotePlayback(client, target.id, stillCurrent)
                        onResult(false, "El control cambió durante la confirmación")
                        return@launch
                    }
                    if (!confirmed) {
                        rollbackOrphanedRemotePlayback(client, target.id, stillCurrent)
                        onResult(
                            false,
                            "El host aceptó la orden pero no confirmó la reproducción; el audio local sigue activo",
                        )
                        return@launch
                    }
                    audioController?.pause()
                    isRemoteSelected = true
                    _sessionState.value = _sessionState.value.copy(
                        activeEndpoint = target,
                        isRemoteActive = true,
                    )
                    onResult(true, "Reproduciendo en ${target.name}")
                }
            }
        }
    }

    fun play() {
        val activeEp = _sessionState.value.activeEndpoint
        if (_sessionState.value.isRemoteActive) {
            val client = currentClient(activeEp.id)
            if (activeEp.type == EndpointType.STREAM_RECEIVER || activeEp.capabilities.contains("AUDIO_OUTPUT")) {
                val tok = activeReceiverSessionToken
                // E02: a receiver command answered after the selected endpoint
                // or session epoch changed must not mutate the new endpoint's
                // playback truth.
                val opEpoch = _sessionEpoch.get()
                scope.launch {
                    val result = client?.patchReceiverLiteSession(
                        org.michimusic.link.dto.ReceiverSessionPatchRequest(paused = false),
                        sessionToken = tok
                    )
                    if (opEpoch != _sessionEpoch.get() ||
                        _sessionState.value.activeEndpoint.id != activeEp.id
                    ) return@launch
                    if (result != null && result.isSuccess) {
                        val pcmFormat = activeReceiverEffective?.let { eff ->
                            org.michimusic.core.models.PcmFormat(
                                sampleRate = eff.sampleRate,
                                channels = eff.channels,
                                bitDepth = eff.bitDepth,
                                codec = eff.codec,
                            )
                        } ?: org.michimusic.player.PlayerDependencies.getActivePcmFormat()
                        if (pcmFormat != null) {
                            org.michimusic.player.PlayerDependencies.resumePcmStreaming(
                                format = pcmFormat,
                                sessionToken = activeReceiverSessionToken,
                            )
                        }
                        audioController?.play()
                        _sessionState.value = _sessionState.value.copy(isPlaying = true, statusMessage = null)
                    } else {
                        val errMsg = result?.exceptionOrNull()?.message ?: "Cliente no disponible"
                        _sessionState.value = _sessionState.value.copy(statusMessage = "Error reanudando audio en receptor: $errMsg")
                    }
                }
            } else {
                val opEpoch = _sessionEpoch.get()
                scope.launch {
                    val result = client?.sendPlaybackCommand("play")
                    if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != activeEp.id) return@launch
                    if (result != null && result.isSuccess) {
                        _sessionState.value = _sessionState.value.copy(isPlaying = true, statusMessage = null)
                    } else {
                        val errMsg = result?.exceptionOrNull()?.message ?: "Cliente remoto no conectado"
                        _sessionState.value = _sessionState.value.copy(statusMessage = "Error al enviar comando play: $errMsg")
                    }
                }
            }
        } else {
            audioController?.play()
        }
    }

    fun pause() {
        val activeEp = _sessionState.value.activeEndpoint
        if (_sessionState.value.isRemoteActive) {
            val client = currentClient(activeEp.id)
            if (activeEp.type == EndpointType.STREAM_RECEIVER || activeEp.capabilities.contains("AUDIO_OUTPUT")) {
                val tok = activeReceiverSessionToken
                val opEpoch = _sessionEpoch.get()
                scope.launch {
                    val result = client?.patchReceiverLiteSession(
                        org.michimusic.link.dto.ReceiverSessionPatchRequest(paused = true),
                        sessionToken = tok
                    )
                    if (opEpoch != _sessionEpoch.get() ||
                        _sessionState.value.activeEndpoint.id != activeEp.id
                    ) return@launch
                    if (result != null && result.isSuccess) {
                        org.michimusic.player.PlayerDependencies.pausePcmStreaming()
                        audioController?.pause()
                        _sessionState.value = _sessionState.value.copy(isPlaying = false, statusMessage = null)
                    } else {
                        val errMsg = result?.exceptionOrNull()?.message ?: "Cliente no disponible"
                        _sessionState.value = _sessionState.value.copy(statusMessage = "Error pausando audio en receptor: $errMsg")
                    }
                }
            } else {
                val opEpoch = _sessionEpoch.get()
                scope.launch {
                    val result = client?.sendPlaybackCommand("pause")
                    if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != activeEp.id) return@launch
                    if (result != null && result.isSuccess) {
                        _sessionState.value = _sessionState.value.copy(isPlaying = false, statusMessage = null)
                    } else {
                        val errMsg = result?.exceptionOrNull()?.message ?: "Cliente remoto no conectado"
                        _sessionState.value = _sessionState.value.copy(statusMessage = "Error al enviar comando pause: $errMsg")
                    }
                }
            }
        } else {
            audioController?.pause()
        }
    }

    /**
     * Remote volume must travel through the endpoint's authoritative client.
     * A Home-bound endpoint has no entry in [ConnectionManager]; reading that map
     * silently dropped every volume command (M71 control defect).
     */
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

    fun stop() {
        val activeEp = _sessionState.value.activeEndpoint
        if (_sessionState.value.isRemoteActive) {
            val client = currentClient(activeEp.id)
            if (activeEp.type == EndpointType.STREAM_RECEIVER || activeEp.capabilities.contains("AUDIO_OUTPUT")) {
                val tok = activeReceiverSessionToken
                val opEpoch = _sessionEpoch.get()
                scope.launch {
                    val result = client?.patchReceiverLiteSession(
                        org.michimusic.link.dto.ReceiverSessionPatchRequest(paused = true),
                        sessionToken = tok
                    )
                    if (opEpoch != _sessionEpoch.get() ||
                        _sessionState.value.activeEndpoint.id != activeEp.id
                    ) return@launch
                    if (result != null && result.isSuccess) {
                        org.michimusic.player.PlayerDependencies.stopPcmStreaming()
                        audioController?.seekTo(0L)
                        audioController?.pause()
                        _sessionState.value = _sessionState.value.copy(isPlaying = false, position = 0L, statusMessage = null)
                    } else {
                        val errMsg = result?.exceptionOrNull()?.message ?: "Cliente no disponible"
                        _sessionState.value = _sessionState.value.copy(statusMessage = "Error deteniendo sesión en receptor: $errMsg")
                    }
                }
            } else {
                val opEpoch = _sessionEpoch.get()
                scope.launch {
                    val result = client?.sendPlaybackCommand("stop")
                    if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != activeEp.id) return@launch
                    if (result != null && result.isSuccess) {
                        _sessionState.value = _sessionState.value.copy(isPlaying = false, position = 0L, statusMessage = null)
                    } else {
                        val errMsg = result?.exceptionOrNull()?.message ?: "Cliente remoto no conectado"
                        _sessionState.value = _sessionState.value.copy(statusMessage = "Error al enviar comando stop: $errMsg")
                    }
                }
            }
        } else {
            audioController?.seekTo(0L)
            audioController?.pause()
        }
    }

    fun playPause() {
        val isPlaying = _sessionState.value.isPlaying
        if (isPlaying) pause() else if (_sessionState.value.isRemoteActive) play()
        else if (audioController?.playFromUserGesture() != true) {
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "No se pudo reanudar. Selecciona una salida de audio disponible.")
        }
    }

    fun skipNext() {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            scope.launch {
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                currentClient(targetEndpoint.id)?.sendPlaybackCommand("next")
            }
        } else {
            audioController?.skipNext()
        }
    }

    fun skipPrevious() {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            scope.launch {
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                currentClient(targetEndpoint.id)?.sendPlaybackCommand("previous")
            }
        } else {
            audioController?.skipPrevious()
        }
    }

    fun seekTo(positionMs: Long) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            remoteSeekRequests.trySend(
                RemoteSeekRequest(
                    endpointId = targetEndpoint.id,
                    epoch = _sessionEpoch.get(),
                    positionMs = positionMs,
                ),
            )
        } else {
            audioController?.seekTo(positionMs)
        }
    }

    /** MIM-08: jump to the exact queue item captured by the gesture. */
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

    fun skipToQueueIndex(index: Int) {
        if (isRemotePlaybackHost) {
            val state = _sessionState.value
            if (index !in state.queue.indices) return
            val itemId = state.queueItemIds.getOrNull(index)
            if (itemId.isNullOrBlank()) {
                _sessionState.value = state.copy(
                    lastRemoteCommand = RemoteCommandRecord(
                        endpointId = state.activeEndpoint.id,
                        epoch = _sessionEpoch.get(),
                        action = "jump_queue_index",
                        param = index.toString(),
                        status = RemoteCommandStatus.UNSUPPORTED,
                        resultMessage = "El host no informa un queue_item_id estable; no se usa el índice legado",
                    ),
                )
                return
            }
            // MIM05-09: the item instance is the only safe jump selector.
            skipToQueueItem(itemId, state.queue[index].id)
        } else {
            audioController?.skipToQueueIndex(index)
        }
    }

    /**
     * MIM05-10: bounded confirmation, not a single optimistic read. The host
     * may need a moment to move the queue into a playing lifecycle. The local
     * source stays audible during this window.
     */
    private suspend fun awaitRemotePlaybackConfirmation(
        client: LinkClient,
        expectedTrackId: String?,
        attempts: Int = 25,
        intervalMs: Long = 120L,
    ): Boolean {
        repeat(attempts) { attempt ->
            val state = client.getPlaybackState().getOrNull()
            val playing = state?.playing == true &&
                state.effectiveState.equals("playing", ignoreCase = true)
            if (playing) {
                if (expectedTrackId == null) return true
                val queue = client.getQueue().getOrNull()
                val index = state.queueIndex
                val queued = queue?.effectiveTracks?.getOrNull(index)?.trackId
                // The queue read happens after the state read and may describe a
                // newer mutation. The playing snapshot is the authoritative
                // evidence of what the host actually renders, so it must win.
                val observed = state.effectiveTrackId?.takeIf { it.isNotBlank() } ?: queued
                if (observed == expectedTrackId) return true
            }
            if (attempt < attempts - 1) delay(intervalMs)
        }
        return false
    }

    /**
     * The target accepted the handoff but this controller no longer owns it.
     * Pause only the orphan we started; a newer controller on the same target
     * is not touched.
     */
    private fun rollbackOrphanedRemotePlayback(
        client: LinkClient,
        targetId: String,
        stillCurrent: Boolean,
    ) {
        val newerControllerOwnsTarget = !stillCurrent &&
            isRemoteSelected && _sessionState.value.activeEndpoint.id == targetId
        if (newerControllerOwnsTarget) return
        // Ktor's command is already suspend/non-blocking; launching on the
        // session scope makes the rollback ordered with the handoff epoch.
        scope.launch {
            runCatching { client.sendPlaybackCommand("pause") }
        }
    }

    private fun isCanonicalServerTrackId(value: String): Boolean =
        value.isNotBlank() &&
            !value.startsWith("content://") &&
            !value.startsWith("file:") &&
            !value.startsWith("msf:") &&
            !value.all { it.isDigit() }

    private fun resolveFailureStatus(client: LinkClient?, result: Result<Any?>?): Pair<RemoteCommandStatus, String> {
        if (client == null) {
            return RemoteCommandStatus.DISCONNECTED to "Cliente no disponible o desconectado"
        }
        val ex = result?.exceptionOrNull()
        val msg = ex?.message ?: "Comando rechazado por el endpoint"
        if (ex is org.michimusic.link.errors.LinkException.Unauthorized) {
            // Controlled single-flight reauth; the failed mutation is not
            // replayed because its outcome is unknown.
            recoverHomeAfterUnauthorized(_sessionState.value.activeEndpoint.id)
            return RemoteCommandStatus.REJECTED to
                "La sesión Home expiró o el servidor reinició; se está reautenticando. Revisá el estado antes de repetir la acción."
        }
        if (ex is org.michimusic.link.errors.LinkException.QueueDegraded) {
            refreshRemoteSnapshotNow()
            return RemoteCommandStatus.REJECTED to
                (msg + " · reconciliá la cola antes de volver a intentar")
        }
        return when {
            ex is org.michimusic.link.errors.LinkException.ServerBootMismatch ||
            ex is org.michimusic.link.errors.LinkException.QueueIdMismatch ||
            ex is org.michimusic.link.errors.LinkException.QueueVersionConflict -> {
                refreshRemoteSnapshotNow()
                RemoteCommandStatus.CONFLICT to (msg + " · actualizá la cola antes de reintentar")
            }
            ex is org.michimusic.link.errors.LinkException.QueueItemNotFound ||
            ex is org.michimusic.link.errors.LinkException.ConflictingSelectors -> {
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

    /** MIM-08: delete the exact queue instance captured by the gesture. */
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

    fun removeFromQueue(index: Int) {
        if (isRemotePlaybackHost) {
            val state = _sessionState.value
            val itemId = state.queueItemIds.getOrNull(index)
            if (itemId != null && index in state.queue.indices) {
                removeQueueItem(itemId, state.queue[index].id)
                return
            }
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val currentQ = _sessionState.value.queue
            if (index !in currentQ.indices) return
            val expectedTrackId = currentQ[index].id
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "remove_queue_item",
                param = expectedTrackId,
                status = RemoteCommandStatus.PENDING,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                // R1.4 deletes by queue-ITEM id, never by track id. Fetch the
                // authoritative snapshot so duplicate tracks remain distinct and
                // a stale list index cannot delete a different occurrence.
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
                val itemId = snapshot.itemIdAt(index)
                val observedTrackId = snapshot.effectiveTracks.getOrNull(index)?.trackId
                if (itemId == null || observedTrackId != expectedTrackId ||
                    snapshot.itemIds.count { it == itemId } != 1) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = RemoteCommandStatus.REJECTED,
                            resultMessage = "La cola remota cambió; no se eliminó un elemento distinto",
                        ),
                    )
                    return@launch
                }
                val result = client.removeQueueItem(itemId)
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                val outcome = if (result.isSuccess) {
                    var queueSynced = false
                    var queueErr = ""
                    client.getQueue().onSuccess { qDto ->
                        if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                            val tracks = qDto.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                            _sessionState.value = _sessionState.value.copy(
                                queue = tracks,
                                queueIndex = qDto.currentIndex,
                                queueItemIds = qDto.itemIds,
                                remoteQueueVersion = qDto.queueVersion,
                                queueDegraded = qDto.queueDegraded,
                                queueDegradedReason = qDto.queueDegradedReason,
                            )
                        }
                        queueSynced = true
                    }.onFailure { err ->
                        queueErr = err.message ?: "Fallo al sincronizar cola remota"
                    }
                    if (queueSynced) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch, resultMessage = "Aceptado por el servidor; sincronización de estado pendiente ($queueErr)")
                    }
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            audioController?.removeFromQueue(index)
        }
    }

    fun playNow(track: Track) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "play_track",
                param = track.id,
                status = RemoteCommandStatus.PENDING,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                val result = client?.sendPlaybackCommand("play", trackId = track.id)
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    var synced = false
                    var syncErr = ""
                    val stRes = client.getPlaybackState()
                    val qRes = client.getQueue()
                    if (stRes.isSuccess && qRes.isSuccess) {
                        val st = stRes.getOrThrow()
                        val q = qRes.getOrThrow()
                        if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                            val tracks = q.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                            val current = tracks.getOrNull(st.queueIndex)
                            _sessionState.value = _sessionState.value.copy(
                                currentTrack = current,
                                isPlaying = st.playing,
                                position = st.effectivePosition,
                                duration = st.effectiveDuration,
                                queue = tracks,
                                queueIndex = st.queueIndex,
                                queueItemIds = q.itemIds,
                                remoteQueueVersion = q.queueVersion,
                                queueDegraded = q.queueDegraded,
                                queueDegradedReason = q.queueDegradedReason,
                            )
                        }
                        synced = true
                    } else {
                        syncErr = qRes.exceptionOrNull()?.message
                            ?: stRes.exceptionOrNull()?.message
                            ?: "Fallo al sincronizar estado y cola remotos"
                    }
                    if (synced) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch, resultMessage = "Aceptado por el servidor; sincronización de estado pendiente ($syncErr)")
                    }
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            val q = _sessionState.value.queue
            val existingIdx = q.indexOfFirst { it.id == track.id }
            if (existingIdx >= 0) {
                skipToQueueIndex(existingIdx)
            } else {
                audioController?.playQueue(listOf(track), 0)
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

    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        confirmedAction: RemoteQueueAction? = null
    ) {
        intelligenceTickets.cancel() // ordinary queue action wins over pending MI IO
        if (tracks.isEmpty()) return
        val validIndex = startIndex.coerceIn(0, tracks.lastIndex)
        if (!isRemotePlaybackHost) {
            audioController?.playQueue(tracks, validIndex)
            return
        }
        scope.launch {
            requestQueuePlayback(tracks, startIndex, confirmedAction)
        }
    }

    suspend fun requestQueuePlayback(
        tracks: List<Track>,
        startIndex: Int = 0,
        confirmedAction: RemoteQueueAction? = null,
        confirmedTicket: RemoteQueueAuthorizationTicket? = null,
    ): QueuePlaybackOutcome {
        val opId = java.util.UUID.randomUUID().toString()
        _activeQueuePlaybackOp.set(opId)
        val opEpoch = _sessionEpoch.get()
        val validIndex = startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
        val activeEp = _sessionState.value.activeEndpoint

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

        val selectedTrack = tracks[validIndex]

        // Authority 1: Michi Stream Receiver
        if (isStreamReceiver) {
            audioController?.playQueue(tracks, validIndex)
            return QueuePlaybackOutcome.Confirmed(
                operationId = opId,
                endpointId = activeEp.id,
                requestedTrackCount = tracks.size,
                requestedIndex = validIndex,
                epoch = opEpoch,
                message = "Reproduciendo cola en ${activeEp.name} vía Michi Stream"
            )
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

            val allRemotePlayable = tracks.all { t ->
                t.source == TrackSource.STREAMING ||
                    t.filepath.startsWith("http://") ||
                    t.filepath.startsWith("https://") ||
                    t.id.startsWith("srv_") ||
                    t.id.startsWith("remote_")
            }

            if (!allRemotePlayable) {
                val reasonMsg = "Pista local no disponible en ${activeEp.name}. Cambia la salida a 'Este teléfono' para reproducir archivos locales."
                _sessionState.value = _sessionState.value.copy(
                    statusMessage = reasonMsg
                )
                return QueuePlaybackOutcome.Rejected(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = tracks.size,
                    requestedIndex = validIndex,
                    epoch = opEpoch,
                    reason = reasonMsg
                )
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
                if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El destino cambió mientras se consultaba su reproducción")
                }
                val freshQ = runCatching { client.getQueue().getOrNull() }.getOrNull()
                if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                    return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El destino cambió mientras se consultaba su cola")
                }
                if (freshSt == null || freshQ == null) {
                    return QueuePlaybackOutcome.Failed(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "No se pudo comprobar el estado actual de la cola remota; no se ha enviado ninguna modificación")
                }
                val qTracks = freshQ.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                _sessionState.value = _sessionState.value.copy(
                    currentTrack = qTracks.getOrNull(freshSt.queueIndex),
                    isPlaying = freshSt.playing,
                    position = freshSt.effectivePosition,
                    duration = freshSt.effectiveDuration,
                    queue = qTracks,
                    queueIndex = freshSt.queueIndex,
                    queueItemIds = freshQ.itemIds,
                    remoteQueueVersion = freshQ.queueVersion,
                    queueDegraded = freshQ.queueDegraded,
                    queueDegradedReason = freshQ.queueDegradedReason,
                )
                val remoteFingerprint = freshQ.effectiveTracks.joinToString(",") { it.trackId }
                initialRemoteFingerprint = remoteFingerprint
                initialRemoteSize = freshQ.effectiveTracks.size
                initialRemotePlaying = freshSt.playing

                val preflightDecision = RemoteQueuePreflightPolicy.evaluate(
                    destinationId = activeEp.id,
                    destinationName = activeEp.name,
                    remoteQueueSize = freshQ.effectiveTracks.size,
                    remoteActiveTrackTitle = freshQ.effectiveTracks.getOrNull(freshSt.queueIndex)?.title,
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
                if (recordedTicket == null || recordedTicket != confirmedTicket) {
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
                // K52-03: Contextual binding validation - ticket must match proposed tracks fingerprint and start index
                val requestedFingerprint = tracks.joinToString(",") { it.id }
                if (confirmedTicket.proposedTracksFingerprint != null &&
                    confirmedTicket.proposedTracksFingerprint != requestedFingerprint) {
                    return QueuePlaybackOutcome.Rejected(
                        opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "Las pistas solicitadas no coinciden con la autorización previa del ticket"
                    )
                }
                if (confirmedTicket.proposedStartIndex != null &&
                    confirmedTicket.proposedStartIndex != validIndex) {
                    return QueuePlaybackOutcome.Rejected(
                        opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "El índice de reproducción no coincide con la autorización previa del ticket"
                    )
                }
            }

            // Never mutate a host on an unknown state or after an obsolete network response.
            val liveSt = runCatching { client.getPlaybackState().getOrNull() }.getOrNull()
            if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La reproducción cambió durante la comprobación final")
            }
            val liveQ = runCatching { client.getQueue().getOrNull() }.getOrNull()
            if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                return QueuePlaybackOutcome.Obsolete(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "La cola cambió de destino durante la comprobación final")
            }
            if (liveSt == null || liveQ == null) {
                return QueuePlaybackOutcome.Failed(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                    "No se pudo verificar la cola del host; modificación no enviada")
            }

            val liveFingerprint = liveQ.effectiveTracks.joinToString(",") { it.trackId }
            if (confirmedAction == null) {
                // K50-01: An initially empty/idle queue must NOT become occupied without explicit user confirmation!
                if (liveQ.effectiveTracks.isNotEmpty() || liveSt.playing ||
                    liveQ.effectiveTracks.size != initialRemoteSize || liveFingerprint != initialRemoteFingerprint) {
                    val newDecision = RemoteQueuePreflightPolicy.evaluate(
                        destinationId = activeEp.id,
                        destinationName = activeEp.name,
                        remoteQueueSize = liveQ.effectiveTracks.size,
                        remoteActiveTrackTitle = liveQ.effectiveTracks.getOrNull(liveSt.queueIndex)?.title,
                        remotePlaying = liveSt.playing,
                        proposedTracks = tracks,
                        proposedStartIndex = validIndex,
                        sessionEpoch = opEpoch,
                        snapshotFingerprint = liveFingerprint,
                    )
                    if (newDecision is RemoteQueuePreflightDecision.ConfirmationRequired) {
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
                if (confirmedTicket.snapshotTrackCount != liveQ.effectiveTracks.size ||
                    confirmedTicket.snapshotTrackFingerprint == null ||
                    confirmedTicket.snapshotTrackFingerprint != liveFingerprint) {
                    return QueuePlaybackOutcome.Cancelled(opId, activeEp.id, tracks.size, validIndex, opEpoch,
                        "La cola remota cambió desde la confirmación; vuelve a revisarla")
                }
            }

            val isAppend = confirmedAction == RemoteQueueAction.APPEND
            val finalTracks = if (isAppend) liveQ.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) } + tracks else tracks
            val finalIndex = if (isAppend) {
                liveSt.queueIndex.coerceIn(0, (finalTracks.size - 1).coerceAtLeast(0))
            } else validIndex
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
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)

            val req = org.michimusic.link.dto.QueueTransferRequest(
                trackIds = trackIds,
                currentIndex = finalIndex,
                positionMs = finalPos,
                source = transferSource,
                queueId = liveQ.queueId.ifBlank { null }
            )

            // Operation check before transferQueue
            if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                return QueuePlaybackOutcome.Obsolete(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = finalTracks.size,
                    requestedIndex = finalIndex,
                    epoch = opEpoch,
                    reason = "Sesión invalidada antes de transferir cola"
                )
            }

            val transferRes = client.transferQueue(req)

            // Epoch & operation guard after transferQueue
            if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                return QueuePlaybackOutcome.Obsolete(
                    operationId = opId,
                    endpointId = activeEp.id,
                    requestedTrackCount = finalTracks.size,
                    requestedIndex = finalIndex,
                    epoch = opEpoch,
                    reason = "Sesión invalidada durante la transferencia de cola"
                )
            }

            if (transferRes.isSuccess) {
                val playRes = if (isAppend && _sessionState.value.isPlaying) {
                    Result.success("already_playing")
                } else {
                    client.sendPlaybackCommand("play")
                }

                // Epoch & operation guard after play command
                if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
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
                    if (isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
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
                val qRes = client.getQueue()

                // Epoch & operation guard after query state
                if (!isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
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

                if (st != null && q != null && isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                    val qTracks = q.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                    val current = qTracks.getOrNull(st.queueIndex)
                    _sessionState.value = _sessionState.value.copy(
                        currentTrack = current,
                        isPlaying = st.playing,
                        position = st.effectivePosition,
                        duration = st.effectiveDuration,
                        queue = qTracks,
                        queueIndex = st.queueIndex,
                        queueItemIds = q.itemIds,
                        remoteQueueVersion = q.queueVersion,
                        queueDegraded = q.queueDegraded,
                        queueDegradedReason = q.queueDegradedReason,
                    )
                }

                // Strict verification via RemoteQueueConfirmation (K47-01)
                val verification = RemoteQueueConfirmation.verify(
                    requestedTracks = finalTracks,
                    requestedIndex = finalIndex,
                    remoteQueueTracks = q?.effectiveTracks,
                    remotePlaybackState = st
                )
                val isFullyConfirmed = verification.isFullyConfirmed
                val verificationNote = verification.note

                val outcome = if (isFullyConfirmed) {
                    cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch, resultMessage = verificationNote)
                } else {
                    cmd.copy(
                        status = RemoteCommandStatus.ACCEPTED,
                        epoch = opEpoch,
                        resultMessage = "Cola transferida; $verificationNote"
                    )
                }

                if (isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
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
                if (isQueuePlaybackCurrent(opId, opEpoch, activeEp.id)) {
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
        }

        // Authority 3: Local Phone
        audioController?.playQueue(tracks, validIndex)
        return QueuePlaybackOutcome.Confirmed(
            operationId = opId,
            endpointId = PlaybackEndpoint.LocalPhone.id,
            requestedTrackCount = tracks.size,
            requestedIndex = validIndex,
            epoch = opEpoch,
            message = "Reproduciendo localmente"
        )
    }

    /**
     * Resolves an interactive preflight queue confirmation prompt (K49-03).
     * If CANCEL, dismisses without issuing destructive mutations.
     * If REPLACE or APPEND, executes remote queue transfer with chosen policy.
     */
    fun resolvePendingQueueConfirmation(action: RemoteQueueAction) {
        val conf = _pendingQueueConfirmation.value ?: return
        _pendingQueueConfirmation.value = null
        if (action == RemoteQueueAction.CANCEL) {
            _issuedTickets.remove(conf.ticket.ticketId)
            return
        }
        if (conf.ticket.isExpired) {
            _issuedTickets.remove(conf.ticket.ticketId)
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "La confirmación de cola caducó; por favor, confirma nuevamente."
            )
            return
        }
        if (_sessionEpoch.get() != conf.ticket.sessionEpoch || _sessionState.value.activeEndpoint.id != conf.ticket.endpointId) {
            _issuedTickets.remove(conf.ticket.ticketId)
            _sessionState.value = _sessionState.value.copy(
                statusMessage = "El destino de reproducción cambió durante la confirmación."
            )
            return
        }
        scope.launch {
            val outcome = requestQueuePlayback(
                tracks = conf.proposedTracks,
                startIndex = conf.proposedStartIndex,
                confirmedAction = action,
                confirmedTicket = conf.ticket,
            )
            // A handoff exposes its queue conflict as a confirmation. Only a
            // fully confirmed destination proves playback started; ACCEPTED
            // means the queue was received but playback is not verified, so the
            // local source must keep playing until confirmation.
            if (outcome is QueuePlaybackOutcome.Confirmed) {
                val active = _sessionState.value.activeEndpoint
                if (active.id == conf.ticket.endpointId && !active.isLocal) {
                    audioController?.pause()
                }
            }
        }
    }

    fun dismissPendingQueueConfirmation() {
        resolvePendingQueueConfirmation(RemoteQueueAction.CANCEL)
    }

    fun playNext(track: Track) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "play_next",
                param = track.id,
                status = RemoteCommandStatus.PENDING,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                // R1.5: the producer inserts `position: "next"` atomically inside
                // its ActiveQueueCoordinator (including active shuffle order). No
                // append+reorder workaround and no inferred success.
                val before = client?.getQueue()?.getOrNull()
                if (before == null || before.queueDegraded) {
                    val reason = if (before == null) {
                        "No se pudo leer la cola remota; no se insertó nada"
                    } else {
                        "Cola remota degradada; no se insertó nada"
                    }
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = RemoteCommandStatus.UNSUPPORTED,
                            resultMessage = reason,
                        ),
                    )
                    return@launch
                }
                val add = client.addQueueNext(
                    trackIds = listOf(track.id),
                    queueId = before.queueId.ifBlank { null },
                    expectedQueueVersion = before.queueVersion,
                    serverBootId = before.serverBootId.ifBlank { null },
                )
                if (add.isFailure) {
                    val (failStatus, failMsg) = resolveFailureStatus(client, add)
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(status = failStatus, resultMessage = failMsg),
                    )
                    return@launch
                }
                val response = add.getOrNull()
                val addedId = response?.effectiveItemIds?.firstOrNull().orEmpty()
                var queueSynced = false
                var queueErr = ""
                var placedAfterCurrent = false
                client.getQueue().onSuccess { qDto ->
                    if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                        val tracks = qDto.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                        _sessionState.value = _sessionState.value.copy(
                            queue = tracks,
                            queueIndex = qDto.currentIndex,
                            queueItemIds = qDto.effectiveItemIds,
                            remoteQueueVersion = qDto.queueVersion,
                            remoteQueueId = qDto.queueId,
                            remoteServerBootId = qDto.serverBootId.ifBlank { before.serverBootId },
                            queueDegraded = qDto.queueDegraded,
                            queueDegradedReason = qDto.queueDegradedReason,
                        )
                        val newIndex = qDto.effectiveItemIds.indexOf(addedId)
                        placedAfterCurrent = addedId.isNotBlank() && newIndex == before.currentIndex + 1
                    }
                    queueSynced = true
                }.onFailure { err ->
                    queueErr = err.message ?: "Fallo al sincronizar cola remota"
                }
                val outcome = when {
                    !queueSynced -> cmd.copy(
                        status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch,
                        resultMessage = "El host aceptó la inserción, pero no se pudo verificar ($queueErr)",
                    )
                    placedAfterCurrent -> cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    else -> cmd.copy(
                        status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch,
                        resultMessage = "El host aceptó la inserción, pero informó otra posición",
                    )
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            audioController?.playNext(track)
        }
    }

    fun addToQueue(track: Track) {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val gesture = _sessionState.value
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
            val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
            val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "add_to_queue",
                param = track.id,
                status = RemoteCommandStatus.PENDING,
                serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
                queueId = capturedQueueId,
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
                expectedTrackId = track.id,
                sessionGeneration = opEpoch,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                val result = client?.addQueueNext(
                    listOf(track.id),
                    queueId = capturedQueueId,
                    expectedQueueVersion = expectedVersion,
                    serverBootId = capturedBootId,
                )?.map { it.effectiveItemIds.firstOrNull().orEmpty() }
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    var queueSynced = false
                    var queueErr = ""
                    client.getQueue().onSuccess { qDto ->
                        if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                            val tracks = qDto.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                            _sessionState.value = _sessionState.value.copy(
                                queue = tracks,
                                queueIndex = qDto.currentIndex,
                                queueItemIds = qDto.itemIds,
                                remoteQueueVersion = qDto.queueVersion,
                                queueDegraded = qDto.queueDegraded,
                                queueDegradedReason = qDto.queueDegradedReason,
                            )
                        }
                        queueSynced = true
                    }.onFailure { err ->
                        queueErr = err.message ?: "Fallo al sincronizar cola remota"
                    }
                    if (queueSynced) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch, resultMessage = "Aceptado por el servidor; sincronización de estado pendiente ($queueErr)")
                    }
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            audioController?.addToQueue(track)
        }
    }

    /** MIM-08: reorder the exact instance; direction is -1 (up) or +1 (down). */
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
            val gesture = _sessionState.value
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
            val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
            val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "reorder_queue",
                param = "$fromIndex->$toIndex",
                status = RemoteCommandStatus.PENDING,
                serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
                queueId = capturedQueueId,
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
                sessionGeneration = opEpoch,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                val snapshot = client?.getQueue()?.getOrNull()
                if (snapshot == null || snapshot.queueDegraded || !snapshot.hasStableItemIds() ||
                    fromIndex !in snapshot.itemIds.indices || toIndex !in snapshot.itemIds.indices) {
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
                if (!gestureUnchanged) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = RemoteCommandStatus.CONFLICT,
                            resultMessage = "La cola cambió desde el gesto; no se reordenó",
                        ),
                    )
                    return@launch
                }
                val order = snapshot.itemIds.toMutableList()
                val moved = order.removeAt(fromIndex)
                order.add(toIndex.coerceIn(0, order.size), moved)
                val result = client.reorderQueueItems(
                    order,
                    queueId = capturedQueueId ?: snapshot.queueId.ifBlank { null },
                    expectedQueueVersion = expectedVersion,
                    serverBootId = capturedBootId,
                )
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                val outcome = if (result.isSuccess) {
                    var queueSynced = false
                    var queueErr = ""
                    client.getQueue().onSuccess { qDto ->
                        if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                            val tracks = qDto.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                            _sessionState.value = _sessionState.value.copy(
                                queue = tracks,
                                queueIndex = qDto.currentIndex,
                                queueItemIds = qDto.itemIds,
                                remoteQueueVersion = qDto.queueVersion,
                                queueDegraded = qDto.queueDegraded,
                                queueDegradedReason = qDto.queueDegradedReason,
                            )
                        }
                        queueSynced = true
                    }.onFailure { err ->
                        queueErr = err.message ?: "Fallo al sincronizar cola remota"
                    }
                    if (queueSynced) {
                        cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    } else {
                        cmd.copy(status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch, resultMessage = "Aceptado por el servidor; sincronización de estado pendiente ($queueErr)")
                    }
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            audioController?.moveQueueItem(fromIndex, toIndex)
        }
    }

    fun clearQueue() {
        if (isRemotePlaybackHost) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val gesture = _sessionState.value
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
            val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
            val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "clear_queue",
                status = RemoteCommandStatus.PENDING,
                serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
                queueId = capturedQueueId,
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
                sessionGeneration = opEpoch,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                val snapshot = client?.getQueue()?.getOrNull()
                if (snapshot == null || snapshot.queueDegraded || !snapshot.hasStableItemIds()) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = RemoteCommandStatus.UNSUPPORTED,
                            resultMessage = "La cola remota no expone IDs de elemento estables; no se vació nada",
                        ),
                    )
                    return@launch
                }
                val gestureUnchanged = (gesture.queueItemIds.isEmpty() ||
                    snapshot.itemIds == gesture.queueItemIds) &&
                    (expectedVersion == null || snapshot.queueVersion == expectedVersion) &&
                    (capturedQueueId == null || snapshot.queueId == capturedQueueId)
                if (!gestureUnchanged) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = RemoteCommandStatus.CONFLICT,
                            resultMessage = "La cola cambió desde el gesto; no se vació nada",
                        ),
                    )
                    return@launch
                }
                val firstUpcoming = if (snapshot.currentIndex >= 0) snapshot.currentIndex + 1 else 0
                val upcoming = snapshot.itemIds.drop(firstUpcoming)
                if (upcoming.size > 500) {
                    _sessionState.value = _sessionState.value.copy(
                        lastRemoteCommand = cmd.copy(
                            status = RemoteCommandStatus.UNSUPPORTED,
                            resultMessage = "Cola remota demasiado grande para vaciado seguro (>500 elementos)",
                        ),
                    )
                    return@launch
                }
                var removed = 0
                var firstFailure: Throwable? = null
                for ((index, itemId) in upcoming.withIndex()) {
                    val result = client.removeQueueItem(
                        queueItemId = itemId,
                        queueId = capturedQueueId,
                        expectedQueueVersion = if (index == 0) expectedVersion else null,
                        serverBootId = capturedBootId,
                    )
                    if (result.isSuccess) removed++ else {
                        firstFailure = result.exceptionOrNull()
                        break
                    }
                }
                val fresh = client.getQueue().getOrNull()
                if (fresh != null && _sessionState.value.activeEndpoint.id == targetEndpoint.id &&
                    opEpoch == _sessionEpoch.get()) {
                    val tracks = fresh.effectiveTracks.map { it.toDomainTrack(_sessionState.value.activeEndpoint.id) }
                    _sessionState.value = _sessionState.value.copy(
                        queue = tracks,
                        queueIndex = fresh.currentIndex,
                        queueItemIds = fresh.itemIds,
                        remoteQueueVersion = fresh.queueVersion,
                        queueDegraded = fresh.queueDegraded,
                        queueDegradedReason = fresh.queueDegradedReason,
                    )
                }
                val complete = firstFailure == null && fresh != null &&
                    upcoming.none { it in fresh.itemIds }
                val outcome = when {
                    complete -> cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                    removed > 0 -> cmd.copy(
                        status = RemoteCommandStatus.ACCEPTED, epoch = opEpoch,
                        resultMessage = "Se eliminaron $removed de ${upcoming.size}; fallo: ${firstFailure?.message ?: "verificación incompleta"}",
                    )
                    firstFailure != null -> cmd.copy(
                        status = RemoteCommandStatus.REJECTED, epoch = opEpoch,
                        resultMessage = firstFailure?.message ?: "El host rechazó el vaciado",
                    )
                    else -> cmd.copy(
                        status = RemoteCommandStatus.REJECTED, epoch = opEpoch,
                        resultMessage = "El vaciado no se pudo verificar",
                    )
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            audioController?.clearQueue()
        }
    }

    fun setRepeatMode(mode: Int) {
        if (_sessionState.value.isRemoteActive) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val gesture = _sessionState.value
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val repeatStr = when (mode) { 1 -> "one"; 2 -> "all"; else -> "off" }
            val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
            val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
            val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "set_repeat_mode",
                param = repeatStr,
                status = RemoteCommandStatus.PENDING,
                serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
                queueId = capturedQueueId,
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
                sessionGeneration = opEpoch,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                val result = client?.setQueueRepeatMode(
                    repeatStr,
                    expectedQueueVersion = expectedVersion,
                    serverBootId = capturedBootId,
                )
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                        _sessionState.value = _sessionState.value.copy(repeatMode = mode)
                    }
                    cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            _sessionState.value = _sessionState.value.copy(repeatMode = mode)
            audioController?.setRepeatMode(mode)
        }
    }

    fun cycleRepeatMode() {
        val current = _sessionState.value.repeatMode
        val next = when (current) {
            0 -> 1 // one
            1 -> 2 // all
            else -> 0 // off
        }
        setRepeatMode(next)
    }

    fun setShuffleMode(mode: Int) {
        if (_sessionState.value.isRemoteActive) {
            val targetEndpoint = _sessionState.value.activeEndpoint
            val gesture = _sessionState.value
            val opEpoch = _sessionEpoch.get()
            val client = currentClient(targetEndpoint.id)
            val capturedQueueId = gesture.remoteQueueId.ifBlank { null }
            val expectedVersion = gesture.remoteQueueVersion.takeIf { gesture.remoteQueueVersionKnown }
            val capturedBootId = gesture.remoteServerBootId.ifBlank { null }
            val cmd = RemoteCommandRecord(
                endpointId = targetEndpoint.id,
                epoch = opEpoch,
                action = "set_shuffle_mode",
                param = mode.toString(),
                status = RemoteCommandStatus.PENDING,
                serverMichiId = registry.getDevice(targetEndpoint.id)?.effectiveMichiId,
                queueId = capturedQueueId,
                expectedQueueVersion = expectedVersion,
                serverBootId = capturedBootId,
                sessionGeneration = opEpoch,
            )
            _sessionState.value = _sessionState.value.copy(lastRemoteCommand = cmd)
            scope.launch {
                val result = client?.setQueueShuffle(
                    mode == 1,
                    expectedQueueVersion = expectedVersion,
                    serverBootId = capturedBootId,
                )
                if (opEpoch != _sessionEpoch.get() || _sessionState.value.activeEndpoint.id != targetEndpoint.id) return@launch
                val outcome = if (result != null && result.isSuccess) {
                    if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                        _sessionState.value = _sessionState.value.copy(shuffleMode = mode)
                    }
                    cmd.copy(status = RemoteCommandStatus.CONFIRMED, epoch = opEpoch)
                } else {
                    val (failStatus, failMsg) = resolveFailureStatus(client, result)
                    cmd.copy(status = failStatus, epoch = opEpoch, resultMessage = failMsg)
                }
                if (_sessionState.value.activeEndpoint.id == targetEndpoint.id && opEpoch == _sessionEpoch.get()) {
                    _sessionState.value = _sessionState.value.copy(lastRemoteCommand = outcome)
                }
            }
        } else {
            _sessionState.value = _sessionState.value.copy(shuffleMode = mode)
            audioController?.setShuffleMode(mode == 1)
        }
    }

    fun toggleShuffle() {
        val current = _sessionState.value.shuffleMode
        val next = if (current == 1) 0 else 1
        setShuffleMode(next)
    }

    private suspend fun handleDynamicReceiverFormatChange(
        target: PlaybackEndpoint,
        client: LinkClient,
        targetHost: String,
        newFormat: org.michimusic.core.models.PcmFormat
    ) {
        // 0. Temporarily pause playback clock so ExoPlayer doesn't advance and drop audio frames during ReceiverLite renegotiation
        val wasPlaying = audioController?.state?.value?.isPlaying == true
        if (wasPlaying) {
            audioController?.pause()
        }

        // 1. Temporarily pause PCM tap feeding
        org.michimusic.player.PlayerDependencies.pausePcmStreaming()

        // 2. Teardown previous ReceiverLite session and stop RTP sender
        val oldToken = activeReceiverSessionToken
        if (oldToken != null) {
            runCatching { client.deleteReceiverLiteSession(oldToken) }
        }
        rtpAudioSender.stop()
        activeReceiverSessionId = null
        activeReceiverSessionToken = null
        activeReceiverEffective = null
        receiverHeartbeatJob?.cancel()

        // 3. Negotiate new session with new PCM format
        val sInfo = client.getServerInfo().getOrNull()
        val newReq = org.michimusic.link.audio.AudioProfileNegotiator.negotiate(
            capabilities = sInfo?.audio,
            sourceFormat = newFormat,
            preferredVolume = _sessionState.value.remoteVolume,
        )

        if (newReq == null) {
            selectLocalEndpoint(
                intent = PlaybackTransitionIntent.FORMAT_FAILURE,
                reason = StreamErrorReason.FORMAT_UNSUPPORTED,
                message = "Esta pista no es compatible con Michi Stream; la reproducción continúa en este teléfono",
                resumePlayback = wasPlaying
            )
            return
        }

        client.createReceiverLiteSession(newReq).onSuccess { sessionResp ->
            val eff = sessionResp.effective
            if (eff.sampleRate != newFormat.sampleRate ||
                eff.bitDepth != newFormat.bitDepth ||
                eff.channels != newFormat.channels ||
                !eff.codec.equals(newFormat.codec, ignoreCase = true)) {
                if (sessionResp.sessionToken.isNotEmpty()) {
                    runCatching { client.deleteReceiverLiteSession(sessionResp.sessionToken) }
                }
                selectLocalEndpoint(
                    intent = PlaybackTransitionIntent.FORMAT_FAILURE,
                    reason = StreamErrorReason.FORMAT_UNSUPPORTED,
                    message = "Esta pista no es compatible con Michi Stream; la reproducción continúa en este teléfono",
                    resumePlayback = wasPlaying
                )
                return@onSuccess
            }

            activeReceiverSessionId = sessionResp.sessionId
            activeReceiverSessionToken = sessionResp.sessionToken
            activeReceiverEffective = sessionResp.effective
            currentReceiverSequence = 1L

            rtpAudioSender.start(
                targetHost = targetHost,
                effective = sessionResp.effective,
                scope = scope
            )

            if (rtpAudioSender.isActive) {
                // Rebind PCM tap to new session token and sender
                org.michimusic.player.PlayerDependencies.startPcmStreaming(
                    listener = { pcmChunk -> rtpAudioSender.sendPcmChunk(pcmChunk) },
                    sessionToken = sessionResp.sessionToken,
                )

                val resumed = org.michimusic.player.PlayerDependencies.resumePcmStreaming(
                    format = org.michimusic.core.models.PcmFormat(
                        sampleRate = sessionResp.effective.sampleRate,
                        channels = sessionResp.effective.channels,
                        bitDepth = sessionResp.effective.bitDepth,
                        codec = sessionResp.effective.codec,
                    ),
                    sessionToken = sessionResp.sessionToken,
                )

                // 4. Resume playback clock now that RTP transmission is running and resumed successfully
                if (resumed && wasPlaying) {
                    audioController?.play()
                } else if (!resumed) {
                    selectLocalEndpoint(
                        intent = PlaybackTransitionIntent.RTP_FAILURE,
                        reason = StreamErrorReason.RTP_START_FAILED,
                        message = "Fallo al reactivar flujo de audio con Michi Stream; reproducción pausada por seguridad",
                        resumePlayback = false
                    )
                    return@onSuccess
                }

                val intervalMs = (sessionResp.leaseSeconds / 3).coerceAtLeast(1) * 1000L
                receiverHeartbeatJob = scope.launch(ioDispatcher) {
                    while (isActive && isRemoteSelected && activeReceiverSessionId == sessionResp.sessionId) {
                        delay(intervalMs)
                        val hbResult = client.sendReceiverLiteHeartbeat(
                            sessionId = sessionResp.sessionId,
                            sequence = currentReceiverSequence++,
                            sessionToken = sessionResp.sessionToken
                        )
                        if (hbResult.isFailure) {
                            withContext(Dispatchers.Main) {
                                selectLocalEndpoint(
                                    intent = PlaybackTransitionIntent.SESSION_REVOKED,
                                    reason = StreamErrorReason.SESSION_EXPIRED,
                                    message = "Se perdió la sesión con Michi Stream; reproducción pausada por seguridad",
                                    resumePlayback = false
                                )
                            }
                            break
                        }
                    }
                }
            } else {
                selectLocalEndpoint(
                    intent = PlaybackTransitionIntent.RTP_FAILURE,
                    reason = StreamErrorReason.RTP_START_FAILED,
                    message = "No se pudo iniciar la transmisión de audio; reproducción pausada por seguridad",
                    resumePlayback = false
                )
            }
        }.onFailure {
            selectLocalEndpoint(
                intent = PlaybackTransitionIntent.SESSION_REVOKED,
                reason = StreamErrorReason.RECEIVER_NEGOTIATION_FAILED,
                message = "No se pudo renegociar la sesión con Michi Stream; reproducción pausada por seguridad",
                resumePlayback = false
            )
        }
    }

    fun getRtpMetrics(): org.michimusic.link.rtp.RtpMetrics = rtpAudioSender.getMetrics()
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
