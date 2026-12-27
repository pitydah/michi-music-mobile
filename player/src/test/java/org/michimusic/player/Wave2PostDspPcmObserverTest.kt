package org.michimusic.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression suite for the real Media3 pass-through stage after Crossfeed. */
class Wave2PostDspPcmObserverTest {
    private fun observer(encoding: Int = C.ENCODING_PCM_16BIT, channels: Int = 2) =
        Wave2PostDspPcmObserver().apply {
            configure(AudioProcessor.AudioFormat(44_100, channels, encoding))
            flush()
            beginMediaEpoch(17L)
        }

    @Test fun unconfirmedRendererPeriodKeepsPcmButDoesNotPublish() {
        val stage = observer()
        var confirmed = false
        stage.attachRendererEvidenceFence { confirmed }
        val raw = byteArrayOf(0, 64, 0, 32)
        stage.queueInput(ByteBuffer.wrap(raw))
        val out = stage.getOutput()
        assertArrayEquals(raw, ByteArray(out.remaining()).also { out.get(it) })
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        confirmed = true
        stage.queueInput(ByteBuffer.wrap(raw))
        assertTrue(stage.currentStageReceipt().hasMeasuredWindow)
    }

    @Test fun pcm16BytesArePreservedAndFramesObserved() {
        val stage = observer()
        val raw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(16384).putShort((-16384).toShort()).putShort(0).putShort(32767)
            .array()
        stage.queueInput(ByteBuffer.wrap(raw))
        val out = stage.getOutput()
        val decoded = ByteArray(out.remaining()).also { out.get(it) }
        assertArrayEquals(raw, decoded)
        assertEquals(2L, stage.currentStageReceipt().processedFrames)
    }

