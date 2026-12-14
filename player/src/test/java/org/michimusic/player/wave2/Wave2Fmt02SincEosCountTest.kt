package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * FMT02 (R27.31): the optional SRC is a polyphase Kaiser-windowed sinc with an
 * exact integer EOS accounting. The same kernel is consumed by the local bus in
 * PCM16 and PCM24; its output frame count is the rounded rational target and it
 * does not drift over a full second.
 */
class Wave2Fmt02SincEosCountTest {
    private fun rms(values: FloatArray, from: Int): Double {
        var sum = 0.0
        for (i in from until values.size) sum += values[i].toDouble() * values[i]
        return kotlin.math.sqrt(sum / (values.size - from))
    }

    private fun sine(rate: Int, hz: Double, frames: Int): FloatArray =
        FloatArray(frames) { sin(2.0 * PI * hz * it / rate).toFloat() }

    @Test fun kaiserSincPassesTheAudioBandAtUnityGain() {
        val frames = 96_000
        val resampler = Wave2SincPcmResampler(96_000, 48_000, 1)
        val out = resampler.process(sine(96_000, 1_000.0, frames), endOfStream = true)
        assertEquals(48_000, resampler.outputFrames)
        assertEquals(48_000, out.size)
        // A 1 kHz tone is inside the passband: full-scale sine RMS is 1/sqrt(2).
        assertEquals(0.7071, rms(out, 2_000), 0.01)
    }

    @Test fun kaiserSincRejectsTheStopbandAboveTheNewNyquist() {
        val frames = 96_000
        val resampler = Wave2SincPcmResampler(96_000, 48_000, 1)
        val out = resampler.process(sine(96_000, 30_000.0, frames), endOfStream = true)
        assertEquals(48_000, resampler.outputFrames)
        assertTrue("30 kHz must be attenuated below the 48 kHz Nyquist", rms(out, 2_000) < 0.02)
    }

    private fun run(encoding: Int, bytesPerSample: Int): Pair<Int, Int> {
        val processor = Wave2OptionalPcmSrcAudioProcessor(48_000)
        val outputFormat = processor.configure(
            AudioProcessor.AudioFormat(44_100, 2, encoding))
        assertEquals(48_000, outputFormat.sampleRate)
        processor.flush()
        var outputBytes = 0L
        fun drain() {
            val output = processor.getOutput()
            if (output.hasRemaining()) {
                outputBytes += output.remaining()
                output.position(output.limit())
            }
        }
        val totalFrames = 44_100
        val chunkFrames = 4_410
        var written = 0
        while (written < totalFrames) {
            val frames = minOf(chunkFrames, totalFrames - written)
            val buffer = ByteBuffer.allocateDirect(frames * 2 * bytesPerSample)
                .order(ByteOrder.LITTLE_ENDIAN)
            repeat(frames * 2) {
                val value = (12_000 * sin(2.0 * PI * 1_000.0 * (written + it / 2) / 44_100.0)).toInt()
                when (bytesPerSample) {
                    2 -> buffer.putShort(value.toShort())
                    3 -> {
                        buffer.put((value and 0xff).toByte())
                        buffer.put(((value shr 8) and 0xff).toByte())
                        buffer.put(((value shr 16) and 0xff).toByte())
                    }
                    else -> error("unsupported fixture width")
                }
            }
            buffer.flip()
            processor.queueInput(buffer)
            assertFalse("complete chunk was not consumed", buffer.hasRemaining())
            drain()
            written += frames
        }
        processor.queueEndOfStream()
        drain()
        assertTrue("SRC did not reach EOS", processor.isEnded)
        // Output is FLOAT (4 bytes); 2 channels.
        return (outputBytes / 4 / 2).toInt() to (outputBytes / 4 / 2).toInt()
    }

    @Test fun pcm16AdapterConsumesTheExactRoundedEosCount() {
        val (frames, _) = run(C.ENCODING_PCM_16BIT, 2)
        // (44100 * 48000 + 44100/2) / 44100 == 48000 exactly.
        assertEquals(48_000, frames)
    }

    @Test fun pcm24AdapterConsumesTheExactRoundedEosCount() {
        val (frames, _) = run(C.ENCODING_PCM_24BIT, 3)
        assertEquals(48_000, frames)
    }

    @Test fun requiredOutputIsNonNegativeAndMonotonicBeforeEos() {
        val resampler = Wave2SincPcmResampler(44_100, 48_000, 2)
        var previous = 0
        repeat(400) {
            val count = resampler.requiredOutputSamples(512)
            assertTrue(count >= previous)
            previous = count
        }
        // The pre-EOS value is a capacity bound for input not yet supplied;
        // a zero-input EOS only emits already committed output.
        val eos = resampler.requiredOutputSamples(0, endOfStream = true)
        assertTrue(eos >= 0)
        assertTrue(eos <= previous)
    }

    @Test fun eosUsesNearestFrameRoundingNotTruncation() {
        val resampler = Wave2SincPcmResampler(44_100, 48_000, 1)
        // 6 * 48000 / 44100 = 6.53 frames: the documented half-frame rounding
        // yields 7, plain truncation would yield 6.
        val out = resampler.process(FloatArray(6) { 0f }, endOfStream = true)
        assertEquals(7, out.size)
    }

    @Test fun eosAfterFinishedRejectsFurtherInput() {
        val resampler = Wave2SincPcmResampler(44_100, 48_000, 1)
        val out = resampler.process(FloatArray(1_000) { 0.25f }, endOfStream = true)
        assertEquals(1_088, out.size) // (1000*48000 + 22050)/44100
        try {
            resampler.requiredOutputSamples(64)
            fail("input after EOS must be rejected")
        } catch (_: IllegalStateException) {
            // Expected: one SRC epoch terminates exactly once.
        }
    }
}
