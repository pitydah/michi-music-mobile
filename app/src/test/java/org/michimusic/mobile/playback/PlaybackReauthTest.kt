package org.michimusic.mobile.playback

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.errors.LinkException
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider
import org.michimusic.mobile.devices.home.HomeSessionAuthority
import org.michimusic.mobile.devices.home.HomeSessionLease
import org.michimusic.player.AudioController
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.PlayerState

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackReauthTest {
    private val dispatcher = StandardTestDispatcher()
    private val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    private val testScope = CoroutineScope(
        SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, throwable -> uncaught += throwable },
    )
    private val homeId = "H".repeat(43)
    private val serverId = "S".repeat(43)
    private val origin = "https://music.local:8443"
    private val spki = "sha256/" + "A".repeat(44)
    private val anchor = AirCatHomeAnchor(
        homeId = homeId,
        authorityMichiId = homeId,
        authorityPublicKeyBase64Url = "R".repeat(43),
        sourceMichiId = serverId,
        tlsSpkiSha256 = spki,
        pinnedBaseUrl = origin,
    )

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        PlayerDependencies.resetTestingOverrides()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        runCatching { dispatcher.scheduler.advanceUntilIdle() }
        try {
            PlayerDependencies.resetTestingOverrides()
        } finally {
            Dispatchers.resetMain()
        }
        if (uncaught.isNotEmpty()) {
            throw AssertionError("Unexpected coroutine failure", uncaught.first())
        }
    }

    @Test
    fun `401 on a home read reauthenticates once and applies only the fresh snapshot`() = runTest(dispatcher) {
        val old = mockk<LinkClient>(relaxed = true)
        val fresh = mockk<LinkClient>(relaxed = true)
        coEvery { old.getPlaybackState() } returns Result.failure(LinkException.Unauthorized)
        coEvery { fresh.getPlaybackState() } returns Result.success(
            PlaybackStateDto(state = "playing", playing = true, title = "Fresh", trackId = "track-fresh", queueIndex = 0),
        )
        coEvery { fresh.getQueue() } returns Result.success(QueueDto())
        val oldLease = HomeSessionLease(
            client = old, homeId = homeId, serverMichiId = serverId,
            clientMichiId = "C".repeat(43), canonicalOrigin = origin,
            tlsSpkiSha256 = spki, generation = 1, expiresAtMonotonicMs = Long.MAX_VALUE,
            roles = setOf("music_player"),
        )
        val freshLease = oldLease.copy(client = fresh, generation = 2)
        val homeSession = mockk<HomeSessionAuthority>(relaxed = true)
        var currentLease = oldLease
        var authentications = 0
        every { homeSession.currentLease(any()) } answers { currentLease }
        coEvery { homeSession.ensureAuthenticated(anchor) } answers {
            authentications += 1
            if (authentications == 1) {
                Result.success(oldLease)
            } else {
                currentLease = freshLease
                Result.success(freshLease)
            }
        }
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        every { registry.getDevice("remote_1") } returns PairedDevice(
            deviceId = "remote_1", deviceToken = "", lastUrl = origin, michiId = serverId,
        )
        val trust = object : AirCatHomeAuthorityProvider {
            override fun anchorFor(homeId: String): AirCatHomeAnchor? = anchor
            override fun anchorForSource(sourceMichiId: String): AirCatHomeAnchor? = anchor
        }
        val linkDiscovery = mockk<LinkDiscovery>(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? = null
        }
        connectionManager.updateState("remote_1", SyncConnectionState.CONNECTED)
        val audioController = mockk<AudioController>(relaxed = true)
        every { audioController.state } returns MutableStateFlow(PlayerState())
        val manager = PlaybackSessionManager(
            audioController = audioController,
            connectionManager = connectionManager,
            linkDiscovery = linkDiscovery,
            registry = registry,
            homeTrust = trust,
            homeSession = homeSession,
            ioDispatcher = dispatcher,
            scope = testScope,
        )
        manager.attachRemote(
            PlaybackEndpoint("remote_1", "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false, capabilities = setOf("PLAYBACK", "REMOTE_CONTROL", "LEGACY_QUEUE")),
        ) { _, _ -> }
        dispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 1) { old.getPlaybackState() }
        verify(exactly = 1) { homeSession.invalidateIfGeneration(homeId, 1L, any()) }
        coVerify(exactly = 2) { homeSession.ensureAuthenticated(anchor) }
        coVerify(exactly = 1) { fresh.getPlaybackState() }
        assertEquals("remote_1", manager.sessionState.value.activeEndpoint.id)
        assertTrue(manager.sessionState.value.isRemoteActive)
        assertEquals("track-fresh", manager.sessionState.value.currentTrack?.id)
    }
}