    @Test fun flushRevokesMeasurementsBeforeNewPcm() {
        val stage = observer()
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 0, 0, 0)))
        assertTrue(stage.currentStageReceipt().hasMeasuredWindow)
        stage.flush()
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
    }

    @Test fun changingOccurrenceRevokesPriorReceipt() {
        val stage = observer()
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 0, 0, 0)))
        stage.beginMediaEpoch(18L)
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
    }

    @Test fun invalidFrameSizeDoesNotProduceEvidence() {
        val stage = observer()
        try {
            stage.queueInput(ByteBuffer.wrap(byteArrayOf(1, 2, 3)))
            throw AssertionError("Invalid PCM frame accepted")
        } catch (_: IllegalArgumentException) { }
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
    }

    @Test fun flushKeepsServiceOccurrenceButRevokesOldSamples() {
        val stage = observer(channels = 1)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 64)))
        assertEquals(17L, stage.currentStageReceipt().mediaEpoch)
        stage.flush()
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 32)))
        assertEquals(17L, stage.currentStageReceipt().mediaEpoch)
        assertEquals(1L, stage.currentStageReceipt().processedFrames)
    }

    @Test fun observerCanUseTheSameMonotonicClockAsTracker() {
        val stage = Wave2PostDspPcmObserver(elapsedClockMs = { 1234L }).apply {
            configure(AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(17L)
        }
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 64)))
        assertEquals(1234L, stage.currentStageReceipt().observedAtElapsedMs)
    }
    @Test fun receiptsCarryNewServiceEpochNotPreviousTrack() {
        val stage = observer(channels = 1)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 32)))
        stage.beginMediaEpoch(29L)
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 40)))
        assertEquals(29L, stage.currentStageReceipt().mediaEpoch)
    }

    @Test fun rendererBoundaryPassesOldPcmWithoutNewTrackEvidence() {
        val stage = observer(channels = 1)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 32)))
        stage.getOutput()
        stage.suppressRendererBoundaryEvidence()
        stage.beginMediaEpoch(18L)
        val old = byteArrayOf(0, 96)
        stage.queueInput(ByteBuffer.wrap(old))
        val out = stage.getOutput()
        assertArrayEquals(old, ByteArray(out.remaining()).also(out::get))
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.flush()
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 16)))
        assertEquals(18L, stage.currentStageReceipt().mediaEpoch)
        assertEquals(1L, stage.currentStageReceipt().processedFrames)
    }

    @Test fun invalidatingPlaybackDoesNotReemitPreviousPeak() {
        val stage = observer(channels = 1)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 100)))
        assertTrue(stage.currentStageReceipt().hasMeasuredWindow)
        stage.invalidateStageEvidence()
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 0)))
        assertTrue(stage.currentStageReceipt().peakSinceEpochDbfs <= -119f)
    }

    @Test fun floatOverrangeAndNanAreNotReportedAsVerifiedDacClipping() {
        val stage = observer(C.ENCODING_PCM_FLOAT, channels = 1)
        val bytes = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0.25f).putFloat(1.5f).putFloat(Float.NaN).array()
        stage.queueInput(ByteBuffer.wrap(bytes))
        val r = stage.currentStageReceipt()
        assertEquals(3L, r.processedFrames)
        // The post-DSP observer counts only invalid float values here. Overrange is
        // captured by the peak; it is not falsely labeled physical-DAC clipping.
        assertEquals(1L, r.clippedSamples)
        assertTrue(r.peakSinceEpochDbfs > 0f)
    }

    @Test fun epochRotationDuringEvidenceTimestampRejectsOldBuffer() {
        lateinit var stage: Wave2PostDspPcmObserver
        var changed = false
        stage = Wave2PostDspPcmObserver(elapsedClockMs = {
            if (!changed) {
                changed = true
                stage.beginMediaEpoch(18L)
            }
            1234L
        }).apply {
            configure(AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_FLOAT))
            flush()
            beginMediaEpoch(17L)
        }
        val overrange = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(1.5f).array()
        stage.queueInput(ByteBuffer.wrap(overrange))
        val out = stage.getOutput()
        assertArrayEquals(overrange, ByteArray(out.remaining()).also(out::get))
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(ByteArray(4)))
        val next = stage.currentStageReceipt()
        assertEquals(18L, next.mediaEpoch)
        assertEquals(1L, next.processedFrames)
        assertTrue(next.peakSinceEpochDbfs <= -119f)
    }

    @Test fun carrySuppressesMixedPrefixWithoutChangingBytes() {
        val stage = observer(channels = 1)
        stage.suppressRendererBoundaryEvidence()
        stage.prepareRendererCarryAfterFlush(3)
        stage.flush()
        stage.beginMediaEpoch(18L)
        for (i in 0..2) {
            val pcm = byteArrayOf(1, 10, 2, 20)
            stage.queueInput(ByteBuffer.wrap(pcm))
            val out = stage.getOutput()
            assertArrayEquals(pcm, ByteArray(out.remaining()).also(out::get))
            val receipt = stage.currentStageReceipt()
            when (i) {
                0 -> assertFalse(receipt.hasMeasuredWindow) // carry 3 -> 1 (whole 2-frame buffer skipped)
                1 -> {
                    // R4.1 prefix-only trim: carry 1 -> 0, remaining 1 valid frame MUST be measured.
                    assertTrue(receipt.hasMeasuredWindow)
                    assertEquals(1L, receipt.processedFrames)
                }
                else -> assertEquals(3L, receipt.processedFrames) // 1 + 2 = 3 valid frames
            }
        }
    }
    @Test fun destructiveFlushDoesNotKeepCarrySuppression() {
        val stage = observer(channels = 1)
        stage.prepareRendererCarryAfterFlush(100)
        stage.discardRendererCarry(); stage.flush(); stage.beginMediaEpoch(18)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 1)))
        assertEquals(1L, stage.currentStageReceipt().processedFrames)
    }
    @Test fun repeatedServiceEpochStillRevokesInFlightSample() {
        lateinit var stage: Wave2PostDspPcmObserver
        var changed = false
        stage = Wave2PostDspPcmObserver(elapsedClockMs = {
            if (!changed) {
                changed = true
                stage.beginMediaEpoch(17L) // repeat-one / callback reuse
            }
            5678L
        }).apply {
            configure(AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(17L)
        }
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 64)))
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(byteArrayOf(0, 0)))
        assertEquals(17L, stage.currentStageReceipt().mediaEpoch)
        assertTrue(stage.currentStageReceipt().peakSinceEpochDbfs <= -119f)
    }
}
