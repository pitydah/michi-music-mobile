package org.michimusic.mobile.playback

import io.mockk.*
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.QueueTransferResponse
import org.michimusic.link.dto.TrackResponseDto
import org.michimusic.player.AudioController
import org.michimusic.player.PlayerState

@OptIn(ExperimentalCoroutinesApi::class)
class QueueMappingTest {

    private val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = CoroutineScope(
        SupervisorJob() + testDispatcher + CoroutineExceptionHandler { _, throwable -> uncaught += throwable },
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        runCatching { testDispatcher.scheduler.advanceUntilIdle() }
        Dispatchers.resetMain()
        if (uncaught.isNotEmpty()) {
            throw AssertionError("Unexpected coroutine failure", uncaught.first())
        }
    }

    private fun mockVerifiedTransfer(client: LinkClient) {
        var transferred: org.michimusic.link.dto.QueueTransferRequest? = null
        coEvery { client.transferQueue(any()) } coAnswers {
            transferred = firstArg()
            Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        }
        coEvery { client.getPlaybackState() } coAnswers {
            val request = transferred
            Result.success(org.michimusic.link.dto.PlaybackStateDto(
                state = "paused", trackId = request?.let { it.trackIds[it.currentIndex] }.orEmpty(),
                queueIndex = request?.currentIndex ?: -1, queueSize = request?.trackIds?.size ?: 0,
                queueId = "queue-1"))
        }
        coEvery { client.getQueue() } coAnswers {
            val request = transferred
            Result.success(org.michimusic.link.dto.QueueDto(
                tracks = request?.trackIds?.map { org.michimusic.link.dto.QueueTrackDto(trackId = it) }.orEmpty(),
                currentIndex = request?.currentIndex ?: -1, queueId = "queue-1"))
        }
    }

