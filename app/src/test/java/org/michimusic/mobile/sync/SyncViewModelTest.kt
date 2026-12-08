package org.michimusic.mobile.sync

import android.content.Context
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.concurrent.thread
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.identity.MichiIdentity
import org.michimusic.mobile.devices.link.MichiIdentityVerification
import org.michimusic.mobile.devices.link.MichiVerificationCache
import org.michimusic.link.dto.PairingStrategy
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
        every { registry.saveDeviceIfCurrent(any(), any()) } returns true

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
        val expiredQr = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS&server_public_key=PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP&session_id=550e8400-e29b-41d4-a716-446655440000&expires_at=$pastExpires&endpoint=http://192.168.1.50:7331"

        viewModel.pairWithQr(expiredQr, "1234") { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }

        assertEquals(false, callbackSuccess)
        org.junit.Assert.assertTrue(callbackMessage.contains("expirado") || callbackMessage.contains("no es válido"))
    }
    private fun waitForPairing(condition: () -> Boolean) {
        repeat(250) {
            if (condition()) return
            Thread.sleep(20)
            testDispatcher.scheduler.runCurrent()
        }
    }

    private class TestHttpServer(
        private val homeId: String,
        private val playbackStatus: Int,
        @Volatile var confirmStatus: Int = 200,
        private val confirmErrorCode: String = "INVALID_PIN",
        private val confirmErrorMessage: String = "bad pin",
        private val authStrategy: String = "SERVER_CODE",
        private val rejectTls: Boolean = false,
        private val tlsReady: Boolean = true,
        private val infoDelayMs: Long = 0L,
        private val serverName: String = "Lab Server",
    ) : AutoCloseable {
        val pairStarts = AtomicInteger()
        val pairConfirms = AtomicInteger()
        val infoRequests = AtomicInteger()
        val qrClaims = AtomicInteger()
        val startSessions = java.util.concurrent.CopyOnWriteArrayList<String>()
        val confirmSessions = java.util.concurrent.CopyOnWriteArrayList<String>()
        private val socket = ServerSocket(0)
        @Volatile private var closed = false
        val port: Int get() = socket.localPort
        private val worker = thread(isDaemon = true, name = "mim07-pairing-test") {
            while (!closed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                if (rejectTls) {
                    // Close the TCP connection before the TLS handshake completes.
                    client.close()
                    continue
                }
                client.use {
                    val reader = BufferedReader(InputStreamReader(it.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    val chunked = headers["transfer-encoding"]?.contains("chunked") == true
                    val requestBody = StringBuilder()
                    if (chunked) {
                        // Drain every chunk so closing the socket never resets the
                        // response before the client reads it.
                        while (true) {
                            val sizeLine = reader.readLine() ?: break
                            val size = sizeLine.trim().toIntOrNull(16) ?: break
                            if (size == 0) {
                                reader.readLine()
                                break
                            }
                            val buffer = CharArray(size)
                            var read = 0
                            while (read < size) {
                                val count = reader.read(buffer, read, size - read)
                                if (count <= 0) break
                                read += count
                            }
                            requestBody.append(buffer, 0, read)
                            reader.readLine()
                        }
                    } else if (length > 0) {
                        val buffer = CharArray(length)
                        var read = 0
                        while (read < length) {
                            val count = reader.read(buffer, read, length - read)
                            if (count <= 0) break
                            read += count
                        }
                        requestBody.append(buffer, 0, read)
                    }
                    val bodyText = requestBody.toString()
                    val path = requestLine.split(' ').getOrNull(1).orEmpty()
                    val requestSession = Regex("\"session_id\"\\s*:\\s*\"([^\"]+)\"")
                        .find(bodyText)?.groupValues?.get(1)
                    val (status, body) = when (path) {
                        "/api/v1/server/info" -> {
                            infoRequests.incrementAndGet()
                            if (infoDelayMs > 0) Thread.sleep(infoDelayMs)
                            200 to
                            """{"service":"michi-micro-server","name":"$serverName","server_id":"srv-lab","server_boot_id":"boot-lab","api_version":"v1","michi_id":"rz2gnw8LRcZPMln7OHAknoEL5Dg8TFyJ7utfFKJyPlE","public_key":"F8t5-ytBIPKx7GXkGY1uCLKOgT_rAeSkAIObheGAgM4","identity_scheme":"ed25519-blake3-v1","michi_home_id":"$homeId","tls_ready":$tlsReady,"tls_port":19443,"auth":{"strategy":"$authStrategy","required":true}}"""
                        }
                        "/api/v1/pair/start" -> {
                            pairStarts.incrementAndGet()
                            val session = "11111111-1111-4111-8111-111111111111"
                            startSessions += session
                            200 to """{"session_id":"$session","expires_at":"2099-01-01T00:00:00Z","attempts_remaining":3,"server_michi_id":"${"S".repeat(43)}","server_public_key":"${"P".repeat(43)}"}"""
                        }
                        "/api/v1/pair/confirm" -> {
                            pairConfirms.incrementAndGet()
                            requestSession?.let(confirmSessions::add)
                            if (confirmStatus == 200) {
                                200 to """{"token":"dev-token","expires_in":3600,"device_id":"dev-1","server_id":"srv-lab","refresh_token":"refresh"}"""
                            } else if (confirmStatus == 401) {
                                // `pairConfirm` maps a bare 401 to InvalidCredentials
                                // without reading the body; keep the response complete
                                // so the transport never reports a length mismatch.
                                401 to ""
                            } else if (confirmStatus == 410) {
                                confirmStatus to
                                    """{"error":{"code":"PAIRING_EXPIRED","message":"expired","details":{}}}"""
                            } else {
                                confirmStatus to
                                    """{"error":{"code":"$confirmErrorCode","message":"$confirmErrorMessage","details":{}}}"""
                            }
                        }
                        "/api/v1/playback/state" -> if (playbackStatus == 200) {
                            200 to """{"state":"paused","playing":false}"""
                        } else {
                            playbackStatus to """{"error":{"code":"UNAUTHORIZED","message":"auth","details":{}}}"""
                        }
                        else -> if (path.startsWith("/api/v1/pair/qr/") &&
                            path.endsWith("/claim")
                        ) {
                            qrClaims.incrementAndGet()
                            200 to """{"success":true,"device_token":"claim-token","refresh_token":"claim-refresh","device_id":"dev-claim"}"""
                        } else {
                            404 to "{}"
                        }
                    }
                    val bytes = body.toByteArray()
                    it.getOutputStream().apply {
                        val retryAfter = if (status == 429) "Retry-After: 42\r\n" else ""
                        write(("HTTP/1.1 $status OK\r\nContent-Type: application/json\r\n" +
                            retryAfter +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                            .toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }
        override fun close() {
            closed = true
            runCatching { socket.close() }
        }
    }

    @Test
    fun `micro server offers SERVER_PIN without opening a session during preparation`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                assertEquals(PairingNextAction.SERVER_PIN, prep?.action)
                assertEquals(PairingStrategy.SERVER_CODE, prep?.strategy)
                assertEquals(0, server.pairStarts.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `explicit PIN choice starts one canonical session and confirms it`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                assertEquals(1, server.pairStarts.get())
                assertEquals(PairingFlowPhase.WAITING_FOR_PIN, viewModel.pairingFlow.value.phase)
                assertEquals(PairingNextAction.SERVER_PIN, viewModel.pairingFlow.value.action)

                viewModel.confirmPairing(pin = "1234", peer = peer)
                waitForPairing { viewModel.pairingFlow.value.phase == PairingFlowPhase.PAIRED }
                assertEquals(PairingFlowPhase.PAIRED, viewModel.pairingFlow.value.phase)
                assertEquals(1, server.pairStarts.get())
                assertEquals(1, server.pairConfirms.get())
                assertEquals(server.startSessions.toList(), server.confirmSessions.toList())
            } finally {
                server.close()
            }
        }

    @Test
    fun `a confirm response that arrives after cancel is persisted without activating the server`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200, infoDelayMs = 500)
            try {
                backgroundScope.launch { viewModel.uiState.collect { } }
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }

                var result: Boolean? = null
                var message = ""
                viewModel.confirmReceiverPairing("1234") { ok, text ->
                    result = ok
                    message = text
                }
                // The server already confirmed; the post-confirm reconciliation
                // is suspended in the delayed /server/info read. Cancel while the
                // confirmed credential is still being persisted.
                waitForPairing { server.infoRequests.get() >= 1 }
                viewModel.cancelPairing()
                waitForPairing { runCatching { verify { registry.saveDeviceIfCurrent(any(), any()) } }.isSuccess }

                // KR-15/KR-16: the durable credential is kept, but the cancelled
                // operation cannot activate a server, publish PAIRED or call back
                // into a dialog that now belongs to a newer operation.
                assertNull(result)
                assertEquals("", message)
                assertEquals(PairingFlowPhase.CANCELLED, viewModel.pairingFlow.value.phase)
                assertEquals(SyncConnectionState.DISCONNECTED, viewModel.uiState.value.state)
                assertNull(viewModel.uiState.value.connectedPeer)
                verify { registry.saveDeviceIfCurrent(match { it.deviceToken == "dev-token" }, any()) }
            } finally {
                server.close()
            }
        }

    @Test
    fun `a late confirmation cannot activate a server selected after the cancellation`() =
        runTest(testDispatcher) {
            val serverA = TestHttpServer(homeId = "", playbackStatus = 200, infoDelayMs = 500)
            val serverB = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                backgroundScope.launch { viewModel.uiState.collect { } }
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peerA = DiscoveredPeer(
                    alias = "Server A", ip = "127.0.0.1", port = serverA.port,
                    deviceType = "server", deviceId = "srv-a", authRequired = true,
                )
                val peerB = DiscoveredPeer(
                    alias = "Server B", ip = "127.0.0.1", port = serverB.port,
                    deviceType = "server", deviceId = "srv-b", authRequired = true,
                )
                var readyA = false
                viewModel.beginServerPinPairing(peerA) { success, _ -> readyA = success }
                waitForPairing { readyA }
                var lateResult: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { ok, _ -> lateResult = ok }
                waitForPairing { serverA.infoRequests.get() >= 1 }

                viewModel.cancelPairing()
                var readyB = false
                viewModel.beginServerPinPairing(peerB) { success, _ -> readyB = success }
                waitForPairing { readyB }
                assertEquals(PairingFlowPhase.WAITING_FOR_PIN, viewModel.pairingFlow.value.phase)

                // A's delayed reconciliation finishes only after B is active.
                waitForPairing { runCatching { verify { registry.saveDeviceIfCurrent(any(), any()) } }.isSuccess }
                assertEquals(PairingFlowPhase.WAITING_FOR_PIN, viewModel.pairingFlow.value.phase)
                assertEquals(SyncConnectionState.PAIRING, viewModel.uiState.value.state)
                assertNull(lateResult)
                verify { registry.saveDeviceIfCurrent(match { it.deviceToken == "dev-token" }, any()) }
            } finally {
                serverA.close()
                serverB.close()
            }
        }

    @Test
    fun `a late confirmation whose persistence fails cannot change the cancelled context`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200, infoDelayMs = 500)
            try {
                backgroundScope.launch { viewModel.uiState.collect { } }
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Late Persist Failure", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-late-fail", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var persistAttempted = false
                every { registry.saveDeviceIfCurrent(any(), any()) } answers {
                    persistAttempted = true
                    throw IllegalStateException("secure storage unavailable")
                }
                var result: Boolean? = null
                var message = ""
                viewModel.confirmReceiverPairing("1234") { ok, text ->
                    result = ok
                    message = text
                }
                waitForPairing { server.infoRequests.get() >= 1 }
                viewModel.cancelPairing()
                waitForPairing { persistAttempted }

                assertNull(result)
                assertEquals("", message)
                assertNull(viewModel.uiState.value.error)
                assertEquals(PairingFlowPhase.CANCELLED, viewModel.pairingFlow.value.phase)
                assertEquals(SyncConnectionState.DISCONNECTED, viewModel.uiState.value.state)
                assertNull(viewModel.uiState.value.connectedPeer)
            } finally {
                server.close()
            }
        }

    @Test
    fun `KR21 a bare 404 with an unrelated code is not treated as an expired session`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(
                homeId = "", playbackStatus = 200, confirmStatus = 404,
                confirmErrorCode = "ROUTE_NOT_FOUND",
                confirmErrorMessage = "endpoint missing; legacy text mentioned 410 and expired",
            )
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var confirmed: Boolean? = null
                var message = ""
                viewModel.confirmReceiverPairing("1234") { success, text ->
                    confirmed = success
                    message = text
                }
                waitForPairing { confirmed != null }
                assertEquals(false, confirmed)
                assertEquals(PairingFlowPhase.ERROR, viewModel.pairingFlow.value.phase)
                assertTrue(message.contains("No se pudo completar"))
                assertTrue(!message.contains("expiró"))
                io.mockk.verify(exactly = 0) { registry.saveDeviceIfCurrent(any(), any()) }
            } finally {
                server.close()
            }
        }

    @Test
    fun `KR21 an unrelated server error containing 410 is not treated as an expired session`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(
                homeId = "", playbackStatus = 200, confirmStatus = 500,
                confirmErrorCode = "INTERNAL_ERROR",
                confirmErrorMessage = "backend failed while handling 410 marker",
            )
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var confirmed: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> confirmed = success }
                waitForPairing { confirmed != null }
                assertEquals(false, confirmed)
                assertEquals(PairingFlowPhase.ERROR, viewModel.pairingFlow.value.phase)
            } finally {
                server.close()
            }
        }

    @Test
    fun `home-capable micro is never degraded to SERVER_CODE PIN`() = runTest(testDispatcher) {
        val server = TestHttpServer(homeId = "H".repeat(43), playbackStatus = 200)
        try {
            every { identity.verifyServerIdentity(any(), any()) } returns true
            val peer = DiscoveredPeer(
                alias = "Home Server", ip = "127.0.0.1", port = server.port,
                deviceType = "server", deviceId = "srv-home", authRequired = true,
            )
            var prep: org.michimusic.mobile.sync.PairingPreparation? = null
            viewModel.preparePairingDetailed(peer) { prep = it }
            waitForPairing { prep != null }
            assertEquals(PairingNextAction.HOME_ENROLLMENT_QR, prep?.action)
            assertEquals(PairingStrategy.HOME_MEMBERSHIP, prep?.strategy)
            assertEquals(ServerPinCapability.UNKNOWN, prep?.pinCapability)
            assertTrue(prep?.pinAlternative == true)
            assertEquals(0, server.pairStarts.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun `a home-capable micro exposes an explicit PIN alternative and starts it only when chosen`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "H".repeat(43), playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Home Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-home", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                assertEquals(PairingNextAction.HOME_ENROLLMENT_QR, prep?.action)
                assertEquals(ServerPinCapability.UNKNOWN, prep?.pinCapability)
                assertTrue(prep?.pinAlternative == true)
                assertEquals(0, server.pairStarts.get())

                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                assertEquals(1, server.pairStarts.get())
                assertEquals(PairingFlowPhase.WAITING_FOR_PIN, viewModel.pairingFlow.value.phase)

                viewModel.confirmPairing(pin = "1234", peer = peer)
                waitForPairing { viewModel.pairingFlow.value.phase == PairingFlowPhase.PAIRED }
                assertEquals(1, server.pairConfirms.get())
                assertEquals(server.startSessions.toList(), server.confirmSessions.toList())
            } finally {
                server.close()
            }
        }

    @Test
    fun `a PIN session never reuses a client prepared for another endpoint`() =
        runTest(testDispatcher) {
            val first = TestHttpServer(homeId = "", playbackStatus = 200)
            val second = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val firstPeer = DiscoveredPeer(
                    alias = "First Server", ip = "127.0.0.1", port = first.port,
                    deviceType = "server", deviceId = "srv-first", authRequired = true,
                )
                val secondPeer = DiscoveredPeer(
                    alias = "Second Server", ip = "127.0.0.1", port = second.port,
                    deviceType = "server", deviceId = "srv-second", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(firstPeer) { prep = it }
                waitForPairing { prep != null }
                var firstReady = false
                viewModel.beginServerPinPairing(firstPeer) { success, _ -> firstReady = success }
                waitForPairing { firstReady }
                viewModel.confirmPairing(pin = "1234", peer = firstPeer)
                waitForPairing { viewModel.pairingFlow.value.phase == PairingFlowPhase.PAIRED }

                var secondReady = false
                viewModel.beginServerPinPairing(secondPeer) { success, _ -> secondReady = success }
                waitForPairing { secondReady }

                assertEquals(1, second.pairStarts.get())
                assertEquals(1, first.pairStarts.get())
            } finally {
                first.close()
                second.close()
            }
        }

    @Test
    fun `a PIN session response from a different server identity is refused`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Other Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-other", authRequired = true,
                    michiId = "X".repeat(43),
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { viewModel.pairingFlow.value.phase == PairingFlowPhase.REJECTED }

                assertTrue(!ready)
                assertEquals(1, server.pairStarts.get())
                assertEquals(0, server.pairConfirms.get())
                assertTrue(
                    viewModel.pairingFlow.value.message,
                    viewModel.pairingFlow.value.message.contains("no corresponde"),
                )
            } finally {
                server.close()
            }
        }

    @Test
    fun `a stored token plus public server info is not CONNECTED without a protected operation`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 401)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                every { registry.getDevice("srv-lab") } returns PairedDevice(
                    deviceId = "srv-lab", deviceToken = "legacy-token",
                    lastUrl = "http://127.0.0.1:${server.port}", serverId = "srv-lab",
                )
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                viewModel.preparePairingDetailed(peer) { }
                waitForPairing { viewModel.pairingFlow.value.action != null }
                assertTrue(viewModel.uiState.value.state != SyncConnectionState.CONNECTED)
                assertEquals(PairingNextAction.SERVER_PIN, viewModel.pairingFlow.value.action)
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM01 MM02 MM03 receiver start precedes the code and confirm reuses that session`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Receiver", ip = "127.0.0.1", port = server.port,
                    deviceType = "receiver", deviceId = "rcv-1",
                )
                var ready = false
                viewModel.beginReceiverPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                assertEquals(1, server.pairStarts.get())
                assertEquals(PairingFlowPhase.WAITING_FOR_PIN, viewModel.pairingFlow.value.phase)

                var confirmed: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> confirmed = success }
                waitForPairing { confirmed != null }
                assertEquals(true, confirmed)
                // The code never opens a second session: one start, one confirm,
                // and the confirmed session equals the started one.
                assertEquals(1, server.pairStarts.get())
                assertEquals(1, server.pairConfirms.get())
                assertEquals(server.startSessions.toList(), server.confirmSessions.toList())
                assertEquals(PairingFlowPhase.PAIRED, viewModel.pairingFlow.value.phase)
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM04 duplicate receiver taps open one session and one confirmation`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Receiver", ip = "127.0.0.1", port = server.port,
                    deviceType = "receiver", deviceId = "rcv-2",
                )
                var firstReady = false
                var secondReady = true
                viewModel.beginReceiverPairing(peer) { success, _ -> firstReady = success }
                viewModel.beginReceiverPairing(peer) { success, _ -> secondReady = success }
                assertEquals(false, secondReady)
                waitForPairing { firstReady }
                assertEquals(1, server.pairStarts.get())

                var firstConfirm: Boolean? = null
                var secondConfirm: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> firstConfirm = success }
                viewModel.confirmReceiverPairing("1234") { success, _ -> secondConfirm = success }
                assertEquals(false, secondConfirm)
                waitForPairing { firstConfirm != null }
                assertEquals(1, server.pairConfirms.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM06 a rejected code is actionable and the session can be retried`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200, confirmStatus = 401)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Receiver", ip = "127.0.0.1", port = server.port,
                    deviceType = "receiver", deviceId = "rcv-3",
                )
                var ready = false
                viewModel.beginReceiverPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }

                var rejected: Boolean? = null
                viewModel.confirmReceiverPairing("0000") { success, _ -> rejected = success }
                waitForPairing { rejected != null }
                assertEquals(false, rejected)
                assertTrue(viewModel.pairingFlow.value.toString(), viewModel.pairingFlow.value.message.contains("rechazado"))
                assertEquals(viewModel.pairingFlow.value.toString(), PairingFlowPhase.REJECTED, viewModel.pairingFlow.value.phase)

                // The wrong code did not destroy the session: the human can use
                // the remaining attempts without opening a new pairing session.
                server.confirmStatus = 200
                var accepted: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> accepted = success }
                waitForPairing { accepted != null }
                assertEquals(true, accepted)
                assertEquals(1, server.pairStarts.get())
                assertEquals(2, server.pairConfirms.get())
                assertEquals(1, server.startSessions.toSet().size)
                assertTrue(server.confirmSessions.all { it == server.startSessions.first() })
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM08 legacy UUID QR is claimed publicly and never opens a PIN session`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "ZimaOS Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                viewModel.preparePairingDetailed(peer) { }
                waitForPairing { viewModel.pairingFlow.value.action == PairingNextAction.SERVER_PIN }

                var success: Boolean? = null
                var message = ""
                viewModel.pairWithQr("550e8400-e29b-41d4-a716-446655440099", "9999") { ok, msg ->
                    success = ok
                    message = msg
                }
                waitForPairing { success != null }
                assertTrue(message, success == true)
                assertEquals(1, server.qrClaims.get())
                assertEquals(0, server.pairStarts.get())
                assertEquals(0, server.pairConfirms.get())
                verify { registry.saveDeviceIfCurrent(match { it.deviceToken == "claim-token" }, any()) }
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM08 an invalid QR is rejected before any network call`() = runTest(testDispatcher) {
        var success = true
        var message = ""
        viewModel.pairWithQr("MLINK-1234", "1234") { ok, msg ->
            success = ok
            message = msg
        }
        assertTrue(!success)
        assertTrue(message.isNotBlank())
    }

    @Test
    fun `MM05 cancelling a pending receiver pairing never confirms`() = runTest(testDispatcher) {
        val server = TestHttpServer(homeId = "", playbackStatus = 200)
        try {
            every { identity.verifyServerIdentity(any(), any()) } returns true
            val peer = DiscoveredPeer(
                alias = "Lab Receiver", ip = "127.0.0.1", port = server.port,
                deviceType = "receiver", deviceId = "rcv-4",
            )
            var ready = false
            viewModel.beginReceiverPairing(peer) { success, _ -> ready = success }
            waitForPairing { ready }
            viewModel.cancelPairing()
            assertEquals(PairingFlowPhase.CANCELLED, viewModel.pairingFlow.value.phase)

            var confirmed: Boolean? = null
            viewModel.confirmReceiverPairing("1234") { success, _ -> confirmed = success }
            assertEquals(false, confirmed)
            assertEquals(0, server.pairConfirms.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun `MM05 an expired pairing is reported as expired and cannot be reused`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200, confirmStatus = 410)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Receiver", ip = "127.0.0.1", port = server.port,
                    deviceType = "receiver", deviceId = "rcv-5",
                )
                var ready = false
                viewModel.beginReceiverPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var confirmed: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> confirmed = success }
                waitForPairing { confirmed != null }
                assertEquals(false, confirmed)
                assertEquals(PairingFlowPhase.EXPIRED, viewModel.pairingFlow.value.phase)
                assertTrue(viewModel.pairingFlow.value.message.contains("expiró"))

                var retried: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> retried = success }
                assertEquals(false, retried)
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM05 an administratively cancelled PIN session is terminal and cannot be retried`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(
                homeId = "", playbackStatus = 200, confirmStatus = 404,
                confirmErrorCode = "PAIRING_NOT_FOUND",
                confirmErrorMessage = "pairing session was cancelled by administrator",
            )
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var confirmed: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> confirmed = success }
                waitForPairing { confirmed != null }
                assertEquals(false, confirmed)
                assertEquals(PairingFlowPhase.EXPIRED, viewModel.pairingFlow.value.phase)
                assertTrue(viewModel.pairingFlow.value.message.contains("expiró"))
                io.mockk.verify(exactly = 0) { registry.saveDeviceIfCurrent(any(), any()) }

                // The cancelled session is dropped instead of offering the
                // remaining attempts of a session the server already closed.
                var retried: Boolean? = null
                var retryMessage = ""
                viewModel.confirmReceiverPairing("1234") { success, message ->
                    retried = success
                    retryMessage = message
                }
                assertEquals(false, retried)
                assertTrue(retryMessage.contains("No hay una sesión"))
                assertEquals(1, server.pairConfirms.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM10 a confirmed credential that cannot be stored is a visible error not a stuck confirmation`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                every { registry.saveDeviceIfCurrent(any(), any()) } throws
                    IllegalStateException("encrypted preferences unavailable")
                val peer = DiscoveredPeer(
                    alias = "Lab Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                var ready = false
                viewModel.beginServerPinPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var confirmed: Boolean? = null
                var message = ""
                viewModel.confirmReceiverPairing("1234") { success, detail ->
                    confirmed = success
                    message = detail
                }
                waitForPairing { confirmed != null }
                assertEquals(false, confirmed)
                assertEquals(PairingFlowPhase.ERROR, viewModel.pairingFlow.value.phase)
                assertTrue(message.contains("no se pudo guardar"))
                assertTrue(viewModel.pairingFlow.value.message.contains("no se pudo guardar"))
                assertEquals(1, server.pairConfirms.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `MM11 pairing a second server installs that client as the active transport`() =
        runTest(testDispatcher) {
            val serverA = TestHttpServer(homeId = "", playbackStatus = 200)
            val serverB = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peerA = DiscoveredPeer(
                    alias = "Server A", ip = "127.0.0.1", port = serverA.port,
                    deviceType = "server", deviceId = "srv-a", authRequired = true,
                )
                var readyA = false
                viewModel.beginServerPinPairing(peerA) { success, _ -> readyA = success }
                waitForPairing { readyA }
                var pairedA = false
                viewModel.confirmReceiverPairing("1234") { success, _ -> pairedA = success }
                waitForPairing { pairedA }
                assertEquals(PairingFlowPhase.PAIRED, viewModel.pairingFlow.value.phase)

                val peerB = DiscoveredPeer(
                    alias = "Server B", ip = "127.0.0.1", port = serverB.port,
                    deviceType = "server", deviceId = "srv-b", authRequired = true,
                )
                var readyB = false
                viewModel.beginServerPinPairing(peerB) { success, _ -> readyB = success }
                waitForPairing { readyB }

                val field = SyncViewModel::class.java.getDeclaredField("currentClient")
                field.isAccessible = true
                val active = field.get(viewModel) as org.michimusic.link.LinkClient
                assertEquals("http://127.0.0.1:${serverB.port}", active.baseUrl)
            } finally {
                serverA.close()
                serverB.close()
            }
        }

    @Test
    fun `MM09 an untrusted TLS endpoint is reported explicitly and never downgraded`() =
        runTest(testDispatcher) {
            // A plain HTTP listener on the HTTPS port produces a real TLS
            // failure: Mobile must name it, not fall back to cleartext or PIN.
            val server = TestHttpServer(homeId = "", playbackStatus = 200, rejectTls = true)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab TLS", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-tls", transport = "https",
                    authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                assertEquals(PairingNextAction.BLOCKED_TLS_UNTRUSTED, prep?.action)
                assertEquals(0, server.pairStarts.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-01 real legacy v1 QR claims only against the matching discovered peer`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "R1.7.3 Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                viewModel.preparePairingDetailed(peer) { }
                waitForPairing { viewModel.pairingFlow.value.action == PairingNextAction.SERVER_PIN }
                val payload =
                    """{"michi":"v1","url":"http://127.0.0.1:${server.port}","code":"550e8400-e29b-41d4-a716-446655440099"}"""
                var success: Boolean? = null
                var message = ""
                viewModel.pairWithQr(payload, "9999") { ok, msg ->
                    success = ok
                    message = msg
                }
                waitForPairing { success != null }
                assertTrue(message, success == true)
                assertEquals(1, server.qrClaims.get())
                assertEquals(0, server.pairStarts.get())
                assertEquals(0, server.pairConfirms.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-01 a legacy v1 QR declaring another host or port is rejected before the claim`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "R1.7.3 Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-lab", authRequired = true,
                )
                viewModel.preparePairingDetailed(peer) { }
                waitForPairing { viewModel.pairingFlow.value.action == PairingNextAction.SERVER_PIN }
                val mismatched =
                    """{"michi":"v1","url":"http://127.0.0.1:${server.port + 1}","code":"550e8400-e29b-41d4-a716-446655440099"}"""
                var success = true
                var message = ""
                viewModel.pairWithQr(mismatched, "9999") { ok, msg ->
                    success = ok
                    message = msg
                }
                waitForPairing { message.isNotBlank() }
                assertTrue(!success)
                assertTrue(message.contains("distinto") || message.contains("coincida"))
                assertEquals(0, server.qrClaims.get())
                assertEquals(0, server.pairStarts.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-01 a Home-capable server rejects the legacy v1 QR without claiming`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "H".repeat(43), playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Home Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-home", authRequired = true,
                )
                viewModel.preparePairingDetailed(peer) { }
                waitForPairing { viewModel.pairingFlow.value.action == PairingNextAction.HOME_ENROLLMENT_QR }
                val payload =
                    """{"michi":"v1","url":"http://127.0.0.1:${server.port}","code":"550e8400-e29b-41d4-a716-446655440099"}"""
                var success = true
                var message = ""
                viewModel.pairWithQr(payload, "9999") { ok, msg ->
                    success = ok
                    message = msg
                }
                waitForPairing { message.isNotBlank() }
                assertTrue(!success)
                assertTrue(message.contains("Home"))
                assertEquals(0, server.qrClaims.get())
                assertEquals(0, server.pairStarts.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-02 an existing verified Home session is reused without a new QR`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "H".repeat(43), playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                viewModel.homePairingRouteOverride = { _, _ ->
                    org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_REUSE
                }
                backgroundScope.launch { viewModel.uiState.collect { } }
                val peer = DiscoveredPeer(
                    alias = "Home Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-home", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                advanceUntilIdle()
                assertEquals(PairingNextAction.CONNECTED, prep?.action)
                assertEquals(SyncConnectionState.CONNECTED, viewModel.uiState.value.state)
                assertTrue(!viewModel.pairingFlow.value.message.contains("Escaneá"))
                assertEquals(0, server.pairStarts.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-02 membership without a protected operation is not CONNECTED`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "H".repeat(43), playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                viewModel.homePairingRouteOverride = { _, _ ->
                    org.michimusic.mobile.devices.home.HomePairingRoute.HOME_SESSION_RETRY
                }
                val peer = DiscoveredPeer(
                    alias = "Home Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-home", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                assertEquals(PairingNextAction.HOME_SESSION_RETRY, prep?.action)
                assertTrue(viewModel.uiState.value.state != SyncConnectionState.CONNECTED)
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-02 a revoked Home membership is explicit and never falls back to legacy QR`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "H".repeat(43), playbackStatus = 200)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                viewModel.homePairingRouteOverride = { _, _ ->
                    org.michimusic.mobile.devices.home.HomePairingRoute.HOME_MEMBERSHIP_REVOKED
                }
                val peer = DiscoveredPeer(
                    alias = "Home Micro", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-home", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                assertEquals(PairingNextAction.BLOCKED_MEMBERSHIP_REVOKED, prep?.action)
                assertTrue(viewModel.pairingFlow.value.message.contains("revocada"))
                assertEquals(0, server.pairStarts.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-05 a 429 exposes Retry-After and does not retry aggressively`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(homeId = "", playbackStatus = 200, confirmStatus = 429)
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Lab Receiver", ip = "127.0.0.1", port = server.port,
                    deviceType = "receiver", deviceId = "rcv-429",
                )
                var ready = false
                viewModel.beginReceiverPairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                var rejected: Boolean? = null
                var message = ""
                viewModel.confirmReceiverPairing("1234") { success, msg ->
                    rejected = success
                    message = msg
                }
                waitForPairing { rejected != null }
                assertEquals(false, rejected)
                assertTrue(message, message.contains("42"))
                assertEquals(PairingFlowPhase.REJECTED, viewModel.pairingFlow.value.phase)
                assertEquals(1, server.pairConfirms.get())
            } finally {
                server.close()
            }
        }

    @Test
    fun `M71-02 Home without TLS is blocked with an explicit diagnostic`() = runTest(testDispatcher) {
        val server = TestHttpServer(
            homeId = "H".repeat(43),
            playbackStatus = 200,
            tlsReady = false,
        )
        try {
            every { identity.verifyServerIdentity(any(), any()) } returns true
            val peer = DiscoveredPeer(
                alias = "Home No TLS", ip = "127.0.0.1", port = server.port,
                deviceType = "server", deviceId = "srv-home", authRequired = true,
            )
            var prep: org.michimusic.mobile.sync.PairingPreparation? = null
            viewModel.preparePairingDetailed(peer) { prep = it }
            waitForPairing { prep != null }
            assertEquals(PairingNextAction.BLOCKED_TLS_NOT_CONFIGURED, prep?.action)
            assertTrue(viewModel.pairingFlow.value.message.contains("TLS"))
            assertEquals(0, server.pairStarts.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun `M71-07 a late preparation response cannot overwrite a newer server`() =
        runTest(testDispatcher) {
            val slow = TestHttpServer(
                homeId = "", playbackStatus = 200, infoDelayMs = 600,
                serverName = "Slow Server",
            )
            val fast = TestHttpServer(homeId = "", playbackStatus = 200, serverName = "Fast Server")
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val slowPeer = DiscoveredPeer(
                    alias = "Slow Server", ip = "127.0.0.1", port = slow.port,
                    deviceType = "server", deviceId = "srv-slow", authRequired = true,
                )
                val fastPeer = DiscoveredPeer(
                    alias = "Fast Server", ip = "127.0.0.1", port = fast.port,
                    deviceType = "server", deviceId = "srv-fast", authRequired = true,
                )
                viewModel.preparePairingDetailed(slowPeer) { }
                Thread.sleep(50)
                viewModel.preparePairingDetailed(fastPeer) { }
                waitForPairing {
                    viewModel.pairingFlow.value.serverName == "Fast Server" &&
                        viewModel.pairingFlow.value.action != null
                }
                Thread.sleep(700)
                testDispatcher.scheduler.runCurrent()
                assertEquals("Fast Server", viewModel.pairingFlow.value.serverName)
                assertEquals(PairingNextAction.SERVER_PIN, viewModel.pairingFlow.value.action)
            } finally {
                slow.close()
                fast.close()
            }
        }

    @Test
    fun `R1731 Ed25519 challenge opens a PIN session before asking for the code`() =
        runTest(testDispatcher) {
            val server = TestHttpServer(
                homeId = "",
                playbackStatus = 200,
                authStrategy = "ED25519_CHALLENGE",
            )
            try {
                every { identity.verifyServerIdentity(any(), any()) } returns true
                val peer = DiscoveredPeer(
                    alias = "Challenge Server", ip = "127.0.0.1", port = server.port,
                    deviceType = "server", deviceId = "srv-challenge", authRequired = true,
                )
                var prep: org.michimusic.mobile.sync.PairingPreparation? = null
                viewModel.preparePairingDetailed(peer) { prep = it }
                waitForPairing { prep != null }
                assertEquals(PairingNextAction.ED25519_CHALLENGE, prep?.action)

                var ready = false
                viewModel.beginChallengePairing(peer) { success, _ -> ready = success }
                waitForPairing { ready }
                assertEquals(1, server.pairStarts.get())
                assertEquals(0, server.pairConfirms.get())
                assertEquals(PairingFlowPhase.WAITING_FOR_PIN, viewModel.pairingFlow.value.phase)

                var confirmed: Boolean? = null
                viewModel.confirmReceiverPairing("1234") { success, _ -> confirmed = success }
                waitForPairing { confirmed != null }
                assertEquals(true, confirmed)
                assertEquals(1, server.pairStarts.get())
                assertEquals(1, server.pairConfirms.get())
            } finally {
                server.close()
            }
        }

}
