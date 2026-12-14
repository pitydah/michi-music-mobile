package org.michimusic.player.wave2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * FMT05: the gapless album stitcher owns one explicit trim contract per
 * occurrence. Priming and trailing padding are removed exactly once, the SRC
 * epoch never flushes at a track boundary, and already-trimmed Media3 PCM is
 * rejected instead of being trimmed a second time.
 */
class Wave2Fmt05GaplessStitcherTest {
    private fun track(
        id: String,
        rate: Int = 44_100,
        channels: Int = 2,
        delay: Int = 0,
        padding: Int = 0,
        untrimmed: Boolean = true,
    ) = Wave2GaplessPcmStitcher.Track(id, rate, channels, delay, padding, untrimmed)

    /** Deterministic, exactly representable interleaved PCM. */
    private fun pcm(frames: Int, channels: Int = 2, phase: Int = 0, scale: Float = 1f / 512f): FloatArray =
        FloatArray(frames * channels) { index ->
            val frame = phase + index / channels
            (((frame % 251) - 125) * scale) * if (index % channels == 0) 1f else -1f
        }

    private fun trimmed(input: FloatArray, delay: Int, padding: Int, channels: Int = 2): FloatArray =
        input.copyOfRange(delay * channels, input.size - padding * channels)

    private fun pushFrames(stitcher: Wave2GaplessPcmStitcher, input: FloatArray, chunks: IntArray): FloatArray {
        val out = ArrayList<Float>()
        var frame = 0
        var chunk = 0
        while (frame * 2 < input.size) {
            val frames = minOf(chunks[chunk % chunks.size], input.size / 2 - frame)
            stitcher.push(input.copyOfRange(frame * 2, (frame + frames) * 2)).forEach { out.add(it) }
            frame += frames
            chunk++
        }
        return out.toFloatArray()
    }

    @Test
    fun primingAndPaddingAreRemovedExactlyOncePerOccurrence() {
        val first = pcm(503)
        val second = pcm(715, phase = 503)
        val expected = trimmed(first, 11, 17) + trimmed(second, 7, 23)
        val stitcher = Wave2GaplessPcmStitcher(44_100, 2)
        stitcher.beginTrack(track("occ-a", delay = 11, padding = 17))
        val output = ArrayList<Float>()
        pushFrames(stitcher, first, intArrayOf(3, 17, 101)).forEach { output.add(it) }
        assertTrue(stitcher.endTrack())
        stitcher.beginTrack(track("occ-b", delay = 7, padding = 23))
        pushFrames(stitcher, second, intArrayOf(5, 211)).forEach { output.add(it) }
        assertTrue(stitcher.endTrack())
        assertArrayEquals(expected, output.toFloatArray(), 0f)
        assertArrayEquals(FloatArray(0), stitcher.finishStream(), 0f)
        assertEquals(expected.size / 2L, stitcher.keptInputFrames)
        assertEquals(2L, stitcher.tracksCompleted)
        assertTrue(stitcher.isClosed)
        assertFalse(stitcher.isFaulted)
    }

    @Test
    fun theSrcEpochRunsContinuouslyAcrossTheTrackBoundary() {
        val first = pcm(503)
        val second = pcm(715, phase = 503)
        val expected = trimmed(first, 11, 17) + trimmed(second, 7, 23)
        val stitcher = Wave2GaplessPcmStitcher(44_100, 2, targetRateHz = 48_000)
        stitcher.beginTrack(track("a", delay = 11, padding = 17))
        val output = ArrayList<Float>()
        pushFrames(stitcher, first, intArrayOf(64, 7)).forEach { output.add(it) }
        assertTrue(stitcher.endTrack())
        stitcher.beginTrack(track("b", delay = 7, padding = 23))
        pushFrames(stitcher, second, intArrayOf(1, 200, 33)).forEach { output.add(it) }
        assertTrue(stitcher.endTrack())
        stitcher.finishStream().forEach { output.add(it) }
        val oneShot = Wave2SincPcmResampler(44_100, 48_000, 2).process(expected, endOfStream = true)
        assertArrayEquals(oneShot, output.toFloatArray(), 0f)
        assertEquals(expected.size / 2L, stitcher.keptInputFrames)
    }

    @Test
    fun alreadyTrimmedPcmAndFormatChangesAreRejectedAtTheBoundary() {
        val stitcher = Wave2GaplessPcmStitcher(48_000, 1)
        assertFails { stitcher.beginTrack(track("trimmed", 48_000, 1, untrimmed = false)) }
        assertFails { stitcher.beginTrack(track("rate", 44_100, 1)) }
        assertFails { stitcher.beginTrack(track("channels", 48_000, 2)) }
        assertFails { stitcher.beginTrack(track("  ", 48_000, 1)) }
        assertFails { stitcher.beginTrack(track("delay", 48_000, 1, delay = -1)) }
        assertFails { stitcher.beginTrack(track("padding", 48_000, 1, padding = 8_193)) }
        // Every rejection above left the epoch available for the valid boundary.
        stitcher.beginTrack(track("valid", 48_000, 1))
        assertArrayEquals(floatArrayOf(1f), stitcher.push(floatArrayOf(1f)), 0f)
        assertTrue(stitcher.endTrack())
    }

