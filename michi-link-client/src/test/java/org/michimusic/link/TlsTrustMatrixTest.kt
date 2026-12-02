@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Base64
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.CertificatePinner
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M71-05/M71-06: real TLS trust matrix without MockEngine. The server is a
 * local TLS socket; the client uses the production LinkClient and OkHttp
 * hostname verification plus CertificatePinner. A CA is additive trust, never
 * a bypass.
 */
class TlsTrustMatrixTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `valid CA hostname and SPKI pin succeed`() = withServer(expired = false) { fixture ->
        val client = clientFor(fixture.ca, fixture.pin, fixture.port)
        try {
            val info = client.getServerInfo().getOrThrow()
            assertTrue(info.tlsReady == true)
        } finally {
            client.close()
        }
    }

    @Test
    fun `a different CA fails even with a correct SPKI pin`() = withServer(expired = false) { fixture ->
        val other = TestPki.generateCa()
        val client = clientFor(other.certificate, fixture.pin, fixture.port)
        try {
            assertTrue(client.getServerInfo().isFailure)
        } finally {
            client.close()
        }
    }

    @Test
    fun `a wrong hostname fails even with a trusted CA`() = withServer(expired = false) { fixture ->
        val client = clientFor(fixture.ca, fixture.pin, fixture.port, host = "localhost")
        try {
            assertTrue(client.getServerInfo().isFailure)
        } finally {
            client.close()
        }
    }

    @Test
    fun `a wrong SPKI pin fails with a trusted CA`() = withServer(expired = false) { fixture ->
        val client = clientFor(
            fixture.ca,
            "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            fixture.port,
        )
        try {
            assertTrue(client.getServerInfo().isFailure)
        } finally {
            client.close()
        }
    }

    @Test
    fun `an expired server certificate fails`() = withServer(expired = true) { fixture ->
        val client = clientFor(fixture.ca, fixture.pin, fixture.port)
        try {
            assertTrue(client.getServerInfo().isFailure)
        } finally {
            client.close()
        }
    }

    private fun withServer(
        expired: Boolean,
        block: suspend (ServerFixture) -> Unit,
    ) = runBlocking {
        val fixture = TestPki.server(expired)
        fixture.start()
        try {
            block(fixture)
        } finally {
            fixture.stop()
        }
    }

    private fun clientFor(
        trustedCa: X509Certificate,
        pin: String,
        port: Int,
        host: String = "127.0.0.1",
    ): LinkClient {
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("ca", trustedCa)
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
                        CertificatePinner.Builder().add(host, pin).build(),
                    )
                }
            }
            install(ContentNegotiation) { json(json) }
        }
        return LinkClient.createForTest(
            baseUrl = "https://$host:$port",
            clientDeviceId = "M71-tls-client".padEnd(43, 'x'),
            httpClient = http,
        )
    }

    private class ServerFixture(
        val ca: X509Certificate,
        val serverCert: X509Certificate,
        val pin: String,
    ) {
        private lateinit var serverSocket: SSLServerSocket
        @Volatile private var closed = false
        val port: Int get() = serverSocket.localPort

        fun start() {
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setKeyEntry(
                    "server",
                    TestPki.serverKey.private,
                    "changeit".toCharArray(),
                    arrayOf(serverCert, ca),
                )
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply { init(keyStore, "changeit".toCharArray()) }
            val ssl = SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, null, SecureRandom())
            }
            serverSocket = ssl.serverSocketFactory.createServerSocket(
                0,
                20,
                InetAddress.getByName("127.0.0.1"),
            ) as SSLServerSocket
            thread(isDaemon = true, name = "m71-tls-server") {
                while (!closed) {
                    val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                    runCatching {
                        socket.use {
                            (it as javax.net.ssl.SSLSocket).startHandshake()
                            val reader = BufferedReader(InputStreamReader(it.inputStream))
                            reader.readLine()
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val body = """{"service":"test","name":"TLS Test","server_id":"srv-tls","tls_ready":true}"""
                            val bytes = body.toByteArray()
                            it.outputStream.write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                                    .toByteArray(),
                            )
                            it.outputStream.write(bytes)
                            it.outputStream.flush()
                        }
                    }
                }
            }
        }

        fun stop() {
            closed = true
            runCatching { serverSocket.close() }
        }
    }

    private object TestPki {
        private val random = SecureRandom()
        val serverKey: KeyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, random)
        }.generateKeyPair()

        init {
            Security.addProvider(BouncyCastleProvider())
        }

        fun generateCa(): CaMaterial {
            val key = KeyPairGenerator.getInstance("RSA").apply {
                initialize(2048, random)
            }.generateKeyPair()
            val name = X500Name("CN=Michi TLS Test CA")
            val now = Instant.now()
            val builder = JcaX509v3CertificateBuilder(
                name,
                BigInteger(64, random),
                Date.from(now.minusSeconds(60)),
                Date.from(now.plusSeconds(86_400)),
                name,
                key.public,
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            builder.addExtension(
                Extension.keyUsage,
                true,
                KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign),
            )
            val cert = JcaX509CertificateConverter().getCertificate(
                builder.build(JcaContentSignerBuilder("SHA256withRSA").build(key.private)),
            )
            return CaMaterial(key, cert)
        }

        fun server(expired: Boolean): ServerFixture {
            val ca = generateCa()
            val notBefore = if (expired) {
                Instant.now().minusSeconds(86_400 * 2)
            } else {
                Instant.now().minusSeconds(60)
            }
            val notAfter = if (expired) {
                Instant.now().minusSeconds(3_600)
            } else {
                Instant.now().plusSeconds(86_400)
            }
            val name = X500Name("CN=127.0.0.1")
            val builder = JcaX509v3CertificateBuilder(
                X500Name(ca.certificate.subjectX500Principal.name),
                BigInteger(64, random),
                Date.from(notBefore),
                Date.from(notAfter),
                name,
                serverKey.public,
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            builder.addExtension(
                Extension.keyUsage,
                true,
                KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment),
            )
            builder.addExtension(
                Extension.extendedKeyUsage,
                false,
                ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth),
            )
            builder.addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(GeneralName(GeneralName.iPAddress, "127.0.0.1")),
            )
            val cert = JcaX509CertificateConverter().getCertificate(
                builder.build(JcaContentSignerBuilder("SHA256withRSA").build(ca.key.private)),
            )
            cert.verify(ca.certificate.publicKey)
            val pin = "sha256/" + Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(serverKey.public.encoded),
            )
            return ServerFixture(ca.certificate, cert, pin)
        }
    }

    private data class CaMaterial(val key: KeyPair, val certificate: X509Certificate)
}
