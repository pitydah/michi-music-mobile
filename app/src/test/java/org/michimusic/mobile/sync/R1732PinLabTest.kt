@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.mobile.sync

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
import java.util.Base64
import java.util.Properties
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.michimusic.link.LinkClient
import org.michimusic.link.dto.PairConfirmRequestDto
import org.michimusic.link.dto.PairStartRequestDto
import org.michimusic.link.identity.MichiSigner
import org.michimusic.link.home.MichiIdentityHash

/**
 * R1.7.3.2 P0 opt-in check against the definitive Micro: a real Ed25519
 * challenge opens a PIN session, the admin reads the PIN over HTTPS, and the
 * client confirms that same session. CI skips without lab properties.
 */
class R1732PinLabTest {
    @Test
    fun `definitive Micro Ed25519 session uses the real displayed PIN once`() = runBlocking {
        val file = File("/tmp/opencode/michi071/lab.properties")
        val lab = Properties().apply {
            if (file.isFile) file.inputStream().use(::load)
        }
        val url = lab.getProperty("michi071.lab.url")
        val caPath = lab.getProperty("michi071.home.ca")
            ?: lab.getProperty("michi071.lab.ca")
        val token = lab.getProperty("michi071.home.adminToken")
        val expectedCommit = lab.getProperty("michi071.lab.commit")
        val pin = lab.getProperty("michi071.home.pin")
        assumeTrue(
            "definitive Micro lab not configured",
            listOf(url, caPath, token, expectedCommit, pin).all { !it.isNullOrBlank() },
        )
        val signer = TestSigner()
        val http = httpClient(url!!, caPath!!, pin!!)
        val client = LinkClient.createForTest(
            baseUrl = url,
            clientDeviceId = signer.michiId,
            httpClient = http,
            assumePinnedAirCatForTest = true,
        )
        try {
            val info = client.getServerInfo().getOrThrow()
            assertEquals(expectedCommit, info.commit)
            val nonce = signer.nonce()
            val start = client.pairStart(
                PairStartRequestDto(
                    deviceName = "R1732 PIN Lab",
                    deviceType = "mobile",
                    roles = listOf("remote_controller"),
                    authStrategy = "ED25519_CHALLENGE",
                    michiId = signer.michiId,
                    publicKey = signer.publicKeyBase64Url,
                    challengeNonce = nonce,
                    challengeSignature = signer.signCanonicalPayload(Base64.getUrlDecoder().decode(nonce)),
                ),
            ).getOrThrow()

            val adminPin = readAdminPin(url, token!!, caPath, start.sessionId)
            assertTrue(adminPin.isNotBlank())
            val wrongPin = if (adminPin == "000000") "000001" else "000000"
            val wrong = client.pairConfirm(
                PairConfirmRequestDto(
                    sessionId = start.sessionId,
                    pin = wrongPin,
                    michiId = signer.michiId,
                    publicKey = signer.publicKeyBase64Url,
                ),
            )
            assertTrue(wrong.isFailure)
            assertTrue(
                wrong.exceptionOrNull().toString(),
                wrong.exceptionOrNull() is org.michimusic.link.errors.LinkException.InvalidCredentials ||
                    (wrong.exceptionOrNull() as? org.michimusic.link.errors.LinkException.ServerError)
                        ?.code == "PAIRING_PIN_MISMATCH",
            )
            val confirm = client.pairConfirm(
                PairConfirmRequestDto(
                    sessionId = start.sessionId,
                    pin = adminPin,
                    michiId = signer.michiId,
                    publicKey = signer.publicKeyBase64Url,
                ),
            ).getOrThrow()
            assertTrue(confirm.token.isNotBlank())

            val replay = client.pairConfirm(
                PairConfirmRequestDto(
                    sessionId = start.sessionId,
                    pin = adminPin,
                    michiId = signer.michiId,
                    publicKey = signer.publicKeyBase64Url,
                ),
            )
            assertTrue(replay.isFailure)

            // The per-IP gate allows five pairing operations per minute. The
            // four above (start + wrong + correct + replay) plus this start
            // reach the limit, so the next confirm must be a typed 429 with
            // Retry-After: 60, not an indefinite wait or a generic failure.
            val secondSigner = TestSigner()
            val secondNonce = secondSigner.nonce()
            val second = client.pairStart(
                PairStartRequestDto(
                    deviceName = "R1732 PIN Rate Limit",
                    deviceType = "mobile",
                    roles = listOf("remote_controller"),
                    authStrategy = "ED25519_CHALLENGE",
                    michiId = secondSigner.michiId,
                    publicKey = secondSigner.publicKeyBase64Url,
                    challengeNonce = secondNonce,
                    challengeSignature = secondSigner.signCanonicalPayload(
                        Base64.getUrlDecoder().decode(secondNonce),
                    ),
                ),
            ).getOrThrow()
            val secondPin = readAdminPin(url, token, caPath, second.sessionId)
            val limited = client.pairConfirm(
                PairConfirmRequestDto(
                    sessionId = second.sessionId,
                    pin = secondPin,
                    michiId = secondSigner.michiId,
                    publicKey = secondSigner.publicKeyBase64Url,
                ),
            )
            val limitedError = limited.exceptionOrNull()
            assertTrue(limitedError.toString(), limitedError is org.michimusic.link.errors.LinkException.RateLimited)
            assertEquals(
                60L,
                (limitedError as org.michimusic.link.errors.LinkException.RateLimited).retryAfterSeconds,
            )
        } finally {
            client.close()
        }
    }

    private fun readAdminPin(url: String, token: String, caPath: String, sessionId: String): String {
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
        val connection = URL("$url/api/v1/pair/sessions").openConnection() as HttpsURLConnection
        connection.sslSocketFactory = ssl.socketFactory
        connection.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        val code = connection.responseCode
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        connection.disconnect()
        check(code in 200..299) { "admin sessions failed $code" }
        val sessions = Json.parseToJsonElement(body).jsonObject["sessions"]!!.jsonArray
        val record = sessions.map { it.jsonObject }.first { it["session_id"]?.jsonPrimitive?.content == sessionId }
        return record["pin"]?.jsonPrimitive?.content.orEmpty()
    }

    private fun httpClient(baseUrl: String, caPath: String, pin: String): HttpClient {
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
        return HttpClient(OkHttp) {
            engine {
                config {
                    sslSocketFactory(ssl.socketFactory, tmf.trustManagers.first() as X509TrustManager)
                    certificatePinner(
                        CertificatePinner.Builder().add(URL(baseUrl).host, pin).build(),
                    )
                }
            }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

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
}
