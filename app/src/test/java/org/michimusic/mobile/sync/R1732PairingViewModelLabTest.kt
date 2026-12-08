@file:OptIn(
    org.michimusic.link.MichiTestOnly::class,
    kotlinx.coroutines.ExperimentalCoroutinesApi::class,
)

package org.michimusic.mobile.sync

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.util.Base64
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.CertificatePinner
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.PairConfirmRequestDto
import org.michimusic.link.dto.PairStartRequestDto
import org.michimusic.link.dto.PairingStrategy
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.link.errors.LinkException
import org.michimusic.link.home.MichiIdentityHash
import org.michimusic.link.identity.IdentityState
import org.michimusic.link.identity.MichiIdentity
import org.michimusic.link.identity.MichiIdentityAuthority
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.rules.MainDispatcherRule
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R1.7.3.2 TH01 production-path lab evidence: the real [SyncViewModel] pairing
 * state machine drives a real [LinkClient] against the frozen Micro Server.
 *
 * Every case is opt-in: without `/tmp/opencode/michi071/lab.properties` (or
 * without the frozen container) the class is skipped instead of faking a pass.
 *
 * The frozen server rate-limits pair/start and pair/confirm over one shared
 * per-IP bucket (10 and 5 admitted operations per 60 s). [LabRateWindow] keeps
 * a 61 s separation between pairing operations of different cases so both this
 * class and `R1732PinLabTest` remain deterministic when run back to back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class R1732PairingViewModelLabTest {

    private var lab: LabConfig? = null

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun requireLab() {
        lab = loadLabConfig()
        assumeTrue("definitive Micro lab not configured", lab != null)
        assertNotNull(lab)
    }

    // TH05 + PIN-13 + PIN-14: production ViewModel start, wrong PIN, correct
    // PIN, protected read and administrative revocation.
    @Test
    fun `test01 production ViewModel completes the canonical PIN pairing and revocation`() {
        val config = lab!!
        val signer = TestSigner()
        val identity = realIdentity(signer)
        val http = labHttpClient(config)
        val harness = harness(identity, config, http)
        val info = runBlocking { preflight(config) }
        val peer = peer(config, info)
        try {
            var started: Pair<Boolean, String>? = null
            harness.viewModel.beginServerPinPairing(peer) { ok, message -> started = ok to message }
            awaitPhase(harness.viewModel, PairingFlowPhase.WAITING_FOR_PIN)
            recordPairingOperation()
            awaitCondition { started != null }
            assertTrue(started!!.first)
            assertEquals(PairingNextAction.SERVER_PIN, harness.viewModel.pairingFlow.value.action)

            val adminPin = LabAdmin(config).pinFor(
                clientMichiId = signer.michiId,
                expectedSession = null,
            )
            assertNotNull(adminPin)
            val wrongPin = if (adminPin == "000000") "000001" else "000000"
            var wrong: Pair<Boolean, String>? = null
            harness.viewModel.confirmReceiverPairing(wrongPin) { ok, message -> wrong = ok to message }
            awaitPhase(harness.viewModel, PairingFlowPhase.REJECTED)
            recordPairingOperation()
            awaitCondition { wrong != null }
            assertFalse(wrong!!.first)
            assertTrue(harness.viewModel.pairingFlow.value.message.contains("rechazado"))

            var confirmed: Pair<Boolean, String>? = null
            harness.viewModel.confirmReceiverPairing(adminPin!!) { ok, message -> confirmed = ok to message }
            awaitPhase(harness.viewModel, PairingFlowPhase.PAIRED)
            recordPairingOperation()
            awaitCondition { confirmed != null }
            assertTrue(confirmed!!.first)

            val saved = slot<org.michimusic.link.PairedDevice>()
            verify(exactly = 1) { harness.registry.saveDeviceIfCurrent(capture(saved), any()) }
            val device = saved.captured
            assertEquals(info.michiId, device.michiId)
            assertEquals(info.publicKey, device.publicKey)
            assertEquals(PairingStrategy.SERVER_CODE, device.authStrategy)
            assertTrue(device.deviceToken.isNotBlank())
            assertTrue(device.pairedClientDeviceId.isNotBlank())
            assertEquals(config.url, device.lastUrl)

            val client = harness.clientRef.get()!!
            // PIN-13: a PIN pairing grants a device credential, never a Home
            // membership or an AirCat-authorized session.
            assertFalse(client.isHomeSessionValid())
            assertFalse(client.deviceToken.startsWith("michi_home_"))
            assertTrue(runBlocking { client.getPlaybackState().isSuccess })

            // PIN-14: revocation is effective and never silently re-pairs.
            val revoke = LabAdmin(config).revoke(device.pairedClientDeviceId)
            assertTrue(revoke.toString(), revoke)
            val afterRevoke = runBlocking { client.getPlaybackState() }.exceptionOrNull()
            assertTrue(
                "revoked device credential must fail, got $afterRevoke",
                afterRevoke is LinkException.Unauthorized ||
                    afterRevoke is LinkException.Forbidden ||
                    afterRevoke is LinkException.MemberRevoked ||
                    afterRevoke is LinkException.Revoked,
            )
            verify(exactly = 1) { harness.registry.saveDeviceIfCurrent(any(), any()) }
        } finally {
            harness.clientRef.get()?.close()
            http.close()
        }
    }

    // PIN-08: an administrative cancellation closes the session; the production
    // ViewModel reports a terminal state and never persists a device.
    @Test
    fun `test02 an administratively cancelled PIN session is terminal in the production flow`() {
        val config = lab!!
        awaitFreshPairingWindow()
        val signer = TestSigner()
        val identity = realIdentity(signer)
        val http = labHttpClient(config)
        val harness = harness(identity, config, http)
        val peer = peer(config, runBlocking { preflight(config) })
        try {
            var started: Pair<Boolean, String>? = null
            harness.viewModel.beginServerPinPairing(peer) { ok, message -> started = ok to message }
            awaitPhase(harness.viewModel, PairingFlowPhase.WAITING_FOR_PIN)
            recordPairingOperation()
            awaitCondition { started != null }
            assertTrue(started!!.first)

            val admin = LabAdmin(config)
            val pending = admin.pendingSession(signer.michiId)
            assertNotNull(pending)
            val sessionId = pending!!["session_id"]!!.jsonPrimitive.content
            assertTrue(admin.cancel(sessionId))

            var confirmed: Pair<Boolean, String>? = null
            harness.viewModel.confirmReceiverPairing("123456") { ok, message -> confirmed = ok to message }
            awaitPhase(harness.viewModel, PairingFlowPhase.EXPIRED)
            recordPairingOperation()
            awaitCondition { confirmed != null }
            assertFalse(confirmed!!.first)
            assertTrue(harness.viewModel.pairingFlow.value.message.contains("expiró"))
            verify(exactly = 0) { harness.registry.saveDeviceIfCurrent(any(), any()) }

            // The cancelled session cannot spend its remaining attempts.
            var retried: Pair<Boolean, String>? = null
            harness.viewModel.confirmReceiverPairing("123456") { ok, message -> retried = ok to message }
            assertNotNull(retried)
            assertFalse(retried!!.first)
            assertTrue(retried!!.second.contains("No hay una sesión"))
        } finally {
            harness.clientRef.get()?.close()
            http.close()
        }
    }

    // PIN-11: the exact same challenge nonce+signature cannot open a second
    // session; the frozen server rejects the replay as INVALID_REQUEST.
    @Test
    fun `test03 a replayed challenge nonce is rejected by the frozen server`() {
        val config = lab!!
        awaitFreshPairingWindow()
        val signer = TestSigner()
        val http = labHttpClient(config)
        val client = labClient(config, signer, http)
        try {
            val nonce = signer.nonce()
            val request = PairStartRequestDto(
                deviceName = "R1732 VM Lab Replay",
                deviceType = "mobile",
                roles = listOf("remote_controller"),
                authStrategy = "SERVER_CODE",
                michiId = signer.michiId,
                publicKey = signer.publicKeyBase64Url,
                challengeNonce = nonce,
                challengeSignature = signer.signCanonicalPayload(Base64.getUrlDecoder().decode(nonce)),
            )
            assertTrue(runBlocking { client.pairStart(request) }.isSuccess)
            recordPairingOperation()
            val replay = runBlocking { client.pairStart(request) }
            recordPairingOperation()
            val error = replay.exceptionOrNull()
            assertTrue("expected a typed rejection, got $error", error is LinkException.ServerError)
            assertEquals("INVALID_REQUEST", (error as LinkException.ServerError).code)
            assertTrue(error.message.orEmpty().contains("replay"))
        } finally {
            client.close()
            http.close()
        }
    }

    // PIN-09: concurrent sessions are isolated per identity. A key mismatch is
    // rejected without consuming the victim's PIN attempts.
    @Test
    fun `test04 concurrent PIN sessions stay isolated per identity`() {
        val config = lab!!
        awaitFreshPairingWindow()
        val info = runBlocking { preflight(config) }
        val peer = peer(config, info)

        val signerA = TestSigner()
        val httpA = labHttpClient(config)
        val harnessA = harness(realIdentity(signerA), config, httpA)
        val signerB = TestSigner()
        val httpB = labHttpClient(config)
        val harnessB = harness(realIdentity(signerB), config, httpB)
        val admin = LabAdmin(config)
        try {
            var startedA: Boolean? = null
            harnessA.viewModel.beginServerPinPairing(peer) { ok, _ -> startedA = ok }
            awaitPhase(harnessA.viewModel, PairingFlowPhase.WAITING_FOR_PIN)
            recordPairingOperation()
            awaitCondition { startedA != null }
            assertTrue(startedA!!)

            var startedB: Boolean? = null
            harnessB.viewModel.beginServerPinPairing(peer) { ok, _ -> startedB = ok }
            awaitPhase(harnessB.viewModel, PairingFlowPhase.WAITING_FOR_PIN)
            recordPairingOperation()
            awaitCondition { startedB != null }
            assertTrue(startedB!!)

            val sessionA = admin.pendingSession(signerA.michiId)!!["session_id"]!!.jsonPrimitive.content
            val pinA = admin.pinFor(signerA.michiId, sessionA)!!
            val pinB = admin.pinFor(signerB.michiId, null)!!

            // B tries to confirm A's session: the server must reject the
            // cryptographic key mismatch without consuming A's attempts.
            val clientB = harnessB.clientRef.get()!!
            val crossed = runBlocking {
                clientB.pairConfirm(
                    PairConfirmRequestDto(
                        sessionId = sessionA,
                        pin = pinA,
                        michiId = signerB.michiId,
                        publicKey = signerB.publicKeyBase64Url,
                    ),
                )
            }
            recordPairingOperation()
            assertTrue(
                "cross-identity confirm must be forbidden, got ${crossed.exceptionOrNull()}",
                crossed.exceptionOrNull() is LinkException.Forbidden,
            )

            var confirmedA: Boolean? = null
            harnessA.viewModel.confirmReceiverPairing(pinA) { ok, _ -> confirmedA = ok }
            awaitPhase(harnessA.viewModel, PairingFlowPhase.PAIRED)
            recordPairingOperation()
            awaitCondition { confirmedA != null }
            assertTrue(confirmedA!!)
            assertEquals(PairingFlowPhase.WAITING_FOR_PIN, harnessB.viewModel.pairingFlow.value.phase)

            awaitFreshPairingWindow()
            var confirmedB: Boolean? = null
            harnessB.viewModel.confirmReceiverPairing(pinB) { ok, _ -> confirmedB = ok }
            awaitPhase(harnessB.viewModel, PairingFlowPhase.PAIRED)
            recordPairingOperation()
            awaitCondition { confirmedB != null }
            assertTrue(confirmedB!!)

            val savedA = slot<org.michimusic.link.PairedDevice>()
            val savedB = slot<org.michimusic.link.PairedDevice>()
            verify(exactly = 1) { harnessA.registry.saveDeviceIfCurrent(capture(savedA), any()) }
            verify(exactly = 1) { harnessB.registry.saveDeviceIfCurrent(capture(savedB), any()) }
            assertEquals(info.michiId, savedA.captured.michiId)
            assertEquals(info.michiId, savedB.captured.michiId)
            assertTrue(savedA.captured.pairedClientDeviceId != savedB.captured.pairedClientDeviceId)
        } finally {
            harnessA.clientRef.get()?.close()
            harnessB.clientRef.get()?.close()
            httpA.close()
            httpB.close()
        }
    }

    // PIN-07: the real five-minute TTL expires the session; confirming after it
    // is terminal (410) and the ViewModel clears the session.
    @Test
    fun `test05 an expired PIN session is terminal in the production flow`() {
        val config = lab!!
        awaitFreshPairingWindow()
        val signer = TestSigner()
        val http = labHttpClient(config)
        val harness = harness(realIdentity(signer), config, http)
        val peer = peer(config, runBlocking { preflight(config) })
        val admin = LabAdmin(config)
        try {
            var started: Boolean? = null
            harness.viewModel.beginServerPinPairing(peer) { ok, _ -> started = ok }
            awaitPhase(harness.viewModel, PairingFlowPhase.WAITING_FOR_PIN)
            recordPairingOperation()
            awaitCondition { started != null }
            assertTrue(started!!)

            val pending = admin.pendingSession(signer.michiId)
            assertNotNull(pending)
            val pin = admin.pinFor(signer.michiId, null)!!
            val expiresIn = pending!!["expires_in_seconds"]!!.jsonPrimitive.content.toLong()
            assertTrue("unexpected TTL $expiresIn", expiresIn in 1..900)
            Thread.sleep((expiresIn + 5) * 1_000)

            var confirmed: Pair<Boolean, String>? = null
            harness.viewModel.confirmReceiverPairing(pin) { ok, message -> confirmed = ok to message }
            awaitPhase(harness.viewModel, PairingFlowPhase.EXPIRED)
            recordPairingOperation()
            awaitCondition { confirmed != null }
            assertFalse(confirmed!!.first)
            verify(exactly = 0) { harness.registry.saveDeviceIfCurrent(any(), any()) }

            var retried: Pair<Boolean, String>? = null
            harness.viewModel.confirmReceiverPairing(pin) { ok, message -> retried = ok to message }
            assertNotNull(retried)
            assertFalse(retried!!.first)
            assertTrue(retried!!.second.contains("No hay una sesión"))
        } finally {
            harness.clientRef.get()?.close()
            http.close()
        }
    }

    // PIN-10: the start half of the shared route rate limit is typed, bounded
    // and carries Retry-After: 60. The frozen registry also caps active
    // sessions per source (8) and per identity (4), so each admitted session is
    // released through the admin cancel endpoint; the route limiter still
    // counts those ten starts. Runs last: it saturates the current window.
    @Test
    fun `test06 the start limiter admits ten operations and types the eleventh`() {
        val config = lab!!
        awaitFreshPairingWindow()
        val signer = TestSigner()
        val http = labHttpClient(config)
        val client = labClient(config, signer, http)
        val admin = LabAdmin(config)
        try {
            repeat(10) { index ->
                val nonce = signer.nonce()
                val start = runBlocking {
                    client.pairStart(
                        PairStartRequestDto(
                            deviceName = "R1732 VM Lab Limit $index",
                            deviceType = "mobile",
                            roles = listOf("remote_controller"),
                            authStrategy = "SERVER_CODE",
                            michiId = signer.michiId,
                            publicKey = signer.publicKeyBase64Url,
                            challengeNonce = nonce,
                            challengeSignature = signer.signCanonicalPayload(
                                Base64.getUrlDecoder().decode(nonce),
                            ),
                        ),
                    )
                }
                assertTrue("start $index must be admitted, got ${start.exceptionOrNull()}", start.isSuccess)
                val sessionId = start.getOrThrow().sessionId
                assertTrue("start $index must release capacity", admin.cancel(sessionId))
            }
            recordPairingOperation()
            val nonce = signer.nonce()
            val limited = runBlocking {
                client.pairStart(
                    PairStartRequestDto(
                        deviceName = "R1732 VM Lab Limit 11",
                        deviceType = "mobile",
                        roles = listOf("remote_controller"),
                        authStrategy = "SERVER_CODE",
                        michiId = signer.michiId,
                        publicKey = signer.publicKeyBase64Url,
                        challengeNonce = nonce,
                        challengeSignature = signer.signCanonicalPayload(
                            Base64.getUrlDecoder().decode(nonce),
                        ),
                    ),
                )
            }
            recordPairingOperation()
            val error = limited.exceptionOrNull()
            assertTrue("expected a typed 429, got $error", error is LinkException.RateLimited)
            assertEquals(60L, (error as LinkException.RateLimited).retryAfterSeconds)
        } finally {
            client.close()
            http.close()
        }
    }

    // --- harness -----------------------------------------------------------------

    private class LabHarness(
        val viewModel: SyncViewModel,
        val registry: PairedDeviceRegistry,
        val clientRef: AtomicReference<LinkClient?>,
    )

    private fun harness(
        identity: MichiIdentity,
        config: LabConfig,
        http: HttpClient,
    ): LabHarness {
        val context = mockk<Context>(relaxed = true)
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        every { registry.saveDeviceIfCurrent(any(), any()) } returns true
        val connections = mockk<ConnectionManager>(relaxed = true)
        every { connections.connectionStates } returns MutableStateFlow(emptyMap())
        val tracks = mockk<SyncedTrackRepository>(relaxed = true)
        val clientRef = AtomicReference<LinkClient?>()
        val viewModel = SyncViewModel(
            context = context,
            linkDiscovery = discovery,
            registry = registry,
            connectionManager = connections,
            identityAuthority = MichiIdentityAuthority(
                context,
                factory = { identity },
                initialState = IdentityState.Ready(identity),
            ),
            trackRepository = tracks,
            pairingClientFactory = { baseUrl, clientDeviceId ->
                assertEquals(config.url, baseUrl)
                assertEquals(identity.michiId, clientDeviceId)
                LinkClient.createForTest(
                    baseUrl = baseUrl,
                    clientDeviceId = clientDeviceId,
                    httpClient = http,
                    assumePinnedAirCatForTest = true,
                ).also(clientRef::set)
            },
            discoveryTeardownContext = Dispatchers.Unconfined,
        )
        return LabHarness(viewModel, registry, clientRef)
    }

    private fun realIdentity(signer: TestSigner): MichiIdentity {
        val identity = mockk<MichiIdentity>()
        every { identity.michiId } returns signer.michiId
        every { identity.publicKeyBase64Url } returns signer.publicKeyBase64Url
        every { identity.generateNonce() } answers { signer.nonce() }
        every { identity.signChallenge(any()) } answers {
            signer.signCanonicalPayload(Base64.getUrlDecoder().decode(firstArg<String>()))
        }
        every { identity.signCanonicalPayload(any()) } answers {
            signer.signCanonicalPayload(firstArg())
        }
        every { identity.verifyServerIdentity(any(), any()) } answers {
            MichiIdentityHash.deriveMichiId(secondArg()) == firstArg<String>()
        }
        return identity
    }

    private fun labClient(config: LabConfig, signer: TestSigner, http: HttpClient): LinkClient =
        LinkClient.createForTest(
            baseUrl = config.url,
            clientDeviceId = signer.michiId,
            httpClient = http,
            assumePinnedAirCatForTest = true,
        )

    private suspend fun preflight(config: LabConfig): ServerInfoDto {
        val signer = TestSigner()
        val http = labHttpClient(config)
        val client = labClient(config, signer, http)
        return try {
            val info = client.getServerInfo().getOrThrow()
            assertEquals(config.expectedCommit, info.commit)
            assertNotNull(info.michiId)
            assertNotNull(info.publicKey)
            info
        } finally {
            client.close()
            http.close()
        }
    }

    private fun peer(config: LabConfig, info: ServerInfoDto): DiscoveredPeer {
        val url = URL(config.url)
        return DiscoveredPeer(
            alias = info.effectiveName,
            ip = url.host,
            port = url.port,
            deviceType = "server",
            deviceId = info.effectiveServerId,
            authRequired = true,
            identityTrust = "VERIFIED",
            michiId = info.michiId.orEmpty(),
            service = info.service.orEmpty(),
            apiVersion = info.apiVersion,
            transport = "https",
            tlsReady = true,
            serverId = info.effectiveServerId,
            serverBootId = info.serverBootId,
        )
    }

    private fun awaitPhase(
        viewModel: SyncViewModel,
        phase: PairingFlowPhase,
        timeoutMs: Long = 45_000,
    ) {
        runBlocking {
            withTimeout(timeoutMs) { viewModel.pairingFlow.first { it.phase == phase } }
        }
    }

    private fun awaitCondition(timeoutMs: Long = 45_000, condition: () -> Boolean) {
        runBlocking {
            withTimeout(timeoutMs) {
                while (!condition()) delay(20)
            }
        }
    }

    // --- frozen lab configuration ------------------------------------------------

    private data class LabConfig(
        val url: String,
        val caPath: String,
        val adminToken: String,
        val expectedCommit: String,
        val pin: String,
    )

    private fun loadLabConfig(): LabConfig? {
        val file = File("/tmp/opencode/michi071/lab.properties")
        val properties = Properties().apply {
            if (file.isFile) file.inputStream().use(::load)
        }
        val url = properties.getProperty("michi071.lab.url")
        val caPath = properties.getProperty("michi071.home.ca")
            ?: properties.getProperty("michi071.lab.ca")
        val token = properties.getProperty("michi071.home.adminToken")
        val commit = properties.getProperty("michi071.lab.commit")
        val pin = properties.getProperty("michi071.home.pin")
        if (listOf(url, caPath, token, commit, pin).any { it.isNullOrBlank() }) return null
        return LabConfig(url!!, caPath!!, token!!, commit!!, pin!!)
    }

    private fun labHttpClient(config: LabConfig): HttpClient {
        val material = sslMaterial(config.caPath)
        return HttpClient(OkHttp) {
            engine {
                config {
                    sslSocketFactory(
                        material.ssl.socketFactory,
                        material.trustManagers.first() as X509TrustManager,
                    )
                    certificatePinner(
                        CertificatePinner.Builder()
                            .add(URL(config.url).host, config.pin)
                            .build(),
                    )
                }
            }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    private class SslMaterial(
        val ssl: SSLContext,
        val trustManagers: Array<javax.net.ssl.TrustManager>,
    )

    private fun sslMaterial(caPath: String): SslMaterial {
        val ca = java.io.FileInputStream(caPath).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(trust) }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, tmf.trustManagers, SecureRandom())
        }
        return SslMaterial(ssl, tmf.trustManagers)
    }

    /** HTTPS admin client for the operator-only session endpoints. */
    private inner class LabAdmin(private val config: LabConfig) {
        private val material = sslMaterial(config.caPath)
        private val json = Json { ignoreUnknownKeys = true }

        fun sessions(): List<JsonObject> {
            val (code, body) = call("GET", "/api/v1/pair/sessions", null)
            check(code in 200..299) { "admin sessions failed $code" }
            return json.parseToJsonElement(body).jsonObject["sessions"]!!.jsonArray
                .map { it.jsonObject }
        }

        fun pendingSession(clientMichiId: String): JsonObject? =
            sessions().firstOrNull {
                it["status"]?.jsonPrimitive?.content == "pending" &&
                    it["client_michi_id"]?.jsonPrimitive?.content == clientMichiId
            }

        fun pinFor(clientMichiId: String, expectedSession: String?): String? =
            sessions().firstOrNull {
                (expectedSession == null ||
                    it["session_id"]?.jsonPrimitive?.content == expectedSession) &&
                    it["client_michi_id"]?.jsonPrimitive?.content == clientMichiId &&
                    it["status"]?.jsonPrimitive?.content == "pending"
            }?.get("pin")?.jsonPrimitive?.content

        fun cancel(sessionId: String): Boolean =
            call("POST", "/api/v1/pair/sessions/$sessionId/cancel", "{}").first in 200..299

        fun revoke(deviceId: String): Boolean =
            call(
                "POST",
                "/api/v1/devices/revoke",
                """{"device_id":"$deviceId"}""",
            ).first in 200..299

        private fun call(method: String, path: String, body: String?): Pair<Int, String> {
            val connection = URL(config.url + path).openConnection() as HttpsURLConnection
            connection.sslSocketFactory = material.ssl.socketFactory
            connection.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer ${config.adminToken}")
            connection.setRequestProperty("Accept", "application/json")
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            if (method != "GET") {
                val bytes = (body ?: "").toByteArray()
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.doOutput = true
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            connection.disconnect()
            return code to responseBody
        }
    }

    // --- test signer -------------------------------------------------------------

    private class TestSigner : MichiSigner {
        private val key: Ed25519PrivateKeyParameters
        private val publicKey: Ed25519PublicKeyParameters
        override val publicKeyBase64Url: String
        override val michiId: String

        init {
            val generator = Ed25519KeyPairGenerator().apply {
                init(Ed25519KeyGenerationParameters(SecureRandom()))
            }
            val pair = generator.generateKeyPair()
            key = pair.private as Ed25519PrivateKeyParameters
            publicKey = pair.public as Ed25519PublicKeyParameters
            publicKeyBase64Url = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(publicKey.encoded)
            michiId = MichiIdentityHash.deriveMichiId(publicKeyBase64Url)
                ?: error("could not derive test michi id")
        }

        fun nonce(): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

        override fun signCanonicalPayload(payload: ByteArray): String {
            val signer = Ed25519Signer().apply {
                init(true, key)
                update(payload, 0, payload.size)
            }
            return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(signer.generateSignature())
        }
    }

    // --- rate window -------------------------------------------------------------

    private companion object {
        @Volatile
        private var lastPairingOperationAtMillis = 0L

        fun recordPairingOperation() {
            lastPairingOperationAtMillis = System.currentTimeMillis()
        }

        fun awaitFreshPairingWindow() {
            val last = lastPairingOperationAtMillis
            if (last == 0L) return
            val remaining = 61_000L - (System.currentTimeMillis() - last)
            if (remaining > 0) Thread.sleep(remaining)
        }
    }
}
