package org.michimusic.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

/** Real production tap + tracker; service-style handoff in JVM with Media3 stand-ins.
 * Not a replacement for an Android/Media3 lifecycle integration test. */
class SignalTruthPcmBridgeRegressionTest {
    private val fmt48 = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
    private val data = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))

    private fun offer(tap: RtpPcmAudioTap) {
        tap.queueInput(data.duplicate())
    }

    private fun deliver(tap: RtpPcmAudioTap, tracker: SignalTruthTracker) {
        val receipt = tap.formatReceipts.value
        tracker.onPcmFormatDecoded(receipt.format, receipt.mediaEpoch, receipt.sequence)
    }

    @Test fun configuredFormatCannotClaimPcmBeforeFlushAndSamples() {
        val tap = RtpPcmAudioTap()
        val tracker = SignalTruthTracker()
        tracker.onMediaItemTransitionPending("A", 40L)
        tap.beginMediaEpoch(40L)
        tap.configure(fmt48)
        deliver(tap, tracker)
        assertNull(tracker.observation.value.decodedFormat)
        offer(tap) // no flush: configured, not a post-flush PCM receipt
        deliver(tap, tracker)
        assertNull(tracker.observation.value.decodedFormat)
        tap.flush()
        deliver(tap, tracker)
        assertNull(tracker.observation.value.decodedFormat)
        offer(tap)
        deliver(tap, tracker)
        assertNotNull(tracker.observation.value.decodedFormat)
        assertEquals(40L, tracker.observation.value.mediaEpoch)
    }

    @Test fun sameFormatGaplessABCannotAdoptASamplesOrOldReceipt() {
        val tap = RtpPcmAudioTap()
        val tracker = SignalTruthTracker()
        tap.beginMediaEpoch(41L)
        tracker.onMediaItemTransitionPending("same-id", 41L)
        tap.configure(fmt48)
        tap.flush()
        offer(tap)
        val a = tap.formatReceipts.value
        assertNotNull(a.format)
        deliver(tap, tracker)
        assertNotNull(tracker.observation.value.decodedFormat)

        // New media epoch reuses the same source ID and PCM configuration.
        tap.beginMediaEpoch(42L)
        tracker.onMediaItemTransitionPending("same-id", 42L)
        assertNull(tap.formatReceipts.value.format)
        assertNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(a.format, a.mediaEpoch, a.sequence)
        assertNull(tracker.observation.value.decodedFormat)
        offer(tap) // old format configured; new epoch not flushed yet
        assertNull(tap.formatReceipts.value.format)
        tap.flush()
        offer(tap)
        deliver(tap, tracker)
        assertEquals(42L, tracker.observation.value.mediaEpoch)
        assertNotNull(tracker.observation.value.decodedFormat)
    }

    @Test fun gaplessABARequiresFreshPcmForEveryEpoch() {
        val tap = RtpPcmAudioTap()
        val tracker = SignalTruthTracker()
        tap.configure(fmt48)
        val seen = mutableListOf<Long>()
        for ((id, epoch) in listOf("A" to 51L, "B" to 52L, "A" to 53L)) {
            tracker.onMediaItemTransitionPending(id, epoch)
            tap.beginMediaEpoch(epoch)
            deliver(tap, tracker)
            assertNull(tracker.observation.value.decodedFormat)
            tap.flush()
            offer(tap)
            deliver(tap, tracker)
            assertNotNull(tracker.observation.value.decodedFormat)
            seen += tap.formatReceipts.value.mediaEpoch
        }
        assertEquals(listOf(51L, 52L, 53L), seen)
    }

    @Test fun delayedNullReceiptFromPreviousTrackCannotErasePcm() {
        val tap = RtpPcmAudioTap()
        val tracker = SignalTruthTracker()
        tap.configure(fmt48)
        tap.beginMediaEpoch(60L)
        tracker.onMediaItemTransitionPending("A", 60L)
        val staleNull = tap.formatReceipts.value
        tap.flush()
        offer(tap)
        deliver(tap, tracker)
        assertNotNull(tracker.observation.value.decodedFormat)
        tracker.onPcmFormatDecoded(staleNull.format, staleNull.mediaEpoch, staleNull.sequence)
        assertNotNull(tracker.observation.value.decodedFormat)
        tap.beginMediaEpoch(61L)
        tracker.onMediaItemTransitionPending("B", 61L)
        tap.flush()
        offer(tap)
        deliver(tap, tracker)
        tracker.onPcmFormatDecoded(staleNull.format, staleNull.mediaEpoch, staleNull.sequence)
        assertNotNull(tracker.observation.value.decodedFormat)
    }

    @Test fun retainedTrackerAcceptsNewTapAfterServiceRestart() {
        val tracker = SignalTruthTracker()
        val first = RtpPcmAudioTap()
        first.beginMediaEpoch(70L)
        tracker.onMediaItemTransitionPending("old", 70L)
        first.configure(fmt48)
        first.flush()
        offer(first)
        repeat(15) { first.beginMediaEpoch(71L + it) }
        tracker.onMediaItemTransitionPending("old", 85L)
        first.flush()
        offer(first)
        deliver(first, tracker)
        assertNotNull(tracker.observation.value.decodedFormat)

        // The service retains PlayerDependencies.signalTruthTracker across onDestroy/onCreate.
        // A newly constructed RtpPcmAudioTap starts its own sequence at 1.
        tracker.clearPlayback(resetInstrumentation = true)
        val fresh = RtpPcmAudioTap()
        fresh.beginMediaEpoch(1L)
        tracker.onMediaItemTransitionPending("new", 1L)
        fresh.configure(fmt48)
        fresh.flush()
        offer(fresh)
        deliver(fresh, tracker)
        assertNotNull(tracker.observation.value.decodedFormat)
        assertEquals(1L, tracker.observation.value.mediaEpoch)
    }
}
