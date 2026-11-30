package org.michimusic.mobile.devices.home

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.util.Properties
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.CertificatePinner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.LinkClient
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M71-05/M71-06 opt-in real Home enrollment against Micro R1.7.3. It uses the
 * production coordinator, real Ed25519 identity, real HTTPS, admin approval
 * and the protected read. CI skips it when the lab properties are absent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class M71HomeLabTest {

    private val labFile = File("/tmp/opencode/michi071/lab.properties")
    private val lab = Properties().apply {
        if (labFile.isFile) labFile.inputStream().use(::load)
    }

    @Test
    fun `real Home enrollment approval authentication and revocation`() = runBlocking {
        val url = lab.getProperty("michi071.home.url")
        val caPath = lab.getProperty("michi071.home.ca")
            ?: lab.getProperty("michi071.lab.ca")
        val token = lab.getProperty("michi071.home.adminToken")
        val homeId = lab.getProperty("michi071.home.homeId")
        val authorityMichiId = lab.getProperty("michi071.home.authorityMichiId")
        val rootKey = lab.getProperty("michi071.home.authorityPublicKey")
        val sourceMichiId = lab.getProperty("michi071.home.sourceMichiId")
        val pin = lab.getProperty("michi071.home.pin")
        assumeTrue(
            "M71 Home lab properties not configured",
            listOf(url, caPath, token, homeId, authorityMichiId, rootKey, sourceMichiId, pin)
                .all { !it.isNullOrBlank() },
        )
        val identity = TestSigner()
        val anchor = AirCatHomeAnchor(
            homeId = homeId!!,
            authorityMichiId = authorityMichiId!!,
            authorityPublicKeyBase64Url = rootKey!!,
            sourceMichiId = sourceMichiId!!,
            tlsSpkiSha256 = pin!!,
            pinnedBaseUrl = url!!,
        )
        val store = InMemoryMembershipStore()
        val coordinator = HomeEnrollmentCoordinator(
            identityProvider = { identity },
            membershipStore = store,
            clientFactory = { base, spki, clientId ->
                labClient(base, spki, clientId, caPath!!)
            },
        )

        val requested = coordinator.requestEnrollment(anchor, "M71 Home Lab")
        assertTrue(requested.toString(), requested is HomeEnrollmentCoordinator.Outcome.Pending)
        val requestId = (requested as HomeEnrollmentCoordinator.Outcome.Pending).requestId
        approve(url!!, token!!, requestId, caPath)
        val enrolled = coordinator.refreshEnrollment(anchor)
        assertTrue(enrolled.toString(), enrolled is HomeEnrollmentCoordinator.Outcome.EnrolledOffline)

        val authClient = labClient(url, pin, identity.michiId, caPath)
        val auth = coordinator.authenticate(anchor, authClient)
        assertTrue(auth.toString(), auth is HomeEnrollmentCoordinator.AuthOutcome.Authenticated)
        assertTrue(authClient.getPlaybackState().isSuccess)

        // MM14: an administrator revokes the member. The same token must not
        // keep authorizing protected operations.
        revoke(url, token, identity.michiId, caPath)
        val afterRevoke = authClient.getPlaybackState()
        assertTrue(afterRevoke.isFailure)
        assertTrue(
            afterRevoke.exceptionOrNull().toString(),
            afterRevoke.exceptionOrNull() is org.michimusic.link.errors.LinkException.Unauthorized ||
                afterRevoke.exceptionOrNull() is org.michimusic.link.errors.LinkException.Forbidden ||
                afterRevoke.exceptionOrNull() is org.michimusic.link.errors.LinkException.MemberRevoked ||
                (afterRevoke.exceptionOrNull() as? org.michimusic.link.errors.LinkException.ServerError)
                    ?.code == "INVALID_TOKEN",
        )
        authClient.close()
    }

    private fun labClient(
        baseUrl: String,
        pin: String,
        clientId: String,
        caPath: String,
    ): LinkClient {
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
        val http = HttpClient(OkHttp) {
            engine {
                config {
                    sslSocketFactory(
                        ssl.socketFactory,
                        tmf.trustManagers.first() as X509TrustManager,
                    )
                    certificatePinner(
                        CertificatePinner.Builder().add(URL(baseUrl).host, pin).build(),
                    )
                }
            }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        return LinkClient.createForTest(
            baseUrl = baseUrl,
            clientDeviceId = clientId,
            httpClient = http,
            assumePinnedAirCatForTest = true,
        ).also {
            it.homeAnchorRequired = true
            it.pinnedServerMichiId = lab.getProperty("michi071.home.sourceMichiId").orEmpty()
        }
    }

    private fun approve(url: String, token: String, requestId: String, caPath: String) {
        adminRequest(
            url = "$url/api/v1/home/enrollment/$requestId/approve",
            token = token,
            caPath = caPath,
            body = "{}",
        )
    }

    private fun revoke(url: String, token: String, michiId: String, caPath: String) {
        adminRequest(
            url = "$url/api/v1/home/revoke",
            token = token,
            caPath = caPath,
            body = """{"device_michi_id":"$michiId"}""",
        )
    }

    private fun adminRequest(url: String, token: String, caPath: String, body: String) {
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
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.sslSocketFactory = ssl.socketFactory
        connection.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        connection.requestMethod = "POST"
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.outputStream.use { it.write(body.toByteArray()) }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "admin request failed $code: $text" }
    }

    private class TestSigner : MichiSigner {
        private val privateKey: Ed25519PrivateKeyParameters
        private val publicKey: Ed25519PublicKeyParameters
        override val publicKeyBase64Url: String
        override val michiId: String

        init {
            val generator = Ed25519KeyPairGenerator().apply {
                init(Ed25519KeyGenerationParameters(SecureRandom()))
            }
            val pair = generator.generateKeyPair()
            privateKey = pair.private as Ed25519PrivateKeyParameters
            publicKey = pair.public as Ed25519PublicKeyParameters
            publicKeyBase64Url = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(publicKey.encoded)
            michiId = org.michimusic.link.home.MichiIdentityHash
                .deriveMichiId(publicKeyBase64Url)
                ?: error("could not derive test michi id")
        }

        override fun signCanonicalPayload(payload: ByteArray): String {
            val signer = Ed25519Signer().apply {
                init(true, privateKey)
                update(payload, 0, payload.size)
            }
            return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(signer.generateSignature())
        }
    }

    private class InMemoryMembershipStore : HomeMembershipPersistence {
        private val pending = mutableMapOf<String, HomeMembershipStore.PendingEnrollment>()
        private val memberships = mutableMapOf<String, HomeMembershipStore.MembershipRecord>()
        override fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean {
            this.pending[pending.homeId] = pending
            return true
        }
        override fun loadPending(homeId: String) = pending[homeId]
        override fun clearPending(homeId: String): Boolean {
            pending.remove(homeId)
            return true
        }
        override fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean {
            memberships[record.homeId] = record
            return true
        }
        override fun loadMembership(homeId: String) = memberships[homeId]
        override fun clearMembership(homeId: String): Boolean {
            memberships.remove(homeId)
            return true
        }
    }
}
