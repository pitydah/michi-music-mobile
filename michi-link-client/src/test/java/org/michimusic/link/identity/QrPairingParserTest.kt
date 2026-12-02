package org.michimusic.link.identity

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class QrPairingParserTest {

    private lateinit var identity: MichiIdentity
    private lateinit var parser: QrPairingParser

    @Before
    fun setup() {
        identity = mockk(relaxed = true)
        parser = QrPairingParser(identity)
    }

    @Test
    fun `parseAndValidate parses canonical QR URI correctly`() {
        val futureExpires = Instant.now().plusSeconds(300).toString()
        val qrUri = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS&server_public_key=PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP&session_id=550e8400-e29b-41d4-a716-446655440000&expires_at=$futureExpires&endpoint=http://192.168.1.50:7331"

        every { identity.verifyServerIdentity("SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS", "PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP") } returns true

        val result = parser.parseAndValidate(qrUri)
        assertTrue(result.isSuccess)
        val data = result.getOrThrow()
        assertEquals("SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS", data.serverMichiId)
        assertEquals("PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP", data.serverPublicKey)
        assertEquals("550e8400-e29b-41d4-a716-446655440000", data.sessionId)
        assertEquals("http://192.168.1.50:7331", data.endpoint)
    }

    @Test
    fun `parseAndValidate rejects URI longer than 1024 bytes`() {
        val futureExpires = Instant.now().plusSeconds(300).toString()
        val padding = "a".repeat(1100)
        val qrUri = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS&server_public_key=$padding&session_id=550e8400-e29b-41d4-a716-446655440000&expires_at=$futureExpires&endpoint=http://192.168.1.50:7331"

        val result = parser.parseAndValidate(qrUri)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("longitud máxima") == true)
    }

    @Test
    fun `parseAndValidate rejects non-UUID session_id`() {
        val futureExpires = Instant.now().plusSeconds(300).toString()
        val qrUri = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS&server_public_key=PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP&session_id=invalid-session-id&expires_at=$futureExpires&endpoint=http://192.168.1.50:7331"

        every { identity.verifyServerIdentity(any(), any()) } returns true

        val result = parser.parseAndValidate(qrUri)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("UUID") == true)
    }

    @Test
    fun `parseAndValidate rejects non-HTTP endpoint`() {
        val futureExpires = Instant.now().plusSeconds(300).toString()
        val qrUri = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS&server_public_key=PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP&session_id=550e8400-e29b-41d4-a716-446655440000&expires_at=$futureExpires&endpoint=ftp://192.168.1.50:7331"

        every { identity.verifyServerIdentity(any(), any()) } returns true

        val result = parser.parseAndValidate(qrUri)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("HTTP o HTTPS") == true)
    }

    @Test
    fun `legacy v1 parser accepts the exact R1_7_3 payload`() {
        val payload = """{"michi":"v1","url":"https://192.168.31.69:19443","code":"550e8400-e29b-41d4-a716-446655440000"}"""
        val result = QrPairingParser.parseLegacyServerCodeV1(payload)
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals("550e8400-e29b-41d4-a716-446655440000", parsed.code)
        assertEquals("https://192.168.31.69:19443", parsed.declaredUrl)
    }

    @Test
    fun `legacy v1 parser rejects canonical and unsafe payloads`() {
        assertTrue(
            QrPairingParser.parseLegacyServerCodeV1(
                "michi://pair?format=michi-link-pairing&version=1",
            ).isFailure,
        )
        assertTrue(
            QrPairingParser.parseLegacyServerCodeV1(
                """{"michi":"v1","url":"https://user@host:19443","code":"550e8400-e29b-41d4-a716-446655440000"}""",
            ).isFailure,
        )
    }

    @Test
    fun `parseAndValidate rejects identity mismatch`() {
        val futureExpires = Instant.now().plusSeconds(300).toString()
        val qrUri = "michi://pair?format=michi-link-pairing&version=1&server_michi_id=SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS&server_public_key=PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP&session_id=550e8400-e29b-41d4-a716-446655440000&expires_at=$futureExpires&endpoint=http://192.168.1.50:7331"

        every { identity.verifyServerIdentity("SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS", "PPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPPP") } returns false

        val result = parser.parseAndValidate(qrUri)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("Identity mismatch") == true)
    }
}
