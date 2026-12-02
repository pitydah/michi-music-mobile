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
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.errors.LinkException
import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.link.home.VerifiedHomeSession

class MichiAuthPolicyTest {

    private val homeId = "h".repeat(43)
    private val serverMichiId = "s".repeat(43)
    private val clientMichiId = "c".repeat(43)
    private val sessionToken = "michi_home_abcdefghijklmnop"
    private val pin = "sha256/" + Base64.getEncoder().encodeToString(ByteArray(32) { 7 })

    private fun client(baseUrl: String, engine: MockEngine, pinned: Boolean): LinkClient =
        LinkClient.createForTest(
            baseUrl = baseUrl,
            sessionToken = "legacy-session",
            deviceToken = "legacy-device",
            clientDeviceId = clientMichiId,
            httpClient = HttpClient(engine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
            assumePinnedAirCatForTest = pinned,
        )

    private fun verified(server: String = serverMichiId) = VerifiedHomeSession(
        homeId = homeId,
        serverMichiId = server,
        clientMichiId = clientMichiId,
        sessionToken = sessionToken,
        expiresInSeconds = 60,
        challengeId = "550e8400-e29b-41d4-a716-446655440111",
        serverMembership = HomeMembershipDto(
            homeId = homeId,
            deviceMichiId = server,
            devicePublicKey = "p".repeat(43),
            deviceType = "server",
            roles = listOf("music_server"),
            issuedAt = "2026-11-18T12:00:00Z",
            serial = 1,
            signature = "x".repeat(86),
        ),
    )

    @Test
    fun `legacy-only client keeps its segregated device bearer`() = runTest {
        var authorization = ""
        val engine = MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization].orEmpty()
            respond(
                """{"state":"stopped","track_id":null,"current_track":null}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = client("http://127.0.0.1:8400", engine, pinned = false)
        assertTrue(client.getPlaybackState().isSuccess)
        assertEquals("Bearer legacy-device", authorization)
    }

    @Test
    fun `home-anchored client never sends a legacy bearer over cleartext`() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.OK)
        }
        val client = client("http://127.0.0.1:8400", engine, pinned = false)
        client.homeAnchorRequired = true
        val result = client.getPlaybackState()
        assertTrue(result.exceptionOrNull() is LinkException.TlsRequired)
        assertEquals(0, calls)
    }

    @Test
    fun `verified home lease is the only bearer on the pinned origin`() = runTest {
        var authorization = ""
        val engine = MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization].orEmpty()
            respond(
                """{"state":"stopped","track_id":null,"current_track":null}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.homeAnchorRequired = true
        client.pinnedServerMichiId = serverMichiId
        client.acceptVerifiedHomeSession(verified(), trustSpkiSha256 = pin)
        assertTrue(client.getPlaybackState().isSuccess)
        assertEquals("Bearer $sessionToken", authorization)
        assertEquals(pin, client.homeSessionTrustSpki)
    }

    @Test
    fun `expired home lease fails closed instead of reviving a legacy token`() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.OK)
        }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.homeAnchorRequired = true
        client.acceptVerifiedHomeSession(verified())
        client.clearHomeSession()
        val result = client.getPlaybackState()
        assertTrue(result.exceptionOrNull() is LinkException.HomeSessionRequired)
        assertEquals(0, calls)
    }

    @Test
    fun `pinned original source refuses cleartext and malformed SPKI before any request`() {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val secure = client("https://music.local:8443", engine, pinned = true)
        assertTrue(
            runCatching {
                secure.pinnedOriginalFileSource("sha256/short", "AAAA")
            }.isFailure,
        )
        val cleartext = client("http://music.local:8443", engine, pinned = true)
        assertTrue(
            runCatching {
                cleartext.pinnedOriginalFileSource(pin, "AAAA")
            }.isFailure,
        )
    }

    @Test
    fun `pinned aircat transport inherits the verified home bearer`() = runTest {
        var authorization = ""
        val engine = MockEngine {
            authorization = "unused"
            respond("{}", HttpStatusCode.OK)
        }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.homeAnchorRequired = true
        client.pinnedServerMichiId = serverMichiId
        client.acceptVerifiedHomeSession(verified(), trustSpkiSha256 = pin)
        val pinned = client.pinnedAirCatSession(pin)
        assertTrue(pinned.isHomeSessionValid())
        assertEquals(client.homeSessionServer, pinned.homeSessionServer)
        assertEquals(client.homeSessionTrustOrigin, pinned.homeSessionTrustOrigin)
        assertTrue(pinned.authorizationFor(MichiAuthPolicy.HOME_SESSION) is AuthAttachment.Bearer)
        pinned.close()
    }


    @Test
    fun `derived AirCat transport stops using a Home lease after authority invalidation`() {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.homeAnchorRequired = true
        client.pinnedServerMichiId = serverMichiId
        client.acceptVerifiedHomeSession(verified(), trustSpkiSha256 = pin)
        var leaseValid = true
        val pinned = client.pinnedAirCatSession(pin) { leaseValid }
        assertTrue(pinned.authorizationFor(MichiAuthPolicy.HOME_SESSION) is AuthAttachment.Bearer)
        leaseValid = false
        assertTrue(pinned.authorizationFor(MichiAuthPolicy.HOME_SESSION) is AuthAttachment.Refused)
        pinned.close()
    }

    @Test
    fun `pinned transport refuses a pin the verified lease did not authorize`() {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.homeAnchorRequired = true
        client.pinnedServerMichiId = serverMichiId
        client.acceptVerifiedHomeSession(verified(), trustSpkiSha256 = pin)
        val otherPin = "sha256/" + Base64.getEncoder().encodeToString(ByteArray(32) { 8 })
        val failure = runCatching { client.pinnedAirCatSession(otherPin) }.exceptionOrNull()
        assertEquals("HOME_SESSION_PIN_MISMATCH", failure?.message)
    }

    @Test
    fun `raw AirCat source refuses a pin the verified lease did not authorize`() {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.homeAnchorRequired = true
        client.pinnedServerMichiId = serverMichiId
        client.acceptVerifiedHomeSession(verified(), trustSpkiSha256 = pin)
        val otherPin = "sha256/" + Base64.getEncoder().encodeToString(ByteArray(32) { 9 })
        val failure = runCatching {
            client.pinnedOriginalFileSource(otherPin, "YWJj")
        }.exceptionOrNull()
        assertEquals("HOME_SESSION_PIN_MISMATCH", failure?.message)
    }

    @Test
    fun `pinned transport refuses a client identity different from the lease`() {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val client = LinkClient.createForTest(
            baseUrl = "https://music.local:8443",
            clientDeviceId = "different-client".padEnd(43, 'x'),
            httpClient = HttpClient(engine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
            assumePinnedAirCatForTest = true,
        )
        client.homeAnchorRequired = true
        client.pinnedServerMichiId = serverMichiId
        client.acceptVerifiedHomeSession(verified(), trustSpkiSha256 = pin)
        val failure = runCatching { client.pinnedAirCatSession(pin) }.exceptionOrNull()
        assertEquals("HOME_SESSION_CLIENT_MISMATCH", failure?.message)
    }

    @Test
    fun `session for a different pinned server is rejected`() {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val client = client("https://music.local:8443", engine, pinned = true)
        client.pinnedServerMichiId = "z".repeat(43)
        val failure = runCatching { client.acceptVerifiedHomeSession(verified()) }.exceptionOrNull()
        assertTrue(failure?.message == "HOME_SERVER_MISMATCH")
        assertFalse(client.isHomeSessionValid())
        assertNull(client.homeSessionBearer())
    }
}
