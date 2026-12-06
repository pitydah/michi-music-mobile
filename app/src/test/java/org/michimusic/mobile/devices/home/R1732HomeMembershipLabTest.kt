@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.mobile.devices.home

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.util.Base64
import java.util.Properties
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.LinkClient
import org.michimusic.link.home.MichiIdentityHash
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MP06: opt-in real Home membership lifecycle against the frozen Micro Server.
 *
 * Proves the production [HomeEnrollmentCoordinator] end to end: durable request,
 * server-visible pending state, administrative approval, verified membership,
 * authenticated Home session, and a protected read. A second case proves that an
 * administrative rejection is terminal and cannot produce a membership.
 *
 * The test is skipped unless `/tmp/opencode/michi071/lab.properties` points at a
 * running frozen lab. No secret is compiled into the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class R1732HomeMembershipLabTest {

    private val labFile = File("/tmp/opencode/michi071/lab.properties")

    private fun lab(): Properties = Properties().apply {
        if (labFile.isFile) labFile.inputStream().use(::load)
    }

    @Test
    fun `approved membership becomes a verified Home session and authorizes a protected read`() = runBlocking {
        val config = config()
        val signer = TestSigner()
        val store = FakeStore()
        val coordinator = coordinator(config, signer, store)
        val deviceName = "R1732 Home Lab ${System.currentTimeMillis()}"

        val requested = coordinator.requestEnrollment(config.anchor, deviceName)
        assertTrue(requested.toString(), requested is HomeEnrollmentCoordinator.Outcome.Pending)
        val requestId = (requested as HomeEnrollmentCoordinator.Outcome.Pending).requestId
        assertNotNull(store.pending(config.homeId))

        val pending = adminJson(
            config,
            method = "GET",
            path = "/api/v1/home/enrollment/pending",
        )
        val visible = pending["requests"]?.jsonArray?.mapNotNull { it.jsonObject }
            ?.firstOrNull { it["request_id"]?.jsonPrimitive?.contentOrNull == requestId }
        assertNotNull("server must expose the pending request $requestId", visible)

        adminJson(
            config,
            method = "POST",
            path = "/api/v1/home/enrollment/$requestId/approve",
            body = "{}",
        )

        val enrolled = coordinator.refreshEnrollment(config.anchor)
        assertTrue(enrolled.toString(), enrolled is HomeEnrollmentCoordinator.Outcome.EnrolledOffline)
        val membership = (enrolled as HomeEnrollmentCoordinator.Outcome.EnrolledOffline).membership
        assertEquals(config.homeId, membership.homeId)
        assertEquals(signer.michiId, membership.deviceMichiId)
        assertEquals(signer.publicKeyBase64Url, membership.devicePublicKey)
        assertTrue(membership.roles.contains("mobile_player"))
        assertNull(store.pending(config.homeId))
        assertNotNull(store.membership(config.homeId))

        val authClient = labClient(config, signer.michiId)
        try {
            val auth = coordinator.authenticate(config.anchor, authClient)
            assertTrue(auth.toString(), auth is HomeEnrollmentCoordinator.AuthOutcome.Authenticated)
            assertTrue(authClient.isHomeSessionValid())
            val playback = authClient.getPlaybackState()
            assertTrue("protected read failed: $playback", playback.isSuccess)
        } finally {
            authClient.close()
        }
    }

    @Test
    fun `administrative rejection is terminal and never yields a membership`() = runBlocking {
        val config = config()
        val signer = TestSigner()
        val store = FakeStore()
        val coordinator = coordinator(config, signer, store)

        val requested = coordinator.requestEnrollment(
            config.anchor,
            "R1732 Home Reject ${System.currentTimeMillis()}",
        )
        assertTrue(requested.toString(), requested is HomeEnrollmentCoordinator.Outcome.Pending)
        val requestId = (requested as HomeEnrollmentCoordinator.Outcome.Pending).requestId

        adminJson(
            config,
            method = "POST",
            path = "/api/v1/home/enrollment/$requestId/reject",
            body = "{}",
        )

        val refreshed = coordinator.refreshEnrollment(config.anchor)
        assertTrue(refreshed.toString(), refreshed is HomeEnrollmentCoordinator.Outcome.Rejected)
        assertNull(store.membership(config.homeId))
        assertNull(store.pending(config.homeId))

        val authClient = labClient(config, signer.michiId)
        try {
            val auth = coordinator.authenticate(config.anchor, authClient)
            assertTrue(
                "rejected enrollment must not authenticate: $auth",
                auth is HomeEnrollmentCoordinator.AuthOutcome.Failure,
            )
            assertFalse(authClient.isHomeSessionValid())
        } finally {
            authClient.close()
        }
    }

    private fun coordinator(
        config: LabConfig,
        signer: TestSigner,
        store: FakeStore,
    ) = HomeEnrollmentCoordinator(
        identityProvider = { signer },
        membershipStore = store,
        clientFactory = { base, pin, clientId ->
            assertEquals(config.baseUrl, base)
            assertEquals(config.spki, pin)
            labClient(config, clientId)
        },
    )

    private fun config(): LabConfig {
        val lab = lab()
        val url = lab.getProperty("michi071.lab.url")
        val caPath = lab.getProperty("michi071.home.ca") ?: lab.getProperty("michi071.lab.ca")
        val token = lab.getProperty("michi071.home.adminToken")
        val pin = lab.getProperty("michi071.home.pin")
        val expectedCommit = lab.getProperty("michi071.lab.commit")
        assumeTrue(
            "R1732 Home lab properties not configured",
            listOf(url, caPath, token, pin, expectedCommit).all { !it.isNullOrBlank() },
        )
        val server = publicJson(url!!, caPath!!, "/api/v1/server/info")
        assertEquals(expectedCommit, server["commit"]?.jsonPrimitive?.contentOrNull)
        val homeId = server["michi_home_id"]?.jsonPrimitive?.contentOrNull
        val sourceMichiId = server["michi_id"]?.jsonPrimitive?.contentOrNull
        assertNotNull("server info must expose michi_home_id", homeId)
        assertNotNull("server info must expose michi_id", sourceMichiId)

        val home = adminJson(
            LabConfig(url, caPath, token!!, pin!!, expectedCommit!!, "", "", "", ""),
            method = "GET",
            path = "/api/v1/home/info",
        )
        val rootKey = home["root_authority_public_key"]?.jsonPrimitive?.contentOrNull
        val authoritativeHome = home["home_id"]?.jsonPrimitive?.contentOrNull
        val authoritativeSource = home["server_michi_id"]?.jsonPrimitive?.contentOrNull
        assertEquals(homeId, authoritativeHome)
        assertEquals(sourceMichiId, authoritativeSource)
        assertNotNull("home info must expose the root authority key", rootKey)
        assertEquals(
            "root authority key must derive the Home id",
            homeId,
            MichiIdentityHash.deriveMichiId(rootKey!!),
        )
        return LabConfig(
            baseUrl = url,
            caPath = caPath,
            adminToken = token,
            spki = pin,
            expectedCommit = expectedCommit,
            homeId = homeId!!,
            authorityMichiId = homeId,
            authorityPublicKey = rootKey,
            sourceMichiId = sourceMichiId!!,
        )
    }

    private fun labClient(config: LabConfig, clientId: String): LinkClient {
        val ca = FileInputStream(config.caPath).use {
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
        val http = io.ktor.client.HttpClient(io.ktor.client.engine.okhttp.OkHttp) {
            engine {
                config {
                    sslSocketFactory(
                        ssl.socketFactory,
                        tmf.trustManagers.first() as X509TrustManager,
                    )
                    certificatePinner(
                        CertificatePinner.Builder().add(URL(config.baseUrl).host, config.spki).build(),
                    )
                }
            }
            install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
        return LinkClient.createForTest(
            baseUrl = config.baseUrl,
            clientDeviceId = clientId,
            httpClient = http,
            assumePinnedAirCatForTest = true,
        ).pinnedAirCatSession(config.spki)
    }

    private fun publicJson(
        baseUrl: String,
        caPath: String,
        path: String,
    ): Map<String, kotlinx.serialization.json.JsonElement> =
        request(baseUrl, caPath, null, "GET", path, null).jsonObject

    private fun adminJson(
        config: LabConfig,
        method: String,
        path: String,
        body: String? = null,
    ): Map<String, kotlinx.serialization.json.JsonElement> =
        request(config.baseUrl, config.caPath, config.adminToken, method, path, body).jsonObject

    private fun request(
        baseUrl: String,
        caPath: String,
        token: String?,
        method: String,
        path: String,
        body: String?,
    ): kotlinx.serialization.json.JsonElement {
        val ca = FileInputStream(caPath).use {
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
        val connection = URL("$baseUrl$path").openConnection() as HttpsURLConnection
        connection.sslSocketFactory = ssl.socketFactory
        connection.hostnameVerifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.requestMethod = method
        connection.setRequestProperty("Accept", "application/json")
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.use { input ->
            val out = ByteArrayOutputStream()
            input.copyTo(out)
            out.toString(Charsets.UTF_8.name())
        }.orEmpty()
        connection.disconnect()
        check(status in 200..299) { "$method $path failed with HTTP $status: $text" }
        return Json.parseToJsonElement(text)
    }

    private data class LabConfig(
        val baseUrl: String,
        val caPath: String,
        val adminToken: String,
        val spki: String,
        val expectedCommit: String,
        val homeId: String,
        val authorityMichiId: String,
        val authorityPublicKey: String,
        val sourceMichiId: String,
    ) {
        val anchor: AirCatHomeAnchor = AirCatHomeAnchor(
            homeId = homeId,
            authorityMichiId = authorityMichiId,
            authorityPublicKeyBase64Url = authorityPublicKey,
            sourceMichiId = sourceMichiId,
            tlsSpkiSha256 = spki,
            pinnedBaseUrl = baseUrl,
        )
    }

    private class FakeStore : HomeMembershipPersistence {
        private val pending = mutableMapOf<String, HomeMembershipStore.PendingEnrollment>()
        private val memberships = mutableMapOf<String, HomeMembershipStore.MembershipRecord>()

        fun pending(homeId: String) = pending[homeId]
        fun membership(homeId: String) = memberships[homeId]

        override fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean {
            this.pending[pending.homeId] = pending
            return true
        }

        override fun savePendingAndResetOutcome(
            pending: HomeMembershipStore.PendingEnrollment,
        ): Boolean = savePending(pending)

        override fun loadPending(homeId: String) = pending[homeId]

        override fun clearPending(homeId: String): Boolean {
            pending.remove(homeId)
            return true
        }

        override fun clearPendingIf(homeId: String, expectedRequestId: String): Boolean {
            if (pending[homeId]?.requestId != expectedRequestId) return false
            pending.remove(homeId)
            return true
        }

        override fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean {
            memberships[record.homeId] = record
            pending.remove(record.homeId)
            return true
        }

        override fun saveMembershipIf(
            homeId: String,
            expectedRequestId: String,
            record: HomeMembershipStore.MembershipRecord,
        ): MembershipWriteResult {
            if (pending[homeId]?.requestId != expectedRequestId) {
                return MembershipWriteResult.SUPERSEDED
            }
            if (record.homeId != homeId) return MembershipWriteResult.SUPERSEDED
            memberships[homeId] = record
            pending.remove(homeId)
            return MembershipWriteResult.SAVED
        }

        override fun saveTerminalEnrollmentIf(
            homeId: String,
            expectedRequestId: String,
            outcome: HomeMembershipStore.LastEnrollmentOutcome,
        ): MembershipWriteResult {
            if (pending[homeId]?.requestId != expectedRequestId) {
                return MembershipWriteResult.SUPERSEDED
            }
            pending.remove(homeId)
            return MembershipWriteResult.SAVED
        }

        override fun loadMembership(homeId: String) = memberships[homeId]

        override fun readMembershipState(homeId: String): MembershipRead =
            memberships[homeId]?.let { MembershipRead.Found(it) } ?: MembershipRead.Absent

        override fun clearMembership(homeId: String): Boolean {
            memberships.remove(homeId)
            return true
        }

        override fun clearMembershipIf(
            homeId: String,
            expected: org.michimusic.link.home.HomeMembershipDto,
        ): MembershipClearResult {
            val current = memberships[homeId] ?: return MembershipClearResult.CLEARED
            if (current.membership != expected) return MembershipClearResult.SUPERSEDED
            memberships.remove(homeId)
            return MembershipClearResult.CLEARED
        }
    }

    private class TestSigner : MichiSigner {
        private val keyPair = Ed25519KeyPairGenerator().apply {
            init(Ed25519KeyGenerationParameters(SecureRandom()))
        }.generateKeyPair()
        private val privateKey = keyPair.private as Ed25519PrivateKeyParameters
        private val publicKey = keyPair.public as Ed25519PublicKeyParameters

        override val publicKeyBase64Url: String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(publicKey.encoded)

        override val michiId: String =
            MichiIdentityHash.deriveMichiId(publicKeyBase64Url) ?: error("michi id derivation failed")

        override fun signCanonicalPayload(payload: ByteArray): String {
            val signer = Ed25519Signer().apply {
                init(true, privateKey)
                update(payload, 0, payload.size)
            }
            return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(signer.generateSignature())
        }
    }
}
