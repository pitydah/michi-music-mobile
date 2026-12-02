@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.MichiDiscoveryStatus
import org.michimusic.link.dto.ServerInfoDto

class R16DiscoveryStatusTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(engine: MockEngine): LinkClient = LinkClient.createForTest(
        baseUrl = "http://127.0.0.1:9090",
        sessionToken = "legacy",
        deviceToken = "legacy",
        clientDeviceId = "c".repeat(43),
        httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        },
    )

    @Test
    fun `discovery status is public and parses the published diagnostics`() = runTest {
        var authorization: String? = null
        var path = ""
        val engine = MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            path = request.url.encodedPath
            respond(
                """{"ready":true,"http_port":9090,"tls_port":9443,"tls_ready":true,
                    "deployment_platform":"zimaos","bridge_isolation_detected":false,
                    "whisker":{"enabled":true,"announcing":true,"multicast_group":"224.0.0.167",
                      "multicast_port":53318,"announce_interval_seconds":30,"offline_ttl_seconds":90,
                      "announces_sent":3,"last_announce_at":null,"last_error":null},
                    "mdns":{"enabled":true,"publishing":true,"service_type":"_michi-link._tcp.local.",
                      "instance_name":"Michi Micro Server (AbCdEfGh)","hostname":"michi.local.",
                      "last_published_at":null,"last_error":null},
                    "interfaces":[{"name":"eth0","ip":"192.168.1.50","kind":"ethernet",
                      "selected":true,"reason":"primary_physical_lan"}],
                    "advertised_addresses":["192.168.1.50"],"warnings":[]}""",
                HttpStatusCode.OK, headers,
            )
        }
        val status = client(engine).getDiscoveryStatus().getOrThrow()
        assertNull(authorization)
        assertEquals("/api/v1/discovery/status", path)
        assertTrue(status.whisker.active)
        assertTrue(status.mdns.active)
        assertTrue(status.homeTransportReady)
        assertEquals("eth0", status.selectedInterfaces.single().name)
    }

    @Test
    fun `missing discovery status is absent not a fabricated empty state`() = runTest {
        val engine = MockEngine { respond("{}", HttpStatusCode.NotFound, headers) }
        assertTrue(client(engine).getDiscoveryStatus().isFailure)
    }

    @Test
    fun `R1_6 server info fields are nullable when the producer omits them`() {
        val legacy = json.decodeFromString<ServerInfoDto>(
            """{"service":"michi-micro-server","name":"Legacy","version":"1.0.0",
                "api_version":"v1","roles":["music_server"],"features":{"library":true}}""",
        )
        assertNull(legacy.deviceType)
        assertNull(legacy.ready)
        assertNull(legacy.tlsReady)
        assertNull(legacy.tlsPort)
        assertNull(legacy.discovery)
    }

    @Test
    fun `discovery status requires all schema-required fields`() {
        val failure = runCatching {
            json.decodeFromString<MichiDiscoveryStatus>(
                """{"ready":true,"http_port":9090,"tls_ready":false}""",
            )
        }
        assertTrue(failure.isFailure)
    }
}
