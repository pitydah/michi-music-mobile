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
import org.junit.Assert.assertTrue
import org.junit.Test

/** R1.7 golden endpoint proof; possession only, never Home trust. */
class R17EndpointProofTest {
    private val nonce = "r17-endpoint-proof-nonce-0001"
    private val michiId = "rz2gnw8LRcZPMln7OHAknoEL5Dg8TFyJ7utfFKJyPlE"
    private val publicKey = "F8t5-ytBIPKx7GXkGY1uCLKOgT_rAeSkAIObheGAgM4"
    private val bootId = "11111111-2222-4333-8444-555555555555"
    private val issued = 1785974884586L
    private val signature = "eGhwRrmHYVXkSGlQifkEbpYRJAYjUM9ucvpZiQOsObDgvYjm0iG-o1mA5XcREKR4MxEZ3HPeTKlK0bDkPJXPBg"

    private fun client(engine: MockEngine) = LinkClient.createForTest(
        baseUrl = "https://127.0.0.1:443",
        clientDeviceId = "c".repeat(43),
        httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        },
    )

    @Test
    fun `golden endpoint proof verifies the exact transcript`() = runTest {
        val engine = MockEngine {
            respond(
                """{"identity_scheme":"ed25519-blake3-v1",
                    "proof_domain":"michi-link-endpoint-proof-v1",
                    "michi_id":"$michiId","public_key":"$publicKey",
                    "server_boot_id":"$bootId","client_nonce":"$nonce",
                    "issued_at_ms":$issued,"signature":"$signature"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        assertTrue(
            client(engine).requestEndpointIdentityProof(
                expectedMichiId = michiId,
                expectedPublicKey = publicKey,
                expectedServerBootId = bootId,
                nowMs = issued,
                nonceOverride = nonce,
            ).isSuccess,
        )
    }

    @Test
    fun `tampered endpoint proof is rejected`() = runTest {
        val engine = MockEngine {
            respond(
                """{"identity_scheme":"ed25519-blake3-v1",
                    "proof_domain":"michi-link-endpoint-proof-v1",
                    "michi_id":"$michiId","public_key":"$publicKey",
                    "server_boot_id":"$bootId","client_nonce":"$nonce",
                    "issued_at_ms":$issued,"signature":"${signature.dropLast(1)}A"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        assertTrue(
            client(engine).requestEndpointIdentityProof(
                expectedMichiId = michiId,
                expectedPublicKey = publicKey,
                expectedServerBootId = bootId,
                nowMs = issued,
                nonceOverride = nonce,
            ).isFailure,
        )
    }
}
