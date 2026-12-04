package org.michimusic.player.wave2

/** Candidate contract for a single-threaded decoder port. Not a decoder.
 * The caller must use a fresh instance for a new decoder, increment the
 * discontinuity generation on seek/reset, and confirm an actual native flush.
 * This contract models one compressed frame -> one decoded frame receipt.
 */
enum class Flac32DecoderRouteDecision {
    PLATFORM_DECODER_CANDIDATE,
    BUNDLED_LIBFLAC_CANDIDATE,
    UNSUPPORTED_NO_DECODER_FAIL_CLOSED,
}

class Wave2LibflacDiscontinuityFlushGuard {
    enum class Action { DECODE, FLUSH_REQUIRED, WAIT_FOR_FLUSH, REJECT_STALE_OR_INVALID }
    data class FlushTicket internal constructor(val generation: Long, val serial: Long, val inputTimeUs: Long)
    data class DecodeTicket internal constructor(val generation: Long, val serial: Long, val inputTimeUs: Long)
    data class Decision(val action: Action, val flush: FlushTicket? = null, val decode: DecodeTicket? = null)

    private var generation = -1L
    private var sequence = 0L
    private var expectedNextTimeUs: Long? = null
    private var durationUs = 0L
    private var pendingFlush: FlushTicket? = null
    private var pendingDecode: DecodeTicket? = null
    private var expectedInputAfterFlush: Long? = null
    private var failed = false

    private fun reject() = Decision(Action.REJECT_STALE_OR_INVALID)

    @Synchronized fun beforeDecode(inputTimeUs: Long, discontinuityGeneration: Long): Decision {
        if (failed || inputTimeUs == Long.MIN_VALUE || discontinuityGeneration < 0 ||
            discontinuityGeneration < generation || sequence == Long.MAX_VALUE) return reject()
        val changed = generation >= 0 && discontinuityGeneration != generation
        if (changed) {
            generation = discontinuityGeneration
            pendingDecode = null; pendingFlush = null; expectedInputAfterFlush = null
            return requestFlush(inputTimeUs)
        }
        generation = discontinuityGeneration
        pendingFlush?.let {
            return if (it.inputTimeUs == inputTimeUs) Decision(Action.WAIT_FOR_FLUSH) else reject()
        }
        if (pendingDecode != null) return reject() // never issue a duplicate decode authorization
        expectedInputAfterFlush?.let { if (it != inputTimeUs) return reject() }
        expectedInputAfterFlush = null
        val expected = expectedNextTimeUs
        if (expected != null) {
            val tolerance = (durationUs / 2L).coerceAtLeast(1L)
            // Saturating interval comparison; no subtraction/abs(Long.MIN_VALUE).
            val low = if (expected < Long.MIN_VALUE + tolerance) Long.MIN_VALUE else expected - tolerance
            val high = if (expected > Long.MAX_VALUE - tolerance) Long.MAX_VALUE else expected + tolerance
            if (inputTimeUs !in low..high) return requestFlush(inputTimeUs)
        }
        return Decision(Action.DECODE, decode = DecodeTicket(generation, ++sequence, inputTimeUs).also { pendingDecode = it })
    }

    private fun requestFlush(inputTimeUs: Long): Decision = Decision(Action.FLUSH_REQUIRED,
        flush = FlushTicket(generation, ++sequence, inputTimeUs).also { pendingFlush = it })

    /** Call only with the result of the actual decoder flush, not a UI flag. */
    @Synchronized fun completeFlush(ticket: FlushTicket, succeeded: Boolean): Boolean {
        if (pendingFlush !== ticket || failed) return false
        pendingFlush = null; pendingDecode = null
        if (!succeeded) { failed = true; return false }
        expectedNextTimeUs = null; durationUs = 0L
        expectedInputAfterFlush = ticket.inputTimeUs
        return true
    }

    @Synchronized fun recordDecodedFrame(ticket: DecodeTicket, frameDurationUs: Long): Boolean {
        if (failed || pendingDecode !== ticket || pendingFlush != null) return false
        pendingDecode = null
        if (frameDurationUs <= 0 || ticket.inputTimeUs > Long.MAX_VALUE - frameDurationUs) {
            failed = true; return false
        }
        expectedNextTimeUs = ticket.inputTimeUs + frameDurationUs
        durationUs = frameDurationUs
        return true
    }

    companion object {
        /** Both booleans require actual decoder capability for this exact input;
         * SDK version, library presence or extension alone are not proof.
         */
        fun selectFlac32Route(sdkInt: Int, bitsPerSample: Int,
            platformDecoderVerifiedForInput: Boolean, bundledDecoderVerifiedForInputAndFlush: Boolean
        ): Flac32DecoderRouteDecision = when {
            sdkInt < 31 || bitsPerSample !in 4..32 -> Flac32DecoderRouteDecision.UNSUPPORTED_NO_DECODER_FAIL_CLOSED
            platformDecoderVerifiedForInput && (bitsPerSample <= 24 || sdkInt >= 34) ->
                Flac32DecoderRouteDecision.PLATFORM_DECODER_CANDIDATE
            bundledDecoderVerifiedForInputAndFlush -> Flac32DecoderRouteDecision.BUNDLED_LIBFLAC_CANDIDATE
            else -> Flac32DecoderRouteDecision.UNSUPPORTED_NO_DECODER_FAIL_CLOSED
        }
    }
}
