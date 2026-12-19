package org.michimusic.mobile.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.identity.IdentityState
import org.michimusic.link.identity.MichiIdentity
import org.michimusic.link.identity.MichiIdentityAuthority
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider
import org.michimusic.mobile.devices.home.HomeSessionAuthority
import org.michimusic.mobile.devices.home.HomeSessionLease
import org.michimusic.mobile.rules.MainDispatcherRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncWizardTransportAuthorityTest {
    private val dispatcher = StandardTestDispatcher()
    @get:Rule val mainDispatcherRule = MainDispatcherRule(dispatcher)
    private lateinit var context: Context
    private lateinit var linkDiscovery: LinkDiscovery
    private lateinit var registry: PairedDeviceRegistry
    private lateinit var connectionManager: ConnectionManager
    private lateinit var trackRepository: SyncedTrackRepository
    private lateinit var identityAuthority: MichiIdentityAuthority
    private lateinit var homeSession: HomeSessionAuthority

    private val origin = "https://music.local:8443"
    private val homeId = "H".repeat(43)
    private val serverId = "S".repeat(43)
    private val clientId = "C".repeat(43)
    private val anchor = AirCatHomeAnchor(
        homeId = homeId,
        authorityMichiId = homeId,
        authorityPublicKeyBase64Url = "R".repeat(43),
        sourceMichiId = serverId,
        tlsSpkiSha256 = "sha256/" + "A".repeat(44),
        pinnedBaseUrl = origin,
    )
    private val trust = object : AirCatHomeAuthorityProvider {
        override fun anchorFor(homeId: String): AirCatHomeAnchor? = anchor.takeIf { it.homeId == homeId }
        override fun anchorForSource(sourceMichiId: String): AirCatHomeAnchor? =
            anchor.takeIf { it.sourceMichiId == sourceMichiId }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        linkDiscovery = mockk(relaxed = true)
        registry = mockk(relaxed = true)
        connectionManager = mockk(relaxed = true)
        trackRepository = mockk(relaxed = true)
        homeSession = mockk(relaxed = true)
        every { linkDiscovery.peers } returns MutableStateFlow(emptyMap())
        every { connectionManager.connectionStates } returns MutableStateFlow(emptyMap())
        every { registry.getAllDevices() } returns emptyList()
        every { registry.saveDeviceIfCurrent(any(), any()) } returns true
        val identity = mockk<MichiIdentity>(relaxed = true)
        every { identity.michiId } returns clientId
        identityAuthority = MichiIdentityAuthority(context, factory = { identity },
            initialState = IdentityState.Ready(identity))
    }

    @After
    fun tearDown() {
        runCatching { dispatcher.scheduler.advanceUntilIdle() }
    }

    private fun viewModel(): SyncViewModel = SyncViewModel(
        context = context,
        linkDiscovery = linkDiscovery,
        registry = registry,
        connectionManager = connectionManager,
        identityAuthority = identityAuthority,
        trackRepository = trackRepository,
        airCatHomeTrust = trust,
        homeSessionAuthority = homeSession,
        restoreSyncStateOnInit = false,
    )

    private fun lease(client: LinkClient, generation: Long = 1L): HomeSessionLease =
        HomeSessionLease(
            client = client, homeId = homeId, serverMichiId = serverId, clientMichiId = clientId,
            canonicalOrigin = origin, tlsSpkiSha256 = anchor.tlsSpkiSha256,
            generation = generation, expiresAtMonotonicMs = Long.MAX_VALUE,
            roles = setOf("music_server"),
        )

    private fun homeDevice(): PairedDevice = PairedDevice(
        deviceId = "home-device", deviceToken = "", lastUrl = origin, michiId = serverId,
    )

    @Test fun `wizard uses the live Home lease instead of constructing a ConnectionManager client`() = runTest(dispatcher) {
        val leaseClient = mockk<LinkClient>(relaxed = true)
        every { leaseClient.baseUrl } returns origin
        coEvery { leaseClient.getServerInfo() } returns Result.failure(IllegalStateException("offline"))
        coEvery { leaseClient.fetchSyncManifest(any()) } returns Result.failure(IllegalStateException("offline"))
        val lease = lease(leaseClient)
        every { registry.getDevice("home-device") } returns homeDevice()
        every { homeSession.currentLease(any()) } returns lease
        coEvery { homeSession.ensureAuthenticated(anchor) } returns Result.success(lease)

        val vm = viewModel()
        vm.loadWizardData("home-device")
        advanceUntilIdle()

        coVerify(exactly = 1) { leaseClient.getServerInfo() }
        coVerify(exactly = 1) { leaseClient.fetchSyncManifest("home-device") }
        verify(exactly = 0) { connectionManager.getClient(any()) }
        verify(exactly = 0) { connectionManager.connect(any()) }
        assertEquals(false, vm.wizardUiState.value.isLoading)
        assertNotNull(vm.wizardUiState.value.error)
    }

    @Test fun `revoked Home session fails closed without falling back to legacy transport`() = runTest(dispatcher) {
        val managed = mockk<LinkClient>(relaxed = true)
        every { registry.getDevice("home-device") } returns homeDevice()
        every { connectionManager.getClient("home-device") } returns managed
        coEvery { homeSession.ensureAuthenticated(anchor) } returns Result.failure(IllegalStateException("revoked"))

        val vm = viewModel()
        vm.loadWizardData("home-device")
        advanceUntilIdle()

        verify(exactly = 0) { connectionManager.getClient(any()) }
        coVerify(exactly = 0) { managed.getServerInfo() }
        assertEquals(false, vm.wizardUiState.value.isLoading)
        assertTrue(vm.wizardUiState.value.error.orEmpty().contains("Home"))
    }

    @Test fun `lease rotation during wizard read rejects the late manifest`() = runTest(dispatcher) {
        val leaseClient = mockk<LinkClient>(relaxed = true)
        val nextClient = mockk<LinkClient>(relaxed = true)
        every { leaseClient.baseUrl } returns origin
        every { nextClient.baseUrl } returns origin
        val first = lease(leaseClient, generation = 1L)
        val second = lease(nextClient, generation = 2L)
        var current: HomeSessionLease? = first
        every { registry.getDevice("home-device") } returns homeDevice()
        every { homeSession.currentLease(any()) } answers { current }
        coEvery { homeSession.ensureAuthenticated(anchor) } returns Result.success(first)
        coEvery { leaseClient.getServerInfo() } answers {
            current = second
            Result.failure(IllegalStateException("offline"))
        }

        val vm = viewModel()
        vm.loadWizardData("home-device")
        advanceUntilIdle()

        coVerify(exactly = 1) { leaseClient.getServerInfo() }
        coVerify(exactly = 0) { leaseClient.fetchSyncManifest(any()) }
        coVerify(exactly = 0) { nextClient.fetchSyncManifest(any()) }
        assertTrue(vm.wizardUiState.value.error.orEmpty().contains("sesión"))
        verify(exactly = 0) { connectionManager.getClient(any()) }
    }

    @Test fun `legacy endpoint without Home anchor still uses its managed client`() = runTest(dispatcher) {
        val managed = mockk<LinkClient>(relaxed = true)
        every { registry.getDevice("legacy-device") } returns PairedDevice(
            deviceId = "legacy-device", deviceToken = "legacy-token", lastUrl = "http://192.168.1.20:8400",
        )
        every { connectionManager.getClient("legacy-device") } returns managed
        coEvery { managed.getServerInfo() } returns Result.failure(IllegalStateException("offline"))
        coEvery { managed.fetchSyncManifest("legacy-device") } returns Result.failure(IllegalStateException("offline"))

        val vm = viewModel()
        vm.loadWizardData("legacy-device")
        advanceUntilIdle()

        coVerify(exactly = 1) { managed.getServerInfo() }
        coVerify(exactly = 1) { managed.fetchSyncManifest("legacy-device") }
        coVerify(exactly = 0) { homeSession.ensureAuthenticated(any()) }
    }
}
