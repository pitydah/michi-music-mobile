package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class Wave2LibflacDiscontinuityFlushGuardTest {
    private val decode = Wave2LibflacDiscontinuityFlushGuard.Action.DECODE
    private val flush = Wave2LibflacDiscontinuityFlushGuard.Action.FLUSH_REQUIRED
    private val reject = Wave2LibflacDiscontinuityFlushGuard.Action.REJECT_STALE_OR_INVALID
    @Test fun contiguousFramesAndTolerance() {
        val g = Wave2LibflacDiscontinuityFlushGuard()
        val d = g.beforeDecode(1000, 0)
        assertEquals(decode, d.action); assertTrue(g.recordDecodedFrame(d.decode!!, 1000))
        val next = g.beforeDecode(2250, 0)
        assertEquals(decode, next.action); assertTrue(g.recordDecodedFrame(next.decode!!, 1000))
    }
    @Test fun oneFlushTicketAndRealCompletion() {
        val g = Wave2LibflacDiscontinuityFlushGuard()
        assertTrue(g.recordDecodedFrame(g.beforeDecode(0, 0).decode!!, 1000))
        val f = g.beforeDecode(100000, 0)
        assertEquals(flush, f.action); assertEquals(Wave2LibflacDiscontinuityFlushGuard.Action.WAIT_FOR_FLUSH, g.beforeDecode(100000, 0).action)
        assertEquals(reject, g.beforeDecode(200000, 0).action)
        val ticket = f.flush!!
        assertTrue(g.completeFlush(ticket, true)); assertFalse(g.completeFlush(ticket, true))
        assertEquals(reject, g.beforeDecode(100001, 0).action)
        assertEquals(decode, g.beforeDecode(100000, 0).action)
        assertEquals(reject, g.beforeDecode(100000, 0).action)
    }
    @Test fun oldGenerationAndLateCompletionRejected() {
        val g = Wave2LibflacDiscontinuityFlushGuard()
        val old = g.beforeDecode(0, 0).decode!!
        val f1 = g.beforeDecode(0, 1).flush!!
        val f2 = g.beforeDecode(0, 2).flush!!
        assertFalse(g.recordDecodedFrame(old, 1000)); assertFalse(g.completeFlush(f1, true))
        assertEquals(reject, g.beforeDecode(0, 1).action)
        assertTrue(g.completeFlush(f2, true)); assertEquals(decode, g.beforeDecode(0, 2).action)
    }
    @Test fun failedFlushPoisonsInstance() {
        val g = Wave2LibflacDiscontinuityFlushGuard()
        g.beforeDecode(0, 0)
        val f = g.beforeDecode(0, 1).flush!!
        assertFalse(g.completeFlush(f, false)); assertEquals(reject, g.beforeDecode(0, 2).action)
    }
    @Test fun invalidDurationAndOverflowFailClosed() {
        val g = Wave2LibflacDiscontinuityFlushGuard()
        assertFalse(g.recordDecodedFrame(g.beforeDecode(Long.MAX_VALUE - 2, 0).decode!!, 3))
        assertEquals(reject, g.beforeDecode(0, 0).action)
        val h = Wave2LibflacDiscontinuityFlushGuard()
        assertFalse(h.recordDecodedFrame(h.beforeDecode(0, 0).decode!!, 0))
    }
    @Test fun largeSignedTimestampDifferenceDoesNotWrap() {
        val g = Wave2LibflacDiscontinuityFlushGuard()
        assertTrue(g.recordDecodedFrame(g.beforeDecode(Long.MIN_VALUE + 1, 0).decode!!, 10))
        assertEquals(flush, g.beforeDecode(Long.MAX_VALUE, 0).action)
        assertEquals(reject, Wave2LibflacDiscontinuityFlushGuard().beforeDecode(Long.MIN_VALUE, 0).action)
    }
    @Test fun decoderRoutesRequireEvidenceNotSdkOrInvalidDepth() {
        fun route(sdk: Int, bits: Int, platform: Boolean, bundled: Boolean) =
            Wave2LibflacDiscontinuityFlushGuard.selectFlac32Route(sdk, bits, platform, bundled)
        val unsupported = Flac32DecoderRouteDecision.UNSUPPORTED_NO_DECODER_FAIL_CLOSED
        for (bits in listOf(-1, 0, 3, 33, 64)) assertEquals(unsupported, route(36, bits, true, true))
        assertEquals(unsupported, route(34, 32, false, false))
        assertEquals(unsupported, route(33, 32, true, false))
        assertEquals(Flac32DecoderRouteDecision.BUNDLED_LIBFLAC_CANDIDATE, route(33, 32, false, true))
        assertEquals(Flac32DecoderRouteDecision.PLATFORM_DECODER_CANDIDATE, route(34, 32, true, false))
        assertEquals(Flac32DecoderRouteDecision.PLATFORM_DECODER_CANDIDATE, route(31, 24, true, false))
    }
}
