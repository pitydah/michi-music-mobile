package org.michimusic.mobile.sync


import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.link.LinkClient
import org.michimusic.mobile.devices.aircat.experience.AirCatExperienceEngine
import org.michimusic.mobile.devices.aircat.experience.AirCatOperationEngine
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.MichiNsdDiscovery
import org.michimusic.mobile.devices.link.MichiDiscoveryConvergence
import org.michimusic.mobile.devices.link.MichiDiscoveryVerifier
import org.michimusic.mobile.devices.link.MichiIdentityVerification
import org.michimusic.mobile.devices.home.HomeEnrollmentSurfacePhase
import org.michimusic.mobile.devices.home.HomeMembershipStore
import org.michimusic.mobile.devices.home.HomeSessionState
import org.michimusic.mobile.devices.home.projectHomeEnrollment


import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.ConnectionManager
import org.michimusic.link.PairedDevice


import org.michimusic.link.TokenStore
import org.michimusic.link.dto.LegacyPairConfirmResponseDto
import org.michimusic.link.dto.LegacyPairStartResponseDto
import org.michimusic.link.dto.PairingStrategy
import org.michimusic.link.dto.QrClaimRequest
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.link.errors.LinkException
import org.michimusic.mobile.devices.link.parseManualEndpoint
import org.michimusic.mobile.devices.link.sameDiscoveredEndpoint
import org.michimusic.mobile.devices.link.matchesObservedPeer
import org.michimusic.mobile.devices.link.isProvisionedMichiStream
import org.michimusic.mobile.ui.components.STREAM_PROVISIONING_GUIDANCE
import org.michimusic.mobile.devices.link.refusesPhysicalButtonForMichiStream
import java.net.URI


data class WizardUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val deviceId: String = "",
    val deviceName: String = "",
    val candidateTracks: List<org.michimusic.core.models.ManifestTrack> = emptyList(),
    val playlists: List<org.michimusic.core.models.ManifestPlaylist> = emptyList(),
    val serverCapabilities: Set<String> = emptySet(),
    val serverRepresentations: List<String> = emptyList(),
    val availableStorageBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val currentLocalMusicBytes: Long = 0L,
    val localTrackEvidence: List<org.michimusic.core.models.LocalSyncTrackEvidence> = emptyList(),
    val existingPartials: Map<String, Long> = emptyMap(),
    val manifestVersion: Int = 1,
    val manifestChecksum: String = "",
    val storageStatus: org.michimusic.core.models.StoragePreflightStatus = org.michimusic.core.models.StoragePreflightStatus.AVAILABLE,
)


data class SyncUiState(
    val state: SyncConnectionState = SyncConnectionState.DISCONNECTED,
    val peers: List<DiscoveredPeer> = emptyList(),
    val unifiedDevices: List<org.michimusic.core.models.UnifiedDevice> = emptyList(),
    val connectedPeer: DiscoveredPeer? = null,
    val pairingStart: LegacyPairStartResponseDto? = null,
    val pairingConfirm: LegacyPairConfirmResponseDto? = null,
    val pairingStrategy: PairingStrategy = PairingStrategy.LEGACY,
    val error: String? = null,
    val syncProgress: SyncProgress = SyncProgress.Idle,
    val deviceSyncProgress: Map<String, SyncProgress> = emptyMap(),
    val planSyncProgress: Map<String, SyncProgress> = emptyMap(),
    val airCatProgress: org.michimusic.mobile.devices.aircat.AirCatProgressEvent? = null,
    /** A31: independent UI receipts for paused/active AirCat sessions. */
    val airCatProgressByTransfer: Map<String, org.michimusic.mobile.devices.aircat.AirCatProgressEvent> = emptyMap(),
    val availableStorageBytes: Long = 0L,
)


