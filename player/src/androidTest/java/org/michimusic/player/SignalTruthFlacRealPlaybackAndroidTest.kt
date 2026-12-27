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
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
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
        freqHz: Double = 1000.0,
    ): File {
        val totalFrames = blockSize * blocks
        val leftSamples = ShortArray(totalFrames)
        val rightSamples = ShortArray(totalFrames)
        val amp = 0.25 // ~ -12 dBFS
        val md = MessageDigest.getInstance("MD5")
        val mdBuf = ByteArray(totalFrames * 4)
        var mp = 0
        for (n in 0 until totalFrames) {
            val v = (amp * sin(2.0 * PI * freqHz * n / sampleRate) * 32768.0)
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
        seekMidStream: Boolean = false,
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
        var seekPerformed = false
        val prevOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val queueEntryId = "q-$epoch"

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
                // Publish exact production occurrence & MediaItem extras so Wave2PeriodGainRegistry.keyOf binds identity.
                PlayerDependencies.publishPlaybackEvidenceOccurrence(
                    SignalTruthPlaybackOccurrence("e2e-flac", epoch, queueEntryId, track.id, track.sourceId),
                )
                tracker.onMediaItemTransitionPending(track.id, epoch, "e2e-flac", queueEntryId)
                tracker.onTrackFileMetadata(track, null, epoch)
                tracker.setPlaybackActive(true)
                observer.beginMediaEpoch(epoch)
                tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), epoch, epoch)
                tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, epoch)
                tracker.onAudioTrackPlaybackSample(epoch)

                val extras = android.os.Bundle().apply {
                    putString(PlaybackMediaMetadata.EXTRA_TRACK_ID, track.id)
                    putString(PlaybackMediaMetadata.EXTRA_SOURCE_ID, track.sourceId)
                    putString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID, queueEntryId)
                }
                val item = MediaItem.Builder()
                    .setUri(Uri.fromFile(flacFile))
                    .setMediaId(track.id)
                    .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build())
                    .build()

                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (seekMidStream && !seekPerformed && playbackState == Player.STATE_READY) {
                            seekPerformed = true
                            player.seekTo(250L)
                            return
                        }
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
                player.setMediaItem(item)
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
            PlayerDependencies.publishPlaybackEvidenceOccurrence(prevOccurrence)
            releaseLatch.countDown()
        }
        assertTrue(releaseLatch.await(5, TimeUnit.SECONDS))
        capturedError?.let { throw AssertionError("ExoPlayer failed on ${flacFile.name}: ${it.message}", it) }
        return tracker.observation.value.flacMd5Status to tracker
    }

    @Test
    fun validFlacPlaysToEosWithStrictMatchAndLiveMetrology() {
        val cacheDir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val valid = buildRealFlac16Stereo(File(cacheDir, "r42_valid.flac"))
        try {
            val (status, tracker) = runFlacThroughRealPipeline(valid, 201L)
            val obs = tracker.observation.value
            assertEquals(
                "Expected strict MATCH on valid FLAC (samples=${obs.flacMd5SamplesVerified}/${obs.flacMd5ExpectedSamples}, dec=${obs.decodedFormat})",
                SignalFlacIntegrityStatus.MATCH,
                status,
            )
            assertTrue("Expected live post-DSP PCM frames > 0", obs.dspStatus.postDspFramesProcessed > 0L)
            assertEquals(SignalLevelState.VALOR_FINITO, obs.dspStatus.postDspTruePeakLevelState)
            assertNotNull(obs.dspStatus.postDspTruePeakSegmentDbtp)
        } finally {
            valid.delete()
        }
    }

    @Test
    fun corruptMd5FlacPlaysToEosWithStrictMismatch() {
        val cacheDir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val corrupt = buildRealFlac16Stereo(File(cacheDir, "r42_corrupt.flac"), corruptMd5 = true)
        try {
            val (status, _) = runFlacThroughRealPipeline(corrupt, 202L)
            assertEquals(SignalFlacIntegrityStatus.MISMATCH, status)
        } finally {
            corrupt.delete()
        }
    }

    @Test
    fun zeroMd5FlacPlaysToEosWithStrictNoReference() {
        val cacheDir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val zero = buildRealFlac16Stereo(File(cacheDir, "r42_zero.flac"), zeroMd5 = true)
        try {
            val (status, _) = runFlacThroughRealPipeline(zero, 203L)
            assertEquals(SignalFlacIntegrityStatus.NO_REFERENCE, status)
        } finally {
            zero.delete()
        }
    }

    @Test
    fun seekMidStreamMarksFlacMd5NotComplete() {
        val cacheDir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val valid = buildRealFlac16Stereo(File(cacheDir, "r42_seek.flac"), blocks = 12)
        try {
            val (status, _) = runFlacThroughRealPipeline(valid, 204L, seekMidStream = true)
            assertEquals(SignalFlacIntegrityStatus.NOT_COMPLETE, status)
        } finally {
            valid.delete()
        }
    }

    @Test
    fun sequentialTrackTransitionIsolatesFlacMd5Match() {
        val cacheDir = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val valid = buildRealFlac16Stereo(File(cacheDir, "r42_iso_a.flac"))
        val zero = buildRealFlac16Stereo(File(cacheDir, "r42_iso_b.flac"), zeroMd5 = true)
        try {
            val (sA, _) = runFlacThroughRealPipeline(valid, 205L)
            assertEquals(SignalFlacIntegrityStatus.MATCH, sA)
            val (sB, trackerB) = runFlacThroughRealPipeline(zero, 206L)
            assertEquals(SignalFlacIntegrityStatus.NO_REFERENCE, sB)
            assertEquals(206L, trackerB.observation.value.flacMd5MediaEpoch)
        } finally {
            valid.delete()
            zero.delete()
        }
    }

    /**
     * R4.4 (DeepSeek HIGH-1 follow-up): Real single-ExoPlayer gapless A -> B playlist transition
     * exercising Wave2PrecisionCodecAudioRenderer, reconcilePendingEpoch(), and observedStreamMimeTracker.
     */
    @Test
    fun realGaplessPlaylistABReconcilesTrackBMd5ThroughWave2Renderer() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fileA = buildRealFlac16Stereo(File(ctx.cacheDir, "r44_gapless_a.flac"), blocks = 6, freqHz = 1000.0)
        // Use zero-MD5 on Track B so content proves Track B NEVER inherits Track A's MATCH.
        val fileB = buildRealFlac16Stereo(File(ctx.cacheDir, "r44_gapless_b.flac"), blocks = 6, zeroMd5 = true, freqHz = 1500.0)
        val mainHandler = Handler(Looper.getMainLooper())
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { SystemClock.elapsedRealtime() })
        val tracker = SignalTruthTracker(
            elapsedClockMs = { SystemClock.elapsedRealtime() },
            postDspPcmObserver = observer,
        )
        val endedLatch = CountDownLatch(1)
        var capturedError: Throwable? = null
        var playerRef: ExoPlayer? = null
        var observedStatusA: SignalFlacIntegrityStatus = SignalFlacIntegrityStatus.IDLE
        var observedMimeB: String? = null
        val prevOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value

        val trackA = Track(
            id = fileA.name, title = "Gapless A", artist = "Test", album = "R44",
            format = "flac", bitrate = 1536, sampleRate = 48_000, channels = 2,
            filepath = fileA.absolutePath, source = TrackSource.LOCAL, sourceId = "test",
        )
        val trackB = Track(
            id = fileB.name, title = "Gapless B", artist = "Test", album = "R44",
            format = "flac", bitrate = 1536, sampleRate = 48_000, channels = 2,
            filepath = fileB.absolutePath, source = TrackSource.LOCAL, sourceId = "test",
        )
        fun itemFor(t: Track, entryId: String): MediaItem {
            val extras = android.os.Bundle().apply {
                putString(PlaybackMediaMetadata.EXTRA_TRACK_ID, t.id)
                putString(PlaybackMediaMetadata.EXTRA_SOURCE_ID, t.sourceId)
                putString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID, entryId)
            }
            return MediaItem.Builder()
                .setUri(Uri.fromFile(File(t.filepath)))
                .setMediaId(t.id)
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build())
                .build()
        }

        try {
            val setupLatch = CountDownLatch(1)
            mainHandler.post {
                try {
                    val sink = DefaultAudioSink.Builder(ctx).setAudioProcessors(arrayOf(observer)).build()
                    val factory = RenderersFactory { handler, _, audioListener, _, _ ->
                        arrayOf(
                            Wave2PrecisionCodecAudioRenderer(
                                ctx, MediaCodecSelector.DEFAULT, handler, audioListener, sink,
                            ).also { renderer ->
                                tracker.attachFlacMd5Verifier(renderer.flacMd5Verifier)
                                tracker.attachObservedStreamMimeTracker(renderer.observedStreamMimeTracker)
                            },
                        )
                    }
                    val player = ExoPlayer.Builder(ctx, factory).build()
                    playerRef = player

                    // Start on Track A (epoch 301)
                    PlayerDependencies.publishPlaybackEvidenceOccurrence(
                        SignalTruthPlaybackOccurrence("e2e-gapless", 301L, "q-gapless-a", trackA.id, trackA.sourceId),
                    )
                    tracker.onMediaItemTransitionPending(trackA.id, 301L, "e2e-gapless", "q-gapless-a")
                    tracker.onTrackFileMetadata(trackA, null, 301L)
                    tracker.setPlaybackActive(true)
                    observer.beginMediaEpoch(301L)
                    tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 301L, 1L)
                    tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 1L)
                    tracker.onAudioTrackPlaybackSample(1L)

                    player.addListener(object : Player.Listener {
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            if (mediaItem?.mediaId == trackB.id) {
                                tracker.recompute()
                                observedStatusA = tracker.observation.value.flacMd5Status
                                PlayerDependencies.publishPlaybackEvidenceOccurrence(
                                    SignalTruthPlaybackOccurrence("e2e-gapless", 302L, "q-gapless-b", trackB.id, trackB.sourceId),
                                )
                                tracker.onMediaItemTransitionPending(trackB.id, 302L, "e2e-gapless", "q-gapless-b")
                                tracker.onTrackFileMetadata(trackB, null, 302L)
                                observer.beginMediaEpoch(302L)
                                tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 302L, 2L)
                                tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 2L)
                                tracker.onAudioTrackPlaybackSample(2L)
                                tracker.recompute()
                                observedMimeB = tracker.observation.value.observedStreamInputMime
                            }
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) {
                                tracker.recompute()
                                if (observedMimeB == null) observedMimeB = tracker.observation.value.observedStreamInputMime
                                endedLatch.countDown()
                            }
                        }

                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            capturedError = error
                            endedLatch.countDown()
                        }
                    })
                    player.setMediaItems(listOf(itemFor(trackA, "q-gapless-a"), itemFor(trackB, "q-gapless-b")))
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
            assertTrue("Gapless A->B playback did not finish in 20s", endedLatch.await(20, TimeUnit.SECONDS))
            capturedError?.let { throw AssertionError("Gapless ExoPlayer failed: ${it.message}", it) }
            val obs = tracker.observation.value
            assertEquals("Track A must have reached MATCH before B", SignalFlacIntegrityStatus.MATCH, observedStatusA)
            assertEquals("Track B (zero MD5) must report NO_REFERENCE and never inherit A's MATCH", SignalFlacIntegrityStatus.NO_REFERENCE, obs.flacMd5Status)
            assertEquals(302L, obs.flacMd5MediaEpoch)
            assertEquals("audio/flac", observedMimeB)
        } finally {
            val rel = CountDownLatch(1)
            mainHandler.post {
                playerRef?.release()
                PlayerDependencies.publishPlaybackEvidenceOccurrence(prevOccurrence)
                rel.countDown()
            }
            rel.await(5, TimeUnit.SECONDS)
            fileA.delete()
            fileB.delete()
        }
    }

    /**
     * R4.4 (DeepSeek HIGH-1 follow-up): Real single-ExoPlayer repeat-one A(1) -> A(2) verifying
     * isEpochBoundToOtherPeriod() blocks lookahead stealing and reconcilePendingEpoch() promotes A(2).
     */
    @Test
    fun realGaplessRepeatOneIsolatesFirstAndSecondOccurrenceThroughWave2Renderer() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        // Use ~1.53 s (18 blocks) so ExoPlayer does not pre-buffer occurrence 3 before
        // onMediaItemTransition(REPEAT) switches repeatMode back to REPEAT_MODE_OFF.
        val fileA = buildRealFlac16Stereo(File(ctx.cacheDir, "r44_rep_a.flac"), blocks = 18, freqHz = 1000.0)
        val mainHandler = Handler(Looper.getMainLooper())
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { SystemClock.elapsedRealtime() })
        val tracker = SignalTruthTracker(
            elapsedClockMs = { SystemClock.elapsedRealtime() },
            postDspPcmObserver = observer,
        )
        val endedLatch = CountDownLatch(1)
        var capturedError: Throwable? = null
        var playerRef: ExoPlayer? = null
        var sawRepeat = false
        val prevOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value

        val trackA = Track(
            id = fileA.name, title = "Repeat A", artist = "Test", album = "R44",
            format = "flac", bitrate = 1536, sampleRate = 48_000, channels = 2,
            filepath = fileA.absolutePath, source = TrackSource.LOCAL, sourceId = "test",
        )
        val extras = android.os.Bundle().apply {
            putString(PlaybackMediaMetadata.EXTRA_TRACK_ID, trackA.id)
            putString(PlaybackMediaMetadata.EXTRA_SOURCE_ID, trackA.sourceId)
            putString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID, "q-rep-1")
        }
        val itemA = MediaItem.Builder()
            .setUri(Uri.fromFile(fileA))
            .setMediaId(trackA.id)
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build())
            .build()

        try {
            val setupLatch = CountDownLatch(1)
            mainHandler.post {
                try {
                    val sink = DefaultAudioSink.Builder(ctx).setAudioProcessors(arrayOf(observer)).build()
                    val factory = RenderersFactory { handler, _, audioListener, _, _ ->
                        arrayOf(
                            Wave2PrecisionCodecAudioRenderer(
                                ctx, MediaCodecSelector.DEFAULT, handler, audioListener, sink,
                            ).also { renderer ->
                                tracker.attachFlacMd5Verifier(renderer.flacMd5Verifier)
                                tracker.attachObservedStreamMimeTracker(renderer.observedStreamMimeTracker)
                            },
                        )
                    }
                    val player = ExoPlayer.Builder(ctx, factory).build()
                    playerRef = player

                    PlayerDependencies.publishPlaybackEvidenceOccurrence(
                        SignalTruthPlaybackOccurrence("e2e-rep", 310L, "q-rep-1", trackA.id, trackA.sourceId),
                    )
                    tracker.onMediaItemTransitionPending(trackA.id, 310L, "e2e-rep", "q-rep-1")
                    tracker.onTrackFileMetadata(trackA, null, 310L)
                    tracker.setPlaybackActive(true)
                    observer.beginMediaEpoch(310L)
                    tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 310L, 1L)
                    tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 1L)
                    tracker.onAudioTrackPlaybackSample(1L)

                    player.addListener(object : Player.Listener {
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && !sawRepeat) {
                                sawRepeat = true
                                player.repeatMode = Player.REPEAT_MODE_OFF
                                PlayerDependencies.publishPlaybackEvidenceOccurrence(
                                    SignalTruthPlaybackOccurrence("e2e-rep", 311L, "q-rep-1", trackA.id, trackA.sourceId),
                                )
                                tracker.onMediaItemTransitionPending(trackA.id, 311L, "e2e-rep", "q-rep-1")
                                tracker.onTrackFileMetadata(trackA, null, 311L)
                                observer.beginMediaEpoch(311L)
                                tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 311L, 2L)
                                tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 2L)
                                tracker.onAudioTrackPlaybackSample(2L)
                                tracker.recompute()
                            }
                        }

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
                    player.repeatMode = Player.REPEAT_MODE_ONE
                    player.setMediaItem(itemA)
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
            assertTrue("Repeat-one playback did not finish in 20s", endedLatch.await(20, TimeUnit.SECONDS))
            capturedError?.let { throw AssertionError("Repeat-one ExoPlayer failed: ${it.message}", it) }
            assertTrue("Expected MEDIA_ITEM_TRANSITION_REASON_REPEAT", sawRepeat)
            val obs = tracker.observation.value
            assertEquals(
                "Repeat-one occurrence 2 must finish with strict MATCH (samples=${obs.flacMd5SamplesVerified}/${obs.flacMd5ExpectedSamples})",
                SignalFlacIntegrityStatus.MATCH,
                obs.flacMd5Status,
            )
            assertEquals(311L, obs.flacMd5MediaEpoch)
            assertEquals("audio/flac", obs.observedStreamInputMime)
        } finally {
            val rel = CountDownLatch(1)
            mainHandler.post {
                playerRef?.release()
                PlayerDependencies.publishPlaybackEvidenceOccurrence(prevOccurrence)
                rel.countDown()
            }
            rel.await(5, TimeUnit.SECONDS)
            fileA.delete()
        }
    }
}
