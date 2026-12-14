package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * FMT03 (R27.32): the optional SRC adapter accepts four PCM families. PCM32 keeps
 * a Double history and one final integer rounding; Float32 stays on the direct
 * Float path. No synthetic float conversion is claimed for the preserved PCM32 bus.
 */
class Wave2Fmt03SrcAdapterFormatsTest {
    private fun samples(frames: Int, rate: Int = 44_100, amplitude: Double = 0.5): DoubleArray =
        DoubleArray(frames * 2) {
            amplitude * sin(2.0 * PI * 1_000.0 * (it / 2) / rate)
        }

    private fun pcm(encoding: Int, frames: Int): ByteBuffer {
        val values = samples(frames)
        val width = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> error("unsupported")
        }
        val buffer = ByteBuffer.allocateDirect(values.size * width).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) when (encoding) {
            C.ENCODING_PCM_16BIT -> buffer.putShort((v * 32_767).toInt().toShort())
            C.ENCODING_PCM_24BIT -> {
                val i = (v * 8_388_607).toInt()
                buffer.put((i and 0xff).toByte())
                buffer.put(((i shr 8) and 0xff).toByte())
                buffer.put(((i shr 16) and 0xff).toByte())
            }
            C.ENCODING_PCM_32BIT -> buffer.putInt((v * 2_147_483_647.0).toLong().toInt())
            C.ENCODING_PCM_FLOAT -> buffer.putFloat(v.toFloat())
        }
        buffer.flip()
        return buffer
    }

    private fun run(encoding: Int, preserve32: Boolean): AudioProcessor.AudioFormat {
        val processor = Wave2OptionalPcmSrcAudioProcessor(48_000, preserveInt32 = preserve32)
        val output = processor.configure(AudioProcessor.AudioFormat(44_100, 2, encoding))
        assertEquals(48_000, output.sampleRate)
        assertEquals(
            if (preserve32 && encoding == C.ENCODING_PCM_32BIT) C.ENCODING_PCM_32BIT
            else C.ENCODING_PCM_FLOAT, output.encoding)
        processor.flush()
        val input = pcm(encoding, 4_410)
        processor.queueInput(input)
        assertTrue("adapter consumed the complete buffer", !input.hasRemaining())
        val converted = processor.getOutput()
        assertTrue("lookahead plus visible output must be positive", converted.remaining() > 0)
        return output
    }

    @Test fun adapterInstallsForAllFourPcmFamilies() {
        run(C.ENCODING_PCM_16BIT, preserve32 = false)
        run(C.ENCODING_PCM_24BIT, preserve32 = false)
        run(C.ENCODING_PCM_32BIT, preserve32 = false)
        run(C.ENCODING_PCM_FLOAT, preserve32 = false)
        // The preserved PCM32 bus keeps the negotiated integer output.
        run(C.ENCODING_PCM_32BIT, preserve32 = true)
    }

    @Test fun identicalRatesDisableTheAdapter() {
        val processor = Wave2OptionalPcmSrcAudioProcessor(44_100)
        val output = processor.configure(
            AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, output)
    }

    @Test fun pcm32DoubleHistoryIsIndependentOfChunking() {
        val input = samples(44_100, amplitude = 0.75)
        val single = Wave2SincPcmResampler(44_100, 48_000, 2)
        val expected = DoubleArray(single.requiredOutputSamples(input.size, endOfStream = true))
        single.processDoubleInto(input, input.size, expected, endOfStream = true)

        val chunked = Wave2SincPcmResampler(44_100, 48_000, 2)
        val actual = ArrayList<Double>()
        var offset = 0
        while (offset < input.size) {
            val count = minOf(998, input.size - offset)
            val part = input.copyOfRange(offset, offset + count)
            val out = DoubleArray(chunked.requiredOutputSamples(count))
            val used = chunked.processDoubleInto(part, count, out)
            for (i in 0 until used) actual.add(out[i])
            offset += count
        }
        val tail = DoubleArray(chunked.requiredOutputSamples(0, endOfStream = true))
        val used = chunked.processDoubleInto(DoubleArray(0), 0, tail, endOfStream = true)
        for (i in 0 until used) actual.add(tail[i])

        assertEquals(expected.size, actual.size)
        var maxDiff = 0.0
        for (i in expected.indices) maxDiff = maxOf(maxDiff, abs(expected[i] - actual[i]))
        assertTrue("chunk boundaries must not alter Double history", maxDiff < 1e-12)
    }

    @Test fun floatAndDoubleKernelsAgreeWithinFloatPrecision() {
        val input = samples(8_000)
        val floats = FloatArray(input.size) { input[it].toFloat() }
        val floatKernel = Wave2SincPcmResampler(44_100, 48_000, 2)
        val floatOut = FloatArray(floatKernel.requiredOutputSamples(input.size, endOfStream = true))
        floatKernel.processInto(floats, floats.size, floatOut, endOfStream = true)
        val doubleKernel = Wave2SincPcmResampler(44_100, 48_000, 2)
        val doubleOut = DoubleArray(doubleKernel.requiredOutputSamples(input.size, endOfStream = true))
        doubleKernel.processDoubleInto(input, input.size, doubleOut, endOfStream = true)
        assertEquals(doubleOut.size, floatOut.size)
        var maxDiff = 0.0
        for (i in doubleOut.indices) maxDiff = maxOf(maxDiff, abs(doubleOut[i] - floatOut[i].toDouble()))
        assertTrue("Float32 and Double paths must agree", maxDiff < 1e-5)
    }

    @Test fun nonFiniteInputIsRejectedBeforeAnyOutput() {
        val kernel = Wave2SincPcmResampler(44_100, 48_000, 1)
        val bad = FloatArray(512) { if (it == 40) Float.NaN else 0.1f }
        val out = FloatArray(kernel.requiredOutputSamples(512))
        try {
            kernel.processInto(bad, bad.size, out)
            fail("NaN input must not enter the sinc history")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        val nanDouble = DoubleArray(512).also { it[7] = Double.POSITIVE_INFINITY }
        try {
            kernel.processDoubleInto(nanDouble, nanDouble.size, DoubleArray(kernel.requiredOutputSamples(512)))
            fail("infinite Double input must not enter the sinc history")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test fun pcm32PreservedOutputRoundsOnlyAtTheFinalIntegerWrite() {
        val processor = Wave2OptionalPcmSrcAudioProcessor(48_000, preserveInt32 = true)
        processor.configure(AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_32BIT))
        processor.flush()
        val buffer = ByteBuffer.allocateDirect(2_000 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(2_000) { buffer.putInt((1_500_000_000.0 * sin(2.0 * PI * 1_000.0 * it / 44_100.0)).toInt()) }
        buffer.flip()
        processor.queueInput(buffer)
        val output = processor.getOutput()
        assertTrue(output.remaining() % 4 == 0)
        assertEquals(0L, processor.lastOutputSaturatedSamples)
    }
}
