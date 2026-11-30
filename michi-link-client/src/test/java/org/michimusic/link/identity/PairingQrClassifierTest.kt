package org.michimusic.link.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingQrClassifierTest {
    private val uuid = "550e8400-e29b-41d4-a716-446655440099"

    @Test
    fun `home enrollment json is classified before link pairing`() {
        val payload = """{"type":"michi.aircat.home.enrollment.v1","homeId":"h"}"""
        assertTrue(PairingQrClassifier.classify(payload) is PairingQrPayload.HomeEnrollment)
    }

    @Test
    fun `canonical link qr is classified`() {
        assertTrue(
            PairingQrClassifier.classify("michi://pair?format=michi-link-pairing&version=1")
                is PairingQrPayload.CanonicalLink,
        )
    }

    @Test
    fun `raw legacy uuid and legacy json are accepted only with a strict uuid`() {
        val raw = PairingQrClassifier.classify(uuid)
        assertTrue(raw is PairingQrPayload.LegacyServerCode)
        assertEquals(uuid, (raw as PairingQrPayload.LegacyServerCode).code)

        val json = PairingQrClassifier.classify(
            """{"type":"legacy_server_code_v1","qr_code":"$uuid"}""",
        )
        assertTrue(json is PairingQrPayload.LegacyServerCode)

        assertTrue(
            PairingQrClassifier.classify(
                """{"type":"legacy_server_code_v1","qr_code":"not-a-uuid"}""",
            ) is PairingQrPayload.Invalid,
        )
    }

    @Test
    fun `the real R1_7_3 legacy v1 payload is accepted with its declared url`() {
        val payload = """{"michi":"v1","url":"https://192.168.31.69:19443","code":"$uuid"}"""
        val classified = PairingQrClassifier.classify(payload)
        assertTrue(classified is PairingQrPayload.LegacyServerCode)
        val legacy = classified as PairingQrPayload.LegacyServerCode
        assertEquals(uuid, legacy.code)
        assertEquals("https://192.168.31.69:19443", legacy.declaredUrl)
    }

    @Test
    fun `legacy v1 rejects unsupported versions and unsafe urls`() {
        val bad = listOf(
            """{"michi":"v2","url":"https://192.168.31.69:19443","code":"$uuid"}""",
            """{"michi":"v1","url":"https://user:pass@192.168.31.69:19443","code":"$uuid"}""",
            """{"michi":"v1","url":"https://192.168.31.69:19443/path","code":"$uuid"}""",
            """{"michi":"v1","url":"https://192.168.31.69:19443?x=1","code":"$uuid"}""",
            """{"michi":"v1","url":"https://192.168.31.69:19443#frag","code":"$uuid"}""",
            """{"michi":"v1","url":"ftp://192.168.31.69:19443","code":"$uuid"}""",
            """{"michi":"v1","url":"not a url","code":"$uuid"}""",
            """{"michi":"v1","url":"https://192.168.31.69:19443","code":"not-a-uuid"}""",
        )
        bad.forEach { payload ->
            assertTrue(payload, PairingQrClassifier.classify(payload) is PairingQrPayload.Invalid)
        }
    }

    @Test
    fun `unknown or oversized payloads never fall back`() {
        assertTrue(PairingQrClassifier.classify("MLINK-1234") is PairingQrPayload.Invalid)
        assertTrue(
            PairingQrClassifier.classify("x".repeat(PairingQrClassifier.MAX_LENGTH + 1))
                is PairingQrPayload.Invalid,
        )
        assertTrue(
            PairingQrClassifier.classify("""{"type":"receiver.v1"}""")
                is PairingQrPayload.Invalid,
        )
    }
}
