package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.Util
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * FMT10: the single trim owner installed in the precision AudioSink removes codec
 * priming/padding exactly once per occurrence and re-arms for a real, identical
 * source transition. A parameter/timestamp drain is not a track boundary.
 */
class Wave2Fmt10GaplessTrimmerTest {
    private val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
    private val frameBytes = 4

    private fun pcm(frames: Int): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(frames * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { buffer.putShort((1000 + it).toShort()); buffer.putShort((-1000 - it).toShort()) }
        buffer.flip()
        return buffer
    }

    private fun drain(processor: BaseAudioProcessor): Int {
        val output = processor.getOutput()
        val bytes = output.remaining()
        output.position(output.limit())
        return bytes
    }

    private fun configured(trimmer: Wave2NativeGaplessTrimmer, delay: Int, padding: Int) {
        trimmer.setTrimFrameCount(delay, padding)
        trimmer.configure(format)
        trimmer.flush()
    }

    @Test fun terminalTrimRemovesExactlyPrimingAndPaddingOnce() {
        val trimmer = Wave2NativeGaplessTrimmer()
        configured(trimmer, delay = 3, padding = 5)
        trimmer.queueInput(pcm(100))
        val emitted = drain(trimmer)
        assertEquals(92 * frameBytes, emitted)
        trimmer.markFinalTrackEnd()
        trimmer.queueEndOfStream()
        assertEquals(0, drain(trimmer))
        assertTrue(trimmer.isEnded())
        assertEquals(8L, trimmer.trimmedFrameCount)
    }

    @Test fun identicalSourceBoundaryRearmsTheSingleTrimOwner() {
        val trimmer = Wave2NativeGaplessTrimmer()
        configured(trimmer, delay = 3, padding = 5)
        trimmer.queueInput(pcm(100))
        assertEquals(92 * frameBytes, drain(trimmer))
        trimmer.markFinalTrackEnd()
        trimmer.queueEndOfStream()
        assertEquals(0, drain(trimmer))
        assertTrue(trimmer.isEnded())

        // The renderer proves an adjacent occurrence with the same trim geometry.
        trimmer.setTrimFrameCount(3, 5)
        trimmer.configure(format)
        trimmer.markSourceBoundary(true)
        trimmer.flush()
        trimmer.queueInput(pcm(100))
        assertEquals("the second occurrence is trimmed exactly once", 92 * frameBytes, drain(trimmer))
        trimmer.markFinalTrackEnd()
        trimmer.queueEndOfStream()
        assertEquals(0, drain(trimmer))
        assertEquals(16L, trimmer.trimmedFrameCount)
    }

    @Test fun parameterDrainRetainsTheRollingPaddingWindow() {
        val trimmer = Wave2NativeGaplessTrimmer()
        configured(trimmer, delay = 0, padding = 5)
        trimmer.queueInput(pcm(100))
        assertEquals(95 * frameBytes, drain(trimmer))
        trimmer.markParameterDrain()
        assertEquals(5, trimmer.getRetainedParameterFrames())
        // A timing-only drain must not emit or trim the still-valid tail; the
        // sink carries it into the next occurrence instead.
        trimmer.queueEndOfStream()
        assertEquals(0, drain(trimmer))
        assertTrue(trimmer.isEnded())
        assertEquals(0L, trimmer.trimmedFrameCount)
    }

    @Test fun confirmedSeekAppliesDelayOnlyAtStart() {
        val trimmer = Wave2NativeGaplessTrimmer()
        configured(trimmer, delay = 3, padding = 5)
        assertTrue(trimmer.applyConfirmedSeekPosition(true, 3, 5))
        trimmer.queueInput(pcm(100))
        assertEquals(92 * frameBytes, drain(trimmer))
        assertFalse("a second seek cannot consume trim twice",
            trimmer.applyConfirmedSeekPosition(true, 3, 5))
    }

    @Test fun invalidPcmOrTrimIsRejectedBeforeAnyOutput() {
        val trimmer = Wave2NativeGaplessTrimmer()
        configured(trimmer, delay = 3, padding = 5)
        val partial = ByteBuffer.allocateDirect(3).order(ByteOrder.LITTLE_ENDIAN)
        try {
            trimmer.queueInput(partial)
            fail("a partial PCM frame must not enter the trim history")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        val tooLarge = Wave2NativeGaplessTrimmer()
        tooLarge.setTrimFrameCount(65_537, 0)
        try {
            tooLarge.configure(format)
            fail("trim beyond the bounded native budget must be rejected")
        } catch (_: AudioProcessor.UnhandledAudioFormatException) {
            // Expected.
        }
    }

    @Test fun durationSubtractsTheSingleTrimOnce() {
        val trimmer = Wave2NativeGaplessTrimmer()
        configured(trimmer, delay = 3, padding = 5)
        val trimUs = Util.sampleCountToDurationUs(8, 48_000)
        assertEquals(1_000_000L - trimUs, trimmer.getDurationAfterProcessorApplied(1_000_000L))
        trimmer.markFinalTrackEnd()
        trimmer.queueEndOfStream()
        // No second subtraction after EOS.
        assertEquals(1_000_000L - trimUs, trimmer.getDurationAfterProcessorApplied(1_000_000L))
    }
}
