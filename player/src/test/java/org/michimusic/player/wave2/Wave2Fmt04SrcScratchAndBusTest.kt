package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * FMT04 (R27.31): caller-owned scratch and coefficient reuse with a bounded
 * expansion budget; the adapter is installed inside the local DSP bus only for a
 * negotiated target rate and publishes its SRC receipt there.
 */
@OptIn(UnstableApi::class)
class Wave2Fmt04SrcScratchAndBusTest {
    private class Probe : BaseAudioProcessor() {
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) = inputAudioFormat
        override fun queueInput(inputBuffer: ByteBuffer) {
            val output = replaceOutputBuffer(inputBuffer.remaining())
            if (output !== inputBuffer) output.put(inputBuffer)
            output.flip()
        }
    }

    private fun pcm16(frames: Int): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(frames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames * 2) {
            val value = (12_000 * sin(2.0 * PI * 1_000.0 * (it / 2) / 44_100.0)).toInt()
            buffer.putShort(value.toShort())
        }
        buffer.flip()
        return buffer
    }

    private fun drain(processor: BaseAudioProcessor): Long {
        val output = processor.getOutput()
        val bytes = output.remaining().toLong()
        output.position(output.limit())
        return bytes
    }

    @Test fun callerOwnedScratchIsReusedAcrossChunks() {
        val kernel = Wave2SincPcmResampler(44_100, 48_000, 2)
        val input = FloatArray(2_048)
        val output = FloatArray(8_192)
        repeat(200) { chunk ->
            for (i in input.indices) input[i] = 0.25f * sin((chunk + i) * 0.01).toFloat()
            val expected = kernel.requiredOutputSamples(input.size)
            assertTrue("bounded caller scratch", expected <= output.size)
            assertEquals(expected, kernel.processInto(input, input.size, output))
        }
    }

    @Test fun outputExpansionIsBoundedByTheScratchBudget() {
        val processor = Wave2OptionalPcmSrcAudioProcessor(192_000)
        processor.configure(AudioProcessor.AudioFormat(8_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        // 1,000,000 frames from 8 kHz to 192 kHz would require ~24 M samples,
        // beyond the documented 4 Mi-sample scratch budget.
        val oversized = ByteBuffer.allocateDirect(1_000_000 * 2 * 2)
        oversized.position(0)
        oversized.limit(oversized.capacity())
        try {
            processor.queueInput(oversized)
            fail("24x expansion must be rejected before allocation")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("budget"))
        }
    }

    @Test fun localBusInstallsSrcForANegotiatedTargetOnly() {
        var authority = Wave2LocalFloatDspAudioProcessor.Authority(
            1, "session", 1, 1, 1, 1, 1, false, 48_000)
        val bus = Wave2LocalFloatDspAudioProcessor(
            Probe(), Probe(), { authority }, { true }, {}, 11L, { 0L })
        val format = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
        assertEquals(48_000, bus.configure(format).sampleRate)
        bus.flush()
        bus.setObservationActive(true)
        var outputBytes = 0L
        var written = 0
        while (written < 44_100) {
            val frames = minOf(4_410, 44_100 - written)
            val input = pcm16(frames)
            bus.queueInput(input)
            assertTrue(!input.hasRemaining())
            outputBytes += drain(bus)
            written += frames
        }
        bus.queueEndOfStream()
        outputBytes += drain(bus)
        assertTrue("local bus reached EOS", bus.isEnded)
        val receipt = bus.currentSrcReceipt()
        assertNotNull("negotiated SRC must publish its receipt", receipt)
        assertEquals(44_100, receipt!!.inputRateHz)
        assertEquals(48_000, receipt.outputRateHz)
        assertEquals(48_000L, receipt.outputFrames)
        assertEquals(C.ENCODING_PCM_16BIT, receipt.pcmEncoding)
        assertTrue(outputBytes > 0L)

        // An unnegotiated target is not installed: the bus keeps the source rate.
        authority = authority.copy(srcTargetHz = 12_345)
        val other = Wave2LocalFloatDspAudioProcessor(
            Probe(), Probe(), { authority }, { true }, {}, 12L, { 0L })
        assertEquals(44_100, other.configure(format).sampleRate)
        other.flush()
        other.setObservationActive(true)
        val unchanged = pcm16(1_000)
        other.queueInput(unchanged)
        drain(other)
        assertNull("no SRC receipt for a rejected target", other.currentSrcReceipt())
    }

    @Test fun localBusRequiresTheSameAuthorityForSrcReceipt() {
        var authority = Wave2LocalFloatDspAudioProcessor.Authority(
            1, "session", 1, 1, 1, 1, 1, false, 48_000)
        val bus = Wave2LocalFloatDspAudioProcessor(
            Probe(), Probe(), { authority }, { true }, {}, 13L, { 0L })
        bus.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        bus.flush()
        bus.setObservationActive(true)
        bus.queueInput(pcm16(2_000))
        drain(bus)
        authority = authority.copy(routeGeneration = 2)
        assertNull("a different route generation cannot consume the old SRC receipt",
            bus.currentSrcReceipt())
    }
}
