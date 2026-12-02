@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.FileInputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.michimusic.link.dto.QrClaimRequest
import org.michimusic.link.errors.LinkException
import org.michimusic.link.identity.PairingQrClassifier
import org.michimusic.link.identity.PairingQrPayload

/**
 * M71-06 opt-in real Micro R1.7.3 lab: the exact legacy QR envelope and the
 * public claim endpoint are exercised through production LinkClient code.
 * CI skips it when the lab properties are absent; a local operator run is the
 * only source of this evidence.
 */
class M71LabMicroTest {
    @Test
    fun `R1_7_3 legacy QR claim and protected read use the production client`() = runBlocking {
        val labFile = java.io.File("/tmp/opencode/michi071/lab.properties")
        val lab = java.util.Properties().apply {
            if (labFile.isFile) labFile.inputStream().use(::load)
        }
        fun labValue(key: String, env: String): String? =
            System.getProperty(key) ?: System.getenv(env) ?: lab.getProperty(key)
        val url = labValue("michi071.lab.url", "MICHI071_LAB_URL")
        val caPath = labValue("michi071.lab.ca", "MICHI071_LAB_CA")
        val code = labValue("michi071.lab.code", "MICHI071_LAB_CODE")
        assumeTrue(
            "MICHI071_LAB_URL/CA/CODE not configured",
            !url.isNullOrBlank() && !caPath.isNullOrBlank() && !code.isNullOrBlank(),
        )
        val declaredUrl = labValue("michi071.lab.declared", "MICHI071_LAB_DECLARED")
            ?: url!!
        val payload = """{"michi":"v1","url":"$declaredUrl","code":"$code"}"""
        val classified = PairingQrClassifier.classify(payload)
        assertTrue(classified is PairingQrPayload.LegacyServerCode)

        val ca = FileInputStream(caPath).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("michi-lab-ca", ca)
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
                }
            }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val client = LinkClient.createForTest(
            baseUrl = url!!,
            clientDeviceId = "M71-lab-client".padEnd(43, 'x'),
            httpClient = http,
        )
        try {
            val info = client.getServerInfo().getOrThrow()
            val expectedCommit = labValue("michi071.lab.commit", "MICHI071_LAB_COMMIT")
                ?: "9c6232c5e7fea4584e6590476c38aa5311b84e16"
            assertEquals(expectedCommit, info.commit)
            assertTrue(info.tlsReady == true)
            val claimResult = client.claimQr(
                code!!,
                QrClaimRequest(clientDeviceId = "M71-lab-client".padEnd(43, 'x')),
            )
            val claimError = claimResult.exceptionOrNull()
            if (claimError != null &&
                ((claimError as? LinkException.ServerError)?.code == "ALREADY_USED" ||
                    claimError.message?.contains("ALREADY") == true ||
                    claimError.message?.contains("GONE") == true ||
                    claimError.message?.contains("410") == true)
            ) {
                assumeTrue("lab QR already consumed by an earlier run", false)
            }
            val claim = claimResult.getOrThrow()
            assertTrue(claim.deviceToken.isNotBlank())
            client.deviceToken = claim.deviceToken
            client.sessionToken = claim.deviceToken
            client.clientDeviceId = claim.deviceId
            val state = client.getPlaybackState().getOrThrow()
            assertEquals(false, state.playing)
        } finally {
            client.close()
        }
    }
}
