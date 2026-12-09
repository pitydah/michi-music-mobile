package org.michimusic.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.concurrent.Executors

class SignalTruthDiagnosticsEphemeralSaltTest {
    private val uri = SignalTruthDiagnosticsEphemeralSalt.Namespace.URI
    private val path = SignalTruthDiagnosticsEphemeralSalt.Namespace.PATH
    @Test fun pseudonymsAreStableWithinKeyAndSeparatedBetweenKeysAndNamespaces() {
        val a = SignalTruthDiagnosticsEphemeralSalt(ByteArray(32) { 1 })
        val b = SignalTruthDiagnosticsEphemeralSalt(ByteArray(32) { 2 })
        val raw = "content://music/private.flac"
        val first = a.saltedShortHash(uri, raw)
        assertEquals(first, a.saltedShortHash(uri, raw)); assertFalse(first == b.saltedShortHash(uri, raw))
        assertFalse(first.substringAfter(':') == a.saltedShortHash(path, raw).substringAfter(':'))
        assertTrue(Regex("<uri:[a-f0-9]{16}>").matches(first)); assertFalse(first.contains("private"))
    }
    @Test fun keyIsCopiedAndConcurrentCallsAgree() {
        val key = ByteArray(32) { 3 }
        val a = SignalTruthDiagnosticsEphemeralSalt(key)
        val expected = a.saltedShortHash(uri, "abc"); key.fill(0)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val results = (1..40).map { executor.submit<String> { a.saltedShortHash(uri, "abc") } }
            assertTrue(results.all { it.get() == expected })
        } finally { executor.shutdownNow() }
    }
    @Test fun canonicalRedactorUsesOneProcessPseudonym() {
        val input = "uri=content://music/private.flac"
        val a = SignalTruthDiagnosticsRedactor.redactLine(input)
        assertEquals(a, SignalTruthDiagnosticsRedactor.redactLine(input))
        assertTrue(a.startsWith("uri=<uri:")); assertFalse(a.contains("private.flac"))
        assertEquals(a, SignalTruthDiagnosticsRedactor.redactLine(a))
    }
    @Test fun redactsFullCredentialsEvenWhenQuotedOrBearer() {
        for (raw in listOf("Authorization: Bearer private-token", "{\"session_token\": \"private token\"}",
            "Cookie: a=private; b=private2", "URL=https://host?access_token=private", "secret=private")) {
            assertEquals("<sensitive-record-redacted>", SignalTruthDiagnosticsRedactor.redactLine(raw))
        }
    }
    @Test fun redactPathsWithSpacesAndNetworkAddresses() {
        val line = SignalTruthDiagnosticsRedactor.redactLine("path=/storage/emulated/0/My Music/Private Album.flac")
        assertTrue(line.startsWith("path=<path:")); assertFalse(line.contains("Private Album"))
        val net = SignalTruthDiagnosticsRedactor.redactLine("addr=192.168.1.5 mac=01:23:45:67:89:ab ipv6=[2001:db8::1]:8080")
        assertFalse(net.contains("192.168")); assertFalse(net.contains("01:23")); assertFalse(net.contains("db8"))
    }
    @Test fun malformedLocalUriAndMultilineSecretDoNotLeak() {
        val line = SignalTruthDiagnosticsRedactor.redactLine("uri=file:///storage/Music/Private Album.flac")
        assertTrue(line.startsWith("uri=<uri:")); assertFalse(line.contains("Album"))
        val multiline = "{sessionToken:\nprivate-value}"
        assertEquals("<sensitive-record-redacted>", SignalTruthDiagnosticsRedactor.redactLine(multiline))
    }
    @Test fun preservesNonSensitiveMetricsAndBoundsUsbIdentity() {
        assertEquals("rate=44100 frames=1024", SignalTruthDiagnosticsRedactor.redactLine("rate=44100 frames=1024"))
        assertEquals("usb:1234:abcd", SignalTruthDiagnosticsRedactor.formatUsbVidPid(0x1234, 0xabcd))
        assertEquals("usb:unknown", SignalTruthDiagnosticsRedactor.formatUsbVidPid(65536, 1))
    }
}