    @Test
    fun aTruncatedOccurrenceCannotCommitGaplessEvidence() {
        val stitcher = Wave2GaplessPcmStitcher(48_000, 1)
        stitcher.beginTrack(track("short", 48_000, 1, delay = 4, padding = 4))
        stitcher.push(floatArrayOf(1f, 2f, 3f))
        assertFalse(stitcher.endTrack())
        assertTrue(stitcher.isFaulted)
        assertFails { stitcher.finishStream() }
        assertFails { stitcher.beginTrack(track("retry", 48_000, 1)) }
        assertFalse(stitcher.endTrack())
    }

    @Test
    fun aTrackWithNoSurvivingFrameFaultsTheEpoch() {
        val stitcher = Wave2GaplessPcmStitcher(48_000, 1)
        stitcher.beginTrack(track("priming-only", 48_000, 1, delay = 2, padding = 2))
        stitcher.push(floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f))
        assertFalse(stitcher.endTrack())
        assertTrue(stitcher.isFaulted)
        assertEquals(0L, stitcher.keptInputFrames)
    }

    @Test
    fun aDistinctOccurrenceIsRequiredAndNonAdjacentDuplicatesAreRejected() {
        val stitcher = Wave2GaplessPcmStitcher(48_000, 1)
        for (occurrence in listOf("alpha", "beta", "gamma")) {
            stitcher.beginTrack(track(occurrence, 48_000, 1))
            stitcher.push(floatArrayOf(0.1f, 0.2f))
            assertTrue(stitcher.endTrack())
        }
        assertFails { stitcher.beginTrack(track("alpha", 48_000, 1)) }
        stitcher.beginTrack(track("delta", 48_000, 1))
        stitcher.push(floatArrayOf(0.4f))
        assertTrue(stitcher.endTrack())
        assertEquals(4L, stitcher.tracksCompleted)
    }

    @Test
    fun theRollingPaddingWindowSpansChunksWithoutLeakingFrames() {
        val stitcher = Wave2GaplessPcmStitcher(48_000, 1)
        stitcher.beginTrack(track("tail", 48_000, 1, padding = 4))
        assertArrayEquals(FloatArray(0), stitcher.push(floatArrayOf(1f, 2f, 3f)), 0f)
        assertArrayEquals(floatArrayOf(1f, 2f), stitcher.push(floatArrayOf(4f, 5f, 6f)), 0f)
        assertArrayEquals(floatArrayOf(3f, 4f), stitcher.push(floatArrayOf(7f, 8f)), 0f)
        assertTrue(stitcher.endTrack())
        assertEquals(4L, stitcher.keptInputFrames)
        assertArrayEquals(FloatArray(0), stitcher.finishStream(), 0f)
    }

    @Test
    fun invalidInterleavedPcmIsRejectedAtomicallyAndEosIsTerminal() {
        val stitcher = Wave2GaplessPcmStitcher(44_100, 2)
        stitcher.beginTrack(track("partial"))
        assertFails { stitcher.push(floatArrayOf(1f)) }
        assertFails { stitcher.push(floatArrayOf(1f, 2f, Float.NaN, 4f)) }
        assertArrayEquals(floatArrayOf(1f, 2f), stitcher.push(floatArrayOf(1f, 2f)), 0f)
        assertTrue(stitcher.endTrack())
        stitcher.finishStream()
        assertFails { stitcher.push(floatArrayOf(1f, 2f)) }
        assertFails { stitcher.beginTrack(track("late")) }
        assertTrue(stitcher.isClosed)
    }

    @Test
    fun abortIsTerminalAndDiscardsTheRetainedWindow() {
        val stitcher = Wave2GaplessPcmStitcher(48_000, 1)
        stitcher.beginTrack(track("aborted", 48_000, 1, padding = 3))
        stitcher.push(floatArrayOf(1f, 2f))
        stitcher.abort()
        assertTrue(stitcher.isFaulted)
        assertTrue(stitcher.isClosed)
        assertFails { stitcher.push(floatArrayOf(3f)) }
        assertFails { stitcher.finishStream() }
        assertFalse(stitcher.endTrack())
    }

    private inline fun assertFails(block: () -> Unit) {
        try {
            block()
            fail("expected a contract rejection")
        } catch (_: IllegalArgumentException) {
        } catch (_: IllegalStateException) {
        }
    }
}
