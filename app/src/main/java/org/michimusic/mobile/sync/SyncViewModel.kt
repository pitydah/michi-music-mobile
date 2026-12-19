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
import org.michimusic.link.identity.MichiIdentity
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
import org.michimusic.mobile.diagnostics.PairingDiagnostics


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
    /** Testable transport seam; production always uses the pinned real client. */
    private val pairingClientFactory: (baseUrl: String, clientDeviceId: String) -> LinkClient =
        { baseUrl, clientDeviceId -> LinkClient(baseUrl, clientDeviceId) },
    // A68-08: releasing the multicast socket must survive this ViewModel's death,
    // so the coordinator tears down on its own scope. Production uses IO; a test
    // that drives discovery deterministically passes its own scheduler.
    private val discoveryTeardownContext: kotlin.coroutines.CoroutineContext =
        kotlinx.coroutines.Dispatchers.IO,
    /** Test seam: headless fixtures do not own a WorkManager lifecycle. */
    private val restoreSyncStateOnInit: Boolean = true,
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

    /** M71-02 test seam: exercise the Home routing without a live authority. */
    internal var homePairingRouteOverride:
        (suspend (serverMichiId: String, homeId: String) ->
            org.michimusic.mobile.devices.home.HomePairingRoute)? = null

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
    private val _pairingFlow = MutableStateFlow(PairingFlowState())
    val pairingFlow: StateFlow<PairingFlowState> = _pairingFlow.asStateFlow()
    @Volatile private var pairingPreparation: PairingPreparation? = null
    @Volatile private var pairingRequestJob: kotlinx.coroutines.Job? = null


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
                    val anchorRead = canonical?.let {
                        runCatching { airCatHomeTrust?.anchorForSource(it) }
                    }
                    val anchorReadFailed = anchorRead?.isFailure == true
                    val anchor = anchorRead?.getOrNull()
                    // Legacy pairing without Home/AirCat keeps its existing
                    // surface; the enrollment projection is not a new badge.
                    if (anchor == null && !device.accessState.homeAuthorized &&
                        !org.michimusic.core.devices.AirCatCapabilityPolicy.hasFeature(device.features)
                    ) return@mapNotNull null
                    val pendingRead = anchor?.let {
                        try {
                            homeMembershipStore.readPendingState(it.homeId)
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            org.michimusic.mobile.devices.home.PendingRead.StorageUnavailable
                        }
                    }
                    val membershipRead = anchor?.let {
                        try {
                            homeMembershipStore.readMembershipState(it.homeId)
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            org.michimusic.mobile.devices.home.MembershipRead.StorageUnavailable
                        }
                    }
                    val lastOutcome = anchor?.let {
                        runCatching { homeMembershipStore.loadLastOutcome(it.homeId) }.getOrNull()
                    }
                    // C06/KR-05: corrupt or unreadable durable state is a trust
                    // failure, never an absence that invites a new enrollment.
                    val storageFailure =
                        anchorReadFailed ||
                            pendingRead is org.michimusic.mobile.devices.home.PendingRead.Corrupt ||
                            pendingRead is org.michimusic.mobile.devices.home.PendingRead.StorageUnavailable ||
                            membershipRead is org.michimusic.mobile.devices.home.MembershipRead.Corrupt ||
                            membershipRead is org.michimusic.mobile.devices.home.MembershipRead.StorageUnavailable
                    val phase = projectHomeEnrollment(
                        revoked = device.isRevoked,
                        trustFailure = storageFailure,
                        tlsReady = device.serverTlsReady,
                        hasVerifiedIdentity = canonical != null,
                        hasAnchor = anchor != null,
                        hasPendingRequest =
                            pendingRead is org.michimusic.mobile.devices.home.PendingRead.Found,
                        hasMembership =
                            membershipRead is org.michimusic.mobile.devices.home.MembershipRead.Found,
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

    private data class WizardTransport(
        val client: LinkClient,
        val lease: org.michimusic.mobile.devices.home.HomeSessionLease? = null,
        val anchor: org.michimusic.mobile.devices.aircat.AirCatHomeAnchor? = null,
        val managedByConnectionManager: Boolean = false,
    )

    private fun homeAnchorForDevice(deviceId: String, device: PairedDevice?): org.michimusic.mobile.devices.aircat.AirCatHomeAnchor? {
        val sourceMichiId = device?.effectiveMichiId?.takeIf { it.isNotBlank() }
            ?: deviceId.takeIf { it.length == 43 }
        return sourceMichiId?.let { airCatHomeTrust?.anchorForSource(it) }
    }

    /** R4-IB-03: the sync wizard borrows the one verified Home lease instead of
     * constructing a parallel ConnectionManager client for a Home endpoint. */
    private suspend fun resolveWizardTransport(
        targetDeviceId: String,
        identity: MichiIdentity,
        pairedDevice: PairedDevice?,
    ): WizardTransport? {
        val anchor = homeAnchorForDevice(targetDeviceId, pairedDevice)
        if (anchor != null) {
            val authority = homeSessionAuthority ?: return null
            val lease = authority.ensureAuthenticated(anchor).getOrNull() ?: return null
            val current = authority.currentLease(System.nanoTime() / 1_000_000L) ?: return null
            if (current.client !== lease.client || current.generation != lease.generation ||
                !lease.matches(anchor) ||
                !lease.client.baseUrl.trimEnd('/').equals(anchor.pinnedBaseUrl.trimEnd('/'), ignoreCase = true)) {
                return null
            }
            return WizardTransport(lease.client, lease, anchor)
        }
        val managed = connectionManager.getClient(targetDeviceId)
        if (managed != null) return WizardTransport(managed, managedByConnectionManager = true)
        val device = pairedDevice ?: return null
        if (device.isRevoked || device.lastUrl.isEmpty() || device.deviceToken.isEmpty()) return null
        return WizardTransport(LinkClient(
            baseUrl = device.lastUrl,
            sessionToken = device.deviceToken,
            deviceToken = device.deviceToken,
            clientDeviceId = device.pairedClientDeviceId.ifEmpty { identity.michiId },
            pairedClientDeviceId = device.pairedClientDeviceId,
        ))
    }

    private fun wizardTransportCurrent(targetDeviceId: String, transport: WizardTransport): Boolean {
        val anchor = transport.anchor
        if (anchor != null) {
            val current = homeSessionAuthority?.currentLease(System.nanoTime() / 1_000_000L) ?: return false
            val lease = transport.lease ?: return false
            return current.client === transport.client && current.generation == lease.generation &&
                current.matches(anchor)
        }
        if (transport.managedByConnectionManager) {
            return connectionManager.getClient(targetDeviceId) === transport.client
        }
        val device = registry.getDevice(targetDeviceId) ?: return false
        return !device.isRevoked &&
            device.lastUrl.trimEnd('/') == transport.client.baseUrl.trimEnd('/') &&
            device.deviceToken == transport.client.deviceToken &&
            device.pairedClientDeviceId == transport.client.pairedClientDeviceId
    }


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
        if (restoreSyncStateOnInit) viewModelScope.launch {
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
        installClient(LinkClient(
            baseUrl = "http://${peer.ip}:${peer.port}",
            clientDeviceId = clientId,
        ))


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
        installClient(client)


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

    fun preparePairing(
        peer: DiscoveredPeer,
        onStrategyResolved: (PairingStrategy, String) -> Unit,
    ) = preparePairingDetailed(peer) { preparation ->
        onStrategyResolved(preparation.strategy, preparation.serverName)
    }

    /**
     * MIM07/M1: verify the public identity and classify the only viable flow
     * before any surface opens a PIN dialog. R1.7.3.2 exposes a public
     * `POST /api/v1/pair/start`; Home remains preferred, and a compatible
     * SERVER_CODE Micro Server is offered an explicit PIN choice. Preparation
     * never starts that session by itself.
     */
    fun preparePairingDetailed(
        peer: DiscoveredPeer,
        onPreparation: (PairingPreparation) -> Unit,
    ) {
        _error.value = null
        stopDiscovery()
        val epoch = pairingEpoch.incrementAndGet()
        _connectionState.value = SyncConnectionState.CONNECTING
        pairingTargetIsMichiStream = isProvisionedMichiStream(peer.deviceType) ||
            peer.deviceType.equals("stream", ignoreCase = true)
        _connectedPeer.value = peer
        _pairingFlow.value = PairingFlowState(
            phase = PairingFlowPhase.VERIFYING_IDENTITY,
            serverName = peer.alias,
            message = "Verificando identidad del servidor…",
        )
        pairingRequestJob?.cancel()
        pairingRequestJob = viewModelScope.launch {
            val identity = identityAuthority.await()
            if (identity == null) {
                finishPairingPreparation(epoch,
                    PairingPreparation(
                        PairingStrategy.LEGACY, peer.alias.ifBlank { "Michi Node" },
                        PairingNextAction.BLOCKED_IDENTITY,
                        message = "La identidad del dispositivo no está disponible. Reintentá en un momento.",
                    ),
                    onPreparation,
                )
                return@launch
            }
            val scheme = if (peer.transport.equals("https", true)) "https" else "http"
            val client = LinkClient(
                baseUrl = "$scheme://${formatPairingHost(peer.ip)}:${peer.port}",
                clientDeviceId = identity.michiId,
            )
            installClient(client)
            val infoResult = client.getServerInfo()
            val serverInfo = infoResult.getOrNull()
            if (serverInfo == null) {
                client.close()
                if (currentClient === client) currentClient = null
                val cause = infoResult.exceptionOrNull()
                val tlsProblem = cause is javax.net.ssl.SSLException ||
                    cause?.cause is javax.net.ssl.SSLException ||
                    cause?.message.orEmpty().contains("certificate", ignoreCase = true) ||
                    cause?.message.orEmpty().contains("SSL", ignoreCase = true)
                finishPairingPreparation(epoch,
                    PairingPreparation(
                        PairingStrategy.LEGACY, peer.alias.ifBlank { "Michi Node" },
                        if (tlsProblem) {
                            PairingNextAction.BLOCKED_TLS_UNTRUSTED
                        } else {
                            PairingNextAction.ERROR
                        },
                        message = if (tlsProblem) {
                            "El certificado HTTPS de este servidor no es confiable para esta instalación. " +
                                "En debug de laboratorio compilá con -PmichiLabCa; no se desactiva la validación TLS."
                        } else {
                            "No se pudo leer la identidad pública del servidor."
                        },
                    ),
                    onPreparation,
                )
                return@launch
            }
            pairingTargetIsMichiStream = pairingTargetIsMichiStream ||
                isProvisionedMichiStream(serverInfo.service)

            val remoteMichiId = serverInfo.michiId.orEmpty()
            val remotePublicKey = serverInfo.publicKey.orEmpty()
            if (remoteMichiId.isNotEmpty() && remotePublicKey.isNotEmpty() &&
                !identity.verifyServerIdentity(remoteMichiId, remotePublicKey)
            ) {
                client.close()
                finishPairingPreparation(epoch,
                    PairingPreparation(
                        PairingStrategy.LEGACY, serverInfo.effectiveName,
                        PairingNextAction.BLOCKED_IDENTITY,
                        serverMichiId = remoteMichiId,
                        message = "La clave pública del servidor no coincide con su Michi ID.",
                    ),
                    onPreparation,
                )
                return@launch
            }
            val features = serverInfo.verifiedFeatures.orEmpty()
            if ("endpoint_identity_proof_v1" in features) {
                val proof = client.requestEndpointIdentityProof(
                    expectedMichiId = remoteMichiId,
                    expectedPublicKey = remotePublicKey,
                    expectedServerBootId = serverInfo.serverBootId,
                )
                if (proof.isFailure) {
                    client.close()
                    finishPairingPreparation(epoch,
                        PairingPreparation(
                            PairingStrategy.LEGACY, serverInfo.effectiveName,
                            PairingNextAction.BLOCKED_IDENTITY,
                            serverMichiId = remoteMichiId,
                            tlsReady = serverInfo.tlsReady,
                            message = "El servidor no demostró posesión de su clave en este endpoint.",
                        ),
                        onPreparation,
                    )
                    return@launch
                }
            }

            val homeCapable = serverInfo.michiHomeId.isNotBlank() ||
                "home_tls_spki_pinned" in features ||
                serverInfo.effectiveAuthStrategy == PairingStrategy.HOME_MEMBERSHIP
            if (homeCapable) {
                val prep = if (serverInfo.tlsReady == false) {
                    PairingPreparation(
                        PairingStrategy.HOME_MEMBERSHIP, serverInfo.effectiveName,
                        PairingNextAction.BLOCKED_TLS_NOT_CONFIGURED,
                        serverMichiId = remoteMichiId,
                        homeId = serverInfo.michiHomeId,
                        tlsReady = false,
                        message = "Este Home no tiene TLS configurado; Home/AirCat no están disponibles.",
                    )
                } else {
                    val route = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        homePairingRouteOverride?.invoke(remoteMichiId, serverInfo.michiHomeId)
                            ?: resolveHomePairingRoute(remoteMichiId, serverInfo.michiHomeId)
                    }
                    if (epoch != pairingEpoch.get()) {
                        client.close()
                        if (currentClient === client) currentClient = null
                        return@launch
                    }
                    val homeAction = when (route) {
                        org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_REUSE ->
                            PairingNextAction.CONNECTED
                        org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_RETRY ->
                            PairingNextAction.HOME_SESSION_RETRY
                        org.michimusic.mobile.devices.home.HomePairingRoute.HOME_MEMBERSHIP_REVOKED ->
                            PairingNextAction.BLOCKED_MEMBERSHIP_REVOKED
                        org.michimusic.mobile.devices.home.HomePairingRoute.HOME_ENROLLMENT_QR ->
                            PairingNextAction.HOME_ENROLLMENT_QR
                    }
                    val pinCapability = if (
                        route == org.michimusic.mobile.devices.home.HomePairingRoute.HOME_ENROLLMENT_QR
                    ) {
                        ServerPinCapabilityPolicy.evaluate(
                            service = serverInfo.service,
                            strategy = serverInfo.effectiveAuthStrategy,
                            apiVersion = serverInfo.apiVersion,
                            declaration = serverInfo.featureDeclaration("pair_start_v1"),
                        )
                    } else {
                        null
                    }
                    val pinAlternative = pinCapability?.isAttemptable == true
                    if (route == org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_REUSE) {
                        _connectionState.value = SyncConnectionState.CONNECTED
                    }
                    PairingPreparation(
                        PairingStrategy.HOME_MEMBERSHIP, serverInfo.effectiveName,
                        homeAction,
                        serverMichiId = remoteMichiId,
                        homeId = serverInfo.michiHomeId,
                        tlsReady = serverInfo.tlsReady,
                        message = when {
                            pinAlternative ->
                                "Home es la modalidad recomendada y sigue disponible. " +
                                    "También podés iniciar una sesión PIN convencional; " +
                                    "la capacidad PIN no está anunciada de forma explícita."
                            route == org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_REUSE ->
                                "Membresía y sesión Home verificadas; no hace falta un QR nuevo."
                            route == org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_RETRY ->
                                "Ya existe una membresía Home. No se pide otro QR; reintentá la sesión Home desde el detalle del dispositivo."
                            route == org.michimusic.mobile.devices.home.HomePairingRoute.HOME_MEMBERSHIP_REVOKED ->
                                "La membresía Home fue revocada; necesitás un QR administrativo nuevo."
                            else ->
                                "Este servidor requiere Home. Escaneá el QR administrativo Home; no se usa PIN legacy."
                        },
                        pinCapability = pinCapability,
                        pinAlternative = pinAlternative,
                    )
                }
                client.close()
                if (currentClient === client) currentClient = null
                finishPairingPreparation(epoch, prep, onPreparation)
                return@launch
            }

            val existingDevice = registry.getDevice(
                serverInfo.effectiveServerId.ifEmpty { peer.deviceId },
            )
            if (epoch != pairingEpoch.get()) {
                client.close()
                if (currentClient === client) currentClient = null
                return@launch
            }
            if (existingDevice != null && existingDevice.deviceToken.isNotEmpty()) {
                client.deviceToken = existingDevice.deviceToken
                client.sessionToken = existingDevice.deviceToken
                // MM17: a token plus public /server/info is not a session. Prove
                // access through a protected operation before CONNECTED.
                if (client.getPlaybackState().isSuccess) {
                    _connectionState.value = SyncConnectionState.CONNECTED
                    finishPairingPreparation(epoch,
                        PairingPreparation(
                            PairingStrategy.SERVER_CODE, serverInfo.effectiveName,
                            PairingNextAction.CONNECTED,
                            serverMichiId = remoteMichiId,
                            tlsReady = serverInfo.tlsReady,
                            message = "Sesión verificada con una operación protegida.",
                        ),
                        onPreparation,
                    )
                    return@launch
                }
            }

            val microServer = serverInfo.service.equals("michi-micro-server", ignoreCase = true)
            val strategy = when {
                serverInfo.auth?.required == false -> PairingStrategy.ED25519_CHALLENGE
                serverInfo.auth?.strategy?.isNotEmpty() == true -> serverInfo.effectiveAuthStrategy
                peer.deviceType.lowercase() in listOf("receiver", "stream") -> {
                    if (!peer.authRequired && serverInfo.auth?.required != true) {
                        PairingStrategy.ED25519_CHALLENGE
                    } else PairingStrategy.RECEIVER_BUTTON
                }
                peer.authRequired -> PairingStrategy.SERVER_CODE
                else -> PairingStrategy.ED25519_CHALLENGE
            }
            if (refusesPhysicalButtonForMichiStream(
                    peer.deviceType, serverInfo.service, strategy.name,
                )) {
                client.close()
                finishPairingPreparation(epoch,
                    PairingPreparation(
                        strategy, serverInfo.effectiveName,
                        PairingNextAction.BLOCKED_ADMIN_ONLY,
                        serverMichiId = remoteMichiId,
                        message = STREAM_PROVISIONING_GUIDANCE,
                    ),
                    onPreparation,
                )
                return@launch
            }
            val canonicalPinCapability = ServerPinCapabilityPolicy.evaluate(
                service = serverInfo.service,
                strategy = strategy,
                apiVersion = serverInfo.apiVersion,
                declaration = serverInfo.featureDeclaration("pair_start_v1"),
            )
            val canonicalPinAttemptable = canonicalPinCapability.isAttemptable
            val prep = when {
                strategy == PairingStrategy.SERVER_CODE && canonicalPinAttemptable -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.SERVER_PIN,
                    serverMichiId = remoteMichiId,
                    tlsReady = serverInfo.tlsReady,
                    message = "Este servidor admite iniciar una sesión PIN. Elegí PIN para abrirla o escaneá el QR legacy si preferís el flujo administrativo.",
                    pinCapability = canonicalPinCapability,
                )
                strategy == PairingStrategy.SERVER_CODE && microServer -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.LEGACY_ADMIN_QR,
                    serverMichiId = remoteMichiId,
                    tlsReady = serverInfo.tlsReady,
                    message = "Este Micro Server no anuncia el inicio de pairing canónico. Escaneá el QR legacy generado por su administrador.",
                )
                strategy == PairingStrategy.SERVER_CODE -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.LEGACY_ADMIN_QR,
                    serverMichiId = remoteMichiId,
                    tlsReady = serverInfo.tlsReady,
                    message = "Este servidor no ofrece un inicio de pairing anónimo. Escaneá un QR autorizado por su administrador.",
                )
                strategy == PairingStrategy.HOME_MEMBERSHIP -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.HOME_ENROLLMENT_QR,
                    serverMichiId = remoteMichiId,
                    homeId = serverInfo.michiHomeId,
                    tlsReady = serverInfo.tlsReady,
                    message = "Este servidor requiere enrollment Home.",
                )
                strategy == PairingStrategy.RECEIVER_BUTTON -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.RECEIVER_BUTTON,
                    serverMichiId = remoteMichiId,
                    tlsReady = serverInfo.tlsReady,
                    message = "Confirmá el botón físico del receptor.",
                )
                strategy == PairingStrategy.ED25519_CHALLENGE -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.ED25519_CHALLENGE,
                    serverMichiId = remoteMichiId,
                    tlsReady = serverInfo.tlsReady,
                    message = "Verificación criptográfica sin PIN.",
                )
                strategy == PairingStrategy.PLAYER_PASSWORD || strategy == PairingStrategy.LEGACY ->
                    PairingPreparation(
                        strategy, serverInfo.effectiveName, PairingNextAction.PLAYER_PASSWORD,
                        serverMichiId = remoteMichiId,
                        tlsReady = serverInfo.tlsReady,
                        message = "Este reproductor solicita credenciales propias.",
                    )
                else -> PairingPreparation(
                    strategy, serverInfo.effectiveName, PairingNextAction.BLOCKED_ADMIN_ONLY,
                    serverMichiId = remoteMichiId,
                    message = "No hay un flujo de pairing canónico disponible.",
                )
            }
            _pairingStrategy.value = strategy
            if (prep.action != PairingNextAction.CONNECTED) {
                _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
            }
            finishPairingPreparation(epoch, prep, onPreparation)
        }
    }


    /**
     * M71-02: prefer a durable Home membership over a new QR. The protected
     * read is the only thing that can turn a lease into CONNECTED.
     */
    private suspend fun resolveHomePairingRoute(
        serverMichiId: String,
        homeId: String,
    ): org.michimusic.mobile.devices.home.HomePairingRoute {
        val anchor = airCatHomeTrust?.anchorForSource(serverMichiId)
            ?: return org.michimusic.mobile.devices.home.HomePairingRoute.HOME_ENROLLMENT_QR
        if (homeId.isNotBlank() && anchor.homeId != homeId) {
            return org.michimusic.mobile.devices.home.HomePairingRoute.HOME_ENROLLMENT_QR
        }
        val authority = homeSessionAuthority
            ?: return org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_RETRY
        val state = authority.state.value
        val revokedNow = state.phase ==
            org.michimusic.mobile.devices.home.HomeSessionPhase.REVOKED &&
            (state.homeId.orEmpty().isBlank() || state.homeId == anchor.homeId)
        val membershipRead = try {
            homeMembershipStore.readMembershipState(anchor.homeId)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            org.michimusic.mobile.devices.home.MembershipRead.StorageUnavailable
        }
        if (membershipRead !is org.michimusic.mobile.devices.home.MembershipRead.Found) {
            return org.michimusic.mobile.devices.home.decideHomePairingRoute(
                hasAnchor = true,
                membershipRead = membershipRead,
                revoked = revokedNow,
                protectedOperationVerified = false,
            )
        }
        if (revokedNow) {
            return org.michimusic.mobile.devices.home.HomePairingRoute.HOME_MEMBERSHIP_REVOKED
        }
        val lease = authority.ensureAuthenticated(anchor)
        val leaseVerified = lease.getOrNull()?.let { current ->
            current.client.getPlaybackState().isSuccess
        } == true
        val revokedAfter = authority.state.value.phase ==
            org.michimusic.mobile.devices.home.HomeSessionPhase.REVOKED &&
            (authority.state.value.homeId.orEmpty().isBlank() ||
                authority.state.value.homeId == anchor.homeId)
        return org.michimusic.mobile.devices.home.decideHomePairingRoute(
            hasAnchor = true,
            hasMembership = true,
            revoked = revokedAfter,
            protectedOperationVerified = leaseVerified,
        )
    }

    private fun finishPairingPreparation(
        expectedEpoch: Long,
        prep: PairingPreparation,
        onPreparation: (PairingPreparation) -> Unit,
    ) {
        if (expectedEpoch != pairingEpoch.get()) return
        pairingPreparation = prep
        _pairingFlow.value = PairingFlowState(
            phase = when (prep.action) {
                PairingNextAction.HOME_ENROLLMENT_QR -> PairingFlowPhase.WAITING_FOR_HOME_QR
                PairingNextAction.LEGACY_ADMIN_QR -> PairingFlowPhase.WAITING_FOR_LEGACY_QR
                PairingNextAction.CONNECTED -> PairingFlowPhase.AUTHENTICATED
                PairingNextAction.HOME_SESSION_RETRY -> PairingFlowPhase.ERROR
                PairingNextAction.BLOCKED_TLS_NOT_CONFIGURED,
                PairingNextAction.BLOCKED_TLS_UNTRUSTED,
                PairingNextAction.BLOCKED_MEMBERSHIP_REVOKED,
                PairingNextAction.BLOCKED_IDENTITY,
                PairingNextAction.BLOCKED_ADMIN_ONLY,
                PairingNextAction.ERROR -> PairingFlowPhase.REJECTED
                else -> PairingFlowPhase.WAITING_FOR_PIN
            },
            strategy = prep.strategy,
            serverName = prep.serverName,
            serverMichiId = prep.serverMichiId,
            homeId = prep.homeId,
            tlsReady = prep.tlsReady,
            action = prep.action,
            message = prep.message,
            pinCapability = prep.pinCapability,
            pinAlternative = prep.pinAlternative,
        )
        if (prep.action == PairingNextAction.BLOCKED_TLS_NOT_CONFIGURED ||
            prep.action == PairingNextAction.BLOCKED_TLS_UNTRUSTED ||
            prep.action == PairingNextAction.BLOCKED_MEMBERSHIP_REVOKED ||
            prep.action == PairingNextAction.BLOCKED_IDENTITY ||
            prep.action == PairingNextAction.BLOCKED_ADMIN_ONLY ||
            prep.action == PairingNextAction.ERROR
        ) {
            _error.value = prep.message
        }
        onPreparation(prep)
    }


    /**
     * M71-01: syntactic + local binding check for the URL declared by the real
     * R1.7.3 legacy QR. The URL is only compared with the discovered peer; it is
     * never used to create a client or to send the one-time code.
     */
    private fun legacyQrMatchesPeer(declaredUrl: String, peer: DiscoveredPeer): Boolean {
        if (!org.michimusic.link.identity.PairingQrClassifier.isSafeDeclaredUrl(declaredUrl)) {
            return false
        }
        val uri = runCatching { java.net.URI(declaredUrl) }.getOrNull() ?: return false
        val expectedScheme = if (peer.serverTlsReady == true ||
            peer.transport.equals("https", ignoreCase = true)
        ) {
            "https"
        } else {
            "http"
        }
        val expectedPort = if (peer.serverTlsReady == true) {
            peer.serverTlsPort ?: peer.port
        } else {
            peer.port
        }
        val declaredHost = uri.host.orEmpty().trim('[', ']').lowercase()
        val peerHost = peer.ip.trim('[', ']').lowercase()
        val declaredPort = if (uri.port == -1) {
            if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
        } else {
            uri.port
        }
        return uri.scheme.equals(expectedScheme, ignoreCase = true) &&
            declaredHost == peerHost &&
            declaredPort == expectedPort
    }

    private fun formatPairingHost(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    /**
     * Adopts [client] as the active transport and closes the previous one.
     * Switching the pairing target invalidates the old endpoint: keeping it
     * open leaked a client and let later operations read a stale base URL.
     */
    private fun installClient(client: LinkClient) {
        val previous = currentClient
        currentClient = client
        if (previous != null && previous !== client) previous.close()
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
                // MIM07/M2: Home is not a PIN fallback. The surface must open the
                // administrative Home QR scanner and reuse the enrollment flow.
                _error.value = "Este servidor requiere enrollment Home. Escaneá el QR administrativo Home en Michi Devices."
                _pairingFlow.value = _pairingFlow.value.copy(
                    phase = PairingFlowPhase.WAITING_FOR_HOME_QR,
                    action = PairingNextAction.HOME_ENROLLMENT_QR,
                    message = _error.value.orEmpty(),
                )
                _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                return
            }
            PairingStrategy.SERVER_CODE -> {
                // R1.7.3.2 exposes a public pair/start challenge. Never invent a
                // PIN locally: the server must have opened the session and the
                // human enters the code it displays.
                if (pin.isBlank()) {
                    _error.value = "Ingresá el código PIN que muestra el servidor."
                    _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                    return
                }
                if (canonicalPairSession == null) {
                    _error.value = "No hay una sesión PIN iniciada. Volvé a tocar Vincular y elegí PIN."
                    _pairingFlow.value = _pairingFlow.value.copy(
                        phase = PairingFlowPhase.REJECTED,
                        action = PairingNextAction.SERVER_PIN,
                        message = _error.value.orEmpty(),
                    )
                    _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                    return
                }
                confirmReceiverPairing(pin) { success, message ->
                    if (!success) _error.value = message
                }
            }
            PairingStrategy.RECEIVER_BUTTON -> {
                if (pin.isBlank()) {
                    _error.value = "Este receptor requiere el código que muestra su pantalla"
                    _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
                    return
                }
                confirmReceiverPairing(pin) { success, message ->
                    if (!success) _error.value = message
                }
            }
            PairingStrategy.ED25519_CHALLENGE -> {
                // R1.7.3 still requires the server-displayed PIN after the
                // Ed25519 challenge. The UI starts the session and asks for it.
                confirmReceiverPairing(pin) { success, message ->
                    if (!success) _error.value = message
                }
            }
            PairingStrategy.PLAYER_PASSWORD, PairingStrategy.LEGACY -> {
                startLegacyPairing(client, username, password, peer)
            }
        }
    }


    private fun startLegacyPairing(client: LinkClient, username: String, password: String, peer: DiscoveredPeer?) {
        // G03/KR-15: the legacy exchange has the same late-response hazard as
        // the canonical confirm. Capture the operation epoch before the first
        // network call and fence every activation below.
        val operationEpoch = pairingEpoch.get()
        val expectedRevision = peer?.michiId?.takeIf { it.isNotBlank() }?.let { michiId ->
            registry.getAllDevices().firstOrNull {
                it.effectiveMichiId == michiId || it.effectiveServerId == michiId
            }?.revision
        }
        viewModelScope.launch {
            client.pairStartLegacy(
                alias = android.os.Build.MODEL,
                deviceModel = android.os.Build.MODEL,
                clientDeviceId = clientId,
            ).onSuccess { startResp ->
                if (operationEpoch != pairingEpoch.get()) return@launch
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
                ).onSuccess confirm@{ confirmResp ->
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
                    if (!registry.saveDeviceIfCurrent(device, expectedRevision)) {
                        if (operationEpoch == pairingEpoch.get()) {
                            _error.value = "El servidor confirmó la vinculación, pero la credencial " +
                                "no se pudo guardar sin sobrescribir una más reciente. No se " +
                                "reintentó automáticamente."
                            _connectionState.value = SyncConnectionState.ERROR
                        }
                        return@confirm
                    }
                    // The credential above is a legitimate server-confirmed
                    // durable effect even if the human cancelled while the HTTP
                    // call was in flight. Activation, scheduling and UI belong
                    // only to the still-current attempt.
                    if (operationEpoch != pairingEpoch.get()) return@confirm
                    schedulePeriodicSyncIfEnabled()

                    client.deviceToken = effectiveToken
                    client.clientDeviceId = assignedClientId
                    client.pairedClientDeviceId = assignedClientId
                    _pairConfirmResponse.value = confirmResp
                    _connectedPeer.value = peer
                    _connectionState.value = SyncConnectionState.PAIRED
                    _pairingFlow.value = _pairingFlow.value.copy(
                        phase = PairingFlowPhase.PAIRED,
                        strategy = _pairingStrategy.value,
                        serverName = device.deviceName,
                        serverMichiId = remoteSrvId,
                        message = "Vinculado; falta una operación protegida",
                    )
                }.onFailure { e ->
                    if (operationEpoch == pairingEpoch.get()) {
                        handlePairingFailure(Result.failure<Any>(e))
                    }
                }
            }.onFailure { e ->
                if (operationEpoch == pairingEpoch.get()) {
                    _error.value = "Error al iniciar emparejamiento: ${e.message}"
                    _connectionState.value = SyncConnectionState.ERROR
                }
            }
        }
    }


    private data class CanonicalPairSession(
        val sessionId: String,
        val strategy: PairingStrategy,
        val peer: DiscoveredPeer?,
        val client: LinkClient,
        val serverMichiId: String,
        val serverPublicKey: String,
    )

    // MIM07/M1/MM04: exactly one start and one confirm in flight. A duplicate
    // tap or a recomposition must never open a second pairing session.
    private val canonicalStartInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    // M71-07: a late response from a previous preparation must never overwrite a
    // newer pairing attempt for another server.
    private val pairingEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var canonicalConfirmEpoch: Long? = null
    @Volatile private var canonicalPairSession: CanonicalPairSession? = null

    /**
     * MIM07/M1: for a physical receiver the admin code is shown *after* the
     * receiver enters pairing mode. Open the session first, then ask the human
     * for the code, so `/pair/confirm` always reuses that exact session.
     */
    fun beginReceiverPairing(
        peer: DiscoveredPeer,
        onSessionReady: (Boolean, String) -> Unit,
    ) = beginCanonicalPairing(peer, PairingStrategy.RECEIVER_BUTTON, onSessionReady)

    /**
     * M71-03/D: R1.7.3 pair/start always opens a PIN session, including the
     * Ed25519 challenge strategy. Open it first, then let the authorized UI ask
     * for the server-displayed code; never send a synthetic PIN.
     */
    fun beginChallengePairing(
        peer: DiscoveredPeer,
        onSessionReady: (Boolean, String) -> Unit,
    ) = beginCanonicalPairing(peer, PairingStrategy.ED25519_CHALLENGE, onSessionReady)

    /**
     * Opens the canonical public `pair/start` session for a SERVER_CODE Micro
     * Server after the human explicitly chose PIN. The server still owns the
     * PIN display and the approval; Mobile never fabricates a code.
     */
    fun beginServerPinPairing(
        peer: DiscoveredPeer,
        onSessionReady: (Boolean, String) -> Unit,
    ) = beginCanonicalPairing(peer, PairingStrategy.SERVER_CODE, onSessionReady)

    private fun beginCanonicalPairing(
        peer: DiscoveredPeer,
        strategy: PairingStrategy,
        onSessionReady: (Boolean, String) -> Unit,
    ) {
        val phase = _pairingFlow.value.phase
        if (phase == PairingFlowPhase.STARTING_PAIRING ||
            phase == PairingFlowPhase.CONFIRMING_PAIRING ||
            (phase == PairingFlowPhase.WAITING_FOR_PIN && canonicalPairSession != null)
        ) {
            onSessionReady(false, "Ya hay una vinculación en curso para este dispositivo.")
            return
        }
        val expectedBaseUrl = "${if (peer.transport.equals("https", true)) "https" else "http"}://" +
            "${formatPairingHost(peer.ip)}:${peer.port}"
        val reused = currentClient?.takeIf {
            it.baseUrl.trimEnd('/').equals(expectedBaseUrl.trimEnd('/'), ignoreCase = true)
        }
        val client = reused ?: pairingClientFactory(expectedBaseUrl, clientId).also(::installClient)
        if (reused != null) currentClient = reused
        requestCanonicalPairStart(
            client = client,
            strategy = strategy,
            peer = peer,
            expectedBaseUrl = expectedBaseUrl,
            expectedServerMichiId = peer.michiId,
        ) {
            onSessionReady(true, "")
        }
    }

    fun confirmReceiverPairing(
        pin: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        val session = canonicalPairSession
        if (session == null) {
            onResult(
                false,
                "No hay una sesión de vinculación iniciada. Volvé a tocar Vincular para iniciarla.",
            )
            return
        }
        if (pin.isBlank()) {
            onResult(false, "Ingresá el código que muestra el receptor.")
            return
        }
        confirmCanonicalSession(session, pin, onResult)
    }

    private fun requestCanonicalPairStart(
        client: LinkClient,
        strategy: PairingStrategy,
        peer: DiscoveredPeer?,
        expectedBaseUrl: String = client.baseUrl,
        expectedServerMichiId: String = "",
        onStarted: (CanonicalPairSession) -> Unit,
    ) {
        if (!canonicalStartInFlight.compareAndSet(false, true)) return
        val startEpoch = pairingEpoch.get()
        val diagnosticsOperation = PairingDiagnostics.newOperationId()
        val diagnosticsOrigin = peer?.michiId?.takeIf { it.isNotBlank() }
            ?.let(PairingDiagnostics::originId)
        val diagnosticsStartedAt = System.nanoTime()
        fun diagnostics(
            phase: PairingDiagnostics.Phase,
            result: PairingDiagnostics.Result,
            code: String? = null,
            crypto: PairingDiagnostics.Crypto? = null,
        ) {
            PairingDiagnostics.emit(
                PairingDiagnostics.Event(
                    operationId = diagnosticsOperation,
                    phase = phase,
                    modality = PairingDiagnostics.Modality.PIN,
                    result = result,
                    origin = diagnosticsOrigin,
                    epoch = startEpoch,
                    method = PairingDiagnostics.HttpMethod.POST,
                    path = "/api/v1/pair/start",
                    contractCode = code,
                    durationMs = (System.nanoTime() - diagnosticsStartedAt) / 1_000_000,
                    crypto = crypto,
                ),
            )
        }
        diagnostics(PairingDiagnostics.Phase.PIN_START, PairingDiagnostics.Result.STARTED)
        _pairingStrategy.value = strategy
        _pairingFlow.value = _pairingFlow.value.copy(
            phase = PairingFlowPhase.STARTING_PAIRING,
            strategy = strategy,
            serverName = peer?.alias ?: _pairingFlow.value.serverName,
            action = when (strategy) {
                PairingStrategy.RECEIVER_BUTTON -> PairingNextAction.RECEIVER_BUTTON
                PairingStrategy.SERVER_CODE -> PairingNextAction.SERVER_PIN
                else -> PairingNextAction.ED25519_CHALLENGE
            },
            message = "Iniciando sesión de vinculación…",
        )
        // The preparation job has already finished; cancelling it here also
        // guarantees that only one transport is used for this attempt.
        pairingRequestJob?.cancel()
        pairingRequestJob = viewModelScope.launch {
            try {
                val identity = identityAuthority.await()
                if (identity == null) {
                    _connectionState.value = SyncConnectionState.ERROR
                    _error.value = "La identidad del dispositivo no está disponible. Reintentá en un momento."
                    _pairingFlow.value = _pairingFlow.value.copy(
                        phase = PairingFlowPhase.REJECTED,
                        message = _error.value.orEmpty(),
                    )
                    diagnostics(
                        PairingDiagnostics.Phase.PIN_START,
                        PairingDiagnostics.Result.FAILED,
                        "IDENTITY_UNAVAILABLE",
                    )
                    return@launch
                }
                val nonce = identity.generateNonce()
                val signature = identity.signChallenge(nonce)
                val request = org.michimusic.link.dto.PairStartRequestDto(
                    deviceName = android.os.Build.MODEL,
                    deviceType = "mobile",
                    roles = listOf("remote_controller"),
                    authStrategy = strategy.name,
                    michiId = identity.michiId,
                    publicKey = identity.publicKeyBase64Url,
                    challengeNonce = nonce,
                    challengeSignature = signature,
                )
                client.pairStart(request).onSuccess { startResp ->
                    if (
                        startEpoch != pairingEpoch.get() ||
                        !client.baseUrl.trimEnd('/').equals(
                            expectedBaseUrl.trimEnd('/'),
                            ignoreCase = true,
                        ) ||
                        (expectedServerMichiId.isNotBlank() &&
                            startResp.serverMichiId != expectedServerMichiId)
                    ) {
                        if (currentClient === client) {
                            client.close()
                            currentClient = null
                        }
                        _error.value =
                            "La respuesta de vinculación no corresponde al servidor seleccionado."
                        _pairingFlow.value = _pairingFlow.value.copy(
                            phase = PairingFlowPhase.REJECTED,
                            message = _error.value.orEmpty(),
                        )
                        _connectionState.value = SyncConnectionState.ERROR
                        diagnostics(
                            PairingDiagnostics.Phase.PIN_START,
                            PairingDiagnostics.Result.FAILED,
                            "SERVER_MISMATCH",
                        )
                        return@onSuccess
                    }
                    if (!identity.verifyServerIdentity(
                            startResp.serverMichiId,
                            startResp.serverPublicKey,
                        )
                    ) {
                        _error.value =
                            "Identity mismatch: La clave pública del servidor no coincide con su Michi ID."
                        _pairingFlow.value = _pairingFlow.value.copy(
                            phase = PairingFlowPhase.REJECTED,
                            message = _error.value.orEmpty(),
                        )
                        _connectionState.value = SyncConnectionState.ERROR
                        diagnostics(
                            PairingDiagnostics.Phase.PIN_START,
                            PairingDiagnostics.Result.FAILED,
                            "IDENTITY_MISMATCH",
                            crypto = PairingDiagnostics.Crypto.INVALID,
                        )
                        return@onSuccess
                    }
                    val session = CanonicalPairSession(
                        sessionId = startResp.sessionId,
                        strategy = strategy,
                        peer = peer,
                        client = client,
                        serverMichiId = startResp.serverMichiId,
                        serverPublicKey = startResp.serverPublicKey,
                    )
                    canonicalPairSession = session
                    _connectionState.value = SyncConnectionState.PAIRING
                    _pairingFlow.value = _pairingFlow.value.copy(
                        phase = PairingFlowPhase.WAITING_FOR_PIN,
                        strategy = strategy,
                        serverMichiId = startResp.serverMichiId,
                        message = "Sesión iniciada. Ingresá el código que muestra el servidor.",
                    )
                    diagnostics(
                        PairingDiagnostics.Phase.PIN_START,
                        PairingDiagnostics.Result.COMPLETED,
                        crypto = PairingDiagnostics.Crypto.VERIFIED,
                    )
                    onStarted(session)
                }.onFailure { e ->
                    diagnostics(
                        PairingDiagnostics.Phase.PIN_START,
                        PairingDiagnostics.Result.FAILED,
                        pairingFailureCode(e),
                    )
                    handlePairingFailure(Result.failure<Any>(e))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                diagnostics(
                    PairingDiagnostics.Phase.PIN_START,
                    PairingDiagnostics.Result.CANCELLED,
                )
                throw e
            } finally {
                canonicalStartInFlight.set(false)
            }
        }
    }

    private fun confirmCanonicalSession(
        session: CanonicalPairSession,
        pin: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        val confirmEpoch = pairingEpoch.get()
        if (canonicalConfirmEpoch == confirmEpoch) {
            onResult(false, "La confirmación ya está en curso.")
            return
        }
        // D04/KR-10/KR-15: the confirm response may arrive after the human
        // cancelled the pairing (or after a newer attempt began). The credential
        // must still be persisted because the server already confirmed it, but
        // no global state, transport, callback or scheduled work may be
        // published for an attempt that no longer owns the epoch.
        canonicalConfirmEpoch = confirmEpoch
        val diagnosticsOperation = PairingDiagnostics.newOperationId()
        val diagnosticsOrigin = session.serverMichiId.takeIf { it.isNotBlank() }
            ?.let(PairingDiagnostics::originId)
        val diagnosticsEpoch = confirmEpoch
        // KR-25: capture the credential revision this attempt observed before the
        // non-idempotent confirm. A late response may add a first credential, but
        // it may not replace a newer one for the same server.
        val expectedRevision = registry.getAllDevices().firstOrNull {
            it.effectiveServerId == session.serverMichiId ||
                it.effectiveMichiId == session.serverMichiId ||
                it.deviceId == session.serverMichiId
        }?.revision
        val diagnosticsStartedAt = System.nanoTime()
        fun diagnostics(
            result: PairingDiagnostics.Result,
            code: String? = null,
            persistence: PairingDiagnostics.Persistence? = null,
        ) {
            PairingDiagnostics.emit(
                PairingDiagnostics.Event(
                    operationId = diagnosticsOperation,
                    phase = PairingDiagnostics.Phase.PIN_CONFIRM,
                    modality = PairingDiagnostics.Modality.PIN,
                    result = result,
                    origin = diagnosticsOrigin,
                    epoch = diagnosticsEpoch,
                    method = PairingDiagnostics.HttpMethod.POST,
                    path = "/api/v1/pair/confirm",
                    contractCode = code,
                    durationMs = (System.nanoTime() - diagnosticsStartedAt) / 1_000_000,
                    persistence = persistence,
                ),
            )
        }
        diagnostics(PairingDiagnostics.Result.STARTED)
        _pairingFlow.value = _pairingFlow.value.copy(
            phase = PairingFlowPhase.CONFIRMING_PAIRING,
            message = "Confirmando vinculación…",
        )
        viewModelScope.launch {
            try {
                val identity = identityAuthority.await()
                if (identity == null) {
                    val message = "La identidad del dispositivo no está disponible."
                    diagnostics(
                        PairingDiagnostics.Result.FAILED,
                        "IDENTITY_UNAVAILABLE",
                    )
                    if (confirmEpoch == pairingEpoch.get()) {
                        _error.value = message
                        _pairingFlow.value = _pairingFlow.value.copy(
                            phase = PairingFlowPhase.ERROR,
                            message = message,
                        )
                        onResult(false, message)
                    }
                    return@launch
                }
                val request = org.michimusic.link.dto.PairConfirmRequestDto(
                    sessionId = session.sessionId,
                    pin = pin,
                    michiId = identity.michiId,
                    publicKey = identity.publicKeyBase64Url,
                )
                session.client.pairConfirm(request).onSuccess { confirmResp ->
                    if (canonicalPairSession?.sessionId == session.sessionId) {
                        canonicalPairSession = null
                    }
                    val device = try {
                        persistCanonicalPairing(
                            client = session.client,
                            peer = session.peer,
                            strategy = session.strategy,
                            serverMichiId = session.serverMichiId,
                            serverPublicKey = session.serverPublicKey,
                            confirmResp = confirmResp,
                            expectedRevision = expectedRevision,
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // C05/KR-03: the server already issued the credential but
                        // the local encrypted store refused it. There is no official
                        // remote reconciliation endpoint (BLOCKED_CONTRACT), so the
                        // app must not blind-retry the non-idempotent confirm nor
                        // claim PAIRED. It states the possible orphan explicitly.
                        val message = "El servidor confirmó la vinculación, pero no se pudo " +
                            "guardar la credencial en este dispositivo. Puede haber quedado " +
                            "un emparejamiento huérfano en el servidor: revisá sus " +
                            "dispositivos antes de volver a vincular. No se reintentó " +
                            "automáticamente."
                        diagnostics(
                            PairingDiagnostics.Result.FAILED,
                            "LOCAL_PERSISTENCE_FAILED",
                            PairingDiagnostics.Persistence.FAILED,
                        )
                        if (confirmEpoch == pairingEpoch.get() &&
                            currentClient === session.client
                        ) {
                            _pairingFlow.value = _pairingFlow.value.copy(
                                phase = PairingFlowPhase.ERROR,
                                message = message,
                            )
                            _connectionState.value = SyncConnectionState.ERROR
                            _error.value = message
                            onResult(false, message)
                        }
                        return@onSuccess
                    }
                    if (confirmEpoch != pairingEpoch.get() ||
                        currentClient !== session.client
                    ) {
                        // The server confirmed and the credential is safely
                        // stored, but this attempt was cancelled or superseded.
                        // Activation and every consumer callback belong to the
                        // current operation only: a stale confirmation must not
                        // change the active server, the connection state, the
                        // scheduled sync target or a newer dialog.
                        diagnostics(
                            PairingDiagnostics.Result.COMPLETED,
                            persistence = PairingDiagnostics.Persistence.SAVED,
                        )
                        return@onSuccess
                    }
                    activateCanonicalPairing(session, device)
                    _pairingFlow.value = _pairingFlow.value.copy(
                        phase = PairingFlowPhase.PAIRED,
                        strategy = session.strategy,
                        serverName = device.deviceName,
                        serverMichiId = session.serverMichiId,
                        message = "Vinculado; falta una operación protegida",
                    )
                    diagnostics(
                        PairingDiagnostics.Result.COMPLETED,
                        persistence = PairingDiagnostics.Persistence.SAVED,
                    )
                    onResult(true, "Dispositivo vinculado")
                }.onFailure { e ->
                    diagnostics(
                        PairingDiagnostics.Result.FAILED,
                        pairingFailureCode(e),
                    )
                    if (confirmEpoch != pairingEpoch.get() ||
                        currentClient !== session.client
                    ) {
                        // A late failure from a cancelled/superseded attempt must
                        // not overwrite the flow of the current one nor notify a
                        // consumer that may now belong to a newer operation.
                        return@onFailure
                    }
                    val (phase, message) = canonicalPairingFailure(e)
                    // A rejected/expired session cannot be retried; a wrong code
                    // keeps it so the human can use the remaining attempts.
                    if (phase == PairingFlowPhase.EXPIRED &&
                        canonicalPairSession?.sessionId == session.sessionId
                    ) {
                        canonicalPairSession = null
                    }
                    _pairingFlow.value = _pairingFlow.value.copy(phase = phase, message = message)
                    _error.value = message
                    _connectionState.value = when (phase) {
                        PairingFlowPhase.EXPIRED -> SyncConnectionState.PAIRING_REQUIRED
                        else -> SyncConnectionState.ERROR
                    }
                    onResult(false, message)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                diagnostics(PairingDiagnostics.Result.CANCELLED)
                throw e
            } finally {
                if (canonicalConfirmEpoch == confirmEpoch) canonicalConfirmEpoch = null
            }
        }
    }

    private fun pairingFailureCode(error: Throwable): String = when (error) {
        is LinkException.ServerError -> error.code
        is LinkException.RateLimited -> "RATE_LIMITED"
        is LinkException.Unauthorized -> "UNAUTHORIZED"
        is LinkException.Forbidden -> "FORBIDDEN"
        is LinkException.InvalidCredentials -> "INVALID_CREDENTIALS"
        is LinkException.PairingRequired -> "PAIRING_REQUIRED"
        is LinkException.NetworkError -> "NETWORK_ERROR"
        else -> "LOCAL_ERROR"
    }

    private fun canonicalPairingFailure(error: Throwable): Pair<PairingFlowPhase, String> {
        val code = (error as? LinkException.ServerError)?.code.orEmpty()
        return when {
            error is LinkException.RateLimited -> {
                val retry = error.retryAfterSeconds
                val whenText = if (retry != null) " Reintentá en $retry s." else ""
                PairingFlowPhase.REJECTED to
                    "Demasiados intentos.$whenText"
            }
            error is LinkException.Unauthorized ||
                error is LinkException.Forbidden ||
                error is LinkException.InvalidCredentials ||
                code in setOf("INVALID_PIN", "BAD_PIN", "UNAUTHORIZED", "PAIRING_REJECTED") ->
                PairingFlowPhase.REJECTED to "El código fue rechazado por el servidor."
            code == "RATE_LIMITED" ->
                PairingFlowPhase.REJECTED to
                    "Demasiados intentos. Esperá unos minutos y volvé a iniciar la vinculación."
            error is LinkException.PairingRequired ||
                error is LinkException.SessionConflict ||
                code in setOf(
                    "PAIRING_EXPIRED",
                    "PAIRING_NOT_FOUND",
                    "QR_EXPIRED",
                    "SESSION_EXPIRED",
                    "SESSION_CONSUMED",
                    "ENROLLMENT_NOT_FOUND",
                ) ||
                // HTTP 410 is a structured terminal status. A bare 404 is not:
                // it may mean the endpoint is missing, so only the contractual
                // session codes above may mark the pairing expired.
                (error is LinkException.ServerError && code == "410") ->
                PairingFlowPhase.EXPIRED to
                    "La sesión de vinculación expiró o ya fue usada. Iniciá el pairing de nuevo."
            error is LinkException.NetworkError ->
                // C05/KR-03: the confirm POST is not idempotent; a lost
                // response leaves the remote result unknown, so the copy must
                // not encourage an automatic retry that could duplicate it.
                PairingFlowPhase.ERROR to
                    "No se pudo saber si el servidor completó la vinculación. " +
                    "Revisá los dispositivos del servidor antes de reintentar; " +
                    "no se reintentó automáticamente."
            else -> PairingFlowPhase.ERROR to
                "No se pudo completar la vinculación. Revisá el estado del servidor e intentá de nuevo."
        }
    }

    private suspend fun persistCanonicalPairing(
        client: LinkClient,
        peer: DiscoveredPeer?,
        strategy: PairingStrategy,
        serverMichiId: String,
        serverPublicKey: String,
        confirmResp: org.michimusic.link.dto.PairConfirmResponseDto,
        expectedRevision: Long?,
    ): org.michimusic.link.PairedDevice {
        val effectiveToken = confirmResp.token
        val serverInfo = client.getServerInfo().getOrNull()
        val remoteSrvId = serverInfo?.effectiveServerId
            ?: confirmResp.serverId.ifEmpty { serverMichiId }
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
            authStrategy = serverInfo?.effectiveAuthStrategy ?: strategy,
            tokenRefreshSupported = client.tokenRefreshSupported ?: false,
            pairedAt = System.currentTimeMillis(),
            lastUrl = client.baseUrl,
            serverId = remoteSrvId,
            michiId = serverMichiId,
            publicKey = serverPublicKey,
            identityScheme = serverInfo?.identityScheme ?: "ed25519-blake3-v1",
            remoteServerId = remoteSrvId,
            remoteMichiId = serverMichiId,
            remotePublicKey = serverPublicKey,
            pairedClientDeviceId = assignedClientId,
        )
        check(registry.saveDeviceIfCurrent(device, expectedRevision)) {
            "El registro seguro no pudo persistir la credencial del dispositivo " +
                "sin sobrescribir una credencial más reciente"
        }
        return device
    }

    /**
     * KR-15: activation is a separate authority step from durable persistence.
     * Only the operation that still owns the pairing epoch and the active
     * transport may adopt the confirmed credential, publish PAIRED, replace the
     * connected peer or schedule sync for that server.
     */
    private fun activateCanonicalPairing(
        session: CanonicalPairSession,
        device: org.michimusic.link.PairedDevice,
    ) {
        session.client.deviceToken = device.deviceToken
        session.client.clientDeviceId = device.pairedClientDeviceId
        session.client.pairedClientDeviceId = device.pairedClientDeviceId
        _connectedPeer.value = session.peer
        _connectionState.value = SyncConnectionState.PAIRED
        // Scheduling is best-effort and only after activation succeeded for the
        // current authority: a stale confirmation must not enqueue work for a
        // server that is no longer active.
        runCatching { schedulePeriodicSyncIfEnabled() }
    }

    private fun handlePairingFailure(result: Result<*>) {
        val e = result.exceptionOrNull()
        _pairingFlow.value = _pairingFlow.value.copy(
            phase = PairingFlowPhase.REJECTED,
            message = e?.message ?: "Emparejamiento rechazado",
        )
        if (e is LinkException.RateLimited) {
            val retry = e.retryAfterSeconds
            _error.value = if (retry != null) {
                "Demasiados intentos; reintentá en $retry s."
            } else {
                "Demasiados intentos; esperá antes de reintentar."
            }
            _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
        } else if (e is LinkException.InvalidCredentials) {
            _error.value = "Credenciales inválidas"
            _connectionState.value = SyncConnectionState.PAIRING_REQUIRED
        } else {
            _error.value = "Error de emparejamiento: ${e?.message}"
            _connectionState.value = SyncConnectionState.ERROR
        }
    }


    /** MIM07/M5: dismiss a terminal pairing message without touching the session. */
    fun dismissPairingFlow() {
        pairingPreparation = null
        _pairingFlow.value = PairingFlowState()
        _error.value = null
    }

    /** MIM07/M1: explicit cancellation closes the unverified transport. */
    fun cancelPairing() {
        pairingEpoch.incrementAndGet()
        pairingRequestJob?.cancel()
        pairingRequestJob = null
        canonicalPairSession = null
        // Keep the running confirm's epoch owned by its coroutine: clearing it
        // here would allow a duplicate confirm for the same attempt while the
        // first request is still in flight. A newer attempt has a new epoch and
        // may proceed; its completion is fenced independently.
        currentClient?.close()
        currentClient = null
        pairingPreparation = null
        _pairingFlow.value = _pairingFlow.value.copy(
            phase = PairingFlowPhase.CANCELLED,
            message = "Vinculación cancelada",
        )
        _error.value = null
        _connectionState.value = SyncConnectionState.DISCONNECTED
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
        try {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, workRequest)
        } catch (error: Exception) {
            // C07/KR-06: never leave a phantom download or an invalidated link
            // when WorkManager rejects the request.
            val failure = SyncProgress.Error("No se pudo programar la sincronización")
            _syncProgress.value = failure
            _deviceSyncProgress.value =
                _deviceSyncProgress.value + (remoteDeviceId to failure)
            if (planId.isNotEmpty()) {
                _planSyncProgress.value = _planSyncProgress.value + (planId to failure)
            }
            PairingDiagnostics.emit(
                PairingDiagnostics.Event(
                    operationId = PairingDiagnostics.newOperationId(),
                    phase = PairingDiagnostics.Phase.PERSISTENCE,
                    modality = PairingDiagnostics.Modality.SYNC,
                    result = PairingDiagnostics.Result.FAILED,
                    contractCode = "SCHEDULING_FAILED",
                    persistence = PairingDiagnostics.Persistence.FAILED,
                ),
            )
            return
        }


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
                val transport = resolveWizardTransport(targetDeviceId, identity, pairedDevice)
                val client = transport?.client


                if (transport == null || client == null) {
                    val homeRequested = homeAnchorForDevice(targetDeviceId, pairedDevice) != null
                    _wizardUiState.value = WizardUiState(
                        isLoading = false,
                        error = if (homeRequested) {
                            "La sesión Home no está disponible; reintentá la autenticación."
                        } else "Dispositivo no conectado ni registrado",
                        deviceId = targetDeviceId,
                        availableStorageBytes = availableBytes,
                        totalStorageBytes = totalBytes,
                        currentLocalMusicBytes = currentLocalMusicBytes,
                        storageStatus = storageStatus,
                    )
                    return@launch
                }


                fun transportChanged(): Boolean = !wizardTransportCurrent(targetDeviceId, transport)
                fun rejectStaleTransport() {
                    _wizardUiState.value = WizardUiState(
                        isLoading = false,
                        error = "La sesión del asistente cambió; volvé a abrirlo.",
                        deviceId = targetDeviceId,
                        availableStorageBytes = availableBytes,
                        totalStorageBytes = totalBytes,
                        currentLocalMusicBytes = currentLocalMusicBytes,
                        storageStatus = storageStatus,
                    )
                }

                val serverInfoRes = client.getServerInfo()
                if (transportChanged()) {
                    rejectStaleTransport()
                    return@launch
                }
                val serverInfo = serverInfoRes.getOrNull()
                val serverFeatures = serverInfo?.effectiveFeatures?.toSet() ?: pairedDevice?.features?.toSet() ?: emptySet()
                val serverRepresentations = serverInfo?.audio?.codecs ?: emptyList()


                val manifestRes = client.fetchSyncManifest(targetDeviceId)
                if (transportChanged()) {
                    rejectStaleTransport()
                    return@launch
                }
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
                if (transportChanged()) {
                    rejectStaleTransport()
                    return@launch
                }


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
        when (val classified = org.michimusic.link.identity.PairingQrClassifier.classify(qrData)) {
            is org.michimusic.link.identity.PairingQrPayload.HomeEnrollment -> {
                onResult(false, "Este es un QR Home. Abrí Michi Devices, tocá Vincular y escanealo en el flujo Home; no se usa PIN legacy.")
                return
            }
            is org.michimusic.link.identity.PairingQrPayload.LegacyServerCode -> {
                claimLegacyServerQr(classified, onResult)
                return
            }
            is org.michimusic.link.identity.PairingQrPayload.Invalid -> {
                onResult(false, classified.message)
                return
            }
            is org.michimusic.link.identity.PairingQrPayload.CanonicalLink -> Unit
        }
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

        // KR-15/G03: a QR confirmation is another non-idempotent pairing
        // operation. Capture its epoch before the request and only activate the
        // server when this attempt is still the current one.
        val operationEpoch = pairingEpoch.get()
        // KR-25: a late QR confirmation may add the first credential, but it
        // must never replace a newer credential for the same server.
        val expectedRevision = registry.getAllDevices().firstOrNull {
            it.effectiveMichiId == canonicalQr.serverMichiId ||
                it.effectiveServerId == canonicalQr.serverMichiId
        }?.revision
        var qrClient: LinkClient? = null
        viewModelScope.launch {
            try {
                val url = canonicalQr.endpoint
                val client = LinkClient(
                    baseUrl = url,
                    clientDeviceId = identity.michiId
                ).also { qrClient = it }
                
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
                    if (!registry.saveDeviceIfCurrent(device, expectedRevision)) {
                        // The server confirmed and the credential exists remotely,
                        // but this device could not store it without replacing a
                        // newer credential. A stale attempt must not surface an
                        // error over a newer pairing context.
                        if (operationEpoch == pairingEpoch.get()) {
                            onResult(
                                false,
                                "El servidor confirmó la vinculación, pero la credencial no se " +
                                    "pudo guardar sin sobrescribir una más reciente. No se " +
                                    "reintentó automáticamente.",
                            )
                        }
                        return@onSuccess
                    }
                    if (operationEpoch != pairingEpoch.get()) {
                        // Durable credential is kept for reconciliation, but the
                        // cancelled/superseded attempt must not activate a server,
                        // schedule work or notify the active consumer.
                        return@onSuccess
                    }
                    schedulePeriodicSyncIfEnabled()
                    client.deviceToken = confirmResp.token
                    client.clientDeviceId = assignedClientId
                    client.pairedClientDeviceId = assignedClientId
                    _connectionState.value = SyncConnectionState.PAIRED
                    _pairingFlow.value = _pairingFlow.value.copy(
                        phase = PairingFlowPhase.PAIRED,
                        strategy = org.michimusic.link.dto.PairingStrategy.ED25519_CHALLENGE,
                        serverName = device.deviceName,
                        serverMichiId = canonicalQr.serverMichiId,
                        message = "Vinculado; falta una operación protegida",
                    )
                    onResult(true, "Dispositivo vinculado correctamente")
                }.onFailure { err ->
                    // KR-21/G03: classify from the typed exception, never from
                    // substrings in a server-controlled message.
                    val (phase, genericMessage) = canonicalPairingFailure(err)
                    val msg = if (phase == PairingFlowPhase.EXPIRED) {
                        "Código QR expirado o no encontrado"
                    } else {
                        genericMessage
                    }
                    if (operationEpoch == pairingEpoch.get()) {
                        onResult(false, msg)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (operationEpoch == pairingEpoch.get()) {
                    onResult(false, "No se pudo completar la vinculación por QR.")
                }
            } finally {
                qrClient?.close()
            }
        }
    }


    /**
     * MIM07/M3: public legacy QR claim. The raw UUID is a one-time admin-issued
     * secret; it is never sent to /pair/start and never combined with a PIN.
     */
    private fun claimLegacyServerQr(
        payload: org.michimusic.link.identity.PairingQrPayload.LegacyServerCode,
        onResult: (Boolean, String) -> Unit,
    ) {
        // Every failure of the claim must be visible in the pairing surface,
        // not only in a transient snackbar.
        val report: (Boolean, String) -> Unit = { ok, message ->
            if (!ok) {
                _pairingFlow.value = _pairingFlow.value.copy(
                    phase = PairingFlowPhase.REJECTED,
                    action = PairingNextAction.LEGACY_ADMIN_QR,
                    message = message,
                )
            }
            onResult(ok, message)
        }
        _pairingFlow.value = _pairingFlow.value.copy(
            phase = PairingFlowPhase.STARTING_PAIRING,
            action = PairingNextAction.LEGACY_ADMIN_QR,
            message = "Reclamando QR legacy…",
        )
        val claimEpoch = pairingEpoch.incrementAndGet()
        pairingRequestJob?.cancel()
        pairingRequestJob = viewModelScope.launch {
            val identity = identityAuthority.await()
            if (identity == null) {
                report(false, "La identidad del dispositivo no está disponible.")
                return@launch
            }
            val declaredUrl = payload.declaredUrl
            val connected = _connectedPeer.value
            val peer = when {
                connected != null -> connected
                declaredUrl != null -> uiState.value.peers.firstOrNull {
                    legacyQrMatchesPeer(declaredUrl, it)
                }
                else -> uiState.value.peers.singleOrNull()
                    ?: uiState.value.peers.firstOrNull {
                        it.service.equals("michi-micro-server", true)
                    }
            }
            if (peer == null) {
                report(
                    false,
                    "No hay un servidor descubierto que coincida con este QR. " +
                        "Abrí Michi Devices, esperá el descubrimiento y reintentá.",
                )
                return@launch
            }
            // M71-01: the URL declared inside the QR is never dialled. It must
            // describe the already discovered peer exactly; otherwise a QR could
            // redirect a one-time secret to a different host or port.
            if (declaredUrl != null && !legacyQrMatchesPeer(declaredUrl, peer)) {
                report(
                    false,
                    "El QR declara un servidor distinto del descubierto " +
                        "(${peer.ip}:${peer.port}). No se envía el código a otro endpoint.",
                )
                return@launch
            }
            val base = if (peer.serverTlsReady == true && peer.serverTlsPort != null) {
                "https://${formatPairingHost(peer.ip)}:${peer.serverTlsPort}"
            } else {
                "${peer.transport.ifBlank { "http" }}://${formatPairingHost(peer.ip)}:${peer.port}"
            }
            val expectedRevision = registry.getAllDevices().firstOrNull {
                it.effectiveServerId == peer.deviceId ||
                    it.effectiveMichiId == peer.michiId ||
                    it.deviceId == peer.deviceId
            }?.revision
            val client = LinkClient(baseUrl = base, clientDeviceId = identity.michiId)
            try {
                val info = client.getServerInfo().getOrNull()
                if (info == null) {
                    report(false, "No se pudo verificar el servidor antes del claim.")
                    return@launch
                }
                val infoId = info.michiId.orEmpty()
                val infoKey = info.publicKey.orEmpty()
                if (infoId.isNotEmpty() && infoKey.isNotEmpty() &&
                    !identity.verifyServerIdentity(infoId, infoKey)
                ) {
                    report(false, "La identidad pública del servidor no coincide con su Michi ID.")
                    return@launch
                }
                val infoFeatures = info.verifiedFeatures.orEmpty()
                if ("endpoint_identity_proof_v1" in infoFeatures) {
                    val proof = client.requestEndpointIdentityProof(
                        expectedMichiId = infoId,
                        expectedPublicKey = infoKey,
                        expectedServerBootId = info.serverBootId,
                    )
                    if (proof.isFailure) {
                        report(
                            false,
                            "El servidor no demostró posesión de su clave en este endpoint.",
                        )
                        return@launch
                    }
                }
                if (info.michiHomeId.isNotBlank() ||
                    "home_tls_spki_pinned" in info.verifiedFeatures.orEmpty() ||
                    info.effectiveAuthStrategy == PairingStrategy.HOME_MEMBERSHIP
                ) {
                    report(false, "Este servidor ahora requiere Home. Escaneá el QR administrativo Home; no se reclama un token legacy.")
                    return@launch
                }
                val claim = client.claimQr(
                    payload.code,
                    org.michimusic.link.dto.QrClaimRequest(clientDeviceId = identity.michiId),
                ).getOrElse { error ->
                    val message = when {
                        error is LinkException.RateLimited -> {
                            val retry = error.retryAfterSeconds
                            if (retry != null) {
                                "Demasiados intentos; esperá $retry s y generá un QR nuevo."
                            } else {
                                "Demasiados intentos; esperá y generá un QR nuevo."
                            }
                        }
                        error.message?.contains("404") == true -> "QR legacy expirado o no encontrado."
                        error.message?.contains("410") == true -> "QR legacy ya fue reclamado."
                        else -> "No se pudo reclamar el QR legacy: ${error.message.orEmpty()}"
                    }
                    report(false, message)
                    return@launch
                }
                val token = claim.deviceToken
                if (token.isBlank()) {
                    report(false, "El claim no devolvió un token de dispositivo.")
                    return@launch
                }
                if (claimEpoch != pairingEpoch.get()) {
                    report(false, "La vinculación quedó obsoleta porque cambió el servidor objetivo.")
                    return@launch
                }
                val remoteSrvId = info.effectiveServerId.ifEmpty { peer.deviceId }
                val assignedClientId = claim.deviceId.ifEmpty { identity.michiId }
                val device = PairedDevice(
                    deviceId = remoteSrvId,
                    deviceName = info.effectiveName.ifEmpty { peer.alias.ifBlank { "Michi Server" } },
                    serviceType = info.service,
                    deviceToken = token,
                    refreshToken = claim.refreshToken,
                    permissions = emptyList(),
                    roles = info.roles,
                    features = info.effectiveFeatures,
                    featuresMap = info.features.orEmpty(),
                    authStrategy = PairingStrategy.SERVER_CODE,
                    tokenRefreshSupported = claim.refreshToken.isNotBlank() &&
                        (client.tokenRefreshSupported ?: false),
                    pairedAt = System.currentTimeMillis(),
                    lastUrl = base,
                    serverId = remoteSrvId,
                    michiId = infoId,
                    publicKey = infoKey,
                    identityScheme = info.identityScheme ?: "ed25519-blake3-v1",
                    remoteServerId = remoteSrvId,
                    remoteMichiId = infoId,
                    remotePublicKey = infoKey,
                    pairedClientDeviceId = assignedClientId,
                )
                if (!registry.saveDeviceIfCurrent(device, expectedRevision)) {
                    report(
                        false,
                        "El QR fue reclamado, pero la credencial no se pudo guardar sin " +
                            "sobrescribir una más reciente. No se reintentó automáticamente.",
                    )
                    return@launch
                }
                schedulePeriodicSyncIfEnabled()
                client.deviceToken = token
                client.sessionToken = token
                client.clientDeviceId = assignedClientId
                client.pairedClientDeviceId = assignedClientId
                _connectedPeer.value = peer
                // A QR claim is a pairing receipt, not a session. Only a protected
                // operation may promote it to CONNECTED.
                val protected = client.getPlaybackState().isSuccess
                _connectionState.value = if (protected) {
                    SyncConnectionState.CONNECTED
                } else {
                    SyncConnectionState.PAIRED
                }
                _pairingFlow.value = _pairingFlow.value.copy(
                    phase = if (protected) PairingFlowPhase.AUTHENTICATED else PairingFlowPhase.PAIRED,
                    strategy = PairingStrategy.SERVER_CODE,
                    serverName = device.deviceName,
                    serverMichiId = infoId,
                    tlsReady = info.tlsReady,
                    message = if (protected) "Vinculado y verificado" else "Vinculado; falta una lectura protegida",
                )
                report(true, if (protected) "Dispositivo vinculado y verificado" else "Dispositivo vinculado; el servidor aún no confirmó una operación protegida")
            } finally {
                client.close()
                if (currentClient === client) currentClient = null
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
