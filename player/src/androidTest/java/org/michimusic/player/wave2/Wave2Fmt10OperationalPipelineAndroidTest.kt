package org.michimusic.player.wave2

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * FMT10 single-pipeline gapless PCM boundary verification.
 * Queues two consecutive lossless PCM WAV tracks split seamlessly from a single continuous
 * sine wave through ONE ExoPlayer -> Wave2PrecisionCodecAudioRenderer -> Wave2PrecisionAudioSink
 * -> CapturingAudioOutputProvider pipeline, verifying zero silence gap, zero duplicated frames,
 * track-index advancement 0 -> 1, and continuous sample delta across the track boundary.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class Wave2Fmt10OperationalPipelineAndroidTest {

    private fun writeWav16Stereo(file: File, sampleRate: Int, startFrame: Int, frameCount: Int, freqHz: Double) {
        val channels = 2
        val dataBytes = frameCount * channels * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM chunk size
        buf.putShort(1) // PCM format
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * channels * 2)
        buf.putShort((channels * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        val amp = 16000.0
        for (i in 0 until frameCount) {
            val s = (sin(2.0 * PI * freqHz * (startFrame + i) / sampleRate) * amp).toInt().toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        file.writeBytes(buf.array())
    }

    @Test
    fun singlePipelineTwoTrackContinuousLosslessBoundaryHasNoGapOrDuplicate() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val sampleRate = 48_000
        val framesPerTrack = 24_000 // 500ms each, 1.0s total (well past 20ms anti-pop ramp)
        val freqHz = 440.0

        val f1 = File(ctx.cacheDir, "fmt10-single-pipe-1.wav")
        val f2 = File(ctx.cacheDir, "fmt10-single-pipe-2.wav")
        writeWav16Stereo(f1, sampleRate, startFrame = 0, frameCount = framesPerTrack, freqHz = freqHz)
        writeWav16Stereo(f2, sampleRate, startFrame = framesPerTrack, frameCount = framesPerTrack, freqHz = freqHz)

        val pcmOut = ByteArrayOutputStream()
        val outputConfigs = mutableListOf<AudioOutputProvider.OutputConfig>()
        val transitions = AtomicInteger(0)
        var playError: Throwable? = null
        val done = CountDownLatch(1)

        val provider = object : AudioOutputProvider {
            override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport {
                val f = formatConfig.format
                val ok = f.sampleMimeType == MimeTypes.AUDIO_RAW &&
                    (f.pcmEncoding == C.ENCODING_PCM_16BIT || f.pcmEncoding == C.ENCODING_PCM_32BIT)
                return AudioOutputProvider.FormatSupport.Builder()
                    .setFormatSupportLevel(
                        if (ok) AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY
                        else AudioOutputProvider.FORMAT_UNSUPPORTED,
                    ).build()
            }

            override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
                val f = formatConfig.format
                val channels = if (f.channelCount == 1) android.media.AudioFormat.CHANNEL_OUT_MONO else android.media.AudioFormat.CHANNEL_OUT_STEREO
                val bps = if (f.pcmEncoding == C.ENCODING_PCM_32BIT) 4 else 2
                val frameBytes = f.channelCount * bps
                return AudioOutputProvider.OutputConfig.Builder()
                    .setEncoding(f.pcmEncoding)
                    .setSampleRate(f.sampleRate)
                    .setChannelMask(channels)
                    .setBufferSize(maxOf(frameBytes * 4096, 65_536))
                    .setAudioAttributes(formatConfig.audioAttributes)
                    .setAudioSessionId(formatConfig.audioSessionId)
                    .setVirtualDeviceId(formatConfig.virtualDeviceId)
                    .setIsTunneling(false)
                    .setIsOffload(false)
                    .setUsePlaybackParameters(false)
                    .setUseOffloadGapless(false)
                    .build()
            }

            override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
                synchronized(outputConfigs) { outputConfigs += config }
                val bps = if (config.encoding == C.ENCODING_PCM_32BIT) 4 else 2
                val bytesPerFrame = bps * Integer.bitCount(config.channelMask)
                return object : AudioOutput {
                    private var writtenFrames = 0L
                    private var params = androidx.media3.common.PlaybackParameters.DEFAULT
                    override fun play() = Unit
                    override fun pause() = Unit
                    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
                        val copy = ByteArray(buffer.remaining())
                        buffer.get(copy)
                        synchronized(pcmOut) { pcmOut.write(copy) }
                        writtenFrames += copy.size / bytesPerFrame
                        return true
                    }
                    override fun flush() { writtenFrames = 0L }
                    override fun stop() = Unit
                    override fun release() = Unit
                    override fun setVolume(volume: Float) = Unit
                    override fun isOffloadedPlayback(): Boolean = false
                    override fun getAudioSessionId(): Int = config.audioSessionId
                    override fun getSampleRate(): Int = config.sampleRate
                    override fun getBufferSizeInFrames(): Long = (config.bufferSize / bytesPerFrame).toLong()
                    override fun getPositionUs(): Long = writtenFrames * 1_000_000L / config.sampleRate
                    override fun getPlaybackParameters(): androidx.media3.common.PlaybackParameters = params
                    override fun isStalled(): Boolean = false
                    override fun addListener(listener: AudioOutput.Listener) = Unit
                    override fun removeListener(listener: AudioOutput.Listener) = Unit
                    override fun setPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters) { params = playbackParameters }
                    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit
                    override fun setOffloadEndOfStream() = Unit
                    override fun attachAuxEffect(effectId: Int) = Unit
                    override fun setAuxEffectSendLevel(level: Float) = Unit
                    override fun setPreferredDevice(audioDeviceInfo: android.media.AudioDeviceInfo?) = Unit
                }
            }

            override fun addListener(listener: AudioOutputProvider.Listener) = Unit
            override fun removeListener(listener: AudioOutputProvider.Listener) = Unit
            override fun release() = Unit
        }

        var player: ExoPlayer? = null
        try {
            instrumentation.runOnMainSync {
                val operationalSink = Wave2PrecisionAudioSink.Builder(ctx, provider, emptyArray()).build()
                val rf = RenderersFactory { handler, _, audioListener, _, _ ->
                    arrayOf(
                        Wave2PrecisionCodecAudioRenderer(
                            ctx,
                            MediaCodecSelector.DEFAULT,
                            handler,
                            audioListener,
                            operationalSink,
                        ),
                    )
                }
                val msf = DefaultMediaSourceFactory(ctx, Wave2AiffExtractorsFactory())
                player = ExoPlayer.Builder(ctx, rf)
                    .setMediaSourceFactory(msf)
                    .build().apply {
                        addListener(object : Player.Listener {
                            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                transitions.incrementAndGet()
                            }
                            override fun onPlaybackStateChanged(state: Int) {
                                if (state == Player.STATE_ENDED) done.countDown()
                            }
                            override fun onPlayerError(error: PlaybackException) {
                                playError = error
                                done.countDown()
                            }
                        })
                        setMediaItems(
                            listOf(
                                MediaItem.fromUri(Uri.fromFile(f1)),
                                MediaItem.fromUri(Uri.fromFile(f2)),
                            ),
                        )
                        playWhenReady = true
                        prepare()
                    }
            }
            assertTrue("FMT10 single-pipeline playback timed out", done.await(30, TimeUnit.SECONDS))
            assertNull("FMT10 single-pipeline playback error: $playError", playError)
            assertTrue("Expected transition into track index 1 (transitions=${transitions.get()})", transitions.get() >= 2)

            val cfg = synchronized(outputConfigs) { outputConfigs.first() }
            val bytesPerSample = if (cfg.encoding == C.ENCODING_PCM_32BIT) 4 else 2
            val frameBytes = 2 * bytesPerSample
            val raw = synchronized(pcmOut) { pcmOut.toByteArray() }
            val capturedFrames = raw.size / frameBytes
            val expectedFrames = framesPerTrack * 2
            assertEquals("FMT10 continuous single-pipeline total frame count", expectedFrames, capturedFrames)

            // Verify sample-to-sample phase continuity across the exact track-0 -> track-1 boundary!
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            fun readLeftNormalized(frameIndex: Int): Double {
                val off = frameIndex * frameBytes
                return if (bytesPerSample == 4) bb.getInt(off) / 2147483648.0 else bb.getShort(off) / 32768.0
            }
            val boundarySampleBefore = readLeftNormalized(framesPerTrack - 1)
            val boundarySampleAfter = readLeftNormalized(framesPerTrack)
            val expectedStep = 2.0 * PI * freqHz / sampleRate * (16000.0 / 32768.0)
            val actualDelta = abs(boundarySampleAfter - boundarySampleBefore)
            assertTrue(
                "Discontinuity across track boundary (before=$boundarySampleBefore after=$boundarySampleAfter delta=$actualDelta maxStep=$expectedStep)",
                actualDelta <= expectedStep * 1.15,
            )
            android.util.Log.i(
                "Wave2Fmt10",
                "FMT10_SINGLE_PIPELINE_PASS rate=$sampleRate encoding=${cfg.encoding} frames=$capturedFrames transitions=${transitions.get()} boundaryDelta=$actualDelta",
            )
        } finally {
            instrumentation.runOnMainSync { player?.release() }
            f1.delete()
            f2.delete()
        }
    }
}
