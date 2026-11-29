package org.michimusic.mobile.sync

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.identity.MichiIdentity
import org.michimusic.mobile.devices.link.MichiIdentityVerification
import org.michimusic.mobile.devices.link.MichiVerificationCache
import org.michimusic.mobile.rules.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(testDispatcher)

    private lateinit var viewModel: SyncViewModel
    private lateinit var context: Context
    private lateinit var linkDiscovery: LinkDiscovery
    private lateinit var registry: PairedDeviceRegistry
    private lateinit var connectionManager: ConnectionManager
    private lateinit var identity: MichiIdentity
    private lateinit var trackRepository: SyncedTrackRepository
    private lateinit var peersFlow: MutableStateFlow<Map<String, DiscoveredPeer>>

    @Before
    fun setup() {
        context = mockk(relaxed = true)
        linkDiscovery = mockk(relaxed = true)
        registry = mockk(relaxed = true)
        connectionManager = mockk(relaxed = true)
        identity = mockk(relaxed = true)
        trackRepository = mockk(relaxed = true)

        peersFlow = MutableStateFlow(emptyMap())
        every { linkDiscovery.peers } returns peersFlow
        every { connectionManager.connectionStates } returns MutableStateFlow(emptyMap())
        every { registry.getAllDevices() } returns emptyList()

        viewModel = SyncViewModel(
            context = context,
            linkDiscovery = linkDiscovery,
            registry = registry,
            connectionManager = connectionManager,
            identityAuthority = org.michimusic.link.identity.MichiIdentityAuthority(
                context,
                factory = { identity },
                initialState = org.michimusic.link.identity.IdentityState.Ready(identity),
            ),
            trackRepository = trackRepository,
            // A68-08: the socket teardown runs on its own scope, so the test has
            // to own that scope to observe "stop then immediate start" in order.
            discoveryTeardownContext = testDispatcher,
        )
    }

    private val nodeId = "A".repeat(43)

    private fun node(
        host: String,
        port: Int = 8400,
        boot: String = "",
        transport: String = "http",
        trust: String = "PROVISIONAL",
        key: String = "K".repeat(43),
    ) = DiscoveredPeer(
        alias = "Michi Node",
        ip = host,
        port = port,
        michiId = nodeId,
        identityTrust = trust,
        transport = transport,
        serverBootId = boot,
        publicKeyHint = key,
        lastSeenMs = System.currentTimeMillis(),
    )

    private fun verified(host: String) = MichiIdentityVerification.Verified(
        michiId = nodeId,
        name = "Verified $host",
        service = "michi-micro-server",
        roles = listOf("music_server"),
    )

    @Test
    fun `whisker and mdns are converged with evidence for each endpoint`() = runTest(testDispatcher) {
        val calls = mutableListOf<String>()
        viewModel.setDiscoveryVerifierForTest { peer ->
            calls += "${peer.transport}://${peer.ip}:${peer.port}"
            verified(peer.ip)
        }
        backgroundScope.launch { viewModel.uiState.collect { } }
        peersFlow.value = mapOf(
            "whisker" to node("10.0.0.10", trust = "VERIFIED"),
            "mdns" to node("10.0.0.10", port = 8443, transport = "https"),
        )
        advanceUntilIdle()

        val entity = viewModel.uiState.value.unifiedDevices.single()
        assertEquals("SERVER_VERIFIED", entity.discoveryTrust)
        assertEquals(2, calls.size)
        assertEquals(2, viewModel.uiState.value.peers.single().endpoints.size)
    }

    @Test
    fun `a changed boot id requests once and does not loop`() = runTest(testDispatcher) {
        val calls = mutableListOf<String>()
        viewModel.setDiscoveryVerifierForTest { peer ->
            calls += peer.serverBootId
            verified(peer.ip)
        }
        backgroundScope.launch { viewModel.uiState.collect { } }
        peersFlow.value = mapOf("node" to node("10.0.0.10", boot = "boot-1"))
        advanceUntilIdle()
        assertEquals(listOf("boot-1"), calls)

        peersFlow.value = mapOf("node" to node("10.0.0.10", boot = "boot-2"))
        advanceUntilIdle()
        assertEquals(listOf("boot-1", "boot-2"), calls)

        peersFlow.value = mapOf(
            "node" to node("10.0.0.10", boot = "boot-2").copy(lastSeenMs = System.currentTimeMillis() + 1),
        )
        advanceUntilIdle()
        assertEquals(2, calls.size)
    }

    @Test
    fun `429 or transport failure backs off instead of storming`() = runTest(testDispatcher) {
        viewModel.verificationCache = MichiVerificationCache(
            ttlMs = 10_000,
            baseBackoffMs = 500,
            clock = { testScheduler.currentTime },
        )
        var calls = 0
        viewModel.setDiscoveryVerifierForTest { calls++; null }
        backgroundScope.launch { viewModel.uiState.collect { } }
        peersFlow.value = mapOf("node" to node("10.0.0.10"))
        runCurrent()
        assertEquals(1, calls)

        peersFlow.value = mapOf("node" to node("10.0.0.10").copy(lastSeenMs = System.currentTimeMillis() + 1))
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, calls)

        advanceTimeBy(1_000)
        peersFlow.value = mapOf("node" to node("10.0.0.10").copy(lastSeenMs = System.currentTimeMillis() + 2))
        runCurrent()
        assertEquals(2, calls)
    }

    @Test
    fun `a late response for an old endpoint cannot replace the current entity`() = runTest(testDispatcher) {
        val first = kotlinx.coroutines.CompletableDeferred<MichiIdentityVerification?>()
        val second = kotlinx.coroutines.CompletableDeferred<MichiIdentityVerification?>()
        viewModel.setDiscoveryVerifierForTest { peer ->
            if (peer.ip == "10.0.0.10") first.await() else second.await()
        }
        backgroundScope.launch { viewModel.uiState.collect { } }
        peersFlow.value = mapOf("node" to node("10.0.0.10"))
        runCurrent()
        peersFlow.value = mapOf("node" to node("10.0.0.20"))
        runCurrent()

        second.complete(verified("10.0.0.20"))
        advanceUntilIdle()
        assertEquals("Verified 10.0.0.20", viewModel.uiState.value.unifiedDevices.single().name)

        first.complete(verified("10.0.0.10"))
        advanceUntilIdle()
        assertEquals("Verified 10.0.0.20", viewModel.uiState.value.unifiedDevices.single().name)
    }

    @Test
    fun `contradictory mdns never invalidates a signed whisker endpoint`() = runTest(testDispatcher) {
        viewModel.setDiscoveryVerifierForTest { peer ->
            if (peer.discoverySource == "whisker") verified(peer.ip)
            else MichiIdentityVerification.Mismatch(nodeId, "PUBLIC_KEY_MISMATCH")
        }
        backgroundScope.launch { viewModel.uiState.collect { } }
        peersFlow.value = mapOf(
            "whisker" to node("10.0.0.10", trust = "VERIFIED"),
            "mdns" to node("10.0.0.11", key = "Z".repeat(43)),
        )
        advanceUntilIdle()

        val entity = viewModel.uiState.value.unifiedDevices.single()
        assertEquals("SERVER_VERIFIED", entity.discoveryTrust)
        assertEquals(2, viewModel.uiState.value.peers.single().endpoints.size)
    }

    @Test
    fun `schedulePeriodicSyncIfEnabled uses the app owned refresh`() {
        val scheduler = mockk<AutoSyncScheduler>(relaxed = true)
        val localViewModel = SyncViewModel(
            context = context,
            linkDiscovery = linkDiscovery,
            registry = registry,
            connectionManager = connectionManager,
            identityAuthority = org.michimusic.link.identity.MichiIdentityAuthority(
                context,
                factory = { identity },
                initialState = org.michimusic.link.identity.IdentityState.Ready(identity),
            ),
            trackRepository = trackRepository,
            autoSyncScheduler = scheduler,
        )

        localViewModel.schedulePeriodicSyncIfEnabled()

        // The request is owned by the scheduler; no viewModelScope launch exists.
        io.mockk.verify(exactly = 1) { scheduler.requestRefresh() }
    }

    @Test
    fun `startDiscovery updates connection state to DISCOVERING`() = runTest(testDispatcher) {
        io.mockk.coEvery { linkDiscovery.start() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.startDiscovery()
        runCurrent()

        assertEquals(SyncConnectionState.DISCOVERING, viewModel.uiState.value.state)
        org.junit.Assert.assertTrue(viewModel.isDiscoveryActive.value)
        io.mockk.coVerify { linkDiscovery.start() }
        viewModel.stopDiscovery()
        runCurrent()
    }

    @Test
    fun `manual stop preserves results and does not disconnect paired sessions`() = runTest(testDispatcher) {
        io.mockk.coEvery { linkDiscovery.start() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.startDiscovery()
        runCurrent()
        viewModel.stopDiscovery(preserveResults = true)
        runCurrent()
        org.junit.Assert.assertFalse(viewModel.isDiscoveryActive.value)
        io.mockk.coVerify { linkDiscovery.stop(preservePeers = true) }
        io.mockk.verify(exactly = 0) { connectionManager.disconnect(any()) }
    }

    @Test
    fun `stopDiscovery resets connection state`() = runTest(testDispatcher) {
        io.mockk.coEvery { linkDiscovery.start() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.startDiscovery()
        runCurrent()

        viewModel.stopDiscovery()
        runCurrent()

        assertEquals(SyncConnectionState.DISCONNECTED, viewModel.uiState.value.state)
        org.junit.Assert.assertFalse(viewModel.isDiscoveryActive.value)
        io.mockk.coVerify { linkDiscovery.stop() }
        io.mockk.verify(exactly = 0) { connectionManager.disconnect(any()) }
    }

    @Test
    fun `startDiscovery preserves active connected peer session without disconnecting`() = runTest(testDispatcher) {
        io.mockk.coEvery { linkDiscovery.start() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        backgroundScope.launch { viewModel.uiState.collect { } }

        val connectedPeer = org.michimusic.core.models.DiscoveredPeer(
            alias = "Active Node",
            ip = "192.168.1.50",
            port = 8400,
            deviceId = "dev_active",
        )
        // Simulate preparing pairing or connected session
        viewModel.preparePairing(connectedPeer) { _, _ -> }
        runCurrent()

        assertEquals(connectedPeer, viewModel.uiState.value.connectedPeer)

        // Starting discovery while connected must trigger linkDiscovery.start()
        // without nullifying or dropping the active connected peer session
        viewModel.startDiscovery()
        runCurrent()

        assertEquals(connectedPeer, viewModel.uiState.value.connectedPeer)
        io.mockk.coVerify(atLeast = 1) { linkDiscovery.start() }
        viewModel.stopDiscovery()
        runCurrent()
    }

    @Test
    fun `startDiscovery is single-flight within a discovery window`() = runTest(testDispatcher) {
        io.mockk.coEvery { linkDiscovery.start() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.startDiscovery()
        viewModel.startDiscovery()
        runCurrent()
        io.mockk.coVerify(exactly = 1) { linkDiscovery.start() }
        viewModel.stopDiscovery()
        runCurrent()
    }

    @Test
    fun `stop then immediate start serializes socket shutdown`() = runTest(testDispatcher) {
        io.mockk.coEvery { linkDiscovery.start() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.startDiscovery()
        runCurrent()
        viewModel.stopDiscovery(preserveResults = true)
        viewModel.startDiscovery()
        runCurrent()
        io.mockk.coVerify(exactly = 2) { linkDiscovery.start() }
        org.junit.Assert.assertTrue(viewModel.isDiscoveryActive.value)
        viewModel.stopDiscovery()
        runCurrent()
    }

    @Test
    fun `completed discovery releases discovering indicator`() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.startDiscovery()
        runCurrent()
        assertEquals(SyncConnectionState.DISCONNECTED, viewModel.uiState.value.state)
        io.mockk.coVerify(exactly = 1) { linkDiscovery.start() }
    }

    @Test
    fun `connectToDevice uses connection manager`() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.connectToDevice("dev_1")
        runCurrent()
        
        io.mockk.verify { connectionManager.connect("dev_1") }
    }

    @Test
    fun `forgetDevice removes from registry and disconnects`() = runTest(testDispatcher) {
        backgroundScope.launch { viewModel.uiState.collect { } }
        viewModel.forgetDevice("dev_1")
        runCurrent()
        
        io.mockk.verify { registry.removeDevice("dev_1") }
        io.mockk.verify { connectionManager.disconnect("dev_1") }
    }

    @Test
    fun `pairWithQr invalid QR data reports failure without network call`() = runTest(testDispatcher) {
        var callbackSuccess = true
        var callbackMessage = ""

        viewModel.pairWithQr("invalid-qr-string", "1234") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        assertEquals(false, callbackSuccess)
        org.junit.Assert.assertTrue(callbackMessage.isNotBlank())
    }

    @Test
    fun `pairWithQr expired QR code reports validation failure`() = runTest(testDispatcher) {
        var callbackSuccess = true
        var callbackMessage = ""

        val pastExpires = java.time.Instant.now().minusSeconds(300).toString()
        val expiredQr = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=michi_srv_1&server_public_key=pk_base64&session_id=550e8400-e29b-41d4-a716-446655440000&expires_at=$pastExpires&endpoint=http://192.168.1.50:7331"

        viewModel.pairWithQr(expiredQr, "1234") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        assertEquals(false, callbackSuccess)
        org.junit.Assert.assertTrue(callbackMessage.contains("expirado") || callbackMessage.contains("no es válido"))
    }
}
