package org.michimusic.mobile.playback

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.AudioCapabilitiesDto
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueTrackDto
import org.michimusic.link.dto.QueueTransferResponse
import org.michimusic.link.dto.ReceiverSessionCreateResponse
import org.michimusic.link.dto.ReceiverSessionEffectiveDto
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.link.dto.TrackResponseDto
import org.michimusic.player.AudioController
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.PlayerState
import org.michimusic.link.errors.LinkException
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider
import org.michimusic.mobile.devices.aircat.HomeEndpointRebinder
import org.michimusic.mobile.devices.home.HomeSessionAuthority
import kotlinx.coroutines.CoroutineScope

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSessionManagerTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        PlayerDependencies.resetTestingOverrides()
    }

    @After
    fun tearDown() {
        PlayerDependencies.resetTestingOverrides()
        Dispatchers.resetMain()
    }

    /** Integration-test helper: never bypass the production authorization contract. */
    private suspend fun PlaybackSessionManager.approvedQueuePlayback(
        tracks: List<Track>, index: Int = 0,
    ): QueuePlaybackOutcome {
        val initial = requestQueuePlayback(tracks, index)
        return if (initial is QueuePlaybackOutcome.PendingConfirmation) {
            requestQueuePlayback(tracks, index, RemoteQueueAction.REPLACE, initial.confirmation.ticket)
        } else initial
    }

    @Test
    fun testEndpointTypes() {
        val endpoint = PlaybackEndpoint.LocalPhone
        assertTrue(endpoint.isLocal)
        assertEquals("Este teléfono", endpoint.name)
    }

    @Test
    fun `a transient discovery rebind is retried after backoff`() {
        val source = "s".repeat(43)
        val anchor = AirCatHomeAnchor(
            homeId = "h".repeat(43),
            authorityMichiId = "h".repeat(43),
            authorityPublicKeyBase64Url = "a".repeat(43),
            sourceMichiId = source,
            tlsSpkiSha256 = "sha256/test",
            pinnedBaseUrl = "https://old:19743",
        )
        val peers = MutableStateFlow<Map<String, DiscoveredPeer>>(emptyMap())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns peers
        val connectionManager = mockk<ConnectionManager>(relaxed = true)
        every { connectionManager.connectionStates } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        val homeTrust = mockk<AirCatHomeAuthorityProvider>(relaxed = true)
        every { homeTrust.anchorForSource(source) } returns anchor
        val homeSession = mockk<HomeSessionAuthority>(relaxed = true)
        var proofCalls = 0
        var rebinds = 0
        var rebindNow = 0L
        val rebinder = object : HomeEndpointRebinder {
            override fun rebindEndpointIfUnchanged(
                expected: AirCatHomeAnchor,
                newPinnedBaseUrl: String,
            ): Boolean {
                rebinds += 1
                return true
            }
        }
        val manager = PlaybackSessionManager(
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            homeTrust = homeTrust,
            homeSession = homeSession,
            homeEndpointRebinder = rebinder,
            endpointIdentityProver = { _, _ ->
                proofCalls += 1
                if (proofCalls == 1) {
                    Result.failure(LinkException.NetworkError("temporary"))
                } else {
                    Result.success(Unit)
                }
            },
            endpointRebindClock = { rebindNow },
            scope = CoroutineScope(testDispatcher),
            ioDispatcher = testDispatcher,
        )
        val peer = DiscoveredPeer(
            alias = "Server",
            ip = "10.0.2.2",
            deviceId = source,
            michiId = source,
            tlsReady = true,
            tlsPort = 19743,
        )

        testDispatcher.scheduler.advanceUntilIdle()
        peers.value = mapOf(source to peer)
        testDispatcher.scheduler.runCurrent()

        assertEquals(1, proofCalls)
        assertEquals(0, rebinds)

        // No new peer emission: the manager must schedule the bounded retry itself.
        rebindNow += 1_000
        testDispatcher.scheduler.advanceTimeBy(1_000)
        testDispatcher.scheduler.runCurrent()

        assertEquals("The backoff retry must run without a new announcement", 2, proofCalls)
        assertEquals(1, rebinds)
        manager.stopDeviceObservation()
    }

    @Test
    fun `a late proof from an older candidate never overwrites the newer endpoint`() {
        val source = "s".repeat(43)
        val anchor = AirCatHomeAnchor(
            homeId = "h".repeat(43),
            authorityMichiId = "h".repeat(43),
            authorityPublicKeyBase64Url = "a".repeat(43),
            sourceMichiId = source,
            tlsSpkiSha256 = "sha256/test",
            pinnedBaseUrl = "https://old:19743",
        )
        val peers = MutableStateFlow<Map<String, DiscoveredPeer>>(emptyMap())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns peers
        val connectionManager = mockk<ConnectionManager>(relaxed = true)
        every { connectionManager.connectionStates } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        val homeTrust = mockk<AirCatHomeAuthorityProvider>(relaxed = true)
        every { homeTrust.anchorForSource(source) } returns anchor
        val homeSession = mockk<HomeSessionAuthority>(relaxed = true)
        val bGate = CompletableDeferred<Unit>()
        val cGate = CompletableDeferred<Unit>()
        val rebinds = mutableListOf<String>()
        val rebinder = object : HomeEndpointRebinder {
            override fun rebindEndpointIfUnchanged(
                expected: AirCatHomeAnchor,
                newPinnedBaseUrl: String,
            ): Boolean {
                rebinds += newPinnedBaseUrl
                return true
            }
        }
        val manager = PlaybackSessionManager(
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            homeTrust = homeTrust,
            homeSession = homeSession,
            homeEndpointRebinder = rebinder,
            endpointIdentityProver = { _, candidate ->
                if (candidate.contains("10.0.0.2")) bGate.await() else cGate.await()
                Result.success(Unit)
            },
            scope = CoroutineScope(testDispatcher),
            ioDispatcher = testDispatcher,
        )
        fun peer(ip: String) = DiscoveredPeer(
            alias = ip,
            ip = ip,
            deviceId = source,
            michiId = source,
            tlsReady = true,
            tlsPort = 19743,
        )

        testDispatcher.scheduler.advanceUntilIdle()
        peers.value = mapOf("b" to peer("10.0.0.2"))
        testDispatcher.scheduler.runCurrent()
        peers.value = mapOf("b" to peer("10.0.0.2"), "c" to peer("10.0.0.3"))
        testDispatcher.scheduler.runCurrent()

        cGate.complete(Unit)
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("https://10.0.0.3:19743"), rebinds)

        bGate.complete(Unit)
        testDispatcher.scheduler.runCurrent()
        assertEquals("The late older proof must not overwrite C", listOf("https://10.0.0.3:19743"), rebinds)
        manager.stopDeviceObservation()
    }

    @Test
    fun handoffToRemote_transfersQueueAndSelectsRemote() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        
        var stateCalls = 0
        var queueCalls = 0
        coEvery { linkClient.getPlaybackState() } answers {
            stateCalls += 1
            if (stateCalls == 1) Result.success(PlaybackStateDto(playing = false))
            else Result.success(PlaybackStateDto(
                state = "playing", lifecycle = "playing", playing = true, queueIndex = 0,
            ))
        }
        coEvery { linkClient.getQueue() } answers {
            queueCalls += 1
            if (queueCalls == 1) Result.success(org.michimusic.link.dto.QueueDto(tracks = emptyList(), currentIndex = -1))
            else Result.success(org.michimusic.link.dto.QueueDto(
                tracks = listOf(org.michimusic.link.dto.QueueTrackDto("srv_t1", "Test")),
                currentIndex = 0,
                itemIds = listOf("item-1"),
            ))
        }
        coEvery { linkClient.search(any()) } returns Result.success(
            listOf(TrackResponseDto(id = "srv_t1", title = "Test", artist = "Artist")),
        )
        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s1"))

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val track = Track("t1", "Test", "Artist", source = TrackSource.LOCAL)
        dummyStateFlow.value = dummyStateFlow.value.copy(queue = listOf(track))
        
        testDispatcher.scheduler.advanceUntilIdle() // let init flows process
        manager.selectLocalEndpoint()
        
        val endpoint = PlaybackEndpoint("remote_1", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false)
        
        var successResult = false
        var handoffMessage = ""
        manager.handoffTo(endpoint) { success, message ->
            successResult = success
            handoffMessage = message
        }
        
        testDispatcher.scheduler.advanceUntilIdle()
        
        coVerify { linkClient.transferQueue(any()) }
        verify { audioController.pause() }
        
        assertTrue("Handoff debe ser exitoso: $handoffMessage (state=$stateCalls queue=$queueCalls)", successResult)
        assertEquals("Debe marcarse como remoto activo", endpoint, manager.sessionState.value.activeEndpoint)
        assertTrue(manager.sessionState.value.isRemoteActive)
    }

    @Test
    fun handoffToRemote_whenDestinationNeverConfirms_pausesRemoteAndKeepsLocalAudible() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? =
                if (deviceId == "remote_unconfirmed") linkClient else null
        }
        connectionManager.updateState("remote_unconfirmed", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val playerState = MutableStateFlow(PlayerState())
        every { audioController.state } returns playerState
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        coEvery { linkClient.search(any()) } returns Result.success(
            listOf(TrackResponseDto(id = "srv_unconfirmed", title = "Test", artist = "Artist")),
        )
        coEvery { linkClient.getQueue() } returns Result.success(
            org.michimusic.link.dto.QueueDto(tracks = emptyList(), currentIndex = -1),
        )
        coEvery { linkClient.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "paused", playing = false),
        )
        coEvery { linkClient.transferQueue(any()) } returns Result.success(
            QueueTransferResponse(success = true, sessionId = "s_unconfirmed"),
        )
        coEvery { linkClient.sendPlaybackCommand(any()) } returns Result.success("ok")

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
        )
        val track = Track("msf:77", "Test", "Artist", source = TrackSource.LOCAL)
        playerState.value = playerState.value.copy(queue = listOf(track), isPlaying = true)
        testDispatcher.scheduler.advanceUntilIdle()
        manager.selectLocalEndpoint()
        io.mockk.clearMocks(audioController, answers = false)

        var success = true
        var message = ""
        manager.handoffTo(
            PlaybackEndpoint("remote_unconfirmed", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false),
        ) { ok, msg -> success = ok; message = msg }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse("No confirmation must fail the handoff: $message", success)
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertFalse(manager.sessionState.value.isRemoteActive)
        verify(exactly = 0) { audioController.pause() }
        coVerify { linkClient.sendPlaybackCommand("pause") }
    }

    @Test
    fun handoffToRemote_emptyQueueThatNeverPlays_pausesRemoteWithoutSilencingLocal() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? =
                if (deviceId == "remote_empty") linkClient else null
        }
        connectionManager.updateState("remote_empty", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val playerState = MutableStateFlow(PlayerState())
        every { audioController.state } returns playerState
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        coEvery { linkClient.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "paused", playing = false),
        )
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.sendPlaybackCommand("pause") } returns Result.success("ok")

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        manager.selectLocalEndpoint()
        io.mockk.clearMocks(audioController, answers = false)

        var success = true
        manager.handoffTo(
            PlaybackEndpoint("remote_empty", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false),
        ) { ok, _ -> success = ok }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(success)
        verify(exactly = 0) { audioController.pause() }
        coVerify(exactly = 1) { linkClient.sendPlaybackCommand("play") }
        coVerify(exactly = 1) { linkClient.sendPlaybackCommand("pause") }
    }

    @Test
    fun handoffToRemote_trackWithoutVerifiableIdentity_isNeverSentAsRemoteId() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? =
                if (deviceId == "remote_identity") linkClient else null
        }
        connectionManager.updateState("remote_identity", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val playerState = MutableStateFlow(PlayerState())
        every { audioController.state } returns playerState
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        // Same title, different artist: a loose "looks similar" match would
        // silently hand off the wrong track. The exact identity fails.
        coEvery { linkClient.search(any()) } returns Result.success(
            listOf(TrackResponseDto(id = "srv_other", title = "Test", artist = "Other")),
        )

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
        )
        playerState.value = playerState.value.copy(
            queue = listOf(Track(id = "msf:123", title = "Test", artist = "Artist")),
        )
        testDispatcher.scheduler.advanceUntilIdle()
        manager.selectLocalEndpoint()
        io.mockk.clearMocks(audioController, answers = false)

        var success = true
        manager.handoffTo(
            PlaybackEndpoint("remote_identity", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false),
        ) { ok, _ -> success = ok }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(success)
        coVerify(exactly = 0) { linkClient.transferQueue(any()) }
        verify(exactly = 0) { audioController.pause() }
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
    }

    @Test
    fun handoffToRemote_supersededByAnotherController_pausesOrphanWithoutSilencingLocal() {
        val oldClient = mockk<LinkClient>(relaxed = true)
        val newClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = when (deviceId) {
                "remote_old" -> oldClient
                "remote_new" -> newClient
                else -> null
            }
        }
        connectionManager.updateState("remote_old", SyncConnectionState.CONNECTED)
        connectionManager.updateState("remote_new", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val playerState = MutableStateFlow(PlayerState())
        every { audioController.state } returns playerState
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        coEvery { oldClient.search(any()) } returns Result.success(
            listOf(TrackResponseDto(id = "srv_old", title = "Test", artist = "Artist")),
        )
        coEvery { oldClient.getQueue() } returns Result.success(
            org.michimusic.link.dto.QueueDto(tracks = emptyList(), currentIndex = -1),
        )
        coEvery { oldClient.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "paused", playing = false),
        )
        val transferStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        coEvery { oldClient.transferQueue(any()) } coAnswers {
            transferStarted.set(true)
            kotlinx.coroutines.delay(500)
            Result.success(QueueTransferResponse(success = true, sessionId = "s_old"))
        }
        coEvery { oldClient.sendPlaybackCommand(any()) } returns Result.success("ok")

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
        )
        playerState.value = playerState.value.copy(
            queue = listOf(Track("msf:9", "Test", "Artist")),
        )
        testDispatcher.scheduler.advanceUntilIdle()
        manager.selectLocalEndpoint()
        io.mockk.clearMocks(audioController, answers = false)

        var oldSuccess = true
        manager.handoffTo(
            PlaybackEndpoint("remote_old", "Old", EndpointType.DESKTOP_PLAYER, isLocal = false),
        ) { ok, _ -> oldSuccess = ok }
        // Let the handoff reach the destination (and suspend in transferQueue)
        // before a second controller wins the epoch.
        testDispatcher.scheduler.runCurrent()
        assertTrue(transferStarted.get())
        manager.attachRemote(
            PlaybackEndpoint("remote_new", "New", EndpointType.DESKTOP_PLAYER, isLocal = false),
        ) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(oldSuccess)
        coVerify(exactly = 1) { oldClient.sendPlaybackCommand("pause") }
        coVerify(exactly = 0) { oldClient.sendPlaybackCommand("play") }
        verify(exactly = 0) { audioController.pause() }
    }

    @Test
    fun attachRemote_activatesRemoteWithoutTransfer() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_2") linkClient else null
        }
        connectionManager.updateState("remote_2", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val endpoint = PlaybackEndpoint("remote_2", "Remote Node", EndpointType.SERVER, isLocal = false)
        
        var successResult = false
        manager.attachRemote(endpoint) { success, _ ->
            successResult = success
        }
        
        testDispatcher.scheduler.advanceUntilIdle()
        
        assertTrue("Attach debe ser exitoso", successResult)
        assertEquals("Debe cambiar el endpoint activo", endpoint, manager.sessionState.value.activeEndpoint)
        assertTrue(manager.sessionState.value.isRemoteActive)
        
        verify(exactly = 0) { audioController.pause() }
    }

    @Test
    fun switchingRemoteControlBackToPhonePreservesLocalPlayback() {
        val client = mockk<LinkClient>(relaxed = true)
        val connections = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_2") client else null
        }
        connections.updateState("remote_2", SyncConnectionState.CONNECTED)
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns MutableStateFlow(PlayerState(isPlaying = true))
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val manager = PlaybackSessionManager(controller, connections, discovery, registry)
        testDispatcher.scheduler.advanceUntilIdle()
        val host = PlaybackEndpoint("remote_2", "Remote", EndpointType.SERVER,
            isConnected = true, capabilities = setOf("REMOTE_CONTROL"))
        var attached = false
        manager.attachRemote(host) { ok, _ -> attached = ok }
        assertTrue(attached)
        manager.attachLocalControl()
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertTrue(manager.sessionState.value.isPlaying)
        verify(exactly = 0) { controller.pause() }
        coVerify(exactly = 0) { client.transferQueue(any()) }
    }

    @Test
    fun handoffToReceiver_abortsWhenFormatIsUnknown() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        // Format is UNKNOWN (null)
        PlayerDependencies.mockPcmFormatForTesting = null

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        
        var successResult = true
        var message = ""
        manager.handoffTo(receiverEndpoint) { success, msg ->
            successResult = success
            message = msg
        }
        
        testDispatcher.scheduler.advanceUntilIdle()
        
        assertFalse("Handoff debe fallar si el formato es UNKNOWN", successResult)
        assertTrue(message.contains("Esperando formato de audio"))
        coVerify(exactly = 0) { linkClient.createReceiverLiteSession(any()) }
    }

    @Test
    fun handoffToReceiver_doesNotTransferQueue() {
        PlayerDependencies.mockPcmFormatForTesting = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(any()) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s1",
                sessionToken = "tok",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 48000,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 12345L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        
        var successResult = false
        manager.handoffTo(receiverEndpoint) { success, _ ->
            successResult = success
        }
        
        testDispatcher.scheduler.advanceUntilIdle()
        
        coVerify(exactly = 0) { linkClient.transferQueue(any()) }
        assertTrue("Handoff a receiver debe ser exitoso", successResult)
        assertEquals(receiverEndpoint, manager.sessionState.value.activeEndpoint)
    }

    @Test
    fun dynamicFormatChange_duringStreamRenegotiatesReceiverSession() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 44100 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1111L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 48000 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_48000",
                sessionToken = "tok_48000",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 48000,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 2222L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify initial 44.1 kHz session was established
        coVerify(exactly = 1) { linkClient.createReceiverLiteSession(match { it.sampleRate == 44100 }) }

        // Simulate next track starting with 48 kHz format
        formatFlow.value = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify old session was deleted and new 48 kHz session was created
        coVerify(atLeast = 1) { linkClient.deleteReceiverLiteSession("tok_44100") }
        coVerify(exactly = 1) { linkClient.createReceiverLiteSession(match { it.sampleRate == 48000 }) }
    }

    @Test
    fun dynamicFormatChange_toIncompatibleFormat_fallsBackToLocalCleanlyWithReason() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(any()) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1000L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.deleteReceiverLiteSession(any()) } returns Result.success(Unit)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(EndpointType.STREAM_RECEIVER, manager.sessionState.value.activeEndpoint.type)

        // Switch to incompatible 96 kHz track
        formatFlow.value = PcmFormat(sampleRate = 96000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify fallback to local phone with structured error reason
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertFalse(manager.sessionState.value.isRemoteActive)
        assertEquals(StreamErrorReason.FORMAT_UNSUPPORTED, manager.sessionState.value.lastSessionError)
        assertTrue(manager.sessionState.value.statusMessage?.contains("no es compatible") == true)
        coVerify(atLeast = 1) { linkClient.deleteReceiverLiteSession("tok_44100") }
    }

    @Test
    fun dynamicFormatChange_createSessionFailure_tearsDownCleanlyWithReason() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        // First session succeeds, subsequent renegotiation call fails
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 44100 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1000L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 48000 }) } returns Result.failure(
            Exception("Receiver overloaded")
        )
        coEvery { linkClient.deleteReceiverLiteSession(any()) } returns Result.success(Unit)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(EndpointType.STREAM_RECEIVER, manager.sessionState.value.activeEndpoint.type)

        // Switch to 48 kHz track which fails at receiver creation
        formatFlow.value = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify fallback to local phone with structured error reason
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertFalse(manager.sessionState.value.isRemoteActive)
        assertEquals(StreamErrorReason.RECEIVER_NEGOTIATION_FAILED, manager.sessionState.value.lastSessionError)
        coVerify(atLeast = 1) { linkClient.deleteReceiverLiteSession("tok_44100") }
    }

    @Test
    fun dynamicFormatChange_renegotiationFailure_resumesPlaybackWhenWasPlayingTrue() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 44100 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1000L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.deleteReceiverLiteSession(any()) } returns Result.success(Unit)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState(isPlaying = true))
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Switch to incompatible 96 kHz track while wasPlaying was true
        formatFlow.value = PcmFormat(sampleRate = 96000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Playback must resume on local phone
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertEquals(StreamErrorReason.FORMAT_UNSUPPORTED, manager.sessionState.value.lastSessionError)
        verify(atLeast = 1) { audioController.play() }
    }

    @Test
    fun dynamicFormatChange_renegotiationFailure_doesNotPlayWhenWasPlayingFalse() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 44100 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1000L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.deleteReceiverLiteSession(any()) } returns Result.success(Unit)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState(isPlaying = false))
        every { audioController.state } returns dummyStateFlow
        
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Switch to incompatible 96 kHz track while wasPlaying was false
        formatFlow.value = PcmFormat(sampleRate = 96000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Local phone must remain paused
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertEquals(StreamErrorReason.FORMAT_UNSUPPORTED, manager.sessionState.value.lastSessionError)
        verify(exactly = 0) { audioController.play() }
    }

    @Test
    fun dynamicFormatChange_successfulRenegotiation_rebindsSessionAndResumes() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value
        PlayerDependencies.mockResumePcmStreamingResultForTesting = true

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 44100 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1000L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(match { it.sampleRate == 48000 }) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_48000",
                sessionToken = "tok_48000",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 48000,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1001L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.deleteReceiverLiteSession(any()) } returns Result.success(Unit)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState(isPlaying = true))
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Switch to compatible 48 kHz track while playing
        formatFlow.value = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Should remain on remote stream receiver and re-negotiated to 48kHz
        assertEquals(receiverEndpoint, manager.sessionState.value.activeEndpoint)
        assertEquals("s_48000", manager.activeReceiverSessionId)
        assertEquals("tok_48000", manager.activeReceiverSessionToken)
        verify(atLeast = 1) { audioController.play() }
    }

    @Test
    fun streamFailure_neverBlarePhoneSpeaker() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState(isPlaying = true))
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        // Simulate network loss error triggering local endpoint fallback
        manager.selectLocalEndpoint(
            reason = StreamErrorReason.NETWORK_LOST,
            message = "Se perdió la conexión con Michi Stream; reproducción pausada por seguridad",
            resumePlayback = false
        )

        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertEquals(StreamErrorReason.NETWORK_LOST, manager.sessionState.value.lastSessionError)
        assertFalse(manager.sessionState.value.isPlaying)
        // audioController.pause() MUST be called to protect speaker, and play() must NOT be called
        verify(exactly = 1) { audioController.pause() }
        verify(exactly = 0) { audioController.play() }
    }

    @Test
    fun fallback_cleansUpSessionResourcesAndSetsLocalPhone() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        manager.selectLocalEndpoint(
            reason = StreamErrorReason.NETWORK_LOST,
            message = "Conexión perdida con receptor"
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertFalse(manager.sessionState.value.isRemoteActive)
        assertEquals(StreamErrorReason.NETWORK_LOST, manager.sessionState.value.lastSessionError)
        assertEquals("Conexión perdida con receptor", manager.sessionState.value.statusMessage)
    }

    @Test
    fun authoritativeControls_localMode() {
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {}
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )
        
        manager.setRepeatMode(1)
        assertEquals(1, manager.sessionState.value.repeatMode)
        verify { audioController.setRepeatMode(1) }
        
        manager.setShuffleMode(1)
        assertEquals(1, manager.sessionState.value.shuffleMode)
        verify { audioController.setShuffleMode(true) }
        
        manager.skipToQueueIndex(3)
        verify { audioController.skipToQueueIndex(3) }
        
        manager.clearQueue()
        verify { audioController.clearQueue() }

        val testTrack = Track("t_local", "Local Title", "Artist")
        manager.playNow(testTrack)
        verify { audioController.playQueue(listOf(testTrack), 0) }

        manager.playNext(testTrack)
        verify { audioController.playNext(testTrack) }

        manager.addToQueue(testTrack)
        verify { audioController.addToQueue(testTrack) }

        manager.moveQueueItem(0, 1)
        verify { audioController.moveQueueItem(0, 1) }
    }

    @Test
    fun authoritativeControls_remoteMode_routesToClientWithoutTouchingAudioController() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track = Track("track_123", "Remote Track", "Artist")
        val track2 = Track("track_456", "Second Track", "Artist")
        val queueDto1 = org.michimusic.link.dto.QueueDto(
            tracks = listOf(org.michimusic.link.dto.QueueTrackDto(track.id, track.title, track.artist, "", 100, "")),
            currentIndex = 0,
            queueId = "q1",
            queueVersion = 1,
            itemIds = listOf("item-1"),
        )
        val queueDto2 = org.michimusic.link.dto.QueueDto(
            tracks = listOf(
                org.michimusic.link.dto.QueueTrackDto(track.id, track.title, track.artist, "", 100, ""),
                org.michimusic.link.dto.QueueTrackDto(track2.id, track2.title, track2.artist, "", 120, "")
            ),
            currentIndex = 0,
            queueId = "q1",
            queueVersion = 2,
            itemIds = listOf("item-1", "item-2"),
        )
        val playStateDto = org.michimusic.link.dto.PlaybackStateDto(
            state = "playing",
            playing = true,
            queueIndex = 0,
            position = 0L,
            duration = 100_000L
        )

        coEvery { linkClient.sendPlaybackCommand(any(), any(), any()) } returns Result.success("ok")
        coEvery { linkClient.addQueueNext(any(), any(), any(), any()) } returns
            Result.success(org.michimusic.link.dto.QueueAddResponseDto(
                addedItemIds = listOf("item-2"),
                queueId = "q1",
                queueVersion = 2,
            ))
        coEvery { linkClient.reorderQueueItems(any(), any(), any(), any()) } returns Result.success(Unit)
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDto1) andThen Result.success(queueDto1) andThen Result.success(queueDto2)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        // Select remote endpoint
        val remoteEndpoint = PlaybackEndpoint("remote_1", "Remote Server", EndpointType.SERVER, isLocal = false)
        manager.attachRemote(remoteEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(manager.sessionState.value.isRemoteActive)

        // 1. playNow
        manager.playNow(track)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { linkClient.sendPlaybackCommand("play", "", "track_123") }
        verify(exactly = 0) { audioController.playQueue(any(), any()) }

        // 2. playNext
        manager.playNext(track)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { linkClient.addQueueNext(listOf("track_123"), "q1", any(), null) }
        verify(exactly = 0) { audioController.playNext(any()) }
        assertTrue(manager.sessionState.value.queue.any { it.id == track.id })

        // 3. addToQueue
        manager.addToQueue(track2)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { linkClient.addQueueNext(listOf("track_456"), any(), any(), any()) }
        verify(exactly = 0) { audioController.addToQueue(any()) }
        assertTrue(manager.sessionState.value.queue.any { it.id == track2.id })

        // 4. moveQueueItem
        manager.moveQueueItem(0, 1)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { linkClient.reorderQueueItems(listOf("item-2", "item-1"), "q1", 2L, null) }
        verify(exactly = 0) { audioController.moveQueueItem(any(), any()) }

        // 5. playQueue in Remote Mode with Remote-playable track:
        val remotePlayableTrack = Track("srv_track_99", "Server Song", "Artist", source = TrackSource.STREAMING)
        manager.playQueue(listOf(remotePlayableTrack), 0)
        testDispatcher.scheduler.advanceUntilIdle()
        manager.pendingQueueConfirmation.value?.let {
            manager.resolvePendingQueueConfirmation(RemoteQueueAction.REPLACE)
            testDispatcher.scheduler.advanceUntilIdle()
        }
        coVerify { linkClient.transferQueue(match { it.trackIds == listOf("srv_track_99") && it.currentIndex == 0 }) }
        verify(exactly = 0) { audioController.playQueue(any(), any()) }

        // 6. playQueue in Remote Mode with local-only track:
        val localOnlyTrack = Track("local_100", "Local File", "Artist", source = TrackSource.LOCAL, filepath = "/sdcard/Music/test.mp3")
        manager.playQueue(listOf(localOnlyTrack), 0)
        testDispatcher.scheduler.advanceUntilIdle()
        verify(exactly = 0) { audioController.playQueue(any(), any()) }
        assertTrue(manager.sessionState.value.statusMessage?.contains("Pista local no disponible") == true)
    }

    @Test
    fun playQueue_localMode_invokesAudioControllerPlayQueue() {
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {}
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val track = Track("track_local_1", "Local Song", "Artist")
        manager.playQueue(listOf(track), 0)
        verify(exactly = 1) { audioController.playQueue(listOf(track), 0) }
    }

    @Test
    fun handoffToLocal_whenPlaying_pausesRemoteAndPreservesPlayingIntent() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand(any()) } returns Result.success("ok")
        coEvery { linkClient.sendPlaybackCommand(any(), any(), any()) } returns Result.success("ok")
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_host_1") linkClient else null
        }
        connectionManager.updateState("remote_host_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val remoteEndpoint = PlaybackEndpoint("remote_host_1", "Remote Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false)
        manager.attachRemote(remoteEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Set remote playing
        manager.play()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(manager.sessionState.value.isPlaying)

        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, _ ->
            assertTrue(success)
        }
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { linkClient.sendPlaybackCommand("pause") }
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertFalse(manager.sessionState.value.isRemoteActive)
        assertEquals(PlaybackTransitionIntent.USER_HANDOFF_TO_PHONE, manager.sessionState.value.lastTransitionIntent)
        verify(atLeast = 1) { audioController.play() }
    }

    @Test
    fun playQueue_michStreamReceiver_routesThroughAudioControllerForBothLocalAndRemote() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_receiver_1") linkClient else null
        }
        connectionManager.updateState("stream_receiver_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val streamEndpoint = PlaybackEndpoint(
            id = "stream_receiver_1",
            name = "Michi Stream Box",
            type = EndpointType.STREAM_RECEIVER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT")
        )
        manager.handoffTo(streamEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        val localTrack = Track("loc_1", "Local Song", "Artist", source = TrackSource.LOCAL, filepath = "/path/test.flac")
        val streamTrack = Track("str_2", "Stream Song", "Artist", source = TrackSource.STREAMING)
        val queue = listOf(localTrack, streamTrack)

        manager.playQueue(queue, 0)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { audioController.playQueue(queue, 0) }
        coVerify(exactly = 0) { linkClient.transferQueue(any()) }
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand(any(), any(), any()) }
    }

    @Test
    fun playQueue_remotePlaybackHost_transfersQueueFullSemantics() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s1"))
        coEvery { linkClient.sendPlaybackCommand(any()) } returns Result.success("ok")
        coEvery { linkClient.sendPlaybackCommand(any(), any(), any()) } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(org.michimusic.link.dto.PlaybackStateDto(state = "playing", playing = true))
        coEvery { linkClient.getQueue() } returns Result.success(org.michimusic.link.dto.QueueDto(tracks = emptyList(), currentIndex = 0))

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "desktop_host_1") linkClient else null
        }
        connectionManager.updateState("desktop_host_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val hostEndpoint = PlaybackEndpoint(
            id = "desktop_host_1",
            name = "Desktop Studio",
            type = EndpointType.DESKTOP_PLAYER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LIBRARY_SYNC")
        )
        manager.attachRemote(hostEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        val remoteTracks = listOf(
            Track("srv_1", "Song 1", "Artist", source = TrackSource.STREAMING),
            Track("srv_2", "Song 2", "Artist", source = TrackSource.STREAMING)
        )

        manager.playQueue(remoteTracks, 1)
        testDispatcher.scheduler.advanceUntilIdle()
        manager.pendingQueueConfirmation.value?.let {
            manager.resolvePendingQueueConfirmation(RemoteQueueAction.REPLACE)
            testDispatcher.scheduler.advanceUntilIdle()
        }

        coVerify(exactly = 1) {
            linkClient.transferQueue(match {
                it.trackIds == listOf("srv_1", "srv_2") &&
                    it.currentIndex == 1 &&
                    it.source == "mobile_queue"
            })
        }
        verify(exactly = 0) { audioController.playQueue(any(), any()) }
    }

    @Test
    fun playQueue_remotePlaybackHost_whenTransferFails_doesNotFallBackToPlayTrackAndReportsFailure() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.getPlaybackState() } returns Result.success(PlaybackStateDto())
        coEvery { linkClient.getQueue() } returns Result.success(org.michimusic.link.dto.QueueDto())
        coEvery { linkClient.transferQueue(any()) } returns Result.failure(java.io.IOException("Queue transfer rejected"))
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "desktop_host_1") linkClient else null
        }
        connectionManager.updateState("desktop_host_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val hostEndpoint = PlaybackEndpoint(
            id = "desktop_host_1",
            name = "Desktop Studio",
            type = EndpointType.DESKTOP_PLAYER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL")
        )
        manager.attachRemote(hostEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        val remoteTracks = listOf(
            Track("srv_1", "Song 1", "Artist", source = TrackSource.STREAMING),
            Track("srv_2", "Song 2", "Artist", source = TrackSource.STREAMING)
        )

        manager.playQueue(remoteTracks, 0)
        testDispatcher.scheduler.advanceUntilIdle()

        // K46D-39: Must NOT silently fall back to play_track
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play_track", any(), any()) }
        val lastCmd = manager.sessionState.value.lastRemoteCommand
        assertTrue(lastCmd?.status == RemoteCommandStatus.DISCONNECTED || lastCmd?.status == RemoteCommandStatus.REJECTED || lastCmd?.status == RemoteCommandStatus.FAILED)
        assertFalse("Should not be CONFIRMED", lastCmd?.status == RemoteCommandStatus.CONFIRMED)
    }

    @Test
    fun playQueue_remotePlaybackHost_whenPlayCommandFails_reportsFailure() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.getPlaybackState() } returns Result.success(PlaybackStateDto())
        coEvery { linkClient.getQueue() } returns Result.success(org.michimusic.link.dto.QueueDto())
        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.failure(java.io.IOException("Play command failed"))

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "desktop_host_1") linkClient else null
        }
        connectionManager.updateState("desktop_host_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val hostEndpoint = PlaybackEndpoint(
            id = "desktop_host_1",
            name = "Desktop Studio",
            type = EndpointType.DESKTOP_PLAYER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL")
        )
        manager.attachRemote(hostEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        val remoteTracks = listOf(
            Track("srv_1", "Song 1", "Artist", source = TrackSource.STREAMING),
            Track("srv_2", "Song 2", "Artist", source = TrackSource.STREAMING)
        )

        manager.playQueue(remoteTracks, 0)
        testDispatcher.scheduler.advanceUntilIdle()

        val lastCmd = manager.sessionState.value.lastRemoteCommand
        assertFalse("Should not be CONFIRMED when play command failed", lastCmd?.status == RemoteCommandStatus.CONFIRMED)
        assertTrue(lastCmd?.status == RemoteCommandStatus.DISCONNECTED || lastCmd?.status == RemoteCommandStatus.REJECTED || lastCmd?.status == RemoteCommandStatus.FAILED)
    }


    @Test
    fun rtpError_pausesLocalOutputBeforeReleasingMuteAndSetsRtpFailureIntent() {
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState(isPlaying = true))
        every { audioController.state } returns dummyStateFlow

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {}
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        manager.selectLocalEndpoint(
            reason = StreamErrorReason.NETWORK_LOST,
            message = "RTP error",
            resumePlayback = false,
            intent = PlaybackTransitionIntent.RTP_FAILURE
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        assertEquals(PlaybackTransitionIntent.RTP_FAILURE, manager.sessionState.value.lastTransitionIntent)
        assertEquals(StreamErrorReason.NETWORK_LOST, manager.sessionState.value.lastSessionError)
        verify(exactly = 1) { audioController.pause() }
        verify(exactly = 0) { audioController.play() }
    }

    @Test
    fun handoffToLocal_whenRemotePauseFails_abortsWithoutStartingLocalAudio() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand("pause") } returns Result.failure(java.io.IOException("Remote connection lost"))
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_host_1") linkClient else null
        }
        connectionManager.updateState("remote_host_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val remoteEndpoint = PlaybackEndpoint("remote_host_1", "Remote Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false)
        manager.attachRemote(remoteEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Set remote playing
        manager.play()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(manager.sessionState.value.isPlaying)

        var callbackSuccess = true
        var callbackMessage = ""
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }
        testDispatcher.scheduler.advanceUntilIdle()

        // MUST fail safely without starting local audio
        assertFalse("Handoff should have failed when remote pause failed", callbackSuccess)
        verify(exactly = 0) { audioController.play() }
        verify(exactly = 0) { audioController.playQueue(any(), any()) }
        assertTrue(manager.sessionState.value.isRemoteActive)
    }

    @Test
    fun handoffToLocal_whenStreamReceiverPauseFails_abortsWithoutStartingLocalAudio() {
        val formatFlow = MutableStateFlow<PcmFormat?>(PcmFormat(sampleRate = 44100, channels = 2, bitDepth = 16, codec = "pcm_s16le"))
        PlayerDependencies.mockPcmFormatFlow = formatFlow
        PlayerDependencies.mockPcmFormatForTesting = formatFlow.value

        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.50:8400"
        coEvery { linkClient.getServerInfo() } returns Result.success(
            ServerInfoDto(
                server = "stream_1",
                audio = AudioCapabilitiesDto(
                    transports = listOf("rtp_udp"),
                    codecs = listOf("pcm_s16le"),
                    sampleRates = listOf(44100, 48000),
                    bitDepths = listOf(16),
                    channels = listOf(2),
                    packetMs = listOf(10),
                    payloadTypes = listOf(97)
                )
            )
        )
        coEvery { linkClient.createReceiverLiteSession(any()) } returns Result.success(
            ReceiverSessionCreateResponse(
                sessionId = "s_44100",
                sessionToken = "tok_44100",
                leaseSeconds = 30,
                effective = ReceiverSessionEffectiveDto(
                    transport = "rtp_udp",
                    codec = "pcm_s16le",
                    sampleRate = 44100,
                    bitDepth = 16,
                    channels = 2,
                    packetMs = 10,
                    bufferMs = 120,
                    payloadType = 97,
                    ssrc = 1000L,
                    streamPort = 5004,
                    volume = 70
                )
            )
        )
        coEvery { linkClient.patchReceiverLiteSession(any(), any()) } returns Result.failure(java.io.IOException("Stream error"))
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "stream_1") linkClient else null
        }
        connectionManager.updateState("stream_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        val dummyStateFlow = MutableStateFlow(PlayerState())
        every { audioController.state } returns dummyStateFlow

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val streamEndpoint = PlaybackEndpoint("stream_1", "Michi Stream", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("AUDIO_OUTPUT"))
        manager.handoffTo(streamEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(EndpointType.STREAM_RECEIVER, manager.sessionState.value.activeEndpoint.type)

        var callbackSuccess = true
        var callbackMessage = ""
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, msg ->
            callbackSuccess = success
            callbackMessage = msg
        }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse("Handoff should fail when stream pause fails", callbackSuccess)
        verify(exactly = 0) { audioController.play() }
        assertEquals(EndpointType.STREAM_RECEIVER, manager.sessionState.value.activeEndpoint.type)
    }

    @Test
    fun requestQueuePlayback_whenHostStateIsPaused_returnsAcceptedNotConfirmed() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val trackDto = org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1", artist = "Artist 1", duration = 180_000L)
        val playStateDto = PlaybackStateDto(
            playing = false, // Host reports paused!
            queueIndex = 0,
            trackId = "srv_1",
            position = 0L,
            duration = 180_000L
        )
        val queueDto = org.michimusic.link.dto.QueueDto(tracks = listOf(trackDto), currentIndex = 0)

        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDto)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track), 0)

        assertTrue("Expected Accepted when host is paused, but got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        val accepted = outcome as QueuePlaybackOutcome.Accepted
        assertTrue("Message should explain paused state: ${accepted.message}", accepted.message.contains("pausa", ignoreCase = true))
    }

    @Test
    fun requestQueuePlayback_whenQueueMismatch_returnsAcceptedNotConfirmed() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val track2 = Track(id = "srv_2", title = "Song 2", artist = "Artist 1", filepath = "http://srv/2", source = TrackSource.STREAMING)
        val playStateDto = PlaybackStateDto(
            playing = true,
            queueIndex = 0,
            trackId = "srv_1",
            position = 0L,
            duration = 180_000L
        )
        // Host queue returns only 1 track when 2 were transferred
        val queueDto = org.michimusic.link.dto.QueueDto(tracks = listOf(org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1")), currentIndex = 0)

        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDto)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1, track2), 0)

        assertTrue("Expected Accepted on queue mismatch, but got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        val accepted = outcome as QueuePlaybackOutcome.Accepted
        assertTrue("Message should explain queue length mismatch: ${accepted.message}", accepted.message.contains("longitud de cola no coincide", ignoreCase = true))
    }

    @Test
    fun requestQueuePlayback_whenHostPlayingAndQueueMatches_returnsConfirmed() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val trackDto = org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1", artist = "Artist 1", duration = 180_000L)
        val playStateDto = PlaybackStateDto(
            playing = true,
            queueIndex = 0,
            trackId = "srv_1",
            position = 0L,
            duration = 180_000L
        )
        val queueDto = org.michimusic.link.dto.QueueDto(tracks = listOf(trackDto), currentIndex = 0)

        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDto)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1), 0)

        assertTrue("Expected Confirmed, but got $outcome", outcome is QueuePlaybackOutcome.Confirmed)
        assertEquals(targetEp.id, outcome.endpointId)
        assertEquals(manager.currentSessionEpoch, outcome.epoch)
    }

    @Test
    fun requestQueuePlayback_whenHostReportsDifferentTrackId_returnsAcceptedNotConfirmed() = kotlinx.coroutines.test.runTest {
        // K48-01: Host has correct queue and queueIndex=0, but is still playing a different track (trackId = srv_other)
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val trackDto = org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1", artist = "Artist 1", duration = 180_000L)
        val playStateDto = PlaybackStateDto(
            playing = true,
            queueIndex = 0,
            trackId = "srv_other", // Different track ID!
            position = 0L,
            duration = 180_000L
        )
        val queueDto = org.michimusic.link.dto.QueueDto(tracks = listOf(trackDto), currentIndex = 0)

        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDto)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1), 0)

        assertTrue("Expected Accepted when trackId mismatches, but got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        val accepted = outcome as QueuePlaybackOutcome.Accepted
        assertTrue("Message should indicate active track mismatch: ${accepted.message}", accepted.message.contains("no coincide con pista solicitada", ignoreCase = true))
    }

    @Test
    fun requestQueuePlayback_whenEndpointSwitchedDuringTransfer_abortsAndReturnsObsolete() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        // Preflight must have a real, empty host snapshot before mutation.
        coEvery { linkClient.getPlaybackState() } returns Result.success(PlaybackStateDto())
        coEvery { linkClient.getQueue() } returns Result.success(org.michimusic.link.dto.QueueDto())
        // When transferQueue is executed, simulate user immediately switching to local phone
        coEvery { linkClient.transferQueue(any()) } answers {
            manager.selectLocalEndpoint()
            Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        }

        val outcome = manager.requestQueuePlayback(listOf(track), 0)

        assertTrue("Expected Obsolete when endpoint switched during transfer, got $outcome", outcome is QueuePlaybackOutcome.Obsolete)
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
    }

    @Test
    fun sessionEpoch_incrementsOnTransitions() {
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = mockk(relaxed = true)
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val ep1 = manager.currentSessionEpoch
        manager.attachRemote(PlaybackEndpoint("remote_1", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false)) { _, _ -> }
        val ep2 = manager.currentSessionEpoch
        assertTrue(ep2 > ep1)

        manager.selectLocalEndpoint()
        val ep3 = manager.currentSessionEpoch
        assertTrue(ep3 > ep2)
    }

    @Test
    fun requestQueuePlayback_withExtraTracksInRemote_isAcceptedNotConfirmed() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)

        val qTrack1 = QueueTrackDto(trackId = "srv_1", title = "Song 1", artist = "Artist 1")
        val qTrackExtra = QueueTrackDto(trackId = "srv_extra", title = "Extra Song", artist = "Artist 1")

        val playStateDto = PlaybackStateDto(playing = true, queueIndex = 0, trackId = "srv_1")
        val queueDtoWithExtra = org.michimusic.link.dto.QueueDto(tracks = listOf(qTrack1, qTrackExtra), currentIndex = 0)

        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDtoWithExtra)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1), 0)

        // K47-01: Must NOT be Confirmed when remote queue has extra tracks! Must be Accepted.
        assertTrue("Expected Accepted (not Confirmed) due to extra tracks, got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        assertEquals(RemoteCommandStatus.ACCEPTED, manager.sessionState.value.lastRemoteCommand?.status)
    }

    @Test
    fun requestQueuePlayback_withPermutedTracksInRemote_isAcceptedNotConfirmed() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val track2 = Track(id = "srv_2", title = "Song 2", artist = "Artist 2", filepath = "http://srv/2", source = TrackSource.STREAMING)

        val qTrack1 = QueueTrackDto(trackId = "srv_1", title = "Song 1", artist = "Artist 1")
        val qTrack2 = QueueTrackDto(trackId = "srv_2", title = "Song 2", artist = "Artist 2")

        // Permuted queue on remote
        val playStateDto = PlaybackStateDto(playing = true, queueIndex = 0, trackId = "srv_2")
        val permutedQueueDto = org.michimusic.link.dto.QueueDto(tracks = listOf(qTrack2, qTrack1), currentIndex = 0)

        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(permutedQueueDto)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1, track2), 0)

        // K47-01: Must NOT be Confirmed when remote queue is permuted!
        assertTrue("Expected Accepted (not Confirmed) due to permuted order, got $outcome", outcome is QueuePlaybackOutcome.Accepted)
    }

    @Test
    fun requestQueuePlayback_whenConcurrentCommandIssued_cancelsPreviousOperationAndReturnsObsolete() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val track2 = Track(id = "srv_2", title = "Song 2", artist = "Artist 2", filepath = "http://srv/2", source = TrackSource.STREAMING)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_1") linkClient else null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"))
        manager.attachRemote(targetEp) { _, _ -> }

        val qTrack2 = QueueTrackDto(trackId = "srv_2", title = "Song 2", artist = "Artist 2")
        val playStateDto = PlaybackStateDto(playing = true, queueIndex = 0, trackId = "srv_2")
        val queueDto = org.michimusic.link.dto.QueueDto(tracks = listOf(qTrack2), currentIndex = 0)
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(playStateDto)
        coEvery { linkClient.getQueue() } returns Result.success(queueDto)

        // When command 1 executes transferQueue, simulate command 2 preempting it
        val preempted = java.util.concurrent.atomic.AtomicBoolean(false)
        coEvery { linkClient.transferQueue(any()) } coAnswers {
            if (preempted.compareAndSet(false, true)) {
                // New command starts immediately
                manager.approvedQueuePlayback(listOf(track2), 0)
            }
            Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        }

        val outcome1 = manager.approvedQueuePlayback(listOf(track1), 0)

        // K47-06: Preempted operation 1 must be Obsolete
        assertTrue("Expected Obsolete when command 1 was preempted, got $outcome1", outcome1 is QueuePlaybackOutcome.Obsolete)
    }
}

