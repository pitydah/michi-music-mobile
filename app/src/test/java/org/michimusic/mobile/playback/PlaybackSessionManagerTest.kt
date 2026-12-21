package org.michimusic.mobile.playback

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.QueueEntry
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
import org.michimusic.player.PlaybackStatus
import org.michimusic.player.UI9LocalControlResult
import org.michimusic.player.UI9RelativeControlReceipt

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSessionManagerTest {

    private val testDispatcher = StandardTestDispatcher()
    private val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    // Every manager owns endless collectors. Tests must cancel their scope
    // explicitly so a later class never inherits a suspended Main continuation.
    private val testScope = CoroutineScope(
        SupervisorJob() + testDispatcher + CoroutineExceptionHandler { _, throwable -> uncaught += throwable },
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        PlayerDependencies.resetTestingOverrides()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        runCatching { testDispatcher.scheduler.advanceUntilIdle() }
        try {
            PlayerDependencies.resetTestingOverrides()
        } finally {
            Dispatchers.resetMain()
        }
        if (uncaught.isNotEmpty()) {
            throw AssertionError("Unexpected coroutine failure", uncaught.first())
        }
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
    fun ui9HostTransportPreservesFifoAndSkipsRevokedEpoch() {
        val client = mockk<LinkClient>(relaxed = true)
        val connection = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "ui9_host") client else null
        }
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns MutableStateFlow(PlayerState())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        coEvery { client.getPlaybackState() } returns Result.success(PlaybackStateDto(state = "paused"))
        coEvery { client.getQueue() } returns Result.success(org.michimusic.link.dto.QueueDto(tracks = emptyList(), currentIndex = -1))
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val trace = mutableListOf<String>()
        coEvery { client.sendPlaybackCommand("next", any()) } coAnswers {
            trace += "next"
            if (trace.size == 1) release.await()
            Result.success("ok")
        }
        coEvery { client.sendPlaybackCommand("previous", any()) } coAnswers {
            trace += "previous"
            Result.success("ok")
        }
        val manager = PlaybackSessionManager(controller, connection, discovery, registry,
            ioDispatcher = testDispatcher, scope = testScope)
        testDispatcher.scheduler.runCurrent()
        val field = PlaybackSessionManager::class.java.getDeclaredField("_sessionState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val state = field.get(manager) as MutableStateFlow<PlaybackSessionState>
        val endpoint = PlaybackEndpoint("ui9_host", "Host", EndpointType.SERVER, isConnected = true)
        state.value = state.value.copy(activeEndpoint = endpoint, isRemoteActive = true)
        manager.skipNext()
        manager.skipNext()
        manager.skipPrevious()
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("next"), trace)
        release.complete(Unit)
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("next", "next", "previous"), trace)
        assertEquals(RemoteCommandStatus.ACCEPTED, state.value.lastRemoteCommand?.status)
        manager.skipNext()
        manager.nextSessionEpoch()
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("next", "next", "previous"), trace)
        verify(exactly = 0) { controller.skipNext() }
        verify(exactly = 0) { controller.skipPrevious() }
    }

    @Test
    fun testEndpointTypes() {
        val endpoint = PlaybackEndpoint.LocalPhone
        assertTrue(endpoint.isLocal)
        assertEquals("Este teléfono", endpoint.name)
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
        
        val hash = "ab".repeat(32)
        var transferred = false
        coEvery { linkClient.getPlaybackState() } answers {
            if (transferred) Result.success(PlaybackStateDto(state = "paused", playing = false, trackId = "srv_t1",
                queueIndex = 0, queueSize = 1, queueId = "queue-1", currentIndex = 0))
            else Result.success(PlaybackStateDto(playing = false))
        }
        coEvery { linkClient.getQueue() } answers {
            if (transferred) Result.success(org.michimusic.link.dto.QueueDto(
                tracks = listOf(org.michimusic.link.dto.QueueTrackDto(trackId = "srv_t1")),
                currentIndex = 0, queueId = "queue-1"))
            else Result.success(org.michimusic.link.dto.QueueDto(tracks = emptyList(), currentIndex = -1))
        }
        coEvery { linkClient.search(any()) } returns Result.success(listOf(TrackResponseDto(
            id = "srv_t1", title = "Test", contentHash = hash)))
        coEvery { linkClient.transferQueue(any()) } answers {
            transferred = true
            Result.success(QueueTransferResponse(success = true, sessionId = "s1"))
        }

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            scope = testScope,
        )
        
        val track = Track("t1", "Test", "Artist", source = TrackSource.LOCAL, contentHash = hash)
        dummyStateFlow.value = dummyStateFlow.value.copy(queue = listOf(track))
        
        testDispatcher.scheduler.advanceUntilIdle() // let init flows process
        manager.selectLocalEndpoint()
        
        val endpoint = PlaybackEndpoint("remote_1", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        
        var successResult = false
        manager.handoffTo(endpoint) { success, _ ->
            successResult = success
        }
        
        testDispatcher.scheduler.advanceUntilIdle()
        
        coVerify { linkClient.transferQueue(any()) }
        verify { audioController.pause() }
        
        assertTrue("Handoff debe ser exitoso", successResult)
        assertEquals("Debe marcarse como remoto activo", endpoint, manager.sessionState.value.activeEndpoint)
        assertTrue(manager.sessionState.value.isRemoteActive)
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
            registry = registry,
            scope = testScope,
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
        val manager = PlaybackSessionManager(controller, connections, discovery, registry, scope = testScope)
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
    fun ui9QueuedRemoteSelectionCannotBecomeLocalPlaybackAfterOutputSwitch() {
        val client = mockk<LinkClient>(relaxed = true)
        val connections = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_2") client else null
        }
        connections.updateState("remote_2", SyncConnectionState.CONNECTED)
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns MutableStateFlow(PlayerState())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val manager = PlaybackSessionManager(controller, connections, discovery, registry, scope = testScope)
        testDispatcher.scheduler.runCurrent()
        val host = PlaybackEndpoint("remote_2", "Remote", EndpointType.SERVER,
            isConnected = true, capabilities = setOf("REMOTE_CONTROL"))
        var attached = false
        manager.attachRemote(host) { ok, _ -> attached = ok }
        assertTrue(attached)
        manager.playQueue(listOf(Track("srv_t1", "Track", "Artist", source = TrackSource.STREAMING)), 0)
        // StandardTestDispatcher has not executed the queued request yet.
        manager.attachLocalControl()
        testDispatcher.scheduler.runCurrent()
        verify(exactly = 0) { controller.playQueue(any(), any()) }
        coVerify(exactly = 0) { controller.requestVerifiedQueue(any(), any(), any()) }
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
            registry = registry,
            scope = testScope,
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
        coVerify(exactly = 0) { linkClient.createReceiverLiteSessionOwned(any(), any()) }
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
        coEvery { linkClient.createReceiverLiteSessionOwned(any(), any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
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
        val generation = manager.activeRtpSenderGeneration
        assertTrue("RTP sender generation must be bound after successful start", generation > 0L)
        assertEquals(generation, manager.getRtpMetrics().senderGeneration)
        assertEquals(12345L, manager.getRtpMetrics().ssrc)
        assertEquals(12345L, manager.activeReceiverRtpSsrc)
        manager.selectLocalEndpoint()
        testDispatcher.scheduler.runCurrent()
        assertEquals(0L, manager.activeRtpSenderGeneration)
        assertFalse(manager.getRtpMetrics().isActive)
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 44100 }, any()) } returns Result.success(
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 48000 }, any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
        )
        
        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify initial 44.1 kHz session was established
        coVerify(exactly = 1) { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 44100 }, any()) }

        // Simulate next track starting with 48 kHz format
        formatFlow.value = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify old session was deleted and new 48 kHz session was created
        coVerify(atLeast = 1) { linkClient.deleteReceiverLiteSession("tok_44100") }
        coVerify(exactly = 1) { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 48000 }, any()) }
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
        coEvery { linkClient.createReceiverLiteSessionOwned(any(), any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 44100 }, any()) } returns Result.success(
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 48000 }, any()) } returns Result.failure(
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
            registry = registry,
            scope = testScope,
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 44100 }, any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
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
        verify(atLeast = 1) { audioController.resumeAutomatically() }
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 44100 }, any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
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
        verify(exactly = 0) { audioController.resumeAutomatically() }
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 44100 }, any()) } returns Result.success(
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
        coEvery { linkClient.createReceiverLiteSessionOwned(match { it.sampleRate == 48000 }, any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
        )

        val receiverEndpoint = PlaybackEndpoint("stream_1", "Michi Stream Receiver", EndpointType.STREAM_RECEIVER, isLocal = false, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"))
        manager.handoffTo(receiverEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        val firstGeneration = manager.activeRtpSenderGeneration
        assertTrue("Initial RTP sender generation must be bound", firstGeneration > 0L)
        assertEquals(firstGeneration, manager.getRtpMetrics().senderGeneration)

        // Switch to compatible 48 kHz track while playing
        formatFlow.value = PcmFormat(sampleRate = 48000, channels = 2, bitDepth = 16, codec = "pcm_s16le")
        testDispatcher.scheduler.advanceUntilIdle()

        // Should remain on remote stream receiver and re-negotiated to 48kHz
        assertEquals(receiverEndpoint, manager.sessionState.value.activeEndpoint)
        assertEquals("s_48000", manager.activeReceiverSessionId)
        assertEquals("tok_48000", manager.activeReceiverSessionToken)
        val renegotiatedGeneration = manager.activeRtpSenderGeneration
        assertTrue("Renegotiated sender must use a fresh generation", renegotiatedGeneration > firstGeneration)
        assertEquals(renegotiatedGeneration, manager.getRtpMetrics().senderGeneration)
        assertEquals(1001L, manager.getRtpMetrics().ssrc)
        assertEquals(1001L, manager.activeReceiverRtpSsrc)
        verify(atLeast = 1) { audioController.resumeAutomatically() }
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
            registry = registry,
            scope = testScope,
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
        verify(exactly = 0) { audioController.resumeAutomatically() }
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
            registry = registry,
            scope = testScope,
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
            registry = registry,
            scope = testScope,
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

        val testTrack = Track("t_local", "Local Title", "Artist", filepath = "content://ui9/local")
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
            currentIndex = 0
        )
        val queueDto2 = org.michimusic.link.dto.QueueDto(
            tracks = listOf(
                org.michimusic.link.dto.QueueTrackDto(track.id, track.title, track.artist, "", 100, ""),
                org.michimusic.link.dto.QueueTrackDto(track2.id, track2.title, track2.artist, "", 120, "")
            ),
            currentIndex = 0
        )
        val playStateDto = org.michimusic.link.dto.PlaybackStateDto(
            state = "playing",
            playing = true,
            queueIndex = 0,
            position = 0L,
            duration = 100_000L
        )

        coEvery { linkClient.sendPlaybackCommand(any(), any()) } returns Result.success("ok")
        coEvery { linkClient.reorderQueue(any()) } returns Result.success(Unit)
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
            registry = registry,
            scope = testScope,
        )

        // Select remote endpoint
        val remoteEndpoint = PlaybackEndpoint("remote_1", "Remote Server", EndpointType.SERVER, isLocal = false)
        var attachMessage = ""
        manager.attachRemote(remoteEndpoint) { _, message -> attachMessage = message }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(
            "attachRemote did not select remote (message=$attachMessage, " +
                "endpoint=${manager.sessionState.value.activeEndpoint.id}, " +
                "isRemoteActive=${manager.sessionState.value.isRemoteActive})",
            manager.sessionState.value.isRemoteActive,
        )

        // A legacy host must not receive unconditioned queue writes.
        // 1. playNow
        manager.playNow(track)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play_track", "track_123") }
        verify(exactly = 0) { audioController.playQueue(any(), any()) }

        // 2. playNext
        manager.playNext(track)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play_next", "track_123") }
        verify(exactly = 0) { audioController.playNext(any()) }

        // 3. addToQueue
        manager.addToQueue(track2)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("add_to_queue", "track_456") }
        verify(exactly = 0) { audioController.addToQueue(any()) }

        // 4. moveQueueItem
        manager.moveQueueItem(0, 1)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { linkClient.reorderQueue(org.michimusic.link.dto.QueueReorderRequest(itemIds = emptyList())) }
        verify(exactly = 0) { audioController.moveQueueItem(any(), any()) }

        // 5. playQueue in Remote Mode with Remote-playable track:
        val remotePlayableTrack = Track("srv_track_99", "Server Song", "Artist", source = TrackSource.STREAMING)
        manager.playQueue(listOf(remotePlayableTrack), 0)
        testDispatcher.scheduler.advanceUntilIdle()
        // A legacy host must not receive an unconditioned transfer. If the product
        // asks for confirmation, only the user's explicit confirmation may write.
        coVerify(exactly = 0) { linkClient.transferQueue(any()) }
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
            registry = registry,
            scope = testScope,
        )

        val track = Track("track_local_1", "Local Song", "Artist")
        val queue = listOf(track)
        manager.playQueue(queue, -1)
        manager.playQueue(queue, queue.size)
        verify(exactly = 0) { audioController.playQueue(any(), any()) }
        manager.playQueue(queue, 0)
        verify(exactly = 1) { audioController.playQueue(listOf(track), 0) }
    }

    @Test
    fun handoffToLocal_whenPlayingButQueueUnknown_rejectsWithoutPlayingOldLocalQueue() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand(any()) } returns Result.success("ok")
        coEvery { linkClient.sendPlaybackCommand(any(), any()) } returns Result.success("ok")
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
            registry = registry,
            scope = testScope,
        )

        val remoteEndpoint = PlaybackEndpoint("remote_host_1", "Remote Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(remoteEndpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()

        // Set remote playing
        manager.play()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(manager.sessionState.value.isPlaying)

        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, _ ->
            assertFalse(success)
        }
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("pause") }
        assertEquals(remoteEndpoint, manager.sessionState.value.activeEndpoint)
        assertTrue(manager.sessionState.value.isRemoteActive)
        verify(exactly = 0) { audioController.play() }
        verify(exactly = 0) { audioController.resumeAutomatically() }
    }

    @Test
    fun ui9HandoffRequiresInstalledQueueBeforeResuming() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand("pause") } returns Result.success("ok")
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_ui9") linkClient else null
        }
        connectionManager.updateState("remote_ui9", SyncConnectionState.CONNECTED)
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns MutableStateFlow(PlayerState())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val manager = PlaybackSessionManager(controller, connectionManager, discovery, registry, scope = testScope)
        val endpoint = PlaybackEndpoint("remote_ui9", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false)
        manager.attachRemote(endpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        val queue = listOf(Track(id = "a", title = "A", filepath = "content://ui9/a"),
            Track(id = "b", title = "B", filepath = "content://ui9/b"))
        val field = PlaybackSessionManager::class.java.getDeclaredField("_sessionState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val state = field.get(manager) as MutableStateFlow<PlaybackSessionState>
        state.value = state.value.copy(queue = queue, queueIndex = 1, position = 12_345L, isPlaying = true)
        coEvery { controller.prepareQueueForHandoff(queue, 1, 12_345L, any()) } returns false
        var result = true
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, _ -> result = success }
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(result)
        assertEquals(endpoint, manager.sessionState.value.activeEndpoint)
        verify(exactly = 0) { controller.play() }
        coVerify { controller.prepareQueueForHandoff(queue, 1, 12_345L, any()) }
        coEvery { controller.prepareQueueForHandoff(queue, 1, 12_345L, any()) } returns true
        every { controller.resumePreparedHandoffResult(any()) } returns
            AudioController.HandoffResumeResult(true, playDispatched = true, recoveryPending = false, transactionId = null)
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, _ -> result = success }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(result)
        assertEquals(PlaybackEndpoint.LocalPhone, manager.sessionState.value.activeEndpoint)
        verify(exactly = 0) { controller.play() }
        verify(exactly = 1) { controller.resumePreparedHandoffResult(any()) }
        verify(exactly = 0) { controller.seekTo(any()) }
    }

    @Test
    fun ui9HandoffReportsPendingSensitiveRecoveryWithoutClaimingPlayback() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand("pause") } returns Result.success("ok")
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_pending") linkClient else null
        }
        connectionManager.updateState("remote_pending", SyncConnectionState.CONNECTED)
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns MutableStateFlow(PlayerState())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val manager = PlaybackSessionManager(controller, connectionManager, discovery, registry, scope = testScope)
        val endpoint = PlaybackEndpoint("remote_pending", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false)
        manager.attachRemote(endpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        val queue = listOf(Track(id = "a", title = "A", filepath = "content://ui9/a"))
        val field = PlaybackSessionManager::class.java.getDeclaredField("_sessionState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val state = field.get(manager) as MutableStateFlow<PlaybackSessionState>
        state.value = state.value.copy(queue = queue, queueIndex = 0, position = 0L, isPlaying = true)
        coEvery { controller.prepareQueueForHandoff(queue, 0, 0L, any()) } returns true
        every { controller.resumePreparedHandoffResult(any()) } returns
            AudioController.HandoffResumeResult(true, playDispatched = false, recoveryPending = true, transactionId = 7L)
        coEvery { controller.awaitHandoffRecoveryTerminal(7L) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }
        var result = false
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { success, _ -> result = success }
        // Before the terminal arrives the message must state the real pending
        // transaction; after the bounded wait it must resolve, never stay pending.
        testDispatcher.scheduler.runCurrent()
        assertTrue(result)
        assertTrue(manager.sessionState.value.statusMessage?.contains("recuperación sensible pendiente") == true)
        assertTrue(manager.sessionState.value.statusMessage?.contains("tx 7") == true)
        verify(exactly = 0) { controller.play() }
        verify(exactly = 1) { controller.resumePreparedHandoffResult(any()) }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(manager.sessionState.value.statusMessage?.contains("sin resultado verificable") == true)
    }

    @Test
    fun ui9HandoffConsumesTheRecoveryTerminalAndReportsDispatchTruthfully() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand("pause") } returns Result.success("ok")
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "remote_terminal") linkClient else null
        }
        connectionManager.updateState("remote_terminal", SyncConnectionState.CONNECTED)
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns MutableStateFlow(PlayerState())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val manager = PlaybackSessionManager(controller, connectionManager, discovery, registry, scope = testScope)
        val endpoint = PlaybackEndpoint("remote_terminal", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false)
        manager.attachRemote(endpoint) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        val queue = listOf(Track(id = "a", title = "A", filepath = "content://ui9/a"))
        val field = PlaybackSessionManager::class.java.getDeclaredField("_sessionState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val state = field.get(manager) as MutableStateFlow<PlaybackSessionState>
        state.value = state.value.copy(queue = queue, queueIndex = 0, position = 0L, isPlaying = true)
        coEvery { controller.prepareQueueForHandoff(queue, 0, 0L, any()) } returns true
        every { controller.resumePreparedHandoffResult(any()) } returns
            AudioController.HandoffResumeResult(true, playDispatched = false, recoveryPending = true,
                transactionId = 9L, selectionGeneration = 9L)
        every { controller.isSelectionCurrent(9L) } returns true
        coEvery { controller.awaitHandoffRecoveryTerminal(9L) } returns
            org.michimusic.player.HandoffRecoveryState.DISPATCHED
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(manager.sessionState.value.statusMessage?.contains("Play despachado") == true)
        assertTrue(manager.sessionState.value.statusMessage?.contains("tx 9") == true)
        verify(exactly = 0) { controller.play() }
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
            registry = registry,
            scope = testScope,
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
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand(any(), any()) }
    }

    @Test
    fun playQueue_remotePlaybackHost_transfersQueueFullSemantics() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s1"))
        coEvery { linkClient.sendPlaybackCommand(any()) } returns Result.success("ok")
        coEvery { linkClient.sendPlaybackCommand(any(), any()) } returns Result.success("ok")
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
            registry = registry,
            scope = testScope,
        )

        val hostEndpoint = PlaybackEndpoint(
            id = "desktop_host_1",
            name = "Desktop Studio",
            type = EndpointType.DESKTOP_PLAYER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LIBRARY_SYNC", "LEGACY_QUEUE")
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
            manager.resolvePendingQueueConfirmation(RemoteQueueAction.REPLACE, it)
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
            registry = registry,
            scope = testScope,
        )

        val hostEndpoint = PlaybackEndpoint(
            id = "desktop_host_1",
            name = "Desktop Studio",
            type = EndpointType.DESKTOP_PLAYER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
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
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play_track", any()) }
        val lastCmd = manager.sessionState.value.lastRemoteCommand
        assertTrue(lastCmd?.status == RemoteCommandStatus.DISCONNECTED || lastCmd?.status == RemoteCommandStatus.REJECTED || lastCmd?.status == RemoteCommandStatus.FAILED)
        assertFalse("Should not be CONFIRMED", lastCmd?.status == RemoteCommandStatus.CONFIRMED)
    }

    @Test
    fun playQueue_remotePlaybackHost_whenPlayCommandFails_reportsFailure() {
        val linkClient = mockk<LinkClient>(relaxed = true)
        var transferred = false
        coEvery { linkClient.getPlaybackState() } answers {
            if (transferred) {
                Result.success(PlaybackStateDto(state = "paused", playing = false,
                    trackId = "srv_1", queueIndex = 0, queueSize = 2))
            } else {
                Result.success(PlaybackStateDto(state = "stopped", playing = false))
            }
        }
        coEvery { linkClient.getQueue() } answers {
            if (transferred) {
                Result.success(org.michimusic.link.dto.QueueDto(
                    tracks = listOf(
                        org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1"),
                        org.michimusic.link.dto.QueueTrackDto(trackId = "srv_2"),
                    ), currentIndex = 0))
            } else {
                Result.success(org.michimusic.link.dto.QueueDto())
            }
        }
        coEvery { linkClient.transferQueue(any()) } answers {
            transferred = true
            Result.success(QueueTransferResponse(success = true, sessionId = "s1"))
        }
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
            registry = registry,
            scope = testScope,
        )

        val hostEndpoint = PlaybackEndpoint(
            id = "desktop_host_1",
            name = "Desktop Studio",
            type = EndpointType.DESKTOP_PLAYER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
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
            registry = registry,
            scope = testScope,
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
        verify(exactly = 0) { audioController.resumeAutomatically() }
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
            registry = registry,
            scope = testScope,
        )

        val remoteEndpoint = PlaybackEndpoint("remote_host_1", "Remote Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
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
        verify(exactly = 0) { audioController.resumeAutomatically() }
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
        coEvery { linkClient.createReceiverLiteSessionOwned(any(), any()) } returns Result.success(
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
            registry = registry,
            scope = testScope,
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
        verify(exactly = 0) { audioController.resumeAutomatically() }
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1, track2), 0)

        assertTrue("Expected Accepted on queue mismatch, but got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        val accepted = outcome as QueuePlaybackOutcome.Accepted
        assertTrue("Message should explain queue length mismatch: ${accepted.message}", accepted.message.contains("longitud de cola no coincide", ignoreCase = true))
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
    }

    @Test
    fun requestQueuePlayback_withMissingInstalledState_neverSendsPlay() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        val track2 = Track(id = "srv_2", title = "Song 2", artist = "Artist 1", filepath = "http://srv/2", source = TrackSource.STREAMING)
        var transferred = false
        coEvery { linkClient.transferQueue(any()) } answers {
            transferred = true
            Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        }
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } answers {
            if (transferred) Result.failure(java.io.IOException("state unavailable"))
            else Result.success(PlaybackStateDto(state = "stopped", playing = false, queueIndex = -1))
        }
        coEvery { linkClient.getQueue() } answers {
            if (!transferred) Result.success(org.michimusic.link.dto.QueueDto())
            else Result.success(
                org.michimusic.link.dto.QueueDto(
                    tracks = listOf(
                        org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1"),
                        org.michimusic.link.dto.QueueTrackDto(trackId = "srv_2", title = "Song 2"),
                    ), currentIndex = 0,
                ),
            )
        }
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
            audioController = audioController, connectionManager = connectionManager,
            linkDiscovery = linkDiscovery, registry = registry, scope = testScope,
        )
        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER,
            isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1, track2), 0)

        assertTrue("Missing state must not confirm playback: $outcome", outcome is QueuePlaybackOutcome.Accepted)
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
    }

    @Test
    fun requestQueuePlayback_withAmbiguousOccurrence_neverSendsPlay() = kotlinx.coroutines.test.runTest {
        val linkClient = mockk<LinkClient>(relaxed = true)
        val track1 = Track(id = "srv_1", title = "Song 1", artist = "Artist 1", filepath = "http://srv/1", source = TrackSource.STREAMING)
        coEvery { linkClient.transferQueue(any()) } returns Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        coEvery { linkClient.sendPlaybackCommand("play") } returns Result.success("ok")
        coEvery { linkClient.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, trackId = "srv_1", queueIndex = 0,
                position = 0L, duration = 180_000L),
        )
        coEvery { linkClient.getQueue() } returns Result.success(
            org.michimusic.link.dto.QueueDto(
                tracks = listOf(
                    org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1"),
                    org.michimusic.link.dto.QueueTrackDto(trackId = "srv_1", title = "Song 1 bis"),
                ), currentIndex = -1,
            ),
        )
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
            audioController = audioController, connectionManager = connectionManager,
            linkDiscovery = linkDiscovery, registry = registry, scope = testScope,
        )
        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER,
            isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1), 0)

        assertTrue("Ambiguous occurrence must not send Play: $outcome", outcome is QueuePlaybackOutcome.Accepted)
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1), 0)

        assertTrue("Expected Accepted when trackId mismatches, but got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        val accepted = outcome as QueuePlaybackOutcome.Accepted
        assertTrue("Message should indicate active track mismatch: ${accepted.message}", accepted.message.contains("no coincide con pista solicitada", ignoreCase = true))
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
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
            registry = registry,
            scope = testScope,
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1), 0)

        // K47-01: Must NOT be Confirmed when remote queue has extra tracks! Must be Accepted.
        assertTrue("Expected Accepted (not Confirmed) due to extra tracks, got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        assertEquals(RemoteCommandStatus.ACCEPTED, manager.sessionState.value.lastRemoteCommand?.status)
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
        manager.attachRemote(targetEp) { _, _ -> }

        val outcome = manager.approvedQueuePlayback(listOf(track1, track2), 0)

        // K47-01: Must NOT be Confirmed when remote queue is permuted!
        assertTrue("Expected Accepted (not Confirmed) due to permuted order, got $outcome", outcome is QueuePlaybackOutcome.Accepted)
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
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
            registry = registry,
            scope = testScope,
        )

        val targetEp = PlaybackEndpoint("remote_1", "Michi Desktop", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"))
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

    private fun localDispatchManager(controller: AudioController): PlaybackSessionManager {
        val connection = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {}
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        return PlaybackSessionManager(
            audioController = controller,
            connectionManager = connection,
            linkDiscovery = discovery,
            registry = registry,
            scope = testScope,
            ioDispatcher = testDispatcher,
        )
    }

    private fun localController(
        flow: MutableStateFlow<PlayerState>,
        selection: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ): AudioController {
        val controller = mockk<AudioController>(relaxed = true)
        every { controller.state } returns flow
        every { controller.selectionPending } returns selection
        return controller
    }

    @Test
    fun localNextConfirmedDuringBufferingIsAcknowledgedWithoutNewControlPermission() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val t2 = t1.copy(id = "t2", title = "Two")
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1, t2),
            queueEntries = listOf(QueueEntry(entryId = "e1", track = t1), QueueEntry(entryId = "e2", track = t2)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } answers {
            flow.value = flow.value.copy(queueIndex = 1, currentTrack = t2, playbackStatus = PlaybackStatus.Buffering)
            UI9RelativeControlReceipt(UI9LocalControlResult.CONFIRMED, "e2")
        }
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())
        assertTrue(target != null)
        val admitted = manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER)
        assertTrue(admitted)
        val live = manager.currentTransportPresentation()
        assertFalse("buffering still blocks a new command", live.canControlTransport)
        assertEquals("Destino del salto verificado", manager.sessionState.value.statusMessage)
        assertEquals(null, manager.sessionState.value.ui9LocalTransportOutcome)
    }

    @Test
    fun laggingConfirmedSnapshotStartsUnknownThenReconcilesWithoutReexecutionOrLateNotice() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val t2 = t1.copy(id = "t2", title = "Two")
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1, t2),
            queueEntries = listOf(QueueEntry(entryId = "e1", track = t1), QueueEntry(entryId = "e2", track = t2)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        var skipCalls = 0
        every { controller.skipRelativeVerified("e1", true) } answers {
            skipCalls++
            UI9RelativeControlReceipt(UI9LocalControlResult.CONFIRMED, "e2")
        }
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val notices = mutableListOf<UI9VisualNoticeEvent>()
        val job = testScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.ui9VisualNotice.collect { notices += it }
        }
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT, origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, skipCalls)
        assertEquals("Salto aún no verificado", manager.sessionState.value.statusMessage)
        assertEquals(UI9CommandObservation.UNKNOWN, manager.sessionState.value.ui9LocalTransportOutcome?.result)
        assertEquals(1, notices.size)
        assertEquals(UI9VisualNoticeKind.UNVERIFIED_NEXT, notices.single().kind)

        // A later authoritative snapshot observes the exact destination occurrence.
        flow.value = flow.value.copy(queueIndex = 1, currentTrack = t2)
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, skipCalls)
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
        assertEquals("Destino del salto verificado", manager.sessionState.value.statusMessage)
        assertEquals(1, notices.size)
        job.cancel()
    }

    @Test
    fun acceptedAndRejectedRelativeCommandsNeverClaimConfirmation() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val t2 = t1.copy(id = "t2", title = "Two")
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1, t2),
            queueEntries = listOf(QueueEntry(entryId = "e1", track = t1), QueueEntry(entryId = "e2", track = t2)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } returns UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val notices = mutableListOf<UI9VisualNoticeEvent>()
        val job = testScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.ui9VisualNotice.collect { notices += it }
        }
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT, origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertEquals(UI9CommandObservation.UNKNOWN, manager.sessionState.value.ui9LocalTransportOutcome?.result)
        assertEquals("Salto aún no verificado", manager.sessionState.value.statusMessage)
        assertEquals(UI9VisualNoticeKind.UNVERIFIED_NEXT, notices.single().kind)

        every { controller.skipRelativeVerified("e1", true) } returns UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        assertFalse(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT, origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertEquals(UI9CommandObservation.REJECTED, manager.sessionState.value.ui9LocalTransportOutcome?.result)
        assertEquals("El motor no autorizó el salto solicitado", manager.sessionState.value.statusMessage)
        assertEquals(2, notices.size)
        assertEquals(UI9VisualNoticeKind.REJECTED_NEXT, notices.last().kind)
        job.cancel()
    }

    @Test
    fun toggleConfirmedWithUnverifiedPlaybackRemainsAdmittedAndReconcilesLater() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1),
            queueEntries = listOf(QueueEntry(entryId = "e1", track = t1)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.togglePlaybackVerified("e1") } answers {
            // The admitted toggle has already run: the engine enters buffering, so a
            // fresh target would be null. Admission must still report the real receipt.
            flow.value = flow.value.copy(playbackStatus = PlaybackStatus.Buffering)
            UI9LocalControlResult.CONFIRMED
        }
        every { controller.verifiedPlayWhenReady("e1") } returns null
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.PLAY_PAUSE, displayedPlaying = true,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertFalse(manager.currentTransportPresentation().canControlTransport)
        assertEquals(UI9CommandObservation.UNKNOWN, manager.sessionState.value.ui9LocalTransportOutcome?.result)
        assertEquals("No se pudo confirmar el cambio de reproducción", manager.sessionState.value.statusMessage)

        every { controller.verifiedPlayWhenReady("e1") } returns false
        flow.value = flow.value.copy(isPlaying = false, playbackStatus = PlaybackStatus.Playing)
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
        assertEquals("Intención de reproducción verificada", manager.sessionState.value.statusMessage)
    }

    @Test
    fun epochRotationInvalidatesTemporalAndOutcomeEvidence() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1),
            queueEntries = listOf(QueueEntry(entryId = "e1", track = t1)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val manager = localDispatchManager(localController(flow))
        testDispatcher.scheduler.runCurrent()
        val initial = manager.ui9CapturePlaybackPresentation()
        assertTrue(initial.temporalValid)
        assertEquals(1L, initial.epoch)
        manager.nextSessionEpoch()
        testDispatcher.scheduler.runCurrent()
        val rotated = manager.ui9CapturePlaybackPresentation()
        assertEquals(2L, rotated.epoch)
        assertTrue(rotated.identityKey != initial.identityKey)
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
    }


    @Test
    fun duplicateTrackQueueUsesExactEntryOccurrenceForConfirmedSkip() {
        val same = Track("same-id", "Same Song", "Same Artist", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = same, queue = listOf(same, same),
            queueEntries = listOf(QueueEntry(entryId = "e1", track = same), QueueEntry(entryId = "e2", track = same)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } answers {
            flow.value = flow.value.copy(queueIndex = 1, playbackStatus = PlaybackStatus.Buffering)
            UI9RelativeControlReceipt(UI9LocalControlResult.CONFIRMED, "e2")
        }
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        assertFalse(manager.currentTransportPresentation().canControlTransport)
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
        assertEquals("Destino del salto verificado", manager.sessionState.value.statusMessage)
    }


    @Test
    fun naturalTrackChangeRetiresIncompatibleUnknownOutcomeAndNoticeKey() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val t2 = t1.copy(id = "t2", title = "Two")
        val t3 = t1.copy(id = "t3", title = "Three")
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1, t2, t3),
            queueEntries = listOf(QueueEntry("e1", t1), QueueEntry("e2", t2), QueueEntry("e3", t3)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertEquals(UI9CommandObservation.UNKNOWN, manager.sessionState.value.ui9LocalTransportOutcome?.result)
        val key = manager.ui9CapturePlaybackPresentation().presentation.operationalState.eventKey
        assertEquals(manager.sessionState.value.ui9LocalTransportOutcome?.eventKey, key)

        // Natural jump to another occurrence/track (not a correlatable destination
        // for an ACCEPTED receipt) retires the old result and its transient key.
        flow.value = flow.value.copy(queueIndex = 2, currentTrack = t3)
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
        assertNull(manager.sessionState.value.statusMessage)
        val after = manager.ui9CapturePlaybackPresentation()
        assertTrue(after.presentation.operationalState.kind == UI9OperationalKind.NONE)
        assertNull(after.presentation.operationalState.eventKey)
    }

    @Test
    fun sameTrackNewOccurrenceRetiresOldOutcome() {
        val same = Track("same", "Same", "A", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = same, queue = listOf(same, same),
            queueEntries = listOf(QueueEntry("e1", same), QueueEntry("e2", same)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertNotNull(manager.sessionState.value.ui9LocalTransportOutcome)

        flow.value = flow.value.copy(queueIndex = 1, currentTrack = same)
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
    }

    @Test
    fun newLocalOperationSubstitutesOldUnknownOutcomeEvent() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1),
            queueEntries = listOf(QueueEntry("e1", t1)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val notices = mutableListOf<UI9VisualNoticeEvent>()
        val job = testScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.ui9VisualNotice.collect { notices += it }
        }
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        val first = manager.sessionState.value.ui9LocalTransportOutcome!!
        assertEquals(UI9CommandObservation.UNKNOWN, first.result)
        assertEquals(1, notices.size)

        every { controller.skipRelativeVerified("e1", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        assertFalse(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        val second = manager.sessionState.value.ui9LocalTransportOutcome!!
        assertTrue(second.sequence > first.sequence)
        assertTrue(second.eventKey != first.eventKey)
        assertEquals(UI9CommandObservation.REJECTED, second.result)
        assertEquals(2, notices.size)
        assertEquals(second.eventKey, manager.ui9CapturePlaybackPresentation().presentation.operationalState.eventKey)
        job.cancel()
    }

    @Test
    fun queueIntentChangeRetiresOutcomeEvenBeforeAnotherDispatch() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val t2 = Track("t2", "Two", "A", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1),
            queueEntries = listOf(QueueEntry("e1", t1)),
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        every { controller.skipRelativeVerified("e1", true) } returns
            UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertNotNull(manager.sessionState.value.ui9LocalTransportOutcome)

        // Starting a playlist/queue operation changes queue intent; the old
        // result no longer belongs to that owner and is retired immediately.
        testScope.launch {
            manager.requestQueuePlayback(listOf(t2), 0)
        }
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.sessionState.value.ui9LocalTransportOutcome)
    }

    @Test
    fun localMissingOccurrenceOrFileEvidenceExecutesNoEngineCommandAndRecovers() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val t2 = Track("t2", "Two", "A", duration = 100_000L)
        val entries = listOf(QueueEntry("e1", t1), QueueEntry("e2", t2))
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1, t2), queueEntries = entries,
            queueIndex = 0, isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        var toggles = 0
        var skips = 0
        every { controller.togglePlaybackVerified(any()) } answers {
            toggles++
            UI9LocalControlResult.CONFIRMED
        }
        every { controller.skipRelativeVerified(any(), any()) } answers {
            skips++
            UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        }
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        val epoch = manager.currentSessionEpoch
        val stale = ui9TransportTarget(epoch, manager.currentTransportPresentation())!!
        assertEquals("e1", stale.occurrence)

        flow.value = flow.value.copy(queueEntries = emptyList())
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.currentTransportPresentation().occurrenceId)
        assertNull(ui9TransportTarget(epoch, manager.currentTransportPresentation()))
        assertFalse(manager.dispatchTransportIfCurrent(stale, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        assertFalse(manager.dispatchTransportIfCurrent(stale, UI9TransportAction.PLAY_PAUSE,
            displayedPlaying = true, origin = UI9TransportOrigin.MINI_PLAYER))
        assertFalse(manager.dispatchTransportIfCurrent(null, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertEquals(0, toggles)
        assertEquals(0, skips)

        // Same ID with different file evidence is a misaligned entry, never an occurrence.
        flow.value = flow.value.copy(queueEntries = listOf(
            QueueEntry("e1", t1.copy(size = 999L)), QueueEntry("e2", t2),
        ))
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.currentTransportPresentation().occurrenceId)
        assertNull(ui9TransportTarget(epoch, manager.currentTransportPresentation()))

        flow.value = flow.value.copy(queueEntries = entries)
        testDispatcher.scheduler.runCurrent()
        val fresh = ui9TransportTarget(epoch, manager.currentTransportPresentation())!!
        assertTrue(manager.dispatchTransportIfCurrent(fresh, UI9TransportAction.PLAY_PAUSE,
            displayedPlaying = true, origin = UI9TransportOrigin.MINI_PLAYER))
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, toggles)
        assertEquals(0, skips)
    }

    @Test
    fun streamReceiverNextAndMissingOccurrenceNeverReachEngine() {
        val t1 = Track("t1", "One", "A", duration = 100_000L)
        val flow = MutableStateFlow(PlayerState(
            currentTrack = t1, queue = listOf(t1),
            queueEntries = listOf(QueueEntry("e1", t1)), queueIndex = 0,
            isPlaying = true, position = 1_000L, duration = 100_000L,
            playbackStatus = PlaybackStatus.Playing,
        ))
        val controller = localController(flow)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        PlaybackSessionManager::class.java.getDeclaredField("isRemoteSelected")
            .apply { isAccessible = true }.setBoolean(manager, true)
        @Suppress("UNCHECKED_CAST")
        val state = PlaybackSessionManager::class.java.getDeclaredField("_sessionState")
            .apply { isAccessible = true }.get(manager) as MutableStateFlow<PlaybackSessionState>
        val receiver = PlaybackEndpoint(
            "receiver", "Michi Stream", EndpointType.STREAM_RECEIVER,
            isConnected = true, capabilities = setOf("PLAYBACK", "AUDIO_OUTPUT"),
        )
        state.value = state.value.copy(
            activeEndpoint = receiver, isRemoteActive = true,
            currentTrack = t1, isPlaying = true, position = 1_000L, duration = 100_000L,
            queue = listOf(t1), queueIndex = 0,
        )
        testDispatcher.scheduler.runCurrent()
        val shown = manager.currentTransportPresentation()
        assertTrue(shown.isStreamReceiver)
        val target = ui9TransportTarget(manager.currentSessionEpoch, shown)!!
        assertTrue(ui9TransportCapabilities(shown, target).canPlayPause)
        assertFalse(ui9TransportCapabilities(shown, target).canNext)
        assertFalse(manager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        verify(exactly = 0) { controller.skipRelativeVerified(any(), any()) }

        flow.value = flow.value.copy(queueEntries = emptyList())
        testDispatcher.scheduler.runCurrent()
        assertNull(manager.currentTransportPresentation().occurrenceId)
        assertNull(ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation()))
        assertFalse(manager.dispatchTransportIfCurrent(target, UI9TransportAction.PLAY_PAUSE,
            displayedPlaying = true, origin = UI9TransportOrigin.MINI_PLAYER))
        verify(exactly = 0) { controller.togglePlaybackVerified(any()) }
        verify(exactly = 0) { controller.skipRelativeVerified(any(), any()) }
    }

    @Test
    fun remoteOccurrenceChangeRejectsOldTargetBeforeAnyHostCommand() {
        val remote = PlaybackEndpoint(
            "host", "Host", EndpointType.SERVER,
            isConnected = true, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"),
        )
        val remoteTrack = Track(
            "remote-1", "Remote", "Artist", duration = 100_000L,
            source = TrackSource.STREAMING, sourceId = "host",
            filepath = "https://host/api/v1/stream/remote-1",
        )
        val flow = MutableStateFlow(PlayerState())
        val controller = localController(flow)
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()
        @Suppress("UNCHECKED_CAST")
        val state = PlaybackSessionManager::class.java.getDeclaredField("_sessionState")
            .apply { isAccessible = true }.get(manager) as MutableStateFlow<PlaybackSessionState>
        state.value = state.value.copy(
            activeEndpoint = remote, isRemoteActive = true,
            currentTrack = remoteTrack, isPlaying = true, position = 42_000L, duration = 100_000L,
            queue = listOf(remoteTrack), queueIndex = 0,
            queueItemIds = listOf("remote-occ-a"), remoteQueueId = "q1",
            remoteServerBootId = "boot", remotePlaybackGeneration = 1L,
        )
        testDispatcher.scheduler.runCurrent()
        val epoch = manager.currentSessionEpoch
        val oldTarget = ui9TransportTarget(epoch, manager.currentTransportPresentation())!!
        assertEquals("remote-occ-a", oldTarget.occurrence)

        state.value = state.value.copy(queueItemIds = listOf("remote-occ-b"))
        testDispatcher.scheduler.runCurrent()
        val newShown = manager.currentTransportPresentation()
        assertEquals("remote-occ-b", newShown.occurrenceId)
        assertFalse(manager.dispatchTransportIfCurrent(oldTarget, UI9TransportAction.NEXT,
            origin = UI9TransportOrigin.MINI_PLAYER))
        assertNull(manager.sessionState.value.lastRemoteCommand)
        verify(exactly = 0) { controller.skipRelativeVerified(any(), any()) }
    }

    @Test
    fun resumeAfterUsbRecoveryNeverTogglesPauseAndPreservesPlaybackContext() {
        val track = Track(
            "usb-rec-1", "Rec", "Artist", duration = 120_000L,
            source = TrackSource.LOCAL, sourceId = "mediastore",
            filepath = "content://media/external/audio/media/99",
        )
        val flow = MutableStateFlow(
            PlayerState(
                currentTrack = track,
                isPlaying = true,
                position = 37_500L,
                duration = 120_000L,
                queue = listOf(track),
                queueIndex = 0,
                queueEntries = listOf(QueueEntry(entryId = "occ-rec-1", track = track)),
                shuffleMode = true,
                repeatMode = 2,
                playbackStatus = PlaybackStatus.Playing,
            ),
        )
        val controller = localController(flow)
        every { controller.playFromUserGesture() } returns true
        val manager = localDispatchManager(controller)
        testDispatcher.scheduler.runCurrent()

        val target = ui9TransportTarget(manager.currentSessionEpoch, manager.currentTransportPresentation())!!
        // Already playing -> MUST reject instead of toggling to pause.
        assertFalse(manager.resumeAfterUsbRecovery(target, UI9TransportOrigin.OTHER))
        verify(exactly = 0) { controller.playFromUserGesture() }
        verify(exactly = 0) { controller.togglePlaybackVerified(any()) }

        // Paused -> MUST call resume-only playFromUserGesture() and preserve context.
        flow.value = flow.value.copy(isPlaying = false, playbackStatus = PlaybackStatus.Paused)
        testDispatcher.scheduler.runCurrent()
        assertTrue(manager.resumeAfterUsbRecovery(target, UI9TransportOrigin.OTHER))
        verify(exactly = 1) { controller.playFromUserGesture() }
        verify(exactly = 0) { controller.togglePlaybackVerified(any()) }
        val live = manager.currentTransportPresentation()
        assertEquals(37_500L, live.position)
        assertEquals("occ-rec-1", live.occurrenceId)
        assertEquals(listOf(track), live.queue)
        assertEquals(1, live.shuffleMode)
        assertEquals(2, live.repeatMode)
    }

}
