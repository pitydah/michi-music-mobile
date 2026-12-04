package org.michimusic.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** Actual production PCM tap: a repeat receipt must be caused by positive input, not a timer. */
class SignalTruthPcmTapHeartbeatTest {
    private var nanos = 1_000_000_000L
    private val format = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
    private fun activatedTap(): RtpPcmAudioTap {
        val tap = RtpPcmAudioTap(nanoClock = { nanos })
        tap.beginMediaEpoch(6L)
        tap.onConfigure(format)
        tap.onFlush()
        return tap
    }
    private fun input(tap: RtpPcmAudioTap) { tap.queueInput(ByteBuffer.wrap(ByteArray(128) { 12 })) }

    @Test fun firstPositivePcmBufferPublishesRealFormat() {
        val tap = activatedTap()
        assertEquals(null, tap.formatReceipts.value.format)
        input(tap)
        assertEquals(6L, tap.formatReceipts.value.mediaEpoch)
        assertEquals(48000, tap.formatReceipts.value.format?.sampleRate)
    }
    @Test fun aTimerWithoutInputCannotRenewPcm() {
        val tap = activatedTap()
        input(tap)
        val seq = tap.formatReceipts.value.sequence
        nanos += 18_000_000_000L
        assertEquals(seq, tap.formatReceipts.value.sequence)
    }
    @Test fun repeatedPositivePcmBelowTwoSecondsDoesNotChurnReceipts() {
        val tap = activatedTap()
        input(tap)
        val seq = tap.formatReceipts.value.sequence
        nanos += 1_900_000_000L
        input(tap)
        assertEquals(seq, tap.formatReceipts.value.sequence)
    }
    @Test fun repeatedPositivePcmAfterTwoSecondsRenewsObservation() {
        val tap = activatedTap()
        input(tap)
        val seq = tap.formatReceipts.value.sequence
        nanos += 2_100_000_000L
        input(tap)
        assertTrue(tap.formatReceipts.value.sequence > seq)
    }
    @Test fun aNewMediaEpochCannotBorrowPreviousPcmReceipt() {
        val tap = activatedTap()
        input(tap)
        tap.beginMediaEpoch(7L)
        assertEquals(7L, tap.formatReceipts.value.mediaEpoch)
        assertEquals(null, tap.formatReceipts.value.format)
    }
    @Test fun configureWithoutFlushCannotPublishNewAudioPcm() {
        val tap = RtpPcmAudioTap(nanoClock = { nanos })
        tap.beginMediaEpoch(6L)
        tap.onConfigure(format)
        input(tap)
        assertEquals(null, tap.formatReceipts.value.format)
    }
    @Test fun resetRevokesPcmUntilNewConfigureFlushAndInput() {
        val tap = activatedTap()
        input(tap)
        tap.onReset()
        assertEquals(null, tap.formatReceipts.value.format)
        tap.onConfigure(format)
        input(tap)
        assertEquals(null, tap.formatReceipts.value.format)
        tap.onFlush()
        input(tap)
        assertEquals(48000, tap.formatReceipts.value.format?.sampleRate)
    }
}
