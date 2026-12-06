package org.michimusic.mobile.diagnostics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PairingDiagnosticsTest {
    private val lines = mutableListOf<String>()

    @Before
    fun setUp() {
        lines.clear()
        PairingDiagnostics.clearForTest()
        PairingDiagnostics.setSinkForTest { lines += it }
    }

    @After
    fun tearDown() {
        PairingDiagnostics.resetSink()
        PairingDiagnostics.clearForTest()
    }

    @Test
    fun `path sanitizer strips queries fragments and token segments`() {
        assertEquals(
            "/api/v1/pair/confirm",
            PairingDiagnostics.sanitizePath("/api/v1/pair/confirm?pin=123456"),
        )
        assertEquals(
            "/api/v1/home/enrollment/requests/{id}",
            PairingDiagnostics.sanitizePath(
                "/api/v1/home/enrollment/requests/550e8400-e29b-41d4-a716-446655440000",
            ),
        )
        assertEquals(
            "/api/v1/devices/{id}/token",
            PairingDiagnostics.sanitizePath("/api/v1/devices/abcdef0123456789abcdef0123456789/token"),
        )
        assertEquals("/api/v1/{invalid}", PairingDiagnostics.sanitizePath("/api/v1/%41%42"))
        assertEquals("/{invalid}", PairingDiagnostics.sanitizePath("https://evil.example/x"))
        assertEquals("/{invalid}", PairingDiagnostics.sanitizePath("/api/v1/${"a".repeat(201)}"))
    }

    @Test
    fun `origin pseudonym is stable and never exposes the raw identity`() {
        val raw = "NKN0pxzkWmTO9G3q4UWDq0oXVPjjU5tE80bIE4RIUcM"
        val first = PairingDiagnostics.originId(raw)
        val second = PairingDiagnostics.originId(raw)
        val other = PairingDiagnostics.originId("SniHfEoJJvxdXLKCu0XBHISJsgL-GJD6DGWT5hkrn3U")
        assertEquals(first, second)
        assertNotEquals(first, other)
        assertTrue(first.matches("^o_[0-9a-f]{12}$".toRegex()))
        assertFalse(first.contains(raw))
    }

    @Test
    fun `event line is an allowlist and cannot carry secrets`() {
        val line = PairingDiagnostics.Event(
            operationId = "op1234",
            phase = PairingDiagnostics.Phase.HOME_REQUEST_SENT,
            modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
            result = PairingDiagnostics.Result.FAILED,
            origin = "NKN0pxzkWmTO9G3q4UWDq0oXVPjjU5tE80bIE4RIUcM",
            epoch = 4,
            method = PairingDiagnostics.HttpMethod.POST,
            path = "/api/v1/home/enrollment/requests?pin=123456&token=secret",
            httpStatus = 401,
            contractCode = "EVIL code\nAuthorization: Bearer secret-token",
            durationMs = 42,
            attempt = 2,
            persistence = PairingDiagnostics.Persistence.SAVED,
            crypto = PairingDiagnostics.Crypto.VERIFIED,
        ).toLogLine()

        val keys = line.split(' ').filter { '=' in it }.map { it.substringBefore('=') }
        assertEquals(
            listOf(
                "op", "phase", "modality", "result", "origin", "epoch", "method",
                "path", "status", "code", "durationMs", "attempt", "persistence", "crypto",
            ),
            keys,
        )
        assertTrue(line.startsWith("op=op1234 phase=HOME_REQUEST_SENT"))
        assertTrue(line.contains("path=/api/v1/home/enrollment/requests "))
        assertTrue(line.contains("code=INVALID_CODE"))
        assertTrue(line.contains("origin=o_"))
        assertFalse(line.contains("123456"))
        assertFalse(line.contains("secret"))
        assertFalse(line.contains("Authorization"))
        assertFalse(line.contains("NKN0pxzk"))
        assertFalse(line.contains("\n"))
    }

    @Test
    fun `operation id and contract code reject injected text`() {
        val line = PairingDiagnostics.Event(
            operationId = "bad\nop",
            phase = PairingDiagnostics.Phase.ERROR,
            modality = PairingDiagnostics.Modality.PIN,
            result = PairingDiagnostics.Result.FAILED,
            contractCode = "bad code with spaces",
        ).toLogLine()
        assertTrue(line.startsWith("op=invalid-op "))
        assertTrue(line.contains("code=INVALID_CODE"))
        assertFalse(line.contains("\n"))
    }

    @Test
    fun `ring buffer keeps the most recent bounded events`() {
        repeat(300) { index ->
            PairingDiagnostics.emit(
                PairingDiagnostics.Event(
                    operationId = "op$index",
                    phase = PairingDiagnostics.Phase.DISCOVERY,
                    modality = PairingDiagnostics.Modality.DISCOVERY,
                    result = PairingDiagnostics.Result.STARTED,
                    attempt = index + 1,
                ),
            )
        }
        val snapshot = PairingDiagnostics.snapshot()
        assertEquals(256, snapshot.size)
        assertTrue(snapshot.first().contains("op=op44 "))
        assertTrue(snapshot.last().contains("op=op299 "))
        assertEquals(300, lines.size)
    }
}
