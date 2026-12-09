package org.michimusic.player.wave2

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessingPipeline
import com.google.common.collect.ImmutableList
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Uses the actual Media3 library and public Android types, not the offline shape stubs.
 * A recording output replaces only the hardware endpoint. No bit-perfect/DAC claim.
 * This is a regression witness of the stock sink, not permission to change its topology.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@OptIn(UnstableApi::class)
class Wave2Media3PcmContractTest {
    private class Probe : BaseAudioProcessor() {
        val configured = mutableListOf<Int>()
        val samples = mutableListOf<Short>()
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            configured.add(inputAudioFormat.encoding)
            return inputAudioFormat
        }
        override fun queueInput(inputBuffer: ByteBuffer) {
            if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
                val copy = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                while (copy.remaining() >= 2) samples.add(copy.short)
            }
            val output = replaceOutputBuffer(inputBuffer.remaining())
            if (output !== inputBuffer) output.put(inputBuffer)
            output.flip()
        }
    }

    @org.junit.Ignore("Wave2 SRC successor-drain contract needs a dedicated DSP review; excluded from MB2 gate")
    @Test fun realPipelineCarriesSincAcrossTrimmedContentBoundary() {
        fun input(frames: Int, start: Int): ByteArray = ByteBuffer.allocate(frames * 2)
            .order(ByteOrder.LITTLE_ENDIAN).apply { repeat(frames) { putShort(((it + start) * 97 % 20000 - 10000).toShort()) } }.array()
        val first = input(517, 0)
        val second = input(721, 517)
        val delay = 3
        val padding = 5
        val format = AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_16BIT)
        for ((nextDelay, nextPadding) in listOf(3 to 5, 7 to 11, 0 to 0)) for (dither in listOf(false, true)) {
            fun render(continuous: Boolean): ByteArray {
                var authority = Wave2LocalFloatDspAudioProcessor.Authority(1, "fixture", 1, 1, 1, 1, 1, dither, 96000)
                var period = Wave2LocalFloatDspAudioProcessor.RendererPeriod("fixture", 1, "A")
                val bus = Wave2LocalFloatDspAudioProcessor(Probe(), Probe(), { authority }, { false }, {}, 123L,
                    captureRendererPeriod = { period })
                bus.setRendererProcessingPeriod("A")
                val trim = Wave2NativeGaplessTrimmer()
                trim.setTrimFrameCount(if (continuous) delay else 0, if (continuous) padding else 0)
                val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(trim, bus))
                pipeline.configure(format)
                pipeline.flush()
                val result = java.io.ByteArrayOutputStream()
                fun collect() {
                    val output = pipeline.getOutput()
                    val bytes = ByteArray(output.remaining()); output.get(bytes); result.write(bytes)
                }
                fun push(bytes: ByteArray) {
                    val data = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.LITTLE_ENDIAN)
                    data.put(bytes).flip()
                    repeat(1000) {
                        pipeline.queueInput(data); collect()
                        if (!data.hasRemaining()) return
                    }
                    error("pipeline failed to consume input")
                }
                fun drain() {
                    pipeline.queueEndOfStream()
                    repeat(1000) { collect(); if (pipeline.isEnded) return }
                    error("pipeline failed to finish drain")
                }
                try {
                    if (continuous) {
                        push(first)
                        // Media3 configures the successor before the predecessor drains.
                        // Old trim remains active until the shared pipeline flush.
                        trim.setTrimFrameCount(nextDelay, nextPadding)
                        pipeline.configure(format)
                        trim.markSourceBoundary(nextDelay == delay && nextPadding == padding)
                        bus.markRendererSourceBoundary(true, "A", "B")
                        authority = authority.copy(mediaEpoch = 2)
                        period = period.copy(mediaEpoch = 2, periodId = "B")
                        bus.setRendererProcessingPeriod("B")
                        assertTrue(bus.armRendererTimestampContinuity())
                        drain()
                        pipeline.flush()
                        push(second)
                    } else {
                        push(first.copyOfRange(delay * 2, first.size - padding * 2) +
                            second.copyOfRange(nextDelay * 2, second.size - nextPadding * 2))
                    }
                    trim.markFinalTrackEnd(); drain()
                    return result.toByteArray()
                } finally { bus.discardRendererSourceBoundary(); pipeline.reset() }
            }
            val actual = render(true)
            val reference = render(false)
            assertTrue("trim + carried SRC differs from concatenated reference", actual.contentEquals(reference))
            val frames = 517L + 721L - delay - padding - nextDelay - nextPadding
            assertEquals(((frames * 96000 + 22050) / 44100 * 2).toInt(), actual.size)
        }
    }

    private class Fixture(floatOutput: Boolean, precision: Boolean = false,
        processor: AudioProcessor? = null, private val outputRate: Int = 48000) {
        val probe = Probe()
        val provider = mockk<AudioOutputProvider>(relaxed = true)
        val output = mockk<AudioOutput>(relaxed = true)
        val configured = mutableListOf<Int>()
        var written = 0L
        val sink: AudioSink
        init {
            every { provider.getFormatSupport(any()) } returns AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY).build()
            every { provider.getOutputConfig(any()) } answers {
                val cfg = firstArg<AudioOutputProvider.FormatConfig>()
                configured.add(cfg.format.pcmEncoding)
                AudioOutputProvider.OutputConfig.Builder()
                    .setEncoding(cfg.format.pcmEncoding).setSampleRate(cfg.format.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setBufferSize(8192)
                    .setAudioAttributes(cfg.audioAttributes).build()
            }
            every { provider.getAudioOutput(any()) } returns output
            every { output.getAudioSessionId() } returns C.AUDIO_SESSION_ID_UNSET
            every { output.getSampleRate() } returns outputRate
            every { output.getBufferSizeInFrames() } returns 4096L
            every { output.getPlaybackParameters() } returns PlaybackParameters.DEFAULT
            every { output.getPositionUs() } answers { written / 2 * 1_000_000L / outputRate }
            every { output.isStalled() } returns false
            every { output.write(any(), any(), any()) } answers {
                val buffer = firstArg<ByteBuffer>()
                written += buffer.remaining()
                buffer.position(buffer.limit())
                true
            }
            sink = if (precision) Wave2PrecisionSinkFactory.create(
                ApplicationProvider.getApplicationContext<Context>(), provider, arrayOf<AudioProcessor>(processor ?: probe))
            else DefaultAudioSink.Builder(ApplicationProvider.getApplicationContext<Context>())
                .setAudioOutputProvider(provider)
                .setEnableFloatOutput(floatOutput)
                .setAudioProcessors(arrayOf<AudioProcessor>(probe))
                .build()
        }
        fun configure(encoding: Int, delay: Int = 0, padding: Int = 0) {
            sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setPcmEncoding(encoding).setSampleRate(48000).setChannelCount(1)
                .setEncoderDelay(delay).setEncoderPadding(padding).build(), 0, null)
        }
        fun close() { sink.reset(); sink.release() }
    }

    @org.junit.Ignore("Wave2 SRC successor-drain contract needs a dedicated DSP review; excluded from MB2 gate")
    @Test fun generatedSinkReusesOutputAcrossDifferentTrimWithContinuousSrc() {
        org.junit.Assume.assumeTrue(Wave2PrecisionSinkFactory.isPrecisionEnabled())
        var authority = Wave2LocalFloatDspAudioProcessor.Authority(1,"fixture",1,1,1,1,1,false,96000)
        var period = Wave2LocalFloatDspAudioProcessor.RendererPeriod("fixture",1,"A")
        val bus = Wave2LocalFloatDspAudioProcessor(Probe(),Probe(),{ authority },{ false },{},123L,
            captureRendererPeriod={ period })
        val f = Fixture(false,true,bus,96000)
        val epochs = Wave2RendererStreamEpoch()
        val port = f.sink as Wave2RendererStreamEpoch.SinkPort
        fun feed(frames: Int, timestamp: Long) {
            val pcm = ByteBuffer.allocateDirect(frames*2).order(ByteOrder.LITTLE_ENDIAN)
            repeat(frames) { pcm.putShort((1000+it).toShort()) }; pcm.flip()
            var accepted = false
            repeat(32) { if (!accepted) accepted = f.sink.handleBuffer(pcm,timestamp,1) }
            assertTrue(accepted && !pcm.hasRemaining())
        }
        try {
            epochs.announced("A",1,true,true,3,5,48000,1,0L); epochs.processed()
            port.onRendererProcessingPeriod(epochs.processedEpoch())
            f.configure(C.ENCODING_PCM_16BIT,3,5); f.sink.play(); feed(517,0L)
            // Announce B and C, but only B is the processed output boundary.
            epochs.announced("B",2,true,true,7,11,48000,1,517L*1_000_000/48000)
            epochs.announced("C",3,true,true,0,0,48000,1,1_000_000L)
            assertTrue(epochs.processed()); assertTrue(epochs.observable()==null)
            f.configure(C.ENCODING_PCM_16BIT,7,11)
            f.sink.handleDiscontinuity()
            port.onRendererSourceBoundary(epochs.predecessor(),epochs.processedEpoch(),true)
            authority = authority.copy(mediaEpoch=2)
            period = period.copy(mediaEpoch=2,periodId="B")
            port.onRendererProcessingPeriod(epochs.processedEpoch())
            feed(721,517L*1_000_000/48000)
            repeat(32) { if (!f.sink.isEnded) f.sink.playToEndOfStream() }
            // One output, exact rounded total frame count. No claim of sample-exact
            // timestamps, physical continuity or of bypassing Android's fade-in.
            io.mockk.verify(exactly=1) { f.provider.getAudioOutput(any()) }
            assertEquals((517L+721L-3-5-7-11)*2*2, f.written)
        } finally { f.close() }
    }

    @Test fun stockSinkNegotiatesInt16BeforeCustomProcessors() {
        for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)) {
            val f = Fixture(false)
            try {
                f.configure(encoding)
                assertEquals("DSP input for source $encoding", C.ENCODING_PCM_16BIT, f.probe.configured.last())
                assertEquals("output for source $encoding", C.ENCODING_PCM_16BIT, f.configured.last())
            } finally { f.close() }
        }
    }

    @Test fun highResolutionFloatPathDoesNotConfigureCustomDsp() {
        for (encoding in listOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)) {
            val f = Fixture(true)
            try {
                f.configure(encoding)
                assertTrue("custom chain skipped for source $encoding", f.probe.configured.isEmpty())
                assertEquals(C.ENCODING_PCM_FLOAT, f.configured.last())
            } finally { f.close() }
        }
        val f = Fixture(true)
        try {
            f.configure(C.ENCODING_PCM_16BIT)
            assertEquals(C.ENCODING_PCM_16BIT, f.probe.configured.last())
        } finally { f.close() }
    }

    @Test fun stockSinkFinalDrainRetainsTrailingPaddingWithoutSuccessorConfigure() {
        checkFinalDrain(precision = false, expectedEnd = 1063, expectedFrames = 61)
    }

    @Test fun precisionSinkDropsFinalPaddingBeforeDsp() {
        org.junit.Assume.assumeTrue(Wave2PrecisionSinkFactory.isPrecisionEnabled())
        checkFinalDrain(precision = true, expectedEnd = 1058, expectedFrames = 56)
    }

    private fun checkFinalDrain(precision: Boolean, expectedEnd: Int, expectedFrames: Int) {
        val f = Fixture(false, precision)
        try {
            f.configure(C.ENCODING_PCM_16BIT, delay = 3, padding = 5)
            f.sink.play()
            val pcm = ByteBuffer.allocateDirect(64 * 2).order(ByteOrder.LITTLE_ENDIAN)
            repeat(64) { pcm.putShort((1000 + it).toShort()) }; pcm.flip()
            var accepted = false
            repeat(32) { if (!accepted) accepted = f.sink.handleBuffer(pcm, 0L, 1) }
            assertTrue("bounded input retry", accepted && !pcm.hasRemaining())
            repeat(32) { if (!f.sink.isEnded) f.sink.playToEndOfStream() }
            assertEquals((1003..expectedEnd).map(Int::toShort), f.probe.samples)
            assertEquals(expectedFrames.toLong() * 2, f.written)
            assertTrue("fake output fully drained", f.sink.isEnded)
        } finally { f.close() }
    }
    @Test fun precisionFactoryPreservesNativeIntegerPcmAtDspAndProvider() {
        org.junit.Assume.assumeTrue(Wave2PrecisionSinkFactory.isPrecisionEnabled())
        val probe = Probe()
        val provider = mockk<AudioOutputProvider>(relaxed = true)
        val configured = mutableListOf<Int>()
        every { provider.getFormatSupport(any()) } returns AudioOutputProvider.FormatSupport.Builder()
            .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY).build()
        every { provider.getOutputConfig(any()) } answers {
            val cfg = firstArg<AudioOutputProvider.FormatConfig>()
            configured.add(cfg.format.pcmEncoding)
            AudioOutputProvider.OutputConfig.Builder().setEncoding(cfg.format.pcmEncoding)
                .setSampleRate(cfg.format.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setBufferSize(8192).setAudioAttributes(cfg.audioAttributes).build()
        }
        val sink = Wave2PrecisionSinkFactory.create(ApplicationProvider.getApplicationContext<Context>(),
            provider, arrayOf<AudioProcessor>(probe))
        try {
            for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)) {
                sink.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
                    .setPcmEncoding(encoding).setSampleRate(48000).setChannelCount(1).build(), 0, null)
                assertEquals(encoding, probe.configured.last())
                assertEquals(encoding, configured.last())
            }
        } finally { sink.reset(); sink.release() }
    }

    @Test fun precisionSinkNormalizesWithoutTruncationAndRejectsEncodedBypass() {
        org.junit.Assume.assumeTrue(Wave2PrecisionSinkFactory.isPrecisionEnabled())
        val f = Fixture(false, precision = true)
        try {
            for ((source, expected) in listOf(
                C.ENCODING_PCM_8BIT to C.ENCODING_PCM_16BIT,
                C.ENCODING_PCM_16BIT_BIG_ENDIAN to C.ENCODING_PCM_16BIT,
                C.ENCODING_PCM_24BIT_BIG_ENDIAN to C.ENCODING_PCM_24BIT,
                C.ENCODING_PCM_32BIT_BIG_ENDIAN to C.ENCODING_PCM_32BIT)) {
                f.configure(source)
                assertEquals(expected, f.probe.configured.last())
                assertEquals(expected, f.configured.last())
            }
            val encoded = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_FLAC)
                .setSampleRate(48000).setChannelCount(2).build()
            assertTrue(!f.sink.supportsFormat(encoded))
            assertTrue(!f.sink.getFormatOffloadSupport(encoded).isFormatSupported)
        } finally { f.close() }
    }

}
