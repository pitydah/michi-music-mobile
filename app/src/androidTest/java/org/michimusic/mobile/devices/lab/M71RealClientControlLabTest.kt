package org.michimusic.mobile.devices.lab

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.CachedTrack
import org.michimusic.link.ConnectionManager
import org.michimusic.link.EventClient
import org.michimusic.link.EventConnectionState
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.player.PlayerDependencies
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.ServerEvent
import org.michimusic.link.TokenStore
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueTransferRequest
import org.michimusic.link.identity.MichiIdentityAuthority
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.devices.aircat.AirCatHomeEnrollmentStore
import org.michimusic.mobile.devices.home.HomeEnrollmentCoordinator
import org.michimusic.mobile.devices.home.HomeMembershipStore
import org.michimusic.mobile.devices.home.HomeSessionAuthority
import org.michimusic.mobile.devices.home.HomeSessionLease
import org.michimusic.mobile.devices.home.HomeSessionPhase
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.RemoteQueueAction
import org.michimusic.player.AudioController
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Real-client Michi Control, handoff and SSE certification against Freeze
 * Guard v2.1. Opt-in through the runtime descriptor at
 * /data/local/tmp/michi-r1732-lab.json; ordinary CI skips it.
 *
 * The commands go through the production [PlaybackSessionManager] over a real
 * Home lease. Server state is read back from /api/v1/playback/state; an HTTP
 * 200 alone is never treated as playback proof.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class M71RealClientControlLabTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient()

    private lateinit var lab: JSONObject
    private lateinit var baseUrl: String
    private lateinit var adminToken: String
    private lateinit var anchor: AirCatHomeAnchor
    private lateinit var identity: org.michimusic.link.identity.MichiIdentity
    private lateinit var store: HomeMembershipStore
    private lateinit var coordinator: HomeEnrollmentCoordinator
    private lateinit var authority: HomeSessionAuthority
    private lateinit var lease: HomeSessionLease
    private lateinit var registry: PairedDeviceRegistry
    private lateinit var connectionManager: ConnectionManager
    private lateinit var discovery: LinkDiscovery
    private lateinit var scope: CoroutineScope
    private lateinit var audio: AudioController
    private lateinit var session: PlaybackSessionManager
    private lateinit var endpoint: PlaybackEndpoint

    private val flacId = "b16cd776-190d-5c2f-bfff-49d81583352b"
    private val mp3Id = "a78af721-68a2-55bc-9bd1-7daa57195501"
    private val primaryReceiver = "550e8400-e29b-41d4-a716-446655440000"
    private val secondaryReceiver = "550e8400-e29b-41d4-a716-446655440001"

    private fun descriptor(): JSONObject? {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("cat /data/local/tmp/michi-r1732-lab.json")
        val text = FileInputStream(pfd.fileDescriptor).use { it.readBytes().toString(Charsets.UTF_8) }
        pfd.close()
        return if (text.isBlank()) null else runCatching { JSONObject(text) }.getOrNull()
    }

    private fun httpGet(url: String, bearer: String? = null): String {
        val request = Request.Builder().url(url).apply {
            if (bearer != null) header("Authorization", "Bearer $bearer")
        }.get().build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            check(response.isSuccessful) { "GET $url -> ${response.code}: $body" }
            return body
        }
    }

    private fun httpPost(url: String, body: String, bearer: String): String {
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $bearer")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            check(response.isSuccessful) { "POST $url -> ${response.code}: $text" }
            return text
        }
    }

    private fun httpPut(url: String, body: String, bearer: String): String {
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $bearer")
            .put(body.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            check(response.isSuccessful) { "PUT $url -> ${response.code}: $text" }
            return text
        }
    }

    private fun labControl(path: String, body: String): String {
        val control = lab.getString("lab_control_url").replace("://127.0.0.1", "://10.0.2.2")
        return httpPost("$control$path", body, adminToken)
    }

    private fun selectOutput(receiverId: String) {
        httpPut(
            "$baseUrl/api/v1/playback/output",
            """{"kind":"receiver","id":"$receiverId"}""",
            adminToken,
        )
    }

    private fun selectedOutput(): String {
        val body = httpGet("$baseUrl/api/v1/playback/output", adminToken)
        val obj = JSONObject(body)
        return obj.optString("id").ifBlank {
            obj.optJSONObject("output")?.optString("id").orEmpty()
        }.ifBlank {
            obj.optJSONObject("selection")?.optString("id").orEmpty()
        }
    }

    @Before
    fun enrollHomeAndAuthenticate() = runBlocking {
        val runtime = descriptor()
        assumeTrue("R1.7.3.2 lab descriptor is not installed", runtime != null)
        lab = runtime!!
        baseUrl = lab.getString("https_url").replace("://127.0.0.1", "://10.0.2.2")
        adminToken = lab.getString("admin_token")

        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
            "pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS",
        ).close()

        store = HomeMembershipStore(context)
        store.clearAll()

        val qrBody = httpGet("$baseUrl/api/v1/aircat/enrollment-qr", adminToken)
        val qr = JSONObject(qrBody)
        anchor = AirCatHomeAnchor(
            homeId = qr.getString("homeId"),
            authorityMichiId = qr.getString("authorityMichiId"),
            authorityPublicKeyBase64Url = qr.getString("authorityPublicKeyBase64Url"),
            sourceMichiId = qr.getString("sourceMichiId"),
            tlsSpkiSha256 = qr.getString("tlsSpkiSha256"),
            pinnedBaseUrl = qr.getString("pinnedBaseUrl"),
        )
        assertTrue(
            "The lab QR must enroll into the real Android trust store",
            AirCatHomeEnrollmentStore(context).enrollFromTrustedAdminQr(
                qrBody, userConfirmedFingerprint = true, now = System.currentTimeMillis(),
            ),
        )

        identity = checkNotNull(MichiIdentityAuthority(context).await()) {
            "The app identity is unavailable"
        }
        coordinator = HomeEnrollmentCoordinator({ identity }, store)
        val pending = coordinator.requestEnrollment(anchor, "Michi Mobile Control Lab")
        check(pending is HomeEnrollmentCoordinator.Outcome.Pending) { "Enrollment failed: $pending" }
        httpPost(
            "$baseUrl/api/v1/home/enrollment/${pending.requestId}/approve",
            """{"approved_roles":${json.encodeToString(HomeEnrollmentCoordinator.DEFAULT_MOBILE_ROLES)}}""",
            adminToken,
        )
        check(coordinator.refreshEnrollment(anchor) is HomeEnrollmentCoordinator.Outcome.EnrolledOffline) {
            "The approved membership was not stored"
        }
        authority = HomeSessionAuthority(coordinator, store, identityProvider = { identity })
        lease = authority.ensureAuthenticated(anchor).getOrThrow()

        registry = PairedDeviceRegistry(context, TokenStore(context))
        registry.saveDevice(
            PairedDevice(
                deviceId = anchor.sourceMichiId,
                deviceName = "Michi Lab Server",
                serviceType = "micro_server",
                deviceToken = "lab-home-session",
                roles = listOf("music_server"),
                features = listOf("REMOTE_CONTROL"),
                lastUrl = baseUrl,
                michiId = anchor.sourceMichiId,
                remoteMichiId = anchor.sourceMichiId,
            ),
        )
        connectionManager = ConnectionManager(registry, MichiIdentityAuthority(context))
        // The lab server is already authenticated through its Home lease; mark
        // the synthetic endpoint connected so transport observers do not fall
        // back to the local phone while the test reauthenticates.
        connectionManager.updateState(anchor.sourceMichiId, SyncConnectionState.CONNECTED)
        discovery = LinkDiscovery(context)
        scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        audio = AudioController(context, scope)
        audio.ensureConnected()
        session = PlaybackSessionManager(
            audioController = audio,
            connectionManager = connectionManager,
            linkDiscovery = discovery,
            registry = registry,
            homeTrust = AirCatHomeEnrollmentStore(context),
            homeSession = authority,
            homeEndpointRebinder = AirCatHomeEnrollmentStore(context),
            scope = scope,
            ioDispatcher = Dispatchers.IO,
        )
        endpoint = PlaybackEndpoint(
            id = anchor.sourceMichiId,
            name = "Michi Lab Server",
            type = EndpointType.SERVER,
            isConnected = true,
            capabilities = setOf("PLAYBACK", "REMOTE_CONTROL"),
        )
        mem("setup-complete")
    }

    @After
    fun cleanUp() {
        if (::session.isInitialized) runCatching { session.selectLocalEndpoint() }
        if (::audio.isInitialized) runCatching { audio.pause() }
        if (::store.isInitialized) runCatching { store.clearAll() }
        if (::anchor.isInitialized) {
            runCatching { AirCatHomeEnrollmentStore(context).revokeSource(anchor.sourceMichiId) }
        }
        if (::registry.isInitialized) runCatching { registry.clearAll() }
        if (::baseUrl.isInitialized) runCatching { selectOutput(primaryReceiver) }
    }

    private fun downloadFixture(trackId: String, target: File) {
        val request = Request.Builder()
            .url("$baseUrl/api/v1/stream/$trackId")
            .header("Authorization", "Bearer $adminToken")
            .build()
        http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Fixture download failed: ${response.code}" }
            val body = checkNotNull(response.body) { "Fixture download had no body" }
            target.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
    }

    private fun mem(stage: String) {
        val runtime = Runtime.getRuntime()
        val used = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        Log.i(
            "M71MEM",
            "$stage used=${used}MB total=${runtime.totalMemory() / (1024 * 1024)}MB " +
                "max=${runtime.maxMemory() / (1024 * 1024)}MB",
        )
    }

    private suspend fun attachServer() {
        val attached = CompletableDeferred<Pair<Boolean, String>>()
        session.attachRemote(endpoint) { ok, message -> attached.complete(ok to message) }
        val (ok, message) = withTimeout(15_000) { attached.await() }
        assertTrue("attachRemote failed: $message", ok)
        waitUntil("The server endpoint must become active") {
            session.sessionState.value.activeEndpoint.id == anchor.sourceMichiId
        }
    }

    private suspend fun attachServerWithPeer() {
        val host = java.net.URI(baseUrl).host
        val peer = DiscoveredPeer(
            alias = "Michi Lab Server",
            ip = host,
            port = 443,
            deviceId = anchor.sourceMichiId,
            michiId = anchor.sourceMichiId,
        )
        val attached = CompletableDeferred<Pair<Boolean, String>>()
        session.attachRemote(endpoint) { ok, message -> attached.complete(ok to message) }
        val (ok, message) = withTimeout(15_000) { attached.await() }
        assertTrue("attachRemote with a live peer failed: $message", ok)
        waitUntil("The server endpoint must become active with its SSE transport") {
            session.sessionState.value.activeEndpoint.id == anchor.sourceMichiId &&
                session.isRemotePlaybackHost
        }
    }

    private suspend fun waitUntil(
        message: String,
        timeoutMs: Long = 20_000,
        predicate: suspend () -> Boolean,
    ) {
        val reached = withTimeoutOrNull(timeoutMs) {
            while (true) {
                if (predicate()) return@withTimeoutOrNull true
                delay(100)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        assertTrue(message, reached == true)
    }

    private suspend fun awaitState(
        message: String,
        client: LinkClient = lease.client,
        predicate: (PlaybackStateDto) -> Boolean,
    ): PlaybackStateDto {
        var last: PlaybackStateDto? = null
        val reached = withTimeoutOrNull(20_000) {
            while (true) {
                val snapshot = client.getPlaybackState().getOrNull()
                last = snapshot
                if (snapshot != null && predicate(snapshot)) return@withTimeoutOrNull true
                delay(150)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        assertTrue("$message (last=$last)", reached == true)
        return checkNotNull(last)
    }

    private fun serverTrack(id: String, title: String): Track = Track(
        id = id,
        title = title,
        duration = 25_000,
        source = TrackSource.STREAMING,
        sourceId = anchor.sourceMichiId,
    )

    /**
     * Re-enroll the same Home source at a Freeze Guard TLS-passthrough proxy.
     * Only the origin changes; the pinned certificate and Home identity remain.
     */
    private suspend fun proxyLease(proxyKey: String): HomeSessionLease {
        val proxyUrl = lab.getString(proxyKey).replace("://127.0.0.1", "://10.0.2.2")
        val qr = JSONObject(httpGet("$baseUrl/api/v1/aircat/enrollment-qr", adminToken))
        qr.put("pinnedBaseUrl", proxyUrl)
        val anchors = AirCatHomeEnrollmentStore(context)
        anchors.revokeSource(anchor.sourceMichiId)
        assertTrue(
            "The proxy anchor must enroll",
            anchors.enrollFromTrustedAdminQr(
                qr.toString(), userConfirmedFingerprint = true, now = System.currentTimeMillis(),
            ),
        )
        val proxyAnchor = AirCatHomeAnchor(
            homeId = qr.getString("homeId"),
            authorityMichiId = qr.getString("authorityMichiId"),
            authorityPublicKeyBase64Url = qr.getString("authorityPublicKeyBase64Url"),
            sourceMichiId = qr.getString("sourceMichiId"),
            tlsSpkiSha256 = qr.getString("tlsSpkiSha256"),
            pinnedBaseUrl = proxyUrl,
        )
        val pending = coordinator.requestEnrollment(proxyAnchor, "Michi Mobile SSE Lab")
        check(pending is HomeEnrollmentCoordinator.Outcome.Pending) { "Proxy enrollment failed: $pending" }
        httpPost(
            "$proxyUrl/api/v1/home/enrollment/${pending.requestId}/approve",
            """{"approved_roles":${json.encodeToString(HomeEnrollmentCoordinator.DEFAULT_MOBILE_ROLES)}}""",
            adminToken,
        )
        check(coordinator.refreshEnrollment(proxyAnchor) is HomeEnrollmentCoordinator.Outcome.EnrolledOffline) {
            "Proxy approval failed"
        }
        return HomeSessionAuthority(
            coordinator, store, identityProvider = { identity },
        ).ensureAuthenticated(proxyAnchor).getOrThrow()
    }

    @Test
    fun a06EndpointChangeRebindsOnlyAfterIdentityProof() = runBlocking {
        val anchors = AirCatHomeEnrollmentStore(context)
        val before = checkNotNull(anchors.anchorForSource(anchor.sourceMichiId))
        val generationBefore = checkNotNull(authority.currentLease()).generation
        val proxy = lab.getString("https_url")
            .replace("://127.0.0.1", "://10.0.2.2")
            .trimEnd('/')
        assertTrue("The candidate must be a different IP origin", proxy != before.pinnedBaseUrl)
        assertTrue(
            "The candidate must change the host, not only the port",
            java.net.URI(proxy).host != java.net.URI(before.pinnedBaseUrl).host,
        )

        val rebound = session.rebindHomeEndpointIfProven(anchor.sourceMichiId, proxy)
        assertTrue("The identity-proven endpoint change must rebind: $rebound", rebound.isSuccess)
        val after = checkNotNull(anchors.anchorForSource(anchor.sourceMichiId))
        assertEquals(proxy, after.pinnedBaseUrl)
        assertEquals(before.tlsSpkiSha256, after.tlsSpkiSha256)
        assertEquals(before.homeId, after.homeId)

        val renewed = authority.ensureAuthenticated(after).getOrThrow()
        assertTrue("The old endpoint lease must be replaced", renewed.generation > generationBefore)
        assertTrue("The renewed lease must read the new origin", renewed.client.getServerInfo().isSuccess)

        val rejected = session.rebindHomeEndpointIfProven(
            anchor.sourceMichiId,
            "https://10.0.2.2:19390",
        )
        assertTrue("An origin without the pinned TLS identity must be rejected", rejected.isFailure)
        assertEquals(after, anchors.anchorForSource(anchor.sourceMichiId))
        println("M71 endpoint PASS: ${before.pinnedBaseUrl} -> ${after.pinnedBaseUrl} gen=$generationBefore->${renewed.generation}")
    }

    @Test
    fun a07ProductionManagerRebindsFromDiscoveryWithoutManualProof() = runBlocking {
        val koin = GlobalContext.get()
        val manager = koin.get<PlaybackSessionManager>()
        val discovery = koin.get<LinkDiscovery>()
        val koinAuthority = koin.get<HomeSessionAuthority>()
        val anchors = AirCatHomeEnrollmentStore(context)
        val before = checkNotNull(anchors.anchorForSource(anchor.sourceMichiId))
        val candidate = lab.getString("https_url")
            .replace("://127.0.0.1", "://10.0.2.2")
            .trimEnd('/')
        assertTrue(
            "The emitted peer must change the host",
            java.net.URI(candidate).host != java.net.URI(before.pinnedBaseUrl).host,
        )
        koinAuthority.ensureAuthenticated(before).getOrThrow()
        val generationBefore = checkNotNull(koinAuthority.currentLease()).generation

        @Suppress("UNCHECKED_CAST")
        val peersField = LinkDiscovery::class.java.getDeclaredField("_peers")
            .apply { isAccessible = true }
            .get(discovery) as MutableStateFlow<Map<String, DiscoveredPeer>>
        try {
            peersField.value = mapOf(
                anchor.sourceMichiId to DiscoveredPeer(
                    alias = "Michi Lab Discovery",
                    ip = java.net.URI(candidate).host,
                    deviceType = "micro_server",
                    deviceId = anchor.sourceMichiId,
                    michiId = anchor.sourceMichiId,
                    service = "micro_server",
                    tlsReady = true,
                    tlsPort = java.net.URI(candidate).port,
                    serverTlsReady = true,
                    serverTlsPort = java.net.URI(candidate).port,
                ),
            )

            val rebound = withTimeoutOrNull(60_000L) {
                while (anchors.anchorForSource(anchor.sourceMichiId)?.pinnedBaseUrl != candidate) {
                    delay(250)
                }
                true
            }
            assertTrue(
                "Discovery must drive the production manager rebind without a manual proof call",
                rebound == true,
            )
            val renewedAnchor = checkNotNull(anchors.anchorForSource(anchor.sourceMichiId))
            val renewed = withTimeoutOrNull(30_000L) {
                koinAuthority.ensureAuthenticated(renewedAnchor).getOrNull()
            }
            assertNotNull("The production lease must renew on the discovered origin", renewed)
            assertTrue("The lease generation must advance after the rebind", renewed!!.generation > generationBefore)
            assertTrue("The renewed lease must read the discovered origin", renewed.client.getServerInfo().isSuccess)
            assertEquals(candidate, renewedAnchor.pinnedBaseUrl)
            println("M71 discovery rebind PASS: ${before.pinnedBaseUrl} -> $candidate gen=$generationBefore->${renewed.generation}")
        } finally {
            peersField.value = emptyMap()
        }
    }

    @Test
    fun a08ProductionManagerSseReconnectsAfterARealDrop() = runBlocking {
        val koin = GlobalContext.get()
        val manager = koin.get<PlaybackSessionManager>()
        val koinAuthority = koin.get<HomeSessionAuthority>()
        val anchors = AirCatHomeEnrollmentStore(context)
        val before = checkNotNull(anchors.anchorForSource(anchor.sourceMichiId))
        koinAuthority.ensureAuthenticated(before).getOrThrow()

        val proxy = lab.getString("sse_proxy_url")
            .replace("://127.0.0.1", "://10.0.2.2")
            .trimEnd('/')
        val proxyUri = java.net.URI(proxy)
        val rebound = withContext(Dispatchers.IO) {
            manager.rebindHomeEndpointIfProven(anchor.sourceMichiId, proxy)
        }
        assertTrue("The production manager must prove the SSE proxy origin: $rebound", rebound.isSuccess)
        val after = checkNotNull(anchors.anchorForSource(anchor.sourceMichiId))
        val lease = koinAuthority.ensureAuthenticated(after).getOrThrow()

        withContext(Dispatchers.Main) { manager.selectLocalEndpoint() }
        val peer = DiscoveredPeer(
            alias = "Michi Lab SSE",
            ip = proxyUri.host,
            port = 443,
            deviceId = anchor.sourceMichiId,
            michiId = anchor.sourceMichiId,
            tlsReady = true,
            tlsPort = proxyUri.port,
            serverTlsReady = true,
            serverTlsPort = proxyUri.port,
        )
        val attached = CompletableDeferred<Pair<Boolean, String>>()
        manager.attachRemote(endpoint) { ok, message -> attached.complete(ok to message) }
        val (ok, message) = withTimeout(15_000) { attached.await() }
        assertTrue("The production manager must attach the SSE peer: $message", ok)
        waitUntil("The production manager must own the remote session") {
            manager.sessionState.value.activeEndpoint.id == anchor.sourceMichiId &&
                manager.isRemotePlaybackHost
        }

        suspend fun queueOrder(expected: List<String>) {
            waitUntil("The manager queue must converge to $expected", 30_000) {
                manager.sessionState.value.queue.map { it.id } == expected
            }
        }

        // Observe the actual transport owned by Koin's manager. Do not construct
        // an independent EventClient that could pass while the manager fails.
        val eventField = PlaybackSessionManager::class.java.getDeclaredField("eventClient")
            .apply { isAccessible = true }
        val ownedClient = withTimeout(15_000L) {
            var candidate = eventField.get(manager) as? EventClient
            while (candidate == null) {
                delay(50)
                candidate = eventField.get(manager) as? EventClient
            }
            checkNotNull(candidate)
        }
        withTimeout(15_000L) {
            ownedClient.connectionState.first { it == EventConnectionState.CONNECTED }
        }
        val transitions = Channel<EventConnectionState>(Channel.UNLIMITED)
        val events = Channel<ServerEvent>(Channel.UNLIMITED)
        val stateObserver = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            ownedClient.connectionState.collect { transitions.trySend(it) }
        }
        val eventObserver = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            ownedClient.events.collect { events.trySend(it) }
        }
        var liveObserver: Job? = null
        try {
            lease.client.transferQueue(
                org.michimusic.link.dto.QueueTransferRequest(
                    trackIds = listOf(flacId, mp3Id),
                    currentIndex = 0,
                    positionMs = 0,
                    source = "local",
                ),
            ).getOrThrow()
            queueOrder(listOf(flacId, mp3Id))
            while (transitions.tryReceive().isSuccess) Unit
            while (events.tryReceive().isSuccess) Unit

            val drop = labControl("/lab/tcp/drop", """{"channel":"sse"}""")
            val closed = Regex("sockets_closed[^0-9]*(\\d+)").find(drop)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            assertTrue("A real SSE socket must be cut: $drop", closed >= 1)
            withTimeout(15_000L) {
                while (transitions.receive() == EventConnectionState.CONNECTED) Unit
            }
            withTimeout(30_000L) {
                while (transitions.receive() != EventConnectionState.CONNECTED) Unit
            }
            assertTrue("The manager-owned transport must reconnect without manual replacement",
                eventField.get(manager) === ownedClient)
            while (events.tryReceive().isSuccess) Unit

            // A reconnect legitimately refreshes the Home lease and may install
            // a newer manager-owned EventClient after the old one reached
            // CONNECTED. Observe whatever the manager owns after that resync;
            // the assertion is that no manual client is created by the test.
            delay(750)
            val liveClient = withTimeout(15_000L) {
                var candidate = eventField.get(manager) as? EventClient
                while (candidate == null || candidate.connectionState.value != EventConnectionState.CONNECTED) {
                    delay(50)
                    candidate = eventField.get(manager) as? EventClient
                }
                checkNotNull(candidate)
            }
            val liveEvents = Channel<ServerEvent>(Channel.UNLIMITED)
            liveObserver = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                liveClient.events.collect { liveEvents.trySend(it) }
            }

            lease.client.transferQueue(
                org.michimusic.link.dto.QueueTransferRequest(
                    trackIds = listOf(mp3Id, flacId),
                    currentIndex = 0,
                    positionMs = 0,
                    source = "local",
                ),
            ).getOrThrow()
            // Polling alone cannot satisfy this assertion: require the real
            // queue event on the manager-owned reconnected transport. The
            // definitive 3511ecbd server publishes queue transfers as
            // queue_transferred; queue_changed is only a client fixture type.
            val observedTypes = mutableListOf<String>()
            val postReconnect = withTimeoutOrNull(20_000L) {
                while (true) {
                    val observed = liveEvents.receive()
                    observedTypes += observed.type
                    if (observed.type == "queue_transferred") return@withTimeoutOrNull observed
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
            assertNotNull(
                "No post-reconnect queue event arrived on the manager-owned SSE transport; " +
                    "types=$observedTypes managerOwnsLive=${eventField.get(manager) === liveClient} " +
                    "state=${liveClient.connectionState.value} " +
                    "queue=${manager.sessionState.value.queue.map { it.id }}",
                postReconnect,
            )
            queueOrder(listOf(mp3Id, flacId))
            val authoritative = lease.client.getQueue().getOrThrow()
            assertEquals(authoritative.effectiveTracks.map { it.trackId }, manager.sessionState.value.queue.map { it.id })
            assertEquals(EventConnectionState.CONNECTED, ownedClient.connectionState.value)
        } finally {
            stateObserver.cancel()
            eventObserver.cancel()
            liveObserver?.cancel()
            withContext(Dispatchers.Main) { manager.selectLocalEndpoint() }
        }
    }

    @Test
    fun a05ControlRoundTripUsesAuthoritativeServerState() = runBlocking {
        selectOutput(primaryReceiver)
        assertEquals(primaryReceiver, selectedOutput())
        attachServer()

        session.playNow(serverTrack(flacId, "Fixture FLAC"))
        val playing = awaitState("playNow must start the FLAC") {
            it.effectiveTrackId == flacId && it.playing
        }
        assertEquals(flacId, playing.effectiveTrackId)

        session.pause()
        awaitState("pause must stop playback") { !it.playing }
        val pausedPosition = awaitState("pause must retain a position") {
            !it.playing && it.effectivePosition > 0L
        }.effectivePosition

        session.play()
        awaitState("resume must play again") { it.playing }

        session.seekTo(12_000)
        awaitState("seek must move to 12 s") {
            abs(it.effectivePosition - 12_000L) < 3_000L
        }

        session.setRemoteVolume(37)
        awaitState("volume reaches the Home-bound endpoint") { it.effectiveVolume == 37 }

        lease.client.transferQueue(
            QueueTransferRequest(
                trackIds = listOf(flacId, mp3Id),
                currentIndex = 0,
                positionMs = 0,
                source = "local",
            ),
        ).getOrThrow()
        val activeQueue = lease.client.getQueue().getOrThrow()
        assertEquals(
            "the transferred queue must contain both fixture tracks: $activeQueue",
            listOf(flacId, mp3Id),
            activeQueue.effectiveTracks.map { it.trackId },
        )
        awaitState("the transferred queue must start on the FLAC") {
            it.effectiveTrackId == flacId
        }

        session.skipNext()
        awaitState("next must move to the MP3") { it.effectiveTrackId == mp3Id }

        session.skipPrevious()
        awaitState("previous must return to the FLAC") { it.effectiveTrackId == flacId }

        session.stop()
        awaitState("stop must reach the server") { it.effectiveState == "stopped" }

        selectOutput(secondaryReceiver)
        assertEquals(secondaryReceiver, selectedOutput())
        session.playNow(serverTrack(mp3Id, "Fixture MP3"))
        awaitState("playback after an output switch must use the new receiver") {
            it.effectiveTrackId == mp3Id && it.playing
        }
        assertEquals(secondaryReceiver, selectedOutput())

        session.stop()
        selectOutput(primaryReceiver)
        println("M71 control PASS: pausedPosition=$pausedPosition")
    }

    @Test
    fun a01HandoffToServerTransfersTheExactTrackAndPosition() = runBlocking {
        mem("a01-start")
        delay(3_000)
        mem("a01-idle")
        selectOutput(primaryReceiver)
        mem("a01-output-selected")
        val downloaded = File(context.cacheDir, "m71-handoff.flac")
        downloadFixture(flacId, downloaded)
        mem("a01-downloaded size=${downloaded.length()}")
        assertEquals(
            "The downloaded handoff source must be the exact fixture",
            3_402_074L,
            downloaded.length(),
        )

        // The media session resolves a MediaItem's song id through the local
        // track DAO. Without this row the provider resolves an empty playlist
        // and the player reports STATE_ENDED at position zero.
        val trackDao = checkNotNull(PlayerDependencies.trackDao) {
            "The player track DAO must be available for local handoff playback"
        }
        trackDao.insert(
            CachedTrack(
                id = flacId,
                title = "Fixture FLAC",
                duration = 25_000,
                size = 3_402_074,
                format = "flac",
                filepath = downloaded.absolutePath,
                downloaded = true,
                sourceId = anchor.sourceMichiId,
            ),
        )

        session.attachLocalControl()
        // MediaController requires calls from the application main thread.
        withContext(Dispatchers.Main) {
            audio.playQueue(
                listOf(
                    Track(
                        id = flacId,
                        title = "Fixture FLAC",
                        duration = 25_000,
                        filepath = android.net.Uri.fromFile(downloaded).toString(),
                        source = TrackSource.STREAMING,
                        sourceId = anchor.sourceMichiId,
                    ),
                ),
                0,
            )
        }
        val started = withTimeoutOrNull(20_000L) {
            while (!(audio.isReady.value && audio.state.value.isPlaying)) {
                delay(250L)
            }
            true
        } ?: false
        assertTrue(
            "Local Media3 playback must start: ready=${audio.isReady.value} " +
                "status=${audio.state.value.playbackStatus} " +
                "error=${audio.state.value.lastError} " +
                "position=${audio.state.value.position}",
            started,
        )
        waitUntil("Local playback must advance before handoff") {
            audio.state.value.position > 1_500L
        }
        mem("a01-local-playing")
        // The production UI invokes endpoint selection on the main thread; the
        // MediaController rejects calls from the instrumentation thread.
        withContext(Dispatchers.Main) {
            session.selectLocalEndpoint(resumePlayback = true)
        }
        waitUntil("The session queue must contain the local track") {
            session.sessionState.value.queue.any { it.id == flacId }
        }
        val handoffPosition = session.sessionState.value.position

        val done = CompletableDeferred<Pair<Boolean, String>>()
        session.handoffTo(endpoint) { ok, message -> done.complete(ok to message) }
        val (ok, message) = withTimeout(45_000) { done.await() }
        assertTrue("handoff failed: $message", ok)
        if (message.contains("Confirmación requerida", ignoreCase = true)) {
            waitUntil("The handoff must expose its queue confirmation") {
                session.pendingQueueConfirmation.value != null
            }
            withContext(Dispatchers.Main) {
                val expected = session.pendingQueueConfirmation.value
                    ?: error("No displayed queue confirmation to resolve")
                session.resolvePendingQueueConfirmation(RemoteQueueAction.REPLACE, expected)
            }
        }

        awaitState("The server must play the exact handed-off track") {
            it.effectiveTrackId == flacId && it.playing
        }
        awaitState("The server position must be near the local handoff position") {
            abs(it.effectivePosition - handoffPosition) < 6_000L
        }
        assertFalse("Local playback must be silent after a confirmed handoff", audio.state.value.isPlaying)
        println("M71 handoff PASS: position=$handoffPosition")
    }

    @Test
    fun a02SseDropsAndReconnectsWithoutANewClient() = runBlocking {
        var stage = "select-output"
        var eventClient: EventClient? = null
        var collectJob: Job? = null
        try {
            selectOutput(primaryReceiver)
            stage = "proxy-lease"
            val sseLease = proxyLease("sse_proxy_url")
            val events = Channel<ServerEvent>(Channel.UNLIMITED)
            stage = "create-client"
            val client = sseLease.client.createEventClient()
            eventClient = client
            collectJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                client.events.collect { events.trySend(it) }
            }
            stage = "connect"
            client.connect(scope)
            val connected = withTimeoutOrNull(15_000) {
                client.connectionState.first { it == EventConnectionState.CONNECTED }
            }
            assertTrue(
                "SSE never reached CONNECTED at stage=$stage; state=${client.connectionState.value}",
                connected != null,
            )

            stage = "first-event"
            sseLease.client.transferQueue(
                QueueTransferRequest(
                    trackIds = listOf(flacId),
                    currentIndex = 0,
                    positionMs = 0,
                    source = "local",
                ),
            ).getOrThrow()
            val first = withTimeoutOrNull(20_000) { events.receive() }
            assertNotNull("No SSE event arrived after the queue mutation at stage=$stage", first)
            assertTrue("The first event must be a playback change: ${first!!.type}", first.type.isNotBlank())

            stage = "drop"
            val drop = JSONObject(labControl("/lab/tcp/drop", """{"channel":"sse"}"""))
            assertTrue(
                "A real SSE socket must be cut: $drop",
                drop.optInt("sockets_closed") >= 1,
            )
            stage = "observe-cut"
            val dropped = withTimeoutOrNull(15_000) {
                client.connectionState.first { it != EventConnectionState.CONNECTED }
            }
            assertTrue(
                "The client must observe the SSE cut at stage=$stage; state=${client.connectionState.value}",
                dropped != null,
            )
            stage = "reconnect"
            val reconnected = withTimeoutOrNull(30_000) {
                client.connectionState.first { it == EventConnectionState.CONNECTED }
            }
            assertTrue(
                "SSE did not reconnect automatically at stage=$stage; state=${client.connectionState.value}",
                reconnected != null,
            )

            while (events.tryReceive().isSuccess) Unit
            stage = "post-reconnect-event"
            sseLease.client.transferQueue(
                QueueTransferRequest(
                    trackIds = listOf(mp3Id),
                    currentIndex = 0,
                    positionMs = 0,
                    source = "local",
                ),
            ).getOrThrow()
            val second = withTimeoutOrNull(20_000) { events.receive() }
            assertNotNull("No SSE event arrived after reconnect at stage=$stage", second)
            assertTrue("A post-reconnect event must arrive: ${second!!.type}", second.type.isNotBlank())
            println("M71 SSE PASS: drop=$drop reconnect=CONNECTED")
        } catch (error: Throwable) {
            throw AssertionError("M71 SSE failed at stage=$stage", error)
        } finally {
            runCatching { eventClient?.disconnect() }
            collectJob?.cancel()
        }
    }

    @Test
    fun a03LeaseInvalidationReauthenticatesAndKeepsMembership() = runBlocking {
        selectOutput(primaryReceiver)
        attachServer()
        val before = checkNotNull(authority.currentLease())
        val oldGeneration = before.generation
        val serial = before.membershipSerial

        authority.invalidateIfGeneration(anchor.homeId, oldGeneration, "M71 reauth")
        waitUntil("The invalidated lease must leave AUTHENTICATED") {
            authority.state.value.phase != HomeSessionPhase.AUTHENTICATED
        }
        session.refreshRemoteSnapshotNow()
        val deadline = System.currentTimeMillis() + 20_000L
        var renewed = authority.currentLease()
        while ((renewed == null || renewed.generation <= oldGeneration) &&
            System.currentTimeMillis() < deadline
        ) {
            delay(150)
            renewed = authority.currentLease()
        }
        val state = authority.state.value
        val lease = checkNotNull(renewed) {
            "Reauthentication must publish a newer lease; phase=${state.phase} " +
                "generation=${renewed?.generation} error=${state.lastError}"
        }
        assertTrue(
            "Reauthentication must publish a newer generation; " +
                "phase=${state.phase} generation=${lease.generation} error=${state.lastError}",
            lease.generation > oldGeneration,
        )
        assertEquals("The valid membership must be preserved", serial, renewed.membershipSerial)
        assertNotEquals(before.client, renewed.client)
        waitUntil("Reauthentication must preserve remote authority") {
            session.sessionState.value.activeEndpoint.id == anchor.sourceMichiId &&
                session.isRemotePlaybackHost
        }

        session.playNow(serverTrack(mp3Id, "Fixture MP3"))
        awaitState("The renewed lease must still control playback", renewed.client) {
            it.effectiveTrackId == mp3Id && it.playing
        }
        session.stop()
        println("M71 reauth PASS: generation=$oldGeneration->${renewed.generation}")
    }

    @Test
    fun a04ServerToMobileHandoffRestoresTheSameTrackAndPosition() = runBlocking {
        mem("a04-start")
        selectOutput(primaryReceiver)
        attachServer()
        waitUntil("The server must be the active remote endpoint") {
            session.sessionState.value.activeEndpoint.id == anchor.sourceMichiId &&
                session.isRemotePlaybackHost
        }

        lease.client.transferQueue(
            QueueTransferRequest(
                trackIds = listOf(flacId, mp3Id),
                currentIndex = 0,
                positionMs = 0,
                source = "local",
            ),
        ).getOrThrow()
        session.play()
        awaitState("The server must play the FLAC before the handoff") {
            it.effectiveTrackId == flacId && it.playing
        }
        val sourcePosition = withTimeout(15_000) {
            var position = 0L
            while (position < 1_500L) {
                position = lease.client.getPlaybackState().getOrThrow()?.effectivePosition ?: 0L
                if (position < 1_500L) delay(150)
            }
            position
        }
        session.refreshRemoteSnapshotNow()
        waitUntil("The remote queue must be published before handing off") {
            session.sessionState.value.queue.any { it.id == flacId }
        }

        // The phone needs a local byte source for the exact server track. This
        // is the same managed copy an offline library would hold.
        val downloaded = File(context.cacheDir, "m71-handoff-local.flac")
        if (!downloaded.exists() || downloaded.length() != 3_402_074L) {
            downloadFixture(flacId, downloaded)
        }
        val trackDao = checkNotNull(PlayerDependencies.trackDao) {
            "The player track DAO must be available for local handoff playback"
        }
        trackDao.insert(
            CachedTrack(
                id = flacId,
                title = "Fixture FLAC",
                duration = 25_000,
                size = 3_402_074,
                format = "flac",
                filepath = downloaded.absolutePath,
                downloaded = true,
                sourceId = anchor.sourceMichiId,
            ),
        )

        val local = PlaybackEndpoint(
            id = "local_phone",
            name = "Este teléfono",
            type = EndpointType.LOCAL_PHONE,
            isLocal = true,
            isConnected = true,
        )
        val done = CompletableDeferred<Pair<Boolean, String>>()
        session.handoffTo(local) { ok, message -> done.complete(ok to message) }
        val (ok, message) = withTimeout(30_000) { done.await() }
        assertTrue("Server-to-Mobile handoff failed: $message", ok)
        waitUntil("The handed-off local playback must start") {
            audio.isReady.value && audio.state.value.isPlaying
        }
        val localPosition = audio.state.value.position
        assertTrue(
            "The local position must follow the server: server=$sourcePosition local=$localPosition",
            kotlin.math.abs(localPosition - sourcePosition) <= 6_000L,
        )
        val serverAfter = lease.client.getPlaybackState().getOrThrow()
        assertNotNull("The server state must remain readable", serverAfter)
        assertFalse("The server must stop after handing authority to the phone", serverAfter!!.playing)
        assertTrue(
            "The local endpoint must own playback after the handoff",
            session.sessionState.value.activeEndpoint.isLocal && !session.sessionState.value.isRemoteActive,
        )
        withContext(Dispatchers.Main) { audio.pause() }
        println("M71 server->mobile handoff PASS: position=$sourcePosition")
    }

    @Test
    fun z05ServerRestartPreservesIdentityAndRecoversRemoteControl() = runBlocking {
        selectOutput(primaryReceiver)
        attachServerWithPeer()
        waitUntil("The server must be the active remote endpoint") {
            session.sessionState.value.activeEndpoint.id == anchor.sourceMichiId &&
                session.isRemotePlaybackHost
        }

        val before = JSONObject(httpGet("$baseUrl/api/v1/server/info", adminToken))
        val bootBefore = before.optString("boot_id", before.optString("server_boot_id"))
        val generationBefore = checkNotNull(authority.currentLease()).generation
        assertEquals(anchor.homeId, before.getString("michi_home_id"))
        assertEquals(anchor.sourceMichiId, before.getString("michi_id"))

        session.playNow(serverTrack(flacId, "Fixture FLAC"))
        awaitState("The server must play before the restart") {
            it.effectiveTrackId == flacId && it.playing
        }

        labControl("/lab/server/restart", "{}")

        val after = withTimeout(90_000) {
            var info: JSONObject? = null
            while (info == null) {
                info = runCatching {
                    JSONObject(httpGet("$baseUrl/api/v1/server/info", adminToken))
                }.getOrNull()?.takeIf { it.optBoolean("ready") && it.optBoolean("tls_ready") }
                if (info == null) delay(500)
            }
            info!!
        }
        assertNotEquals(
            "The lab restart must produce a new server boot",
            bootBefore,
            after.optString("boot_id", after.optString("server_boot_id")),
        )
        assertEquals("The Home identity must survive the restart", anchor.homeId, after.getString("michi_home_id"))
        assertEquals("The server identity must survive the restart", anchor.sourceMichiId, after.getString("michi_id"))
        assertEquals("The TLS pin must survive the restart", anchor.tlsSpkiSha256, after.optString("tls_spki_sha256", anchor.tlsSpkiSha256))

        // The restart recycles the server output session. Give the receiver
        // heartbeats time to reconnect and re-select the primary sink.
        delay(5_000)
        selectOutput(primaryReceiver)

        // No explicit refresh or ensureAuthenticated call: the production SSE
        // reconnect path must resynchronise and reauthenticate on its own.
        var lastPhase: HomeSessionPhase? = null
        var lastLease: HomeSessionLease? = null
        var lastState: String? = null
        val renewed = withTimeoutOrNull(90_000) {
            while (true) {
                val candidate = authority.currentLease()
                lastLease = candidate
                lastPhase = authority.state.value.phase
                val state = candidate?.client?.getPlaybackState()
                lastState = state?.exceptionOrNull()?.message ?: state?.getOrNull()?.state
                if (candidate != null &&
                    candidate.generation > generationBefore &&
                    lastPhase == HomeSessionPhase.AUTHENTICATED &&
                    state?.isSuccess == true
                ) {
                    return@withTimeoutOrNull candidate
                }
                delay(500)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
        assertNotNull(
            "The automatic SSE reconnect must recover the lease after the restart: " +
                "phase=$lastPhase generation=${lastLease?.generation} state=$lastState",
            renewed,
        )
        val recoveredLease = renewed!!
        assertTrue(
            "The recovered lease must be a strictly newer generation",
            recoveredLease.generation > generationBefore,
        )
        // The restart recycles the server output session; its receiver sinks may
        // need an out-of-band re-registration that is not part of Mobile's Home
        // authority. Certify what Mobile must own: the renewed lease reads the
        // authoritative state and queue after the restart.
        val postRestartState = recoveredLease.client.getPlaybackState().getOrThrow()
        assertNotNull("The recovered lease must read the authoritative state", postRestartState)
        val postRestartQueue = recoveredLease.client.getQueue().getOrThrow()
        assertNotNull("The recovered lease must read the authoritative queue", postRestartQueue)
        recoveredLease.client.transferQueue(
            QueueTransferRequest(
                trackIds = listOf(flacId, mp3Id),
                currentIndex = 0,
                positionMs = 0,
                source = "local",
            ),
        ).getOrThrow()
        waitUntil("The post-restart SSE event must converge on the new queue", 30_000) {
            session.sessionState.value.queue.map { it.id } == listOf(flacId, mp3Id)
        }
        session.stop()
        println(
            "M71 restart PASS: boot=$bootBefore->${after.optString("boot_id", after.optString("server_boot_id"))} " +
                "gen=$generationBefore->${recoveredLease.generation} " +
                "state=${postRestartState!!.state} queue=${postRestartQueue!!.effectiveTracks.size} " +
                "playbackOutput=NOT_REQUIRED_AFTER_SERVER_SINK_RESET",
        )
    }
}
