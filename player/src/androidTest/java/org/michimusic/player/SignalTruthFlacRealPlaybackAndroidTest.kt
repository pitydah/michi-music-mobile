package org.michimusic.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.SignalFlacIntegrityStatus
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.player.wave2.Wave2PrecisionCodecAudioRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * R4.1 ST-AUD01 / ST-AUD02 E2E Android instrumentation test:
 * Generates real RFC 9639 `.flac` files (valid CRC-8, CRC-16, VERBATIM PCM16 stereo)
 * and plays them through a real ExoPlayer + Wave2PrecisionCodecAudioRenderer +
 * Wave2PostDspPcmObserver + SignalTruthTracker pipeline on the emulator.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SignalTruthFlacRealPlaybackAndroidTest {

    private fun crc8Flac(data: ByteArray, length: Int = data.size): Int {
        var crc = 0
        for (i in 0 until length) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF
                else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    private fun crc16Flac(data: ByteArray, length: Int = data.size): Int {
        var crc = 0
        for (i in 0 until length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF
                else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private fun buildRealFlac16Stereo(
        file: File,
        sampleRate: Int = 48_000,
        blockSize: Int = 4_096,
        blocks: Int = 6, // 24,576 frames = 512 ms -> enough for Momentary/Integrated LUFS & True Peak
        corruptMd5: Boolean = false,
        zeroMd5: Boolean = false,
    ): File {
        val totalFrames = blockSize * blocks
        val leftSamples = ShortArray(totalFrames)
        val rightSamples = ShortArray(totalFrames)
        val amp = 0.25 // ~ -12 dBFS
        val md = MessageDigest.getInstance("MD5")
        val mdBuf = ByteArray(totalFrames * 4)
        var mp = 0
        for (n in 0 until totalFrames) {
            val v = (amp * sin(2.0 * PI * 1000.0 * n / sampleRate) * 32768.0)
                .roundToLong().coerceIn(-32768L, 32767L).toShort()
            leftSamples[n] = v
            rightSamples[n] = v
            val iv = v.toInt()
            mdBuf[mp++] = (iv and 0xFF).toByte()
            mdBuf[mp++] = ((iv ushr 8) and 0xFF).toByte()
            mdBuf[mp++] = (iv and 0xFF).toByte()
            mdBuf[mp++] = ((iv ushr 8) and 0xFF).toByte()
        }
        val md5Bytes = when {
            zeroMd5 -> ByteArray(16)
            corruptMd5 -> md.digest(mdBuf).also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
            else -> md.digest(mdBuf)
        }

        val out = ByteArrayOutputStream()
        // 'fLaC' magic + STREAMINFO header (last metadata block = 0x80, length = 34)
        out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        out.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 34))
        val info = ByteArray(34)
        info[0] = ((blockSize ushr 8) and 0xFF).toByte()
        info[1] = (blockSize and 0xFF).toByte()
        info[2] = info[0]
        info[3] = info[1]
        info[10] = ((sampleRate ushr 12) and 0xFF).toByte()
        info[11] = ((sampleRate ushr 4) and 0xFF).toByte()
        // channels=2 -> (1 << 1), bps=16 -> (15 >> 4) = 0
        info[12] = (((sampleRate and 0x0F) shl 4) or 0x02).toByte()
        info[13] = ((0x0F shl 4) or ((totalFrames.toLong() ushr 32).toInt() and 0x0F)).toByte()
        info[14] = ((totalFrames ushr 24) and 0xFF).toByte()
        info[15] = ((totalFrames ushr 16) and 0xFF).toByte()
        info[16] = ((totalFrames ushr 8) and 0xFF).toByte()
        info[17] = (totalFrames and 0xFF).toByte()
        System.arraycopy(md5Bytes, 0, info, 18, 16)
        out.write(info)

        // Write fixed-blocksize VERBATIM frames (RFC 9639)
        for (b in 0 until blocks) {
            val frame = ByteArrayOutputStream()
            // Sync 0xFFF8 (fixed blocksize)
            frame.write(0xFF); frame.write(0xF8)
            // Blocksize 4096 (0xC) + sample rate 48kHz (0xA)
            frame.write(0xCA)
            // Channel assignment stereo independent (0x1) + sample size 16-bit (0x4) + reserved 0
            frame.write(0x18)
            // UTF-8 coded frame number (0..127 -> single byte)
            frame.write(b)
            val hdr = frame.toByteArray()
            frame.write(crc8Flac(hdr))
            // Subframe 0 (Left): 0x02 (VERBATIM, no wasted bits) + big-endian 16-bit samples
            frame.write(0x02)
            val base = b * blockSize
            for (i in 0 until blockSize) {
                val s = leftSamples[base + i].toInt()
                frame.write((s ushr 8) and 0xFF)
                frame.write(s and 0xFF)
            }
            // Subframe 1 (Right): 0x02 (VERBATIM, no wasted bits)
            frame.write(0x02)
            for (i in 0 until blockSize) {
                val s = rightSamples[base + i].toInt()
                frame.write((s ushr 8) and 0xFF)
                frame.write(s and 0xFF)
            }
            val body = frame.toByteArray()
            val c16 = crc16Flac(body)
            frame.write((c16 ushr 8) and 0xFF)
            frame.write(c16 and 0xFF)
            out.write(frame.toByteArray())
        }
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun runFlacThroughRealPipeline(
        flacFile: File,
        epoch: Long,
    ): Pair<SignalFlacIntegrityStatus, SignalTruthTracker> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainHandler = Handler(Looper.getMainLooper())
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { SystemClock.elapsedRealtime() })
        val tracker = SignalTruthTracker(
            elapsedClockMs = { SystemClock.elapsedRealtime() },
            postDspPcmObserver = observer,
        )
        val endedLatch = CountDownLatch(1)
        var capturedError: Throwable? = null
        var playerRef: ExoPlayer? = null

        val setupLatch = CountDownLatch(1)
        mainHandler.post {
            try {
                val sink = DefaultAudioSink.Builder(ctx)
                    .setAudioProcessors(arrayOf(observer))
                    .build()
                val factory = RenderersFactory { handler, _, audioListener, _, _ ->
                    arrayOf(
                        Wave2PrecisionCodecAudioRenderer(
                            ctx, MediaCodecSelector.DEFAULT, handler, audioListener, sink,
                        ).also { renderer ->
                            tracker.attachFlacMd5Verifier(renderer.flacMd5Verifier)
                        },
                    )
                }
                val player = ExoPlayer.Builder(ctx, factory).build()
                playerRef = player
                val track = Track(
                    id = flacFile.name, title = flacFile.name, artist = "Test",
                    album = "RFC9639", format = "flac", bitrate = 1536,
                    sampleRate = 48_000, channels = 2, filepath = flacFile.absolutePath,
                    source = TrackSource.LOCAL, sourceId = "test",
                )
                tracker.onMediaItemTransitionPending(track.id, epoch, "e2e-flac", "q-$epoch")
                tracker.onTrackFileMetadata(track, null, epoch)
                tracker.setPlaybackActive(true)
                observer.beginMediaEpoch(epoch)
                tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), epoch, epoch)
                tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, epoch)
                tracker.onAudioTrackPlaybackSample(epoch)

                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) {
                            tracker.recompute()
                            endedLatch.countDown()
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        capturedError = error
                        endedLatch.countDown()
                    }
                })
                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(flacFile)))
                player.prepare()
                player.play()
            } catch (t: Throwable) {
                capturedError = t
                endedLatch.countDown()
            } finally {
                setupLatch.countDown()
            }
        }
        assertTrue("Setup timed out", setupLatch.await(10, TimeUnit.SECONDS))
        assertTrue("Playback did not finish in 15s", endedLatch.await(15, TimeUnit.SECONDS))
        val releaseLatch = CountDownLatch(1)
        mainHandler.post {
            tracker.recompute()
            playerRef?.release()
            releaseLatch.countDown()
        }
        assertTrue(releaseLatch.await(5, TimeUnit.SECONDS))
        capturedError?.let { throw AssertionError("ExoPlayer failed on ${flacFile.name}: ${it.message}", it) }
        return tracker.observation.value.flacMd5Status to tracker
    }

    @Test
    fun realFlacPlaybackValidCorruptAndZeroMd5ThroughWave2Renderer() {
        val cacheDir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val valid = buildRealFlac16Stereo(File(cacheDir, "r41_valid.flac"))
        val corrupt = buildRealFlac16Stereo(File(cacheDir, "r41_corrupt.flac"), corruptMd5 = true)
        val zero = buildRealFlac16Stereo(File(cacheDir, "r41_zero.flac"), zeroMd5 = true)
        try {
            val (validStatus, validTracker) = runFlacThroughRealPipeline(valid, 101L)
            val validObs = validTracker.observation.value
            // On emulator codecs that deliver PCM16 directly, we expect MATCH;
            // if a specific emulator codec emits float/unexpected packing, verify honest UNSUPPORTED_FORMAT (never fake MATCH).
            assertTrue(
                "Expected MATCH or honest UNSUPPORTED_FORMAT on valid FLAC, got $validStatus " +
                    "(samples=${validObs.flacMd5SamplesVerified}/${validObs.flacMd5ExpectedSamples}, " +
                    "postDspFrames=${validObs.dspStatus.postDspFramesProcessed}, " +
                    "tpState=${validObs.dspStatus.postDspTruePeakLevelState}, " +
                    "src=${validObs.sourceFormat}, dec=${validObs.decodedFormat}, out=${validObs.outputConfig})",
                validStatus == SignalFlacIntegrityStatus.MATCH ||
                    validStatus == SignalFlacIntegrityStatus.UNSUPPORTED_FORMAT,
            )
            // Post-DSP True Peak & loudness MUST have been observed on the live audio path!
            assertTrue("Expected live post-DSP PCM frames > 0", validObs.dspStatus.postDspFramesProcessed > 0L)
            assertEquals(SignalLevelState.VALOR_FINITO, validObs.dspStatus.postDspTruePeakLevelState)
            assertNotNull(validObs.dspStatus.postDspTruePeakSegmentDbtp)

            val (corruptStatus, _) = runFlacThroughRealPipeline(corrupt, 102L)
            if (validStatus == SignalFlacIntegrityStatus.MATCH) {
                assertEquals(SignalFlacIntegrityStatus.MISMATCH, corruptStatus)
            } else {
                assertEquals(SignalFlacIntegrityStatus.UNSUPPORTED_FORMAT, corruptStatus)
            }

            val (zeroStatus, _) = runFlacThroughRealPipeline(zero, 103L)
            assertEquals(SignalFlacIntegrityStatus.NO_REFERENCE, zeroStatus)
        } finally {
            valid.delete()
            corrupt.delete()
            zero.delete()
        }
    }
}
