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
import okhttp3.CertificatePinner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * MIM06-07 opt-in real-TLS integration against the isolated R1.7.1 lab.
 * CI skips it because no lab exists there; the local operator run provides
 * certificate chain + hostname + SPKI pin + PoP evidence.
 */
class Michi06LabTlsTest {
    @Test
    fun `real TLS server info and endpoint possession proof`() = runBlocking {
        val url = System.getProperty("michi.lab.url") ?: System.getenv("MICHI_LAB_URL")
        val caPath = System.getProperty("michi.lab.ca") ?: System.getenv("MICHI_LAB_CA")
        val pin = System.getProperty("michi.lab.pin") ?: System.getenv("MICHI_LAB_PIN")
        assumeTrue("MICHI_LAB_URL/CA/PIN not configured", !url.isNullOrBlank() &&
            !caPath.isNullOrBlank() && !pin.isNullOrBlank())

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
                    certificatePinner(
                        CertificatePinner.Builder().add("127.0.0.1", pin).build(),
                    )
                }
            }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
        val client = LinkClient.createForTest(
            baseUrl = url,
            clientDeviceId = "mim06-lab-client".padEnd(43, 'x'),
            httpClient = http,
        )
        try {
            val info = client.getServerInfo().getOrThrow()
            assertEquals("f7d0923e1dcb388e8450b89a49702f81e2704c99", info.commit)
            assertTrue(info.tlsReady == true)
            assertTrue(info.verifiedFeatures.orEmpty().contains("endpoint_identity_proof_v1"))

            val proof = client.requestEndpointIdentityProof(
                expectedMichiId = info.michiId.orEmpty(),
                expectedPublicKey = info.publicKey.orEmpty(),
                expectedServerBootId = info.serverBootId,
            ).getOrThrow()
            assertEquals(info.michiId, proof.michiId)
            assertEquals(info.serverBootId, proof.serverBootId)
            assertEquals("michi-link-endpoint-proof-v1", proof.proofDomain)
        } finally {
            client.close()
        }
    }
}
