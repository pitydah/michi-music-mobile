package org.michimusic.player.wave2

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * FMT09 (R27.31): the local bus SRC is negotiated through the real Media3
 * AudioSink. A negotiated 44.1 kHz input is opened at 48 kHz only while the
 * explicit local authority selects it; the sink publishes a causal SRC receipt
 * and the receipt disappears when that authority changes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@OptIn(UnstableApi::class)
class Wave2Fmt09SrcAudioSinkTest {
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
            buffer.putShort((10_000 * sin(2.0 * PI * 1_000.0 * (it / 2) / 44_100.0)).toInt().toShort())
        }
        buffer.flip()
        return buffer
    }

    @Test fun audioSinkNegotiatesSrcAndDropsTheReceiptOnAuthorityChange() {
        assumeTrue(Wave2PrecisionSinkFactory.isPrecisionEnabled())
        val context = ApplicationProvider.getApplicationContext<Context>()
        var playerRate = -1
        var outputRate = -1
        val provider = mockk<AudioOutputProvider>(relaxed = true)
        val audioOutput = mockk<AudioOutput>(relaxed = true)
        every { provider.getFormatSupport(any()) } answers {
            playerRate = firstArg<AudioOutputProvider.FormatConfig>().format.sampleRate
            AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY).build()
        }
        every { provider.getOutputConfig(any()) } answers {
            val cfg = firstArg<AudioOutputProvider.FormatConfig>()
            outputRate = cfg.format.sampleRate
            AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(cfg.format.pcmEncoding)
                .setSampleRate(cfg.format.sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setBufferSize(8_192)
                .setAudioAttributes(cfg.audioAttributes)
                .build()
        }
        every { provider.getAudioOutput(any()) } returns audioOutput
        every { audioOutput.getAudioSessionId() } returns C.AUDIO_SESSION_ID_UNSET
        every { audioOutput.getSampleRate() } returns 48_000
        every { audioOutput.getBufferSizeInFrames() } returns 4_096L
        every { audioOutput.getPlaybackParameters() } returns PlaybackParameters.DEFAULT
        every { audioOutput.getPositionUs() } returns 0L
        every { audioOutput.isStalled() } returns false
        every { audioOutput.write(any(), any(), any()) } answers {
            firstArg<ByteBuffer>().position(firstArg<ByteBuffer>().limit()); true
        }

        var authority = Wave2LocalFloatDspAudioProcessor.Authority(
            1, "session", 1, 1, 1, 1, 1, dither = false, srcTargetHz = 48_000)
        val bus = Wave2LocalFloatDspAudioProcessor(
            Probe(), Probe(), { authority }, { true }, {}, 21L, { 0L })
        bus.setObservationActive(true)
        val sink: AudioSink = Wave2PrecisionSinkFactory.create(context, provider, arrayOf(bus))
        try {
            sink.configure(Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setSampleRate(44_100)
                .setChannelCount(2)
                .setPcmEncoding(C.ENCODING_PCM_16BIT)
                .build(), 0, null)
            sink.play()
            val input = pcm16(4_410)
            var accepted = false
            repeat(32) { if (!accepted) accepted = sink.handleBuffer(input, 0L, 1) }
            assertTrue("sink consumed PCM", accepted && !input.hasRemaining())
            assertEquals("the sink opens the negotiated 48 kHz output", 48_000, outputRate)
            val receipt = bus.currentSrcReceipt()
            assertNotNull("the AudioSink path publishes the causal SRC receipt", receipt)
            assertEquals(44_100, receipt!!.inputRateHz)
            assertEquals(48_000, receipt.outputRateHz)
            assertTrue(receipt.outputFrames > 0L)

            authority = authority.copy(routeGeneration = 2)
            assertNull("a new route generation cannot consume the old receipt",
                bus.currentSrcReceipt())
        } finally {
            runCatching { sink.reset() }
            runCatching { sink.release() }
        }
    }
}
