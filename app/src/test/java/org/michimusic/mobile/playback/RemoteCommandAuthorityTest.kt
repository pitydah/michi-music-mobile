package org.michimusic.mobile.playback

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.verify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.dto.QueueTrackDto
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.player.AudioController
import org.michimusic.player.PlayerState

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteCommandAuthorityTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var testScope: CoroutineScope

    private val audioController = mockk<AudioController>(relaxed = true)
    private val connectionManager = mockk<ConnectionManager>(relaxed = true)
    private val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
    private val registry = mockk<PairedDeviceRegistry>(relaxed = true)

    private lateinit var sessionManager: PlaybackSessionManager

    private val remoteEndpoint = PlaybackEndpoint(
        id = "desktop-node-1",
        name = "Desktop Studio",
        type = EndpointType.DESKTOP_PLAYER,
        isLocal = false,
        isConnected = true,
        capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE"),
    )

    private val trackA = Track(
        id = "trk-a",
        title = "Track A",
        artist = "Artist A",
        album = "Album A",
        duration = 180000,
        source = TrackSource.STREAMING,
    )

    private val trackB = Track(
        id = "trk-b",
        title = "Track B",
        artist = "Artist B",
        album = "Album B",
        duration = 200000,
        source = TrackSource.STREAMING,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        testScope = CoroutineScope(SupervisorJob() + testDispatcher)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        every { connectionManager.connectionStates } returns MutableStateFlow(emptyMap())
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        sessionManager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            scope = testScope,
            ioDispatcher = testDispatcher,
        )
    }

    @After
    fun tearDown() {
        testScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun localPlayback_doesNotGenerateRemoteCommandRecord() = runTest(testDispatcher) {
        sessionManager.playNow(trackA)
        
        // Assert no remote command record is generated
        assertNull(sessionManager.sessionState.value.lastRemoteCommand)
    }

    @Test
    fun remotePlayback_playNow_awaitsRemoteAuthorityAndConfirms() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"

        // Mock remote command success and authoritative state retrieval
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.success("OK")
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(
                playing = true,
                positionMs = 1200L,
                durationMs = 180000L,
                queueIndex = 0,
            )
        )
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-a", title = "Track A", artist = "Artist A", album = "Album A", duration = 180000L)
                ),
                currentIndex = 0,
            )
        )

        // Attach remote endpoint
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        // Initial queue should be empty before action
        assertEquals(0, sessionManager.sessionState.value.queue.size)

        // Trigger remote action
        sessionManager.playNow(trackA)

        // Let coroutines settle
        advanceUntilIdle()

        // Command must have transitioned to CONFIRMED
        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        assertEquals(RemoteCommandStatus.CONFIRMED, lastCmd!!.status)
        assertEquals("play_track", lastCmd.action)
        assertEquals("trk-a", lastCmd.param)

        // Authoritative state must be reflected in sessionState
        val state = sessionManager.sessionState.value
        assertEquals("trk-a", state.currentTrack?.id)
        assertEquals(1, state.queue.size)
        assertEquals(true, state.isPlaying)

        coVerify { client.sendPlaybackCommand("play", "", "trk-a") }
        coVerify { client.getPlaybackState() }
        coVerify { client.getQueue() }
    }

    @Test
    fun remotePlayback_playNow_olderResultCannotOverwriteANewerCommand() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
        var first = true
        coEvery { client.sendPlaybackCommand("play", "", any()) } coAnswers {
            if (first) {
                first = false
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            Result.success("OK")
        }
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(playing = true, queueIndex = 0, trackId = "trk-b"),
        )
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(tracks = listOf(QueueTrackDto(trackId = "trk-b")), currentIndex = 0),
        )
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        sessionManager.playNow(trackA)
        advanceUntilIdle()
        firstStarted.await()
        sessionManager.playNow(trackB)
        advanceUntilIdle()
        releaseFirst.complete(Unit)
        advanceUntilIdle()

        assertEquals("trk-b", sessionManager.sessionState.value.lastRemoteCommand?.param)
    }

    @Test
    fun remotePlayback_playNow_neverConfirmsWhenServerPlaysAnotherTrack() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.success("OK")
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(playing = true, trackId = "trk-b", queueIndex = 0),
        )
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(QueueTrackDto(trackId = "trk-b", title = "Track B")),
                currentIndex = 0,
            ),
        )

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        sessionManager.playNow(trackA)
        advanceUntilIdle()

        val command = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(command)
        assertEquals(RemoteCommandStatus.ACCEPTED, command!!.status)
        assertEquals("trk-b", sessionManager.sessionState.value.currentTrack?.id)
    }

    @Test
    fun remotePlayback_playNow_duplicateTrackIdentityStillConfirmsTheActiveOccurrence() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.success("OK")
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(playing = true, trackId = "trk-a", queueIndex = 1),
        )
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-a", title = "Track A"),
                    QueueTrackDto(trackId = "trk-a", title = "Track A"),
                ),
                currentIndex = 1,
            ),
        )

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        sessionManager.playNow(trackA)
        advanceUntilIdle()

        assertEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
        assertEquals(1, sessionManager.sessionState.value.queueIndex)
    }

    @Test
    fun remotePlayback_playNow_contradictoryOccurrenceNeverConfirms() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.success("OK")
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(playing = true, trackId = "trk-a", queueIndex = 1),
        )
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-a", title = "Track A"),
                    QueueTrackDto(trackId = "trk-b", title = "Track B"),
                ),
                currentIndex = 1,
            ),
        )

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        sessionManager.playNow(trackA)
        advanceUntilIdle()

        assertEquals(RemoteCommandStatus.ACCEPTED, sessionManager.sessionState.value.lastRemoteCommand?.status)
    }

    @Test
    fun remotePlayback_playNow_authorityChangeNeverConfirmsThePreviousEndpoint() = runTest(testDispatcher) {
        val clientA = mockk<LinkClient>(relaxed = true)
        val clientB = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns clientA
        every { connectionManager.getClient("desktop-node-2") } returns clientB
        listOf(clientA, clientB).forEach { client ->
            every { client.baseUrl } returns "http://192.168.1.50:8400"
            every { client.deviceToken } returns "valid-token"
            coEvery { client.getPlaybackState() } returns Result.success(PlaybackStateDto())
            coEvery { client.getQueue() } returns Result.success(QueueDto())
        }
        coEvery { clientA.sendPlaybackCommand("play", "", "trk-a") } returns Result.success("OK")
        val other = remoteEndpoint.copy(id = "desktop-node-2", name = "Desktop Two")

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        sessionManager.playNow(trackA)
        sessionManager.attachRemote(other) { _, _ -> }
        advanceUntilIdle()

        assertEquals("desktop-node-2", sessionManager.sessionState.value.activeEndpoint.id)
        assertNotEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
    }

    @Test
    fun remotePlayback_playNow_onFailure_marksRejectedAndDoesNotMutateQueue() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.failure(Exception("Action not supported"))

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        sessionManager.playNow(trackA)
        advanceUntilIdle()

        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        assertEquals(RemoteCommandStatus.REJECTED, lastCmd!!.status)
        assertEquals("Action not supported", lastCmd.resultMessage)

        // Queue must NOT have been optimistically modified
        assertEquals(0, sessionManager.sessionState.value.queue.size)
        assertNull(sessionManager.sessionState.value.currentTrack)
    }

    @Test
    fun remotePlayback_removeFromQueue_awaitsRemoteAuthority() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"

        coEvery { client.removeQueueItem("item-a", any(), any(), any()) } returns Result.success(Unit)
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-b", title = "Track B", artist = "Artist B", album = "Album B", duration = 200000L)
                ),
                currentIndex = 0,
            )
        )

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        coEvery { client.getPlaybackState() } returns Result.success(PlaybackStateDto(playing = true))
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-a", title = "Track A"),
                    QueueTrackDto(trackId = "trk-b", title = "Track B"),
                ),
                currentIndex = 0,
                itemIds = listOf("item-a", "item-b"),
                queueId = "q1",
                queueVersion = 1,
            )
        )

        sessionManager.playNow(trackA)
        advanceUntilIdle()

        // Now remove it
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-a", title = "Track A"),
                    QueueTrackDto(trackId = "trk-b", title = "Track B"),
                ),
                currentIndex = 0,
                itemIds = listOf("item-a", "item-b"),
                queueId = "q1",
                queueVersion = 1,
            )
        ) andThen Result.success(
            QueueDto(
                tracks = listOf(QueueTrackDto(trackId = "trk-b", title = "Track B")),
                currentIndex = 0,
                itemIds = listOf("item-b"),
                queueId = "q1",
                queueVersion = 2,
            )
        )
        sessionManager.removeFromQueue(0)
        advanceUntilIdle()

        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        assertEquals(RemoteCommandStatus.CONFIRMED, lastCmd!!.status)
        assertEquals("remove_queue_item", lastCmd.action)
        // The pre-delete snapshot is authoritative: deletion targets the ITEM,
        // not the track id that the UI held before the operation.
        assertEquals("item-a", lastCmd.param)

        // Queue should now contain only Track B
        val state = sessionManager.sessionState.value
        assertEquals(1, state.queue.size)
        assertEquals("trk-b", state.queue[0].id)
    }

    @Test
    fun remotePlayback_removeFromQueue_neverReadsAQueueFromARetiredClient() = runTest(testDispatcher) {
        val clientA = mockk<LinkClient>(relaxed = true)
        val clientB = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns clientA
        every { connectionManager.getClient("desktop-node-2") } returns clientB
        listOf(clientA, clientB).forEach { client ->
            every { client.baseUrl } returns "http://192.168.1.50:8400"
            every { client.deviceToken } returns "valid-token"
            coEvery { client.getPlaybackState() } returns Result.success(PlaybackStateDto())
            coEvery { client.getQueue() } returns Result.success(QueueDto())
        }
        val exact = QueueDto(
            tracks = listOf(
                QueueTrackDto(trackId = "trk-a", title = "Track A"),
                QueueTrackDto(trackId = "trk-b", title = "Track B"),
            ),
            currentIndex = 0,
            itemIds = listOf("item-a", "item-b"),
            queueId = "q1",
            queueVersion = 1,
        )
        var queueCalls = 0
        var suspendState = false
        val stateStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseState = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { clientA.getQueue() } coAnswers {
            queueCalls++
            Result.success(exact)
        }
        coEvery { clientA.getPlaybackState() } coAnswers {
            if (suspendState) {
                stateStarted.complete(Unit)
                releaseState.await()
            }
            Result.success(PlaybackStateDto(playing = true, trackId = "trk-a", queueIndex = 0))
        }
        coEvery { clientA.removeQueueItem("item-a", any(), any(), any()) } returns Result.success(Unit)
        val other = remoteEndpoint.copy(id = "desktop-node-2", name = "Desktop Two")

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        sessionManager.playNow(trackA)
        advanceUntilIdle()
        queueCalls = 0
        suspendState = true

        sessionManager.removeFromQueue(0)
        advanceUntilIdle()
        stateStarted.await()
        sessionManager.attachRemote(other) { _, _ -> }
        advanceUntilIdle()
        releaseState.complete(Unit)
        advanceUntilIdle()

        assertEquals("desktop-node-2", sessionManager.sessionState.value.activeEndpoint.id)
        assertEquals(1, queueCalls)
        assertNotEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
    }

    @Test
    fun remotePlayback_removeFromQueue_rejectsAmbiguousTrackOccurrenceWithoutMutation() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(playing = true, trackId = "trk-a", queueIndex = 0, queueSize = 2)
        )
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(
                    QueueTrackDto(trackId = "trk-a", title = "Track A"),
                    QueueTrackDto(trackId = "trk-a", title = "Track A duplicate"),
                ),
                currentIndex = 0,
                itemIds = listOf("item-a", "item-a"),
                queueId = "q1",
                queueVersion = 1,
            )
        )

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()
        sessionManager.removeFromQueue(0)
        advanceUntilIdle()

        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        assertEquals(RemoteCommandStatus.REJECTED, lastCmd!!.status)
        assertTrue(lastCmd.resultMessage.orEmpty().contains("no es verificable", ignoreCase = true))
        coVerify(exactly = 0) { client.removeQueueItem(any(), any(), any(), any()) }
    }

    @Test
    fun remotePlayback_playNow_whenGetQueueFails_marksAcceptedNotConfirmed() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"

        // Command succeeds on server, but subsequent queue synchronization fails
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.success("OK")
        coEvery { client.getPlaybackState() } returns Result.success(PlaybackStateDto(playing = true))
        coEvery { client.getQueue() } returns Result.failure(Exception("Remote queue fetch failed"))

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        sessionManager.playNow(trackA)
        advanceUntilIdle()

        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        // Must NOT be CONFIRMED, but ACCEPTED because server did accept the command
        assertEquals(RemoteCommandStatus.ACCEPTED, lastCmd!!.status)
        org.junit.Assert.assertTrue(lastCmd.resultMessage!!.contains("sincronización de estado pendiente"))
        assertEquals(0, sessionManager.sessionState.value.queue.size)
    }

    @Test
    fun remotePlayback_playNow_onTimeout_marksTimedOut() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } returns Result.failure(java.net.SocketTimeoutException("Read timeout"))

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        sessionManager.playNow(trackA)
        advanceUntilIdle()

        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        assertEquals(RemoteCommandStatus.TIMED_OUT, lastCmd!!.status)
    }

    @Test
    fun remotePlayback_playNow_onDisconnect_marksDisconnected() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        // Now simulate client disconnection
        every { connectionManager.getClient("desktop-node-1") } returns null

        sessionManager.playNow(trackA)
        advanceUntilIdle()

        val lastCmd = sessionManager.sessionState.value.lastRemoteCommand
        assertNotNull(lastCmd)
        assertEquals(RemoteCommandStatus.DISCONNECTED, lastCmd!!.status)
    }

    @Test
    fun remotePlayback_setRepeatMode_nonOptimistic_onlyMutatesOnConfirmation() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"

        // Simulate failure on server
        coEvery { client.setQueueRepeatMode("one", null, null) } returns Result.failure(Exception("Remote error"))

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        assertEquals(0, sessionManager.sessionState.value.repeatMode)

        sessionManager.setRepeatMode(1)
        advanceUntilIdle()

        // Local state should NOT have been optimistically changed to 1
        assertEquals(0, sessionManager.sessionState.value.repeatMode)
        assertEquals(RemoteCommandStatus.REJECTED, sessionManager.sessionState.value.lastRemoteCommand?.status)

        // Now simulate success
        coEvery { client.setQueueRepeatMode("all", null, null) } returns Result.success(org.michimusic.link.dto.QueueRepeatResponseDto(repeatMode = "all"))
        sessionManager.setRepeatMode(2)
        advanceUntilIdle()

        assertEquals(2, sessionManager.sessionState.value.repeatMode)
        assertEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
    }

    @Test
    fun remotePlayback_staleEndpointResponse_doesNotMutateNewEndpoint() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"

        // Setup delay so we can switch endpoints before response applies
        coEvery { client.sendPlaybackCommand("play", "", "trk-a") } coAnswers {
            kotlinx.coroutines.delay(50)
            Result.success("OK")
        }
        coEvery { client.getPlaybackState() } returns Result.success(PlaybackStateDto(playing = true))
        coEvery { client.getQueue() } returns Result.success(
            QueueDto(
                tracks = listOf(QueueTrackDto(trackId = "trk-a", title = "Track A")),
                currentIndex = 0,
            )
        )

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        sessionManager.playNow(trackA)

        // Switch active endpoint to LocalPhone while request is in flight
        sessionManager.selectLocalEndpoint()
        assertEquals(PlaybackEndpoint.LocalPhone.id, sessionManager.sessionState.value.activeEndpoint.id)

        advanceUntilIdle()

        // Active endpoint must remain LocalPhone, and stale command response must NOT overwrite it
        assertEquals(PlaybackEndpoint.LocalPhone.id, sessionManager.sessionState.value.activeEndpoint.id)
        assertFalse(sessionManager.sessionState.value.isRemoteActive)
    }

    @Test
    fun legacyCapabilityCannotSelectLegacyWhenAModernRevisionIsPresent() {
        val revision = org.michimusic.link.dto.UI9QueueRevision(
            bootId = "boot-1",
            queueId = "queue-1",
            version = 1,
            itemIds = listOf("item-a"),
            trackIds = listOf("trk-a"),
        )

        assertFalse(sessionManager.legacyQueueAuthorityAllowed(remoteEndpoint, revision))
        assertTrue(sessionManager.legacyQueueAuthorityAllowed(remoteEndpoint, null))
    }

    @Test
    fun legacyCapabilityCannotDowngradeAcrossModernVersionOrDegradedEvidence() {
        assertFalse(
            "A present modern queue version must outrank a legacy capability",
            sessionManager.legacyQueueAuthorityAllowed(
                remoteEndpoint, null, queueVersionKnown = true, degraded = false,
            ),
        )
        assertFalse(
            "Degraded modern evidence must outrank a legacy capability",
            sessionManager.legacyQueueAuthorityAllowed(
                remoteEndpoint, null, queueVersionKnown = false, degraded = true,
            ),
        )
        assertTrue(
            "A clean legacy host with no modern evidence stays legacy",
            sessionManager.legacyQueueAuthorityAllowed(
                remoteEndpoint, null, queueVersionKnown = false, degraded = false,
            ),
        )
    }

    @Test
    fun remoteSeek_burstIsCoalescedAndFinalPositionWins() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        coEvery { client.sendSeek(any()) } returns Result.success("OK")

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()

        repeat(100) { index ->
            sessionManager.seekTo(index * 100L)
        }
        advanceUntilIdle()

        coVerify(exactly = 1) { client.sendSeek(9_900L) }
    }

    @Test
    fun remoteSeek_keepsTheLatestRequestArrivingWhileAnEarlierSendIsInFlight() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        every { client.baseUrl } returns "http://192.168.1.50:8400"
        every { client.deviceToken } returns "valid-token"
        val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
        var first = true
        coEvery { client.sendSeek(any()) } coAnswers {
            if (first) {
                first = false
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            Result.success("OK")
        }

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()

        sessionManager.seekTo(100L)
        advanceUntilIdle()
        firstStarted.await()
        sessionManager.seekTo(200L)
        advanceUntilIdle()
        releaseFirst.complete(Unit)
        advanceUntilIdle()

        coVerify(exactly = 1) { client.sendSeek(100L) }
        coVerify(exactly = 1) { client.sendSeek(200L) }
    }

    @Test
    fun remoteSeek_doesNotOrphanARequestQueuedWhileAFailedSendIsFinishing() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        var first = true
        val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { client.sendSeek(any()) } coAnswers {
            if (first) {
                first = false
                firstStarted.complete(Unit)
                releaseFirst.await()
                Result.failure(java.io.IOException("seek failed"))
            } else {
                Result.success("OK")
            }
        }

        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()

        sessionManager.seekTo(100L)
        advanceUntilIdle()
        firstStarted.await()
        sessionManager.seekTo(200L)
        advanceUntilIdle()
        releaseFirst.complete(Unit)
        advanceUntilIdle()

        coVerify(exactly = 1) { client.sendSeek(100L) }
        coVerify(exactly = 1) { client.sendSeek(200L) }
    }

    @Test
    fun removeQueueItem_targetsTheDuplicateInstanceAndConfirmsItsAbsence() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        var removed = false
        coEvery { client.removeQueueItem("item-1", any(), any(), any()) } coAnswers {
            removed = true
            Result.success(Unit)
        }
        val before = QueueDto(
            tracks = listOf(
                QueueTrackDto("trk-a", "Track A"),
                QueueTrackDto("trk-a", "Track A"),
            ),
            currentIndex = 0,
            queueId = "q-1",
            queueVersion = 4,
            itemIds = listOf("item-1", "item-2"),
        )
        val after = before.copy(
            tracks = listOf(QueueTrackDto("trk-a", "Track A")),
            currentIndex = 0,
            queueVersion = 5,
            itemIds = listOf("item-2"),
        )
        coEvery { client.getQueue() } coAnswers {
            Result.success(if (removed) after else before)
        }
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }

        sessionManager.removeQueueItem("item-1", "trk-a")
        advanceUntilIdle()

        coVerify(exactly = 1) { client.removeQueueItem("item-1", any(), any(), any()) }
        coVerify(exactly = 0) { client.removeQueueItem("item-2", any(), any(), any()) }
        assertEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
        assertEquals(listOf("item-2"), sessionManager.sessionState.value.queueItemIds)
    }

    @Test
    fun removeQueueItem_rejectsAChangedInstanceWithoutDeletingAnything() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val before = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "Track A")),
            currentIndex = 0,
            queueId = "q-1",
            queueVersion = 4,
            itemIds = listOf("item-1"),
        )
        coEvery { client.getQueue() } returns Result.success(before)
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        coEvery { client.getQueue() } returns Result.success(
            before.copy(tracks = listOf(QueueTrackDto("trk-b", "Track B")), itemIds = listOf("item-1")),
        )

        sessionManager.removeQueueItem("item-1", "trk-a")
        advanceUntilIdle()

        coVerify(exactly = 0) { client.removeQueueItem(any(), any(), any(), any()) }
        assertEquals(RemoteCommandStatus.CONFLICT, sessionManager.sessionState.value.lastRemoteCommand?.status)
    }

    @Test
    fun moveQueueItem_confirmsTheExactObservedSequence() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val before = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "A"), QueueTrackDto("trk-b", "B")),
            currentIndex = 0,
            queueId = "q-1",
            queueVersion = 4,
            itemIds = listOf("item-1", "item-2"),
        )
        val after = before.copy(
            tracks = listOf(QueueTrackDto("trk-b", "B"), QueueTrackDto("trk-a", "A")),
            queueVersion = 5,
            itemIds = listOf("item-2", "item-1"),
        )
        coEvery { client.getQueue() } returns Result.success(before)
        coEvery { client.reorderQueueItems(listOf("item-2", "item-1"), "q-1", any(), any()) } returns Result.success(Unit)
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        coEvery { client.getQueue() } returns Result.success(before) andThen Result.success(after)

        sessionManager.moveQueueItem("item-2", -1)
        advanceUntilIdle()

        coVerify(exactly = 1) { client.reorderQueueItems(listOf("item-2", "item-1"), "q-1", any(), any()) }
        assertEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
        assertEquals(listOf("item-2", "item-1"), sessionManager.sessionState.value.queueItemIds)
    }

    @Test
    fun skipToQueueItem_confirmsTheInstanceNotTheOldIndex() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val before = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "A"), QueueTrackDto("trk-b", "B")),
            currentIndex = 0,
            queueId = "q-1",
            queueVersion = 4,
            ui9QueueVersionPresent = true,
            itemIds = listOf("item-1", "item-2"),
        )
        val after = before.copy(currentIndex = 1, queueVersion = 5)
        coEvery { client.getQueue() } returns Result.success(before)
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, queueIndex = 0),
        )
        coEvery { client.jumpQueueToItem("item-2", 4, "q-1", null) } returns Result.success("ok")
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()
        assertEquals(listOf("item-1", "item-2"), sessionManager.sessionState.value.queueItemIds)
        coEvery { client.getQueue() } returns Result.success(after)

        sessionManager.skipToQueueItem("item-2", "trk-b")
        advanceUntilIdle()

        coVerify(exactly = 1) { client.jumpQueueToItem("item-2", 4, "q-1", null) }
        assertEquals(RemoteCommandStatus.CONFIRMED, sessionManager.sessionState.value.lastRemoteCommand?.status)
        assertEquals(1, sessionManager.sessionState.value.queueIndex)
    }

    @Test
    fun queueVersionConflict_refreshesSnapshotAndDoesNotRetryTheMutation() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val before = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "A"), QueueTrackDto("trk-b", "B")),
            currentIndex = 0,
            queueId = "q-1",
            queueVersion = 4,
            ui9QueueVersionPresent = true,
            serverBootId = "boot-1",
            itemIds = listOf("item-1", "item-2"),
        )
        coEvery { client.getQueue() } returns Result.success(before)
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, queueIndex = 0),
        )
        coEvery {
            client.jumpQueueToItem("item-2", 4, "q-1", "boot-1")
        } returns Result.failure(
            org.michimusic.link.errors.LinkException.QueueVersionConflict(4, 5),
        )
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()

        sessionManager.skipToQueueItem("item-2", "trk-b")
        advanceUntilIdle()

        coVerify(exactly = 1) { client.jumpQueueToItem("item-2", 4, "q-1", "boot-1") }
        assertEquals(RemoteCommandStatus.CONFLICT, sessionManager.sessionState.value.lastRemoteCommand?.status)
        // Safe authoritative refresh happened; the mutation was not replayed.
        coVerify(atLeast = 2) { client.getQueue() }
    }

    @Test
    fun queueDegradedReconcileIsExplicitAndRefreshesState() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val queue = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "A")),
            currentIndex = 0,
            queueId = "q-1",
            queueVersion = 6,
            serverBootId = "boot-1",
            itemIds = listOf("item-1"),
            queueDegraded = true,
        )
        coEvery { client.getQueue() } returns Result.success(queue)
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, queueIndex = 0),
        )
        coEvery { client.reconcileQueue() } returns Result.success(Unit)
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()

        sessionManager.reconcileRemoteQueue()
        advanceUntilIdle()

        coVerify(exactly = 1) { client.reconcileQueue() }
        coVerify(atLeast = 2) { client.getQueue() }
    }


    @Test
    fun queueVersionZeroIsARealPreconditionNotAbsence() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val queue = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "A")),
            currentIndex = 0, queueId = "q-0", queueVersion = 0,
            ui9QueueVersionPresent = true,
            itemIds = listOf("item-0"),
        )
        coEvery { client.getQueue() } returns Result.success(queue)
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, queueIndex = 0),
        )
        coEvery { client.jumpQueueToItem("item-0", 0, "q-0", null) } returns Result.success("ok")
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()
        sessionManager.skipToQueueItem("item-0", "trk-a")
        advanceUntilIdle()
        coVerify(exactly = 1) { client.jumpQueueToItem("item-0", 0, "q-0", null) }
        coVerify(exactly = 0) { client.queueJump(any(), any()) }
    }

    @Test
    fun remoteIndexWithoutQueueItemIdUsesUnsupportedNotLegacyJump() = runTest(testDispatcher) {
        val client = mockk<LinkClient>(relaxed = true)
        every { connectionManager.getClient("desktop-node-1") } returns client
        val queue = QueueDto(
            tracks = listOf(QueueTrackDto("trk-a", "A")),
            currentIndex = 0, queueId = "q-1", queueVersion = 1,
            itemIds = emptyList(),
        )
        coEvery { client.getQueue() } returns Result.success(queue)
        coEvery { client.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, queueIndex = 0),
        )
        sessionManager.attachRemote(remoteEndpoint) { _, _ -> }
        advanceUntilIdle()
        sessionManager.skipToQueueIndex(0)
        advanceUntilIdle()
        coVerify(exactly = 0) { client.queueJump(any(), any()) }
        assertEquals(
            RemoteCommandStatus.UNSUPPORTED,
            sessionManager.sessionState.value.lastRemoteCommand?.status,
        )
    }

    @Test
    fun localSeek_staysImmediateWithoutRemoteHttp() = runTest(testDispatcher) {
        sessionManager.seekTo(1_234L)

        verify(exactly = 1) { audioController.seekTo(1_234L) }
        coVerify(exactly = 0) { connectionManager.getClient(any()) }
    }
}