@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SyncViewModel(
    private val context: Context,
    private val linkDiscovery: LinkDiscovery,
    private val registry: PairedDeviceRegistry,
    private val connectionManager: ConnectionManager,
    private val identityAuthority: org.michimusic.link.identity.MichiIdentityAuthority,
    private val trackRepository: SyncedTrackRepository,
    private val airCatClient: org.michimusic.mobile.devices.aircat.AirCatTransferClient? = null,
    private val checkpointRepository: org.michimusic.core.models.TransferCheckpointRepository? = null,
    private val approvedPlanRepository: org.michimusic.core.models.ApprovedSyncPlanRepository? = null,
    private val autoSyncScheduler: AutoSyncScheduler? = null,
    private val airCatHomeTrust: org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider? = null,
    private val homeSessionAuthority: org.michimusic.mobile.devices.home.HomeSessionAuthority? = null,
    private val nsdDiscovery: MichiNsdDiscovery? = null,
    // A68-08: releasing the multicast socket must survive this ViewModel's death,
    // so the coordinator tears down on its own scope. Production uses IO; a test
    // that drives discovery deterministically passes its own scheduler.
    private val discoveryTeardownContext: kotlin.coroutines.CoroutineContext =
        kotlinx.coroutines.Dispatchers.IO,
) : ViewModel() {
    // File-transfer exclusivity belongs to AirCat, not to the screen model.
    private val airCatLease = org.michimusic.mobile.devices.aircat.AirCatLeaseCoordinator(context)
    private val airCatOperations = org.michimusic.mobile.devices.aircat.AirCatOperationCoordinator(
        context = context, registry = registry, connectionManager = connectionManager,
        identityAuthority = identityAuthority, airCatClient = airCatClient, lease = airCatLease,
        homeTrust = airCatHomeTrust, homeSession = homeSessionAuthority,
    )
    private val rosterProjector = org.michimusic.mobile.devices.link.LinkDeviceRosterProjector(
        registry = registry,
        homeAuthorized = { sourceMichiId ->
            airCatHomeTrust?.anchorForSource(sourceMichiId) != null
        },
        homeAuthenticated = { sourceMichiId ->
            val anchor = airCatHomeTrust?.anchorForSource(sourceMichiId)
            anchor != null && homeSessionAuthority?.currentLease()?.matches(anchor) == true
        },
    )
    private val verificationJobs = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.Job>()
    private val discoveryVerifier = MichiDiscoveryVerifier()
    internal var verificationCache = org.michimusic.mobile.devices.link.MichiVerificationCache()
    @Volatile private var verificationOverride:
        (suspend (DiscoveredPeer) -> MichiIdentityVerification?)? = null

    /** Test seam: the production verifier remains the default. */
    internal fun setDiscoveryVerifierForTest(
        verifier: (suspend (DiscoveredPeer) -> MichiIdentityVerification?)?,
    ) {
        verificationOverride = verifier
        verificationCache.invalidateAll()
        verificationRevision.value += 1L
    }
    private val verificationRevision = MutableStateFlow(0L)
    private val clientPresence by lazy {
        org.michimusic.mobile.devices.link.ClientPresencePublisher(context, identityAuthority)
    }
    private val presenceSession = java.util.concurrent.atomic.AtomicBoolean(false)
    private val discoveryCoordinator by lazy {
        org.michimusic.mobile.devices.link.LinkDiscoveryCoordinator(
            linkDiscovery = linkDiscovery,
            scope = viewModelScope,
            teardownContext = discoveryTeardownContext,
            nsdDiscovery = nsdDiscovery,
            // MIM05-01: this fires only when the receiver itself ends (unexpected
            // completion or stop), never when the visible bootstrap ends.
            onWindowFinished = {
                if (presenceSession.compareAndSet(true, false)) {
                    viewModelScope.launch(Dispatchers.IO) { clientPresence.endSession() }
                }
                if (_connectionState.value == SyncConnectionState.DISCOVERING) {
                    _connectionState.value = SyncConnectionState.DISCONNECTED
                }
            },
        )
    }

    private val _wizardUiState = MutableStateFlow(WizardUiState())
    val wizardUiState: StateFlow<WizardUiState> = _wizardUiState.asStateFlow()


    private val _connectionState = MutableStateFlow(SyncConnectionState.DISCONNECTED)
    private val _connectedPeer = MutableStateFlow<DiscoveredPeer?>(null)
    private val _pairStartResponse = MutableStateFlow<LegacyPairStartResponseDto?>(null)
    private val _pairConfirmResponse = MutableStateFlow<LegacyPairConfirmResponseDto?>(null)
    private val _error = MutableStateFlow<String?>(null)
    private val _syncProgress = MutableStateFlow<SyncProgress>(SyncProgress.Idle)
    private val _deviceSyncProgress = MutableStateFlow<Map<String, SyncProgress>>(emptyMap())
    private val _planSyncProgress = MutableStateFlow<Map<String, SyncProgress>>(emptyMap())
    private val _pairingStrategy = MutableStateFlow(PairingStrategy.LEGACY)
    // Device discovery has its own lifecycle, independent of Link pairing/sessions.
    val isDiscoveryActive: StateFlow<Boolean> get() = discoveryCoordinator.isActive
    /** MIM05-08: real Home session projection for every authorized UI surface. */
    val homeSessionState: StateFlow<HomeSessionState> =
        homeSessionAuthority?.state ?: MutableStateFlow(HomeSessionState())

    private val homeMembershipStore by lazy { HomeMembershipStore(context) }
    private val homeEnrollmentRevision = MutableStateFlow(0L)

    // A receiver's advertised service/type is not proof of identity, but it can
    // prevent offering an impossible physical-button workflow for Michi Stream.
    private var pairingTargetIsMichiStream = false


    val uiState: StateFlow<SyncUiState> = combine(
        combine(
            linkDiscovery.peers.map { it.values.toList() },
            nsdDiscovery?.peers?.map { it.values.toList() }
                ?: kotlinx.coroutines.flow.flowOf(emptyList()),
            verificationRevision,
            _connectionState,
            connectionManager.connectionStates,
        ) { whisker, mdns, _, connState, connStates ->
            val generation = discoveryCoordinator.discoveryGeneration
            val raw = whisker + mdns
            val evidence = verificationCache.snapshot(raw, networkGeneration = generation)
            val byContext = evidence.associateBy { it.context.key }
            // MIM06-01: converge the ORIGINAL observations with evidence for
            // each observation's own endpoint/context. A verification for
            // IPv4/HTTP/boot-A is not reused for IPv6/HTTPS/boot-B.
            val converged = MichiDiscoveryConvergence.converge(
                whisker = whisker,
                mdns = mdns,
                verificationFor = { peer ->
                    org.michimusic.mobile.devices.link.MichiVerificationContext
                        .from(peer, generation)
                        ?.let { byContext[it.key]?.result }
                },
            )
            requestDiscoveryVerification(raw, generation)
            Triple(converged, connState, connStates)
        },
        combine(
            _connectedPeer,
            _pairStartResponse,
            _pairingStrategy,
        ) { peer, pairStart, strategy ->
            Triple(peer, pairStart, strategy)
        },
    ) { (peers, connState, connStates), (peer, pairStart, strategy) ->
        // Roster projection is pure: UDP observations never grant pairing or roles.
        val unified = rosterProjector.project(peers, connStates)

        val statFs = try { android.os.StatFs(context.filesDir.absolutePath) } catch (_: Exception) { null }
        val freeBytes = statFs?.availableBytes ?: 0L

        SyncUiState(
            state = connState,
            peers = peers,
            unifiedDevices = unified,
            connectedPeer = peer,
            pairingStart = pairStart,
            pairingStrategy = strategy,
            availableStorageBytes = freeBytes,
        )
    }.combine(
        combine(
            _error,
            _syncProgress,
            _deviceSyncProgress,
            _planSyncProgress,
            airCatClient?.progressEvents ?: MutableStateFlow(null)
        ) { err, progress, devMap, planMap, airCatEvt ->
            val effectiveProg = if (progress is SyncProgress.Idle) {
                devMap.values.find { it is SyncProgress.Downloading || it is SyncProgress.Cancelling }
                    ?: planMap.values.find { it is SyncProgress.Downloading || it is SyncProgress.Cancelling }
                    ?: progress
            } else {
                progress
            }
            listOf(err, effectiveProg, devMap, planMap, airCatEvt)
        }.combine(airCatClient?.progressByTransfer
            ?: MutableStateFlow<Map<String, org.michimusic.mobile.devices.aircat.AirCatProgressEvent>>(emptyMap())
        ) { current, byTransfer -> current + listOf(byTransfer) }
    ) { state, items ->
        val err = items[0] as? String
        val progress = items[1] as SyncProgress
        @Suppress("UNCHECKED_CAST")
        val devMap = items[2] as Map<String, SyncProgress>
        @Suppress("UNCHECKED_CAST")
        val planMap = items[3] as Map<String, SyncProgress>
        val airCatEvt = items[4] as? org.michimusic.mobile.devices.aircat.AirCatProgressEvent
        @Suppress("UNCHECKED_CAST")
        val airCatTransfers = items[5] as Map<String, org.michimusic.mobile.devices.aircat.AirCatProgressEvent>
        state.copy(
            error = err,
            syncProgress = progress,
            deviceSyncProgress = devMap,
            planSyncProgress = planMap,
            airCatProgress = airCatEvt,
            airCatProgressByTransfer = airCatTransfers
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncUiState(state = _connectionState.value))


    /**
     * MIM05-08: per-device action derived from durable membership + the live
     * session generation. The encrypted store is only read on IO, and only
     * while a surface is subscribed. A discovered-only row is deliberately
     * absent: presence is not enrollment.
     */
    val homeEnrollmentPhases: StateFlow<Map<String, HomeEnrollmentSurfacePhase>> = combine(
        uiState,
        homeSessionState,
        homeEnrollmentRevision,
    ) { state, session, _ -> state.unifiedDevices to session }
        .mapLatest { (devices, session) ->
            withContext(Dispatchers.IO) {
                devices.mapNotNull { device ->
                    if (!device.isPaired && !device.accessState.homeAuthorized) return@mapNotNull null
                    val canonical = device.canonicalMichiId?.takeIf { it.isNotBlank() }
                    val anchor = canonical?.let {
                        runCatching { airCatHomeTrust?.anchorForSource(it) }.getOrNull()
                    }
                    // Legacy pairing without Home/AirCat keeps its existing
                    // surface; the enrollment projection is not a new badge.
                    if (anchor == null && !device.accessState.homeAuthorized &&
                        !org.michimusic.core.devices.AirCatCapabilityPolicy.hasFeature(device.features)
                    ) return@mapNotNull null
                    val pending = anchor?.let {
                        runCatching { homeMembershipStore.loadPending(it.homeId) }.getOrNull()
                    }
                    val membership = anchor?.let {
                        runCatching { homeMembershipStore.loadMembership(it.homeId) }.getOrNull()
                    }
                    val lastOutcome = anchor?.let {
                        runCatching { homeMembershipStore.loadLastOutcome(it.homeId) }.getOrNull()
                    }
                    val phase = projectHomeEnrollment(
                        revoked = device.isRevoked,
                        trustFailure = false,
                        tlsReady = device.serverTlsReady,
                        hasVerifiedIdentity = canonical != null,
                        hasAnchor = anchor != null,
                        hasPendingRequest = pending != null,
                        hasMembership = membership != null,
                        homeAuthorized = device.accessState.homeAuthorized,
                        authenticated = device.accessState.authenticated,
                        sessionPhase = session.takeIf { it.homeId == anchor?.homeId }?.phase,
                        lastEnrollmentStatus = lastOutcome?.status,
                    )
                    device.id to phase
                }.toMap()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Call after an enrollment/revocation action changes the durable store. */
    fun refreshHomeEnrollmentProjection() {
        homeEnrollmentRevision.value += 1L
    }
    private var clientId: String = ""
    private var pendingPairingId: String = ""
    private var currentClient: LinkClient? = null


    init {
        // ML-006: the provider is read only by the discovery IO loop, never on
        // the main thread. It returns null unless a foreground session is active.
        linkDiscovery.setClientPresenceProvider { clientPresence.payload() }

        // MIM05-08: ConnectionManager must not publish CONNECTED for a Home
        // device whose verified lease is absent. Legacy devices are unaffected.
        connectionManager.setSessionUsabilityProvider { deviceId ->
            val sourceMichiId = registry.getDevice(deviceId)?.effectiveMichiId
                ?.takeIf { it.isNotBlank() }
            val anchor = sourceMichiId?.let { airCatHomeTrust?.anchorForSource(it) }
            anchor == null || homeSessionAuthority?.currentLease()?.matches(anchor) == true
        }

        // The identity lives behind a Keystore read, so it is resolved off the main
        // thread. Until it lands, clientId falls back to the Android id; pairing and
        // signing wait for the real identity instead of using this placeholder.
        viewModelScope.launch {
            val resolved = identityAuthority.await()?.michiId.orEmpty()
            clientId = resolved.ifEmpty { androidIdFallback() }
        }


    // Restore active sync state after process death (both per-device and per-plan)
        viewModelScope.launch {
            try {
                WorkManager.getInstance(context)
                    .getWorkInfosByTagFlow("michi_sync")
                    .collect { workList ->
                        val updatedDevMap = mutableMapOf<String, SyncProgress>()
                        val updatedPlanMap = mutableMapOf<String, SyncProgress>()
                        workList.forEach { workInfo ->
                            val planTag = workInfo.tags.find { it.startsWith("michi_sync_plan_") }
                            val planTagId = planTag?.removePrefix("michi_sync_plan_") ?: ""
                            val devTag = workInfo.tags.find { it.startsWith("michi_sync_") && !it.startsWith("michi_sync_plan_") }
                            val devId = devTag?.removePrefix("michi_sync_") ?: ""


                            val currentProg: SyncProgress = if (!workInfo.state.isFinished) {
                                val progress = workInfo.progress
                                val total = progress.getInt(SyncWorker.PROGRESS_TOTAL, 0)
                                val current = progress.getInt(SyncWorker.PROGRESS_CURRENT, 0)
                                SyncProgress.Downloading(current, total, devId)
                            } else if (workInfo.state == WorkInfo.State.SUCCEEDED) {
                                val output = workInfo.outputData
                                val downloaded = output.getInt(SyncWorker.RESULT_DOWNLOADED, 0)
                                val errors = output.getInt(SyncWorker.RESULT_ERROR, 0)
                                SyncProgress.Complete(tracks = downloaded + errors, downloaded = downloaded, errors = errors)
                            } else if (workInfo.state == WorkInfo.State.FAILED) {
                                val output = workInfo.outputData
                                val errors = output.getInt(SyncWorker.RESULT_ERROR, 1)
                                SyncProgress.Error("Sincronización fallida ($errors error(es))")
                            } else {
                                SyncProgress.Error("Sincronización cancelada")
                            }


                            if (devId.isNotEmpty()) {
                                updatedDevMap[devId] = currentProg
                            }
                            if (planTagId.isNotEmpty()) {
                                updatedPlanMap[planTagId] = currentProg
                            }
                        }
                        _deviceSyncProgress.value = _deviceSyncProgress.value + updatedDevMap
                        _planSyncProgress.value = _planSyncProgress.value + updatedPlanMap
                        val anyActive = updatedPlanMap.values.find { it is SyncProgress.Downloading }
                            ?: updatedDevMap.values.find { it is SyncProgress.Downloading }
                        if (anyActive != null) {
                            _syncProgress.value = anyActive
                        }
                    }
            } catch (_: Exception) {
                // Ignore in headless/test environments where WorkManager is not initialized
            }
        }
    }


    /**
     * MIM05-02: the cache owns pending/in-progress/TTL and single-flight. A
     * verified entry survives later discovery emissions; only a changed
     * endpoint/boot/public-key context or TTL schedules another request.
     */
    private fun requestDiscoveryVerification(
        peers: List<DiscoveredPeer>,
        generation: Long,
    ) {
        val requests = verificationCache.observe(peers, networkGeneration = generation)
        requests.forEach { request ->
            if (verificationJobs[request.requestId]?.isActive == true) return@forEach
            verificationJobs[request.requestId] = viewModelScope.launch {
                try {
                    val peer = peers.firstOrNull {
                        org.michimusic.mobile.devices.link.MichiVerificationContext
                            .from(it, generation)?.key == request.context.key
                    }
                    val result = peer?.let { candidate ->
                        val override = verificationOverride
                        if (override != null) override.invoke(candidate)
                        else discoveryVerifier.verify(candidate)
                    }
                    if (verificationCache.complete(request, result)) {
                        verificationRevision.value = verificationRevision.value + 1L
                    }
                } finally {
                    verificationJobs.remove(request.requestId)
                }
            }
        }
    }

    fun startDiscovery() {
        if (!discoveryCoordinator.start()) return
        if (presenceSession.compareAndSet(false, true)) {
            viewModelScope.launch(Dispatchers.IO) { clientPresence.beginSession() }
        }
        _error.value = null
        if (_connectionState.value == SyncConnectionState.DISCONNECTED ||
            _connectionState.value == SyncConnectionState.ERROR) {
            _connectionState.value = SyncConnectionState.DISCOVERING
        }
    }

    fun stopDiscovery(preserveResults: Boolean = false) {
        verificationJobs.values.forEach { it.cancel() }
        verificationJobs.clear()
        verificationCache.cancelInFlight()
        if (presenceSession.compareAndSet(true, false)) {
            viewModelScope.launch(Dispatchers.IO) { clientPresence.endSession() }
        }
        discoveryCoordinator.stop(preserveResults)
        if (_connectionState.value == SyncConnectionState.DISCOVERING) {
            _connectionState.value = SyncConnectionState.DISCONNECTED
        }
    }


    fun connectManual(
        name: String,
        host: String,
        port: Int = 8400,
        onStrategyResolved: (PairingStrategy, String) -> Unit = { _, _ -> }
    ) {
        val endpoint = parseManualEndpoint(host, port)
        if (endpoint == null) {
            _error.value = "Dirección o puerto inválido. Revisa la conexión manual."
            _connectionState.value = SyncConnectionState.ERROR
            return
        }
        _error.value = null
        // Discovery metadata is useful for choosing the UI flow, but does not
        // confer trust. Authentication is still enforced by preparePairing.
        val discovered = linkDiscovery.peers.value.values.firstOrNull {
            sameDiscoveredEndpoint(endpoint.host, endpoint.port, it.ip, it.port)
        }
        val peer = discovered?.copy(alias = name.ifBlank { discovered.alias }) ?: DiscoveredPeer(
            alias = name.ifBlank { "Michi Node" }, ip = endpoint.host, port = endpoint.port,
        )
        preparePairing(peer, onStrategyResolved)
    }


    fun selectPeer(peer: DiscoveredPeer) {
        if (_connectionState.value != SyncConnectionState.DISCOVERING) return


        stopDiscovery()
        currentClient = LinkClient(
            baseUrl = "http://${peer.ip}:${peer.port}",
            clientDeviceId = clientId,
        )


        viewModelScope.launch {
            val client = currentClient ?: return@launch
            val resolvedDeviceId = resolveServerDeviceId(client, peer)


            // Resolve pairing strategy from server info
            val serverInfo = client.getServerInfo().getOrNull()
            // Signed discovery is only identity. Home requires a separate,
            // verified Micro-issued membership session: never fall back to
            // legacy password or button pairing for an advertised Home profile.
            val authRefusal = org.michimusic.link.LinkAuthStrategyGate.refusal(serverInfo?.auth?.strategy)
            if (authRefusal != null) {
                _error.value = authRefusal
                _connectionState.value = SyncConnectionState.ERROR
                client.close()
                if (currentClient === client) currentClient = null
                return@launch
            }
            val strategy = serverInfo?.effectiveAuthStrategy ?: PairingStrategy.LEGACY
            _pairingStrategy.value = strategy


            val existingDevice = registry.getDevice(resolvedDeviceId)
            if (existingDevice != null && existingDevice.deviceToken.isNotEmpty()) {
                client.deviceToken = existingDevice.deviceToken
                if (client.getServerInfo().isSuccess) {
                    _connectedPeer.value = peer
                    _connectionState.value = SyncConnectionState.CONNECTED
                    return@launch
                }
            }
            
            _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
        }
    }


    private suspend fun resolveServerDeviceId(client: LinkClient, peer: DiscoveredPeer): String {
        if (peer.deviceId.isNotEmpty()) return peer.deviceId
        return runCatching {
            client.getServerInfoWithFallback().getOrNull()?.serverDeviceId
        }.getOrNull() ?: ""
    }


    private fun connectToPeerLegacy(peer: DiscoveredPeer) {
        _connectionState.value = SyncConnectionState.CONNECTING
        val baseUrl = "http://${peer.ip}:${peer.port}"
        val client = LinkClient(baseUrl = baseUrl, clientDeviceId = clientId)
        currentClient = client


        viewModelScope.launch {
            client.register(
                alias = android.os.Build.MODEL,
                deviceModel = android.os.Build.MODEL,
                clientDeviceId = clientId,
            ).onSuccess { response ->
                _connectedPeer.value = peer
                _connectionState.value = SyncConnectionState.CONNECTED
            }.onFailure { e ->
                _error.value = "Error al conectar: ${e.message}"
                _connectionState.value = SyncConnectionState.ERROR
                client.close()
            }
        }
    }



    private fun androidIdFallback(): String = try {
        "android_${android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID,
        )?.takeLast(6) ?: "000000"}"
    } catch (_: Exception) {
        "android_000000"
    }

    fun preparePairing(peer: DiscoveredPeer, onStrategyResolved: (PairingStrategy, String) -> Unit) {
        _error.value = null
        stopDiscovery()
        _connectionState.value = SyncConnectionState.CONNECTING
        pairingTargetIsMichiStream = isProvisionedMichiStream(peer.deviceType) ||
            peer.deviceType.equals("stream", ignoreCase = true)
        _connectedPeer.value = peer


        viewModelScope.launch {
            // Pairing signs every request, so it must wait for the real identity
            // instead of blocking the main thread on the Keystore read.
            val identity = identityAuthority.await()
            if (identity == null) {
                _connectionState.value = SyncConnectionState.ERROR
                _error.value = "La identidad del dispositivo no está disponible. Reintentá en un momento."
                return@launch
            }
            val client = LinkClient(
                baseUrl = "http://${peer.ip}:${peer.port}",
                clientDeviceId = identity.michiId,
            )
            currentClient = client
            val serverInfo = client.getServerInfo().getOrNull()
            val resolvedDeviceId = resolveServerDeviceId(client, peer)
            pairingTargetIsMichiStream = pairingTargetIsMichiStream ||
                isProvisionedMichiStream(serverInfo?.service.orEmpty())
            val authRefusal = org.michimusic.link.LinkAuthStrategyGate.refusal(serverInfo?.auth?.strategy)
            if (authRefusal != null) {
                _error.value = authRefusal
                _connectionState.value = SyncConnectionState.ERROR
                client.close()
                if (currentClient === client) currentClient = null
                return@launch
            }
            val strategy = when {
                serverInfo?.auth?.required == false -> PairingStrategy.ED25519_CHALLENGE
                serverInfo != null && serverInfo.auth?.strategy?.isNotEmpty() == true -> serverInfo.effectiveAuthStrategy
                peer.deviceType.lowercase() in listOf("receiver", "stream") -> {
                    // Preprovisioned or trust-network receivers without explicit auth requirements don't demand button press
                    if (!peer.authRequired && serverInfo?.auth?.required != true) PairingStrategy.ED25519_CHALLENGE
                    else PairingStrategy.RECEIVER_BUTTON
                }
                peer.authRequired -> PairingStrategy.SERVER_CODE
                else -> PairingStrategy.ED25519_CHALLENGE
            }
            val existingDevice = registry.getDevice(resolvedDeviceId)
            if (existingDevice != null && existingDevice.deviceToken.isNotEmpty()) {
                client.deviceToken = existingDevice.deviceToken
                if (client.getServerInfo().isSuccess) {
                    _connectionState.value = SyncConnectionState.CONNECTED
                    return@launch
                }
            }


            // Firmware-provisioned Michi Stream has no button. Reject an
            // incompatible server-advertised legacy strategy rather than
            // substituting auth methods or misleading the user.
            if (refusesPhysicalButtonForMichiStream(
                    peer.deviceType, serverInfo?.service.orEmpty(), strategy.name,
                )) {
                _error.value = STREAM_PROVISIONING_GUIDANCE
                _connectionState.value = SyncConnectionState.ERROR
                client.close()
                if (currentClient === client) currentClient = null
                return@launch
            }
            _pairingStrategy.value = strategy

            _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
            val serverName = serverInfo?.effectiveName ?: peer.alias.ifEmpty { "Michi Node" }
            onStrategyResolved(strategy, serverName)
        }
    }


    fun startPairing(peer: DiscoveredPeer? = _connectedPeer.value, username: String = "", password: String = "", pin: String = "") {
        confirmPairing(pin = pin, username = username, password = password, peer = peer)
    }


    fun confirmPairing(pin: String = "", username: String = "", password: String = "", peer: DiscoveredPeer? = _connectedPeer.value) {
        if (peer != null) _connectedPeer.value = peer
        val client = currentClient ?: return
        val strategy = _pairingStrategy.value
        if (pairingTargetIsMichiStream && strategy == PairingStrategy.RECEIVER_BUTTON) {
            _error.value = STREAM_PROVISIONING_GUIDANCE
            _connectionState.value = SyncConnectionState.ERROR
            return
        }
        _connectionState.value = SyncConnectionState.PAIRING

        when (strategy) {
            PairingStrategy.HOME_MEMBERSHIP -> {
                _error.value = org.michimusic.link.LinkAuthStrategyGate.refusal("HOME_MEMBERSHIP")
                _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                return
            }
            PairingStrategy.SERVER_CODE -> {
                if (pin.isBlank()) {
                    _error.value = "Se requiere el código PIN para este servidor"
                    _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                    return
                }
                startCodePairing(client, pin)
            }
            PairingStrategy.RECEIVER_BUTTON -> {
                if (pin.isBlank()) {
                    _error.value = "Este receptor requiere un PIN de confirmación"
                    _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                    return
                }
                startCanonicalChallengePairing(client, strategy, pin, peer)
            }
            PairingStrategy.ED25519_CHALLENGE -> {
                // Cryptographic challenge pairing (no PIN required)
                startCanonicalChallengePairing(client, strategy, pin = "", peer = peer)
            }
            PairingStrategy.PLAYER_PASSWORD, PairingStrategy.LEGACY -> {
                startLegacyPairing(client, username, password, peer)
            }
        }
    }


    private fun startLegacyPairing(client: LinkClient, username: String, password: String, peer: DiscoveredPeer?) {
        viewModelScope.launch {
            client.pairStartLegacy(
                alias = android.os.Build.MODEL,
                deviceModel = android.os.Build.MODEL,
                clientDeviceId = clientId,
            ).onSuccess { startResp ->
                pendingPairingId = startResp.pairingId
                _pairStartResponse.value = startResp
                _connectionState.value = SyncConnectionState.PAIRING


                client.pairConfirmLegacy(
                    pairingId = startResp.pairingId,
                    username = username,
                    password = password,
                    clientDeviceId = clientId,
                    alias = android.os.Build.MODEL,
                    deviceModel = android.os.Build.MODEL,
                ).onSuccess { confirmResp ->
                    val effectiveToken = confirmResp.deviceToken.ifEmpty { confirmResp.sessionToken }
                    if (effectiveToken.isBlank()) {
                        _error.value = "El servidor no otorgó un token válido"
                        _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                        return@launch
                    }
                    val serverInfo = client.getServerInfo().getOrNull()
                    val remoteSrvId = serverInfo?.effectiveServerId?.ifEmpty { confirmResp.serverDeviceId } ?: confirmResp.serverDeviceId
                    val assignedClientId = confirmResp.deviceId.ifEmpty { clientId }
                    val device = org.michimusic.link.PairedDevice(
                        deviceId = remoteSrvId,
                        deviceName = confirmResp.serverAlias.ifEmpty { serverInfo?.effectiveName ?: "Michi Server" },
                        serviceType = serverInfo?.service ?: "",
                        deviceToken = effectiveToken,
                        refreshToken = confirmResp.refreshToken,
                        permissions = confirmResp.permissions,
                        roles = serverInfo?.roles ?: emptyList(),
                        features = serverInfo?.effectiveFeatures ?: emptyList(),
                        featuresMap = serverInfo?.features ?: emptyMap(),
                        authStrategy = serverInfo?.effectiveAuthStrategy ?: PairingStrategy.LEGACY,
                        tokenRefreshSupported = client.tokenRefreshSupported ?: false,
                        pairedAt = System.currentTimeMillis(),
                        lastUrl = client.baseUrl,
                        serverId = remoteSrvId,
                        michiId = serverInfo?.michiId ?: "",
                        remoteServerId = remoteSrvId,
                        remoteMichiId = serverInfo?.michiId ?: "",
                        remotePublicKey = serverInfo?.publicKey ?: "",
                        identityScheme = serverInfo?.identityScheme ?: "legacy",
                        pairedClientDeviceId = assignedClientId,
                    )
                    registry.saveDevice(device)
                    schedulePeriodicSyncIfEnabled()
                    
                    client.deviceToken = effectiveToken
                    client.clientDeviceId = assignedClientId
                    client.pairedClientDeviceId = assignedClientId
                    _pairConfirmResponse.value = confirmResp
                    _connectedPeer.value = peer
                    _connectionState.value = SyncConnectionState.PAIRED
                }.onFailure { e ->
                    handlePairingFailure(Result.failure<Any>(e))
                }
            }.onFailure { e ->
                _error.value = "Error al iniciar emparejamiento: ${e.message}"
                _connectionState.value = SyncConnectionState.ERROR
            }
        }
    }


    private fun startCanonicalChallengePairing(
        client: LinkClient,
        strategy: PairingStrategy,
        pin: String,
        peer: DiscoveredPeer?
    ) {
        viewModelScope.launch {
            val identity = identityAuthority.await()
            if (identity == null) {
                _connectionState.value = SyncConnectionState.ERROR
                _error.value = "La identidad del dispositivo no está disponible. Reintentá en un momento."
                return@launch
            }
            val nonce = identity.generateNonce()
            val sig = identity.signChallenge(nonce)
            val request = org.michimusic.link.dto.PairStartRequestDto(
                deviceName = android.os.Build.MODEL,
                deviceType = "mobile",
                roles = listOf("remote_controller"),
                authStrategy = if (strategy == PairingStrategy.RECEIVER_BUTTON) "RECEIVER_BUTTON" else "ED25519_CHALLENGE",
                michiId = identity.michiId,
                publicKey = identity.publicKeyBase64Url,
                challengeNonce = nonce,
                challengeSignature = sig,
            )
            client.pairStart(request).onSuccess { startResp ->
                if (!identity.verifyServerIdentity(startResp.serverMichiId, startResp.serverPublicKey)) {
                    _error.value = "Identity mismatch: La clave pública del servidor no coincide con su Michi ID."
                    _connectionState.value = SyncConnectionState.ERROR
                    return@onSuccess
                }
                _connectionState.value = SyncConnectionState.PAIRING
                
                val confirmReq = org.michimusic.link.dto.PairConfirmRequestDto(
                    sessionId = startResp.sessionId,
                    pin = if (strategy == PairingStrategy.ED25519_CHALLENGE) null else pin,
                    michiId = identity.michiId,
                    publicKey = identity.publicKeyBase64Url,
                )
                client.pairConfirm(confirmReq).onSuccess { confirmResp ->
                    val effectiveToken = confirmResp.token
                    val serverInfo = client.getServerInfo().getOrNull()
                    val remoteSrvId = serverInfo?.effectiveServerId ?: confirmResp.serverId.ifEmpty { startResp.serverMichiId }
                    val assignedClientId = confirmResp.deviceId.ifEmpty { clientId }


                    val device = org.michimusic.link.PairedDevice(
                        deviceId = remoteSrvId,
                        deviceName = serverInfo?.effectiveName ?: peer?.alias.orEmpty().ifEmpty { "Michi Node" },
                        serviceType = serverInfo?.service ?: "",
                        deviceToken = effectiveToken,
                        refreshToken = confirmResp.refreshToken ?: "",
                        permissions = emptyList(),
                        roles = serverInfo?.roles ?: emptyList(),
                        features = serverInfo?.effectiveFeatures ?: emptyList(),
                        featuresMap = serverInfo?.features ?: emptyMap(),
                        authStrategy = serverInfo?.effectiveAuthStrategy ?: (if (strategy == PairingStrategy.RECEIVER_BUTTON) PairingStrategy.RECEIVER_BUTTON else PairingStrategy.ED25519_CHALLENGE),
                        tokenRefreshSupported = client.tokenRefreshSupported ?: false,
                        pairedAt = System.currentTimeMillis(),
                        lastUrl = client.baseUrl,
                        serverId = remoteSrvId,
                        michiId = startResp.serverMichiId,
                        publicKey = startResp.serverPublicKey,
                        identityScheme = serverInfo?.identityScheme ?: "ed25519-blake3-v1",
                        remoteServerId = remoteSrvId,
                        remoteMichiId = startResp.serverMichiId,
                        remotePublicKey = startResp.serverPublicKey,
                        pairedClientDeviceId = assignedClientId,
                    )
                    registry.saveDevice(device)
                    schedulePeriodicSyncIfEnabled()
                    
                    client.deviceToken = effectiveToken
                    client.clientDeviceId = assignedClientId
                    client.pairedClientDeviceId = assignedClientId
                    _connectedPeer.value = peer
                    _connectionState.value = SyncConnectionState.PAIRED
                }.onFailure { e ->
                    handlePairingFailure(Result.failure<Any>(e))
                }
            }.onFailure { e ->
                _error.value = "Error al iniciar emparejamiento canónico: ${e.message}"
                _connectionState.value = SyncConnectionState.ERROR
            }
        }
    }


    private fun startCodePairing(client: LinkClient, pin: String) {
        viewModelScope.launch {
            val identity = identityAuthority.await()
            if (identity == null) {
                _connectionState.value = SyncConnectionState.ERROR
                _error.value = "La identidad del dispositivo no está disponible. Reintentá en un momento."
                return@launch
            }
            val nonce = identity.generateNonce()
            val sig = identity.signChallenge(nonce)
            val request = org.michimusic.link.dto.PairStartRequestDto(
                deviceName = android.os.Build.MODEL,
                deviceType = "mobile",
                roles = listOf("remote_controller"),
                authStrategy = "SERVER_CODE",
                michiId = identity.michiId,
                publicKey = identity.publicKeyBase64Url,
                challengeNonce = nonce,
                challengeSignature = sig,
            )
            client.pairStart(request).onSuccess { startResp ->
                if (!identity.verifyServerIdentity(startResp.serverMichiId, startResp.serverPublicKey)) {
                    _error.value = "Identity mismatch: La clave pública del servidor no coincide con su Michi ID."
                    _connectionState.value = SyncConnectionState.ERROR
                    return@onSuccess
                }
                _pairStartResponse.value = org.michimusic.link.dto.LegacyPairStartResponseDto(
                    pairingId = startResp.sessionId,
                    serverDeviceId = startResp.serverMichiId
                )
                _connectionState.value = SyncConnectionState.PAIRING
                
                val confirmReq = org.michimusic.link.dto.PairConfirmRequestDto(
                    sessionId = startResp.sessionId,
                    pin = pin,
                    michiId = identity.michiId,
                    publicKey = identity.publicKeyBase64Url,
                )
                client.pairConfirm(confirmReq).onSuccess { confirmResp ->
                    val effectiveToken = confirmResp.token
                    if (effectiveToken.isBlank()) {
                        _error.value = "El código no otorgó un token válido"
                        _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                        return@launch
                    }
                    val serverInfo = client.getServerInfo().getOrNull()
                    val remoteSrvId = serverInfo?.effectiveServerId ?: confirmResp.serverId.ifEmpty { startResp.serverMichiId }
                    val assignedClientId = confirmResp.deviceId.ifEmpty { clientId }
                    
                    val device = PairedDevice(
                        deviceId = remoteSrvId,
                        deviceName = serverInfo?.effectiveName ?: "Michi Server",
                        serviceType = serverInfo?.service ?: "",
                        deviceToken = effectiveToken,
                        refreshToken = confirmResp.refreshToken ?: "",
                        permissions = emptyList(),
                        roles = serverInfo?.roles ?: emptyList(),
                        features = serverInfo?.effectiveFeatures ?: emptyList(),
                        featuresMap = serverInfo?.features ?: emptyMap(),
                        authStrategy = serverInfo?.effectiveAuthStrategy ?: PairingStrategy.SERVER_CODE,
                        tokenRefreshSupported = client.tokenRefreshSupported ?: false,
                        pairedAt = System.currentTimeMillis(),
                        lastUrl = client.baseUrl,
                        serverId = remoteSrvId,
                        michiId = startResp.serverMichiId,
                        publicKey = startResp.serverPublicKey,
                        identityScheme = serverInfo?.identityScheme ?: "ed25519-blake3-v1",
                        remoteServerId = remoteSrvId,
                        remoteMichiId = startResp.serverMichiId,
                        remotePublicKey = startResp.serverPublicKey,
                        pairedClientDeviceId = assignedClientId,
                    )
                    registry.saveDevice(device)
                    schedulePeriodicSyncIfEnabled()
                    
                    client.deviceToken = effectiveToken
                    client.clientDeviceId = assignedClientId
                    client.pairedClientDeviceId = assignedClientId
                    _connectionState.value = SyncConnectionState.PAIRED
                }.onFailure { handlePairingFailure(Result.failure<Any>(it)) }
            }.onFailure { e ->
                _error.value = "Error al iniciar emparejamiento por código: ${e.message}"
                _connectionState.value = SyncConnectionState.ERROR
            }
        }
    }


    private fun handlePairingFailure(result: Result<*>) {
        val e = result.exceptionOrNull()
        if (e is LinkException.InvalidCredentials) {
            _error.value = "Credenciales inválidas"
            _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
        } else {
            _error.value = "Error de emparejamiento: ${e?.message}"
            _connectionState.value = SyncConnectionState.ERROR
        }
    }


    fun connectToDevice(deviceId: String) {
        connectionManager.connect(deviceId)
    }


    fun disconnectDevice(deviceId: String) {
        connectionManager.disconnectDevice(deviceId)
        if (_connectedPeer.value?.deviceId == deviceId) {
            _connectedPeer.value = null
            _connectionState.value = SyncConnectionState.DISCONNECTED
        }
    }


    fun forgetDevice(deviceId: String) {
        registry.removeDevice(deviceId)
        schedulePeriodicSyncIfEnabled()
        connectionManager.disconnect(deviceId)
        
        // If we are currently disconnected from everything else, we can stop discovery or clear state
        if (registry.getAllDevices().isEmpty()) {
            disconnect()
        }
    }


    fun disconnect() {
        viewModelScope.launch { linkDiscovery.stop() }
        currentClient?.close()
        currentClient = null
        _connectionState.value = SyncConnectionState.DISCONNECTED
        _syncProgress.value = SyncProgress.Idle
    }


    fun syncPlannedLibrary(plan: org.michimusic.core.models.SyncPlan) {
        if (!plan.isExecutable || plan.totalSelectedTracks == 0) return
        val targetDeviceId = plan.endpointId


        val approvedRepo = approvedPlanRepository ?: org.michimusic.mobile.di.approvedSyncPlanRepository
        viewModelScope.launch {
            val manifestVer = if (plan.manifestVersion > 0) plan.manifestVersion else _wizardUiState.value.manifestVersion
            val manifestCheck = plan.manifestChecksum.ifEmpty { _wizardUiState.value.manifestChecksum }
            val saveResult = runCatching {
                approvedRepo?.savePlan(
                    plan = plan,
                    manifestVersion = manifestVer,
                    manifestChecksum = manifestCheck,
                )
            }


            if (saveResult.isFailure || (approvedRepo != null && saveResult.getOrNull() == null)) {
                _error.value = "Error al persistir el plan de sincronización. No se ha iniciado la transferencia."
                return@launch
            }


            val tracksToDownload = plan.items.filter {
                it.action == org.michimusic.core.models.SyncItemAction.DOWNLOAD ||
                it.action == org.michimusic.core.models.SyncItemAction.RESUME_PARTIAL ||
                it.action == org.michimusic.core.models.SyncItemAction.REPLACE_BETTER_QUALITY
            }.map { it.trackId }


            syncLibrary(
                targetDeviceId = targetDeviceId,
                selectedTrackIds = tracksToDownload,
                profile = plan.deliveryChoice.profile.name,
                scope = plan.selection.scope.name,
                planId = plan.planId,
                expectedBytes = plan.totalDownloadBytes,
            )
        }
    }


    fun syncLibrary(
        targetDeviceId: String? = null,
        selectedTrackIds: List<String> = emptyList(),
        profile: String = "ORIGINAL",
        scope: String = "FULL_LIBRARY",
        planId: String = "",
        expectedBytes: Long = 0L,
    ) {
        val currentState = uiState.value
        val pairConfirm = currentState.pairingConfirm
        val connectedPeer = currentState.connectedPeer


        // Resolve remote server deviceId strictly: targetDeviceId -> pairConfirm -> connectedPeer -> registry
        val remoteDeviceId = targetDeviceId
            ?: pairConfirm?.deviceId
            ?: connectedPeer?.deviceId?.ifEmpty { null }
            ?: registry.getAllDevices().firstOrNull()?.effectiveServerId
            ?: return


        val pairedDevice = registry.getDevice(remoteDeviceId)
        if (pairedDevice != null && pairedDevice.isRevoked) {
            _error.value = "Dispositivo remoto revocado"
            return
        }


        val baseUrl = currentClient?.baseUrl
            ?: pairedDevice?.lastUrl?.ifEmpty { null }
            ?: (if (connectedPeer != null) "http://${connectedPeer.ip}:${connectedPeer.port}" else return)


        // Cryptographic separation: local phone identity vs remote target vs paired client device ID.
        // Sync signs with the local identity, so it must already be resolved; the app
        // pre-resolves it at startup and this only rejects while the Keystore loads.
        val localMichiId = identityAuthority.peek()?.michiId ?: clientId
        if (localMichiId.isEmpty()) {
            _error.value = "La identidad del dispositivo no está disponible. Reintentá en un momento."
            return
        }
        val pairedClientDeviceId = pairedDevice?.effectiveClientDeviceId?.ifEmpty { null }
            ?: currentClient?.pairedClientDeviceId?.ifEmpty { null }
            ?: localMichiId


        _syncProgress.value = SyncProgress.Downloading(0, 0, remoteDeviceId)


        val inputData = SyncWorker.buildInputData(
            baseUrl = baseUrl,
            deviceId = remoteDeviceId,
            alias = android.os.Build.MODEL,
            clientDeviceId = pairedClientDeviceId,
            selectedTrackIds = selectedTrackIds.joinToString(","),
            profile = profile,
            scope = scope,
            planId = planId,
            expectedBytes = expectedBytes,
        )


        val safeDev = remoteDeviceId.replace(Regex("[^A-Za-z0-9_]"), "_")
        val safePlan = if (planId.isNotEmpty()) planId.replace(Regex("[^A-Za-z0-9_]"), "_") else ""
        val workRequestBuilder = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(inputData)
            .addTag("michi_sync")
            .addTag("michi_sync_$safeDev")


        if (safePlan.isNotEmpty()) {
            workRequestBuilder.addTag("michi_sync_plan_$safePlan")
        }


        val workRequest = workRequestBuilder
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()


        val workName = if (safePlan.isNotEmpty()) "michi_sync_plan_$safePlan" else "michi_sync_$safeDev"
        WorkManager.getInstance(context)
            .enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, workRequest)


        if (planId.isNotEmpty()) {
            _planSyncProgress.value = _planSyncProgress.value + (planId to SyncProgress.Downloading(0, 0, remoteDeviceId))
        }


        viewModelScope.launch {
            WorkManager.getInstance(context)
                .getWorkInfoByIdFlow(workRequest.id)
                .collect { info ->
                    if (info == null) return@collect
                    val progress = info.progress
                    val total = progress.getInt(SyncWorker.PROGRESS_TOTAL, 0)
                    val current = progress.getInt(SyncWorker.PROGRESS_CURRENT, 0)
                    val currentProg = if (info.state.isFinished) {
                        if (info.state == WorkInfo.State.SUCCEEDED) {
                            val output = info.outputData
                            val downloaded = output.getInt(SyncWorker.RESULT_DOWNLOADED, current)
                            val errors = output.getInt(SyncWorker.RESULT_ERROR, 0)
                            SyncProgress.Complete(tracks = total, downloaded = downloaded, errors = errors)
                        } else if (info.state == WorkInfo.State.FAILED) {
                            val output = info.outputData
                            val errors = output.getInt(SyncWorker.RESULT_ERROR, 1)
                            SyncProgress.Error("Sincronización fallida ($errors error(es))")
                        } else {
                            SyncProgress.Error("Sincronización cancelada")
                        }
                    } else {
                        SyncProgress.Downloading(current, total, remoteDeviceId)
                    }


                    _deviceSyncProgress.value = _deviceSyncProgress.value + (remoteDeviceId to currentProg)
                    if (planId.isNotEmpty()) {
                        _planSyncProgress.value = _planSyncProgress.value + (planId to currentProg)
                    }
                    _syncProgress.value = currentProg
                }
        }
    }


    fun retryPlan(planId: String) {
        val approvedRepo = approvedPlanRepository ?: org.michimusic.mobile.di.approvedSyncPlanRepository
        if (approvedRepo == null) return


        viewModelScope.launch {
            val approvedPlan = approvedRepo.getPlan(planId) ?: return@launch


            // Reintentos manuales NO pueden revivir planes terminales FAILED ni sobrescribir
            // el CAS. Solo RETRY_PENDING (fallo clasificado recuperable por SyncWorker)
            // o QUEUED pueden encolarse nuevamente sin una revisión de autorización.
            val retryable = setOf(
                org.michimusic.core.models.TransferLifecycleState.RETRY_PENDING.name,
                org.michimusic.core.models.TransferLifecycleState.QUEUED.name,
            )
            if (approvedPlan.executionState !in retryable) {
                _error.value = "El plan $planId no admite reintento directo; revisa y aprueba un plan nuevo."
                return@launch
            }
            val decisions = try {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString<List<org.michimusic.core.models.SyncItemDecision>>(approvedPlan.itemsJson)
            } catch (_: Exception) {
                _error.value = "No se puede reintentar $planId: las decisiones aprobadas son inválidas."
                return@launch
            }
            val tracksToDownload = decisions.filter {
                it.action == org.michimusic.core.models.SyncItemAction.DOWNLOAD ||
                it.action == org.michimusic.core.models.SyncItemAction.RESUME_PARTIAL ||
                it.action == org.michimusic.core.models.SyncItemAction.REPLACE_BETTER_QUALITY
            }.map { it.trackId }


            syncLibrary(
                targetDeviceId = approvedPlan.endpointId,
                selectedTrackIds = tracksToDownload,
                profile = "ORIGINAL",
                scope = approvedPlan.scope,
                planId = approvedPlan.planId,
                expectedBytes = approvedPlan.totalDownloadBytes,
            )
        }
    }


    fun loadWizardData(targetDeviceId: String) {
        _wizardUiState.value = WizardUiState(isLoading = true, deviceId = targetDeviceId)
        viewModelScope.launch {
            val identity = identityAuthority.await()
            if (identity == null) {
                _wizardUiState.value = WizardUiState(
                    isLoading = false,
                    deviceId = targetDeviceId,
                    error = "La identidad del dispositivo no está disponible. Reintentá en un momento.",
                )
                return@launch
            }
            try {
                val filesDir = context.filesDir
                val isWritable = filesDir != null && filesDir.exists() && filesDir.canWrite()
                val statFs = if (isWritable) {
                    try { android.os.StatFs(filesDir.absolutePath) } catch (_: Exception) { null }
                } else null


                val storageStatus = when {
                    !isWritable -> org.michimusic.core.models.StoragePreflightStatus.NOT_WRITABLE
                    statFs == null -> org.michimusic.core.models.StoragePreflightStatus.UNKNOWN
                    else -> org.michimusic.core.models.StoragePreflightStatus.AVAILABLE
                }


                val availableBytes = statFs?.availableBytes ?: 0L
                val totalBytes = statFs?.totalBytes ?: 0L


                val syncedMusicDir = java.io.File(context.filesDir, "synced_music")
                val dirBytes = if (syncedMusicDir.exists()) {
                    syncedMusicDir.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.sumOf { it.length() }
                } else 0L
                val dbBytes = trackRepository.getDownloadedBytes()
                val currentLocalMusicBytes = maxOf(dirBytes, dbBytes)


                val localTrackEvidence = trackRepository.getDownloadedTrackEvidence(targetDeviceId)
                val effectiveCheckpointRepo = checkpointRepository ?: org.michimusic.mobile.di.transferCheckpointRepository
                val checkpoints = effectiveCheckpointRepo?.getCheckpointsForDevice(targetDeviceId) ?: emptyList()
                val partials = checkpoints.filter { it.receivedBytes > 0 && it.transferState != org.michimusic.core.models.TransferStatus.COMPLETED }
                    .associate { it.trackId to it.receivedBytes }


                val pairedDevice = registry.getDevice(targetDeviceId)
                val client = connectionManager.getClient(targetDeviceId)
                    ?: if (pairedDevice != null && pairedDevice.lastUrl.isNotEmpty() && pairedDevice.deviceToken.isNotEmpty()) {
                        LinkClient(
                            baseUrl = pairedDevice.lastUrl,
                            sessionToken = pairedDevice.deviceToken,
                            deviceToken = pairedDevice.deviceToken,
                            clientDeviceId = pairedDevice.pairedClientDeviceId.ifEmpty { identity.michiId },
                            pairedClientDeviceId = pairedDevice.pairedClientDeviceId,
                        )
                    } else null


                if (client == null) {
                    _wizardUiState.value = WizardUiState(
                        isLoading = false,
                        error = "Dispositivo no conectado ni registrado",
                        deviceId = targetDeviceId,
                        availableStorageBytes = availableBytes,
                        totalStorageBytes = totalBytes,
                        currentLocalMusicBytes = currentLocalMusicBytes,
                        storageStatus = storageStatus,
                    )
                    return@launch
                }


                val serverInfoRes = client.getServerInfo()
                val serverInfo = serverInfoRes.getOrNull()
                val serverFeatures = serverInfo?.effectiveFeatures?.toSet() ?: pairedDevice?.features?.toSet() ?: emptySet()
                val serverRepresentations = serverInfo?.audio?.codecs ?: emptyList()


                val manifestRes = client.fetchSyncManifest(targetDeviceId)
                if (manifestRes.isFailure) {
                    _wizardUiState.value = WizardUiState(
                        isLoading = false,
                        error = "Error al obtener catálogo: ${manifestRes.exceptionOrNull()?.message}",
                        deviceId = targetDeviceId,
                        deviceName = pairedDevice?.deviceName ?: "Micro Server",
                        serverCapabilities = serverFeatures,
                        serverRepresentations = serverRepresentations,
                        availableStorageBytes = availableBytes,
                        totalStorageBytes = totalBytes,
                        currentLocalMusicBytes = currentLocalMusicBytes,
                        storageStatus = storageStatus,
                    )
                    return@launch
                }


                val manifestDto = manifestRes.getOrThrow()
                val candidateTracks = manifestDto.effectiveTracks.map { dto ->
                    org.michimusic.core.models.ManifestTrack(
                        trackId = dto.trackId,
                        title = dto.title,
                        artist = dto.artist,
                        album = dto.album,
                        size = dto.size,
                        format = dto.format,
                        duration = dto.duration,
                        year = dto.year,
                        genre = dto.genre,
                        coverId = dto.coverId,
                        checksum = dto.checksum ?: "",
                        downloadPath = dto.downloadPath,
                    )
                }
                val playlists = manifestDto.playlists.map { it.toDomainPlaylist() }


                _wizardUiState.value = WizardUiState(
                    isLoading = false,
                    deviceId = targetDeviceId,
                    deviceName = pairedDevice?.deviceName ?: serverInfo?.effectiveName ?: "Micro Server",
                    candidateTracks = candidateTracks,
                    playlists = playlists,
                    serverCapabilities = serverFeatures,
                    serverRepresentations = serverRepresentations,
                    availableStorageBytes = availableBytes,
                    totalStorageBytes = totalBytes,
                    currentLocalMusicBytes = currentLocalMusicBytes,
                    localTrackEvidence = localTrackEvidence,
                    existingPartials = partials,
                    manifestVersion = manifestDto.version,
                    manifestChecksum = manifestDto.manifestId.ifEmpty { manifestDto.createdAt },
                    storageStatus = storageStatus,
                )
            } catch (e: Exception) {
                _wizardUiState.value = WizardUiState(
                    isLoading = false,
                    error = e.message ?: "Error desconocido cargando asistente",
                    deviceId = targetDeviceId,
                )
            }
        }
    }


    fun pauseAirCatTransfer(transferId: String) {
        airCatClient?.pauseTransfer(transferId)
    }


    fun resumeAirCatTransfer(transferId: String) {
        airCatClient?.resumeTransfer(transferId)
    }


    fun cancelAirCatTransfer(transferId: String) {
        airCatClient?.cancelTransfer(transferId)
    }

    fun clearAirCatProgress() {
        airCatClient?.clearProgress()
    }

    fun dismissAirCatProgress(transferId: String) {
        airCatClient?.dismissProgress(transferId)
    }


    fun recoverIncompleteAirCatTransfers(targetDeviceId: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        airCatOperations.recover(targetDeviceId, viewModelScope, currentClient, onResult)
    }

    fun startAirCatTransfer(targetDeviceId: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        airCatOperations.startTransfer(targetDeviceId, viewModelScope, currentClient, onResult)
    }

    /**
     * A71: the experience screen talks to the same coordinator and the same
     * engine that already enforce Home, the lease and the receipts. It borrows
     * no authority of its own.
     */
    private val retainedAirCatExperienceEngine: AirCatExperienceEngine by lazy {
        AirCatOperationEngine(airCatOperations, airCatClient) { currentClient }
    }

    internal fun airCatExperienceEngine(): AirCatExperienceEngine =
        retainedAirCatExperienceEngine

    /** A71-S9.6: do not throw away the operation identity when the overlay unmounts. */
    private val airCatExperienceSources = MutableStateFlow(
        emptyList<org.michimusic.mobile.devices.aircat.experience.AirCatSourceUi>()
    )
    private val retainedAirCatExperienceController by lazy {
        org.michimusic.mobile.devices.aircat.experience.AirCatExperienceController(
            scope = viewModelScope,
            engine = retainedAirCatExperienceEngine,
            operationScope = viewModelScope,
            sources = { airCatExperienceSources.value },
            currentClient = { currentClient },
            freeBytes = {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    android.os.StatFs(context.filesDir.absolutePath).availableBytes.also {
                        require(it >= 0L) { "No se pudo comprobar el almacenamiento" }
                    }
                }
            },
            checkpointEvidence = { sourceId, transferId ->
                airCatFileEvidence(sourceId, transferId)
            },
        )
    }

    internal fun airCatExperienceController() = retainedAirCatExperienceController

    internal fun updateAirCatExperienceSources(
        sources: List<org.michimusic.mobile.devices.aircat.experience.AirCatSourceUi>,
    ) {
        airCatExperienceSources.value = sources
        retainedAirCatExperienceController.dispatch(
            org.michimusic.mobile.devices.aircat.experience.AirCatIntent.RefreshSources
        )
    }

    /** Bounded durable reads; neither operation requests a new grant or scans LAN. */
    internal suspend fun airCatFileEvidence(
        sourceId: String, transferId: String,
    ): List<org.michimusic.mobile.devices.aircat.experience.AirCatFileEvidenceUi> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // A null repository must not look like an empty receipt. Prefer the
            // effective Koin binding and fail loudly when none is available.
            val repository = checkpointRepository ?: org.michimusic.mobile.di.transferCheckpointRepository
                ?: error("Checkpoint repository unavailable")
            val rows = repository.getCheckpointsForDevice(sourceId)
            org.michimusic.mobile.devices.aircat.experience.AirCatCheckpointTruth
                .fileEvidence(sourceId, transferId, rows)
        }

    internal suspend fun airCatRecoverableSources(
        sourceIds: Set<String>,
    ): List<org.michimusic.mobile.devices.aircat.experience.AirCatRecoveryUi> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // A missing repository is an unavailable store, not "no checkpoints".
            val repository = checkpointRepository ?: org.michimusic.mobile.di.transferCheckpointRepository
                ?: error("Checkpoint repository unavailable")
            val candidates = mutableListOf<org.michimusic.mobile.devices.aircat.experience.AirCatRecoveryUi>()
            for (id in sourceIds.filter { it.isNotBlank() }.take(64)) {
                val rows = repository.getCheckpointsForDevice(id)
                candidates += org.michimusic.mobile.devices.aircat.experience.AirCatCheckpointTruth
                    .recoveries(id, rows)
            }
            candidates.sortedByDescending { it.latestCheckpointAt }.take(40)
        }

    /** Outlives an overlay; not an Android-process-death execution guarantee. */
    internal fun airCatExperienceOperationScope(): kotlinx.coroutines.CoroutineScope = viewModelScope



    fun pairWithQr(qrData: String, pin: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        // Validating a pairing link verifies the server signature, so a missing
        // identity must fail honestly instead of signing with a placeholder.
        val identity = identityAuthority.peek()
        if (identity == null) {
            onResult(false, "La identidad del dispositivo todavía se está cargando. Reintentá en un momento.")
            return
        }
        val parser = org.michimusic.link.identity.QrPairingParser(identity)
        val result = parser.parseAndValidate(qrData)
        if (result.isFailure) {
            onResult(false, result.exceptionOrNull()?.message ?: "El código QR no es válido")
            return
        }


        val canonicalQr = result.getOrThrow()


        viewModelScope.launch {
            try {
                val url = canonicalQr.endpoint
                val client = LinkClient(
                    baseUrl = url,
                    clientDeviceId = identity.michiId
                )
                
                val req = org.michimusic.link.dto.PairConfirmRequestDto(
                    sessionId = canonicalQr.sessionId,
                    pin = pin,
                    michiId = identity.michiId,
                    publicKey = identity.publicKeyBase64Url
                )
                
                client.pairConfirm(req).onSuccess { confirmResp ->
                    val serverInfo = client.getServerInfoWithFallback().getOrNull()
                    val remoteSrvId = serverInfo?.effectiveServerId ?: confirmResp.serverId.ifEmpty { canonicalQr.serverMichiId }
                    val assignedClientId = confirmResp.deviceId.ifEmpty { clientId }


                    val device = org.michimusic.link.PairedDevice(
                        deviceId = remoteSrvId,
                        deviceName = serverInfo?.effectiveName ?: "Servidor Michi",
                        serviceType = serverInfo?.service ?: "",
                        deviceToken = confirmResp.token,
                        refreshToken = confirmResp.refreshToken ?: "",
                        permissions = emptyList(),
                        roles = serverInfo?.roles ?: emptyList(),
                        features = serverInfo?.effectiveFeatures ?: emptyList(),
                        featuresMap = serverInfo?.features ?: emptyMap(),
                        authStrategy = serverInfo?.effectiveAuthStrategy ?: org.michimusic.link.dto.PairingStrategy.SERVER_CODE,
                        tokenRefreshSupported = client.tokenRefreshSupported ?: false,
                        pairedAt = System.currentTimeMillis(),
                        lastUrl = url,
                        serverId = remoteSrvId,
                        michiId = canonicalQr.serverMichiId,
                        publicKey = canonicalQr.serverPublicKey,
                        identityScheme = serverInfo?.identityScheme ?: "ed25519-blake3-v1",
                        remoteServerId = remoteSrvId,
                        remoteMichiId = canonicalQr.serverMichiId,
                        remotePublicKey = canonicalQr.serverPublicKey,
                        pairedClientDeviceId = assignedClientId,
                    )
                    registry.saveDevice(device)
                    schedulePeriodicSyncIfEnabled()
                    client.deviceToken = confirmResp.token
                    client.clientDeviceId = assignedClientId
                    client.pairedClientDeviceId = assignedClientId
                    _connectionState.value = SyncConnectionState.PAIRED
                    onResult(true, "Dispositivo vinculado correctamente")
                }.onFailure { err ->
                    val msg = when {
                        err.message?.contains("404") == true -> "Código QR expirado o no encontrado"
                        err.message?.contains("401") == true -> "Permiso denegado por el servidor"
                        err.message?.contains("Connect") == true -> "No se pudo conectar con el servidor"
                        else -> "Error de vinculación: ${err.message ?: "Intenta de nuevo"}"
                    }
                    onResult(false, msg)
                }
            } catch (e: Exception) {
                onResult(false, "Error interno: ${e.message}")
            }
        }
    }


    fun clearError() { _error.value = null }


    /**
     * Applies the automatic-sync preference. The scheduling itself lives in
     * [AutoSyncScheduler] so the settings switch and this view model cannot drift.
     */
    fun schedulePeriodicSyncIfEnabled() {
        val scheduler = autoSyncScheduler ?: return
        // App-owned scope: leaving the screen must not cancel the scheduling.
        scheduler.requestRefresh()
    }


    fun cancelSync(deviceId: String? = null, planId: String? = null) {
        if (!planId.isNullOrEmpty()) {
            val safePlan = planId.replace(Regex("[^A-Za-z0-9_]"), "_")
            WorkManager.getInstance(context).cancelUniqueWork("michi_sync_plan_$safePlan")
            WorkManager.getInstance(context).cancelAllWorkByTag("michi_sync_plan_$safePlan")
            _planSyncProgress.value = _planSyncProgress.value - planId
        }
        if (!deviceId.isNullOrEmpty()) {
            val safeDev = deviceId.replace(Regex("[^A-Za-z0-9_]"), "_")
            val workName = "michi_sync_$safeDev"
            WorkManager.getInstance(context).cancelUniqueWork(workName)
            WorkManager.getInstance(context).cancelAllWorkByTag("michi_sync_$safeDev")
        } else if (planId.isNullOrEmpty()) {
            WorkManager.getInstance(context).cancelAllWorkByTag("michi_sync")
        }
        val currentProg = _syncProgress.value
        if (currentProg is SyncProgress.Downloading) {
            val cancellingProg = SyncProgress.Cancelling(
                completed = currentProg.completed,
                total = currentProg.total,
                deviceId = currentProg.deviceId,
            )
            _syncProgress.value = cancellingProg
            if (!deviceId.isNullOrEmpty()) {
                _deviceSyncProgress.value = _deviceSyncProgress.value + (deviceId to cancellingProg)
            }
        } else {
            _syncProgress.value = SyncProgress.Idle
            if (!deviceId.isNullOrEmpty()) {
                _deviceSyncProgress.value = _deviceSyncProgress.value - deviceId
            } else {
                _deviceSyncProgress.value = emptyMap()
            }
        }
    }


    override fun onCleared() {
        presenceSession.set(false)
        clientPresence.endSession()
        linkDiscovery.setClientPresenceProvider(null)
        discoveryCoordinator.close()
        super.onCleared()
        currentClient?.close()
    }
}


sealed class SyncProgress {
    data object Idle : SyncProgress()
    data class Downloading(val completed: Int, val total: Int, val deviceId: String = "") : SyncProgress()
    data class Cancelling(val completed: Int, val total: Int, val deviceId: String = "") : SyncProgress()
    data class Complete(
        val tracks: Int,
        val downloaded: Int,
        val errors: Int = 0,
    ) : SyncProgress()
    data class Error(val message: String) : SyncProgress()
}