    @Test
    fun streamingTrackUsesExistingIdWithoutSearch() = runTest(testDispatcher) {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.100:8400"
        mockVerifiedTransfer(linkClient)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "server_1") linkClient else null
        }
        connectionManager.updateState("server_1", SyncConnectionState.CONNECTED)

        val streamingTrack = Track(
            id = "server_track_42",
            title = "Stairway to Heaven",
            artist = "Led Zeppelin",
            source = TrackSource.STREAMING,
            sourceId = "server_1"
        )

        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.selectionPending } returns MutableStateFlow(false)
        every { audioController.state } returns MutableStateFlow(
            PlayerState(queue = listOf(streamingTrack), queueIndex = 0, currentTrack = streamingTrack)
        )

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            ioDispatcher = testDispatcher,
            scope = testScope,
        )

        val serverEndpoint = PlaybackEndpoint(
            id = "server_1",
            name = "Michi Server",
            type = EndpointType.SERVER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
        )

        var handoffResult = false
        var message = ""
        manager.handoffTo(serverEndpoint) { success, msg ->
            handoffResult = success
            message = msg
        }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("Handoff debe tener éxito para track de streaming con ID", handoffResult)
        coVerify(exactly = 0) { linkClient.search(any()) }
        coVerify(exactly = 1) { linkClient.transferQueue(match { it.trackIds == listOf("server_track_42") }) }
    }

    @Test
    fun localTrackMapsToUniqueDigestViaSearch() = runTest(testDispatcher) {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.100:8400"
        coEvery { linkClient.search("Hotel California") } returns Result.success(
            listOf(
                TrackResponseDto(
                    id = "remote_hotel_california",
                    title = "Hotel California",
                    artist = "Eagles",
                    duration = 390000,
                    contentHash = "ab".repeat(32)
                )
            )
        )
        mockVerifiedTransfer(linkClient)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "server_1") linkClient else null
        }
        connectionManager.updateState("server_1", SyncConnectionState.CONNECTED)

        val localTrack = Track(
            id = "local_1",
            title = "Hotel California",
            artist = "Eagles",
            duration = 390000,
            source = TrackSource.LOCAL,
            contentHash = "ab".repeat(32)
        )

        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.selectionPending } returns MutableStateFlow(false)
        every { audioController.state } returns MutableStateFlow(
            PlayerState(queue = listOf(localTrack), queueIndex = 0, currentTrack = localTrack)
        )

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            ioDispatcher = testDispatcher,
            scope = testScope,
        )

        val serverEndpoint = PlaybackEndpoint(
            id = "server_1",
            name = "Michi Server",
            type = EndpointType.SERVER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
        )

        var handoffResult = false
        manager.handoffTo(serverEndpoint) { success, _ -> handoffResult = success }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(handoffResult)
        coVerify(exactly = 1) { linkClient.search("Hotel California") }
        coVerify(exactly = 1) { linkClient.transferQueue(match { it.trackIds == listOf("remote_hotel_california") }) }
    }

    @Test
    fun mixedQueuePreservesOrderAndSizes() = runTest(testDispatcher) {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.100:8400"
        coEvery { linkClient.search("Track A") } returns Result.success(
            listOf(TrackResponseDto(id = "remote_A", title = "Track A", contentHash = "aa".repeat(32)))
        )
        coEvery { linkClient.search("Track C") } returns Result.success(
            listOf(TrackResponseDto(id = "remote_C", title = "Track C", contentHash = "cc".repeat(32)))
        )
        mockVerifiedTransfer(linkClient)

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "server_1") linkClient else null
        }
        connectionManager.updateState("server_1", SyncConnectionState.CONNECTED)

        val queue = listOf(
            Track(id = "local_A", title = "Track A", source = TrackSource.LOCAL, contentHash = "aa".repeat(32)),
            Track(id = "streaming_B", title = "Track B", source = TrackSource.STREAMING, sourceId = "server_1"),
            Track(id = "local_C", title = "Track C", source = TrackSource.LOCAL, contentHash = "cc".repeat(32))
        )

        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.selectionPending } returns MutableStateFlow(false)
        every { audioController.state } returns MutableStateFlow(
            PlayerState(queue = queue, queueIndex = 1, currentTrack = queue[1])
        )

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            ioDispatcher = testDispatcher,
            scope = testScope,
        )

        val serverEndpoint = PlaybackEndpoint(
            id = "server_1",
            name = "Michi Server",
            type = EndpointType.SERVER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
        )

        var handoffResult = false
        manager.handoffTo(serverEndpoint) { success, _ -> handoffResult = success }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(handoffResult)
        // Verify Track B was NOT searched
        coVerify(exactly = 0) { linkClient.search("Track B") }
        // Verify transferred queue in exact order
        coVerify(exactly = 1) {
            linkClient.transferQueue(match {
                it.trackIds == listOf("remote_A", "streaming_B", "remote_C") &&
                it.currentIndex == 1
            })
        }
    }

    @Test
    fun unresolvableLocalTrackAbortsTransferWithoutModifyingRemoteQueue() = runTest(testDispatcher) {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.100:8400"
        coEvery { linkClient.search("Rare Vinyl Track") } returns Result.success(emptyList())

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "server_1") linkClient else null
        }
        connectionManager.updateState("server_1", SyncConnectionState.CONNECTED)

        val queue = listOf(
            Track(id = "local_1", title = "Rare Vinyl Track", source = TrackSource.LOCAL, contentHash = "ab".repeat(32))
        )

        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.selectionPending } returns MutableStateFlow(false)
        every { audioController.state } returns MutableStateFlow(PlayerState(queue = queue, queueIndex = 0, currentTrack = queue[0]))

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            ioDispatcher = testDispatcher,
            scope = testScope,
        )

        val serverEndpoint = PlaybackEndpoint(
            id = "server_1",
            name = "Michi Server",
            type = EndpointType.SERVER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
        )

        var handoffResult = true
        var resultMessage = ""
        manager.handoffTo(serverEndpoint) { success, msg ->
            handoffResult = success
            resultMessage = msg
        }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse("Handoff debe fallar si un track local no se puede verificar", handoffResult)
        assertTrue(resultMessage.contains("No se pudo verificar"))
        coVerify(exactly = 0) { linkClient.transferQueue(any()) }
    }

    @Test
    fun handoffRejectsUnknownDestinationOccurrenceAndKeepsOriginPlaying() = runTest(testDispatcher) {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.100:8400"
        var transferred = false
        coEvery { linkClient.transferQueue(any()) } coAnswers {
            transferred = true
            Result.success(QueueTransferResponse(success = true, sessionId = "s_1"))
        }
        coEvery { linkClient.getPlaybackState() } coAnswers {
            Result.success(
                org.michimusic.link.dto.PlaybackStateDto(
                    state = if (transferred) "playing" else "paused",
                    trackId = "", queueIndex = -1, queueSize = if (transferred) 1 else 0,
                    queueId = "queue-1",
                ),
            )
        }
        coEvery { linkClient.getQueue() } coAnswers {
            Result.success(
                org.michimusic.link.dto.QueueDto(
                    tracks = if (transferred) listOf(
                        org.michimusic.link.dto.QueueTrackDto(trackId = "server_track_42"),
                    ) else emptyList(),
                    currentIndex = -1, queueId = "queue-1",
                ),
            )
        }

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "server_1") linkClient else null
        }
        connectionManager.updateState("server_1", SyncConnectionState.CONNECTED)
        val track = Track(
            id = "server_track_42", title = "Song", artist = "Artist",
            source = TrackSource.STREAMING, sourceId = "server_1",
        )
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.selectionPending } returns MutableStateFlow(false)
        every { audioController.state } returns MutableStateFlow(
            PlayerState(queue = listOf(track), queueIndex = 0, currentTrack = track, isPlaying = true)
        )
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            ioDispatcher = testDispatcher,
            scope = testScope,
        )
        val endpoint = PlaybackEndpoint(
            id = "server_1", name = "Michi Server", type = EndpointType.SERVER,
            isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"),
        )

        var handoffResult = true
        manager.handoffTo(endpoint) { success, _ -> handoffResult = success }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse("Unknown destination occurrence must not complete handoff", handoffResult)
        coVerify(exactly = 1) { linkClient.transferQueue(any()) }
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play") }
        coVerify(exactly = 0) { linkClient.sendPlaybackCommand("play", "", null) }
        verify(exactly = 0) { audioController.pause() }
    }

    @Test
    fun contentUriTrackIsNeverSentDirectlyAsRemoteTrackId() = runTest(testDispatcher) {
        val linkClient = mockk<LinkClient>(relaxed = true)
        every { linkClient.baseUrl } returns "http://192.168.1.100:8400"
        // Return not found so it cannot match
        coEvery { linkClient.search(any()) } returns Result.success(emptyList())

        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = if (deviceId == "server_1") linkClient else null
        }
        connectionManager.updateState("server_1", SyncConnectionState.CONNECTED)

        // Track with content:// URI as id marked as STREAMING erroneously or maliciously
        val leakedTrack = Track(
            id = "content://media/external/audio/media/12345",
            title = "Secret Local Song",
            source = TrackSource.STREAMING,
            sourceId = "server_1",
            filepath = "content://media/external/audio/media/12345"
        )

        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.selectionPending } returns MutableStateFlow(false)
        every { audioController.state } returns MutableStateFlow(PlayerState(queue = listOf(leakedTrack), queueIndex = 0, currentTrack = leakedTrack))

        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()

        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            ioDispatcher = testDispatcher,
            scope = testScope,
        )

        val serverEndpoint = PlaybackEndpoint(
            id = "server_1",
            name = "Michi Server",
            type = EndpointType.SERVER,
            isLocal = false,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")
        )

        var handoffResult = true
        var resultMessage = ""
        manager.handoffTo(serverEndpoint) { success, msg ->
            handoffResult = success
            resultMessage = msg
        }
        testDispatcher.scheduler.advanceUntilIdle()

        // Must abort and not send content:// to transferQueue
        assertFalse("Handoff debe fallar y no enviar uri content://", handoffResult)
        coVerify(exactly = 0) { linkClient.transferQueue(any()) }
    }
}
