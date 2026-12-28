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

    /**
     * R45-01: Local controlled HTTP server test proving ExoPlayer + Wave2PrecisionCodecAudioRenderer +
     * SignalTruthObservedStreamMimeTracker + SignalTruthRemoteSourceTriangulator detect silent WAV
     * substitution and never upgrade unconfirmed FLAC to DIRECT_PLAY_VERIFIED.
     */
    @Test
    fun r45_localHttpServerStreamingTruthVerifiesFormatAndRejectsSilentTranscode() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainHandler = Handler(Looper.getMainLooper())
        val flacFile = buildRealFlac16Stereo(File(ctx.cacheDir, "r45_http_flac.flac"), blocks = 6)
        val wavFile = File(ctx.cacheDir, "r45_http_wav.wav")
        val fs = 48_000
        val frames = fs / 2
        val dataBytes = frames * 4
        val wavHeader = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2)
            putInt(fs); putInt(fs * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(dataBytes)
        }.array()
        val wavPcm = java.nio.ByteBuffer.allocate(dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (n in 0 until frames) {
            val s = (0.25 * sin(2.0 * PI * 1000.0 * n / fs) * 32767.0).toInt().toShort()
            wavPcm.putShort(s); wavPcm.putShort(s)
        }
        wavFile.outputStream().use { it.write(wavHeader); it.write(wavPcm.array()) }

        val flacBytes = flacFile.readBytes()
        val wavBytes = wavFile.readBytes()
        val server = java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serve = java.util.concurrent.atomic.AtomicBoolean(true)
        val httpThread = Thread {
            while (serve.get()) {
                val sock = try { server.accept() } catch (_: Throwable) { break }
                try {
                    val reader = java.io.BufferedReader(java.io.InputStreamReader(sock.getInputStream()))
                    val reqLine = reader.readLine().orEmpty()
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                    }
                    val isWav = reqLine.contains("/substituted")
                    val body = if (isWav) wavBytes else flacBytes
                    val mime = if (isWav) "audio/wav" else "audio/flac"
                    val headers = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    val out = sock.getOutputStream()
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    out.write(body)
                    out.flush()
                } catch (_: Throwable) {
                } finally {
                    try { sock.close() } catch (_: Throwable) {}
                }
            }
        }
        httpThread.isDaemon = true
        httpThread.start()

        val prevOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        data class HttpResult(
            val mime: String?,
            val httpContentType: String?,
            val inRate: Int,
            val inBits: Int,
            val verdict: RemoteSourceTruthVerdict,
        )
        fun playRemote(path: String, epoch: Long, queueId: String, catalogFormat: String = "flac"): HttpResult {
            val observer = Wave2PostDspPcmObserver(elapsedClockMs = { SystemClock.elapsedRealtime() })
            val tracker = SignalTruthTracker(
                elapsedClockMs = { SystemClock.elapsedRealtime() },
                postDspPcmObserver = observer,
            )
            val ended = CountDownLatch(1)
            var err: Throwable? = null
            var playerRef: ExoPlayer? = null
            var observedMime: String? = null
            var observedHttpMime: String? = null
            var observedInRate = 0
            var observedInBits = 0
            val url = "http://127.0.0.1:$port$path"
            val track = Track(
                id = "http-$epoch", title = "HTTP", artist = "Test", album = "R45",
                format = catalogFormat, bitrate = 1411, sampleRate = 48_000, channels = 2,
                filepath = url, source = TrackSource.STREAMING, sourceId = "http-srv",
            )
            val extras = android.os.Bundle().apply {
                putString(PlaybackMediaMetadata.EXTRA_TRACK_ID, track.id)
                putString(PlaybackMediaMetadata.EXTRA_SOURCE_ID, track.sourceId)
                putString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID, queueId)
            }
            val item = MediaItem.Builder()
                .setUri(Uri.parse(url))
                .setMediaId(track.id)
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build())
                .build()
            try {
                val setup = CountDownLatch(1)
                mainHandler.post {
                    try {
                        val sink = DefaultAudioSink.Builder(ctx).setAudioProcessors(arrayOf(observer)).build()
                        val rf = RenderersFactory { h, _, l, _, _ ->
                            arrayOf(
                                Wave2PrecisionCodecAudioRenderer(ctx, MediaCodecSelector.DEFAULT, h, l, sink).also { r ->
                                    tracker.attachFlacMd5Verifier(r.flacMd5Verifier)
                                    tracker.attachObservedStreamMimeTracker(r.observedStreamMimeTracker)
                                },
                            )
                        }
                        val player = ExoPlayer.Builder(ctx, rf)
                            .setMediaSourceFactory(
                                Wave2CueExactMediaSourceFactory(
                                    context = ctx,
                                    onHttpResponseContentType = { uri, ct ->
                                        tracker.onHttpResponseContentTypeObserved(uri, ct)
                                    },
                                ),
                            )
                            .build()
                        playerRef = player
                        PlayerDependencies.publishPlaybackEvidenceOccurrence(
                            SignalTruthPlaybackOccurrence("e2e-http", epoch, queueId, track.id, track.sourceId),
                        )
                        tracker.onMediaItemTransitionPending(track.id, epoch, "e2e-http", queueId)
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
                                    val obs = tracker.observation.value
                                    observedMime = obs.observedStreamInputMime
                                    observedHttpMime = obs.observedHttpResponseContentType
                                    observedInRate = obs.observedStreamInputSampleRateHz
                                    observedInBits = obs.observedStreamInputBitDepth
                                    ended.countDown()
                                }
                            }
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                err = error
                                ended.countDown()
                            }
                        })
                        player.setMediaItem(item)
                        player.prepare()
                        player.play()
                    } catch (t: Throwable) {
                        err = t
                        ended.countDown()
                    } finally {
                        setup.countDown()
                    }
                }
                assertTrue("HTTP setup timed out", setup.await(10, TimeUnit.SECONDS))
                assertTrue("HTTP playback timed out", ended.await(20, TimeUnit.SECONDS))
                err?.let { throw AssertionError("HTTP playback error: ${it.message}", it) }
                val verdict = SignalTruthRemoteSourceTriangulator.evaluate(
                    RemoteSourceTriangulationInput(
                        protocol = RemoteServerProtocol.UNKNOWN_REMOTE,
                        catalogFormatTag = catalogFormat,
                        catalogSampleRateHz = 48_000,
                        catalogBitDepth = 16,
                        serverDeclaredDirectPlay = null,
                        httpResponseContentType = observedHttpMime,
                        media3ObservedMime = observedMime,
                        media3ObservedSampleRateHz = 48_000,
                        media3ObservedBitDepth = 16,
                        encodedInputSampleRateHz = observedInRate.takeIf { it > 0 },
                        encodedInputBitDepth = observedInBits.takeIf { it > 0 },
                    ),
                )
                return HttpResult(observedMime, observedHttpMime, observedInRate, observedInBits, verdict)
            } finally {
                val rel = CountDownLatch(1)
                mainHandler.post { playerRef?.release(); rel.countDown() }
                rel.await(5, TimeUnit.SECONDS)
            }
        }

        try {
            val resFlac = playRemote("/stream.flac", 401L, "q-http-1", catalogFormat = "flac")
            assertEquals("audio/flac", resFlac.mime)
            assertEquals("audio/flac", resFlac.httpContentType)
            assertEquals(48_000, resFlac.inRate)
            assertEquals(16, resFlac.inBits)
            assertEquals(RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, resFlac.verdict.deliveryKind)

            // R45-AUD03: FLAC catalog observing raw PCM stays unattributed (never blames server blindly)
            val resFlacAsWav = playRemote("/substituted", 402L, "q-http-2", catalogFormat = "flac")
            assertEquals("audio/raw", resFlacAsWav.mime)
            assertEquals(RemotePlayDeliveryKind.LOCAL_OR_UNATTRIBUTED_DISCREPANCY, resFlacAsWav.verdict.deliveryKind)

            // R45-AUD03: WAV catalog observing raw PCM is compatible with PCM extraction
            val resWavOk = playRemote("/substituted", 403L, "q-http-3", catalogFormat = "wav")
            assertEquals("audio/raw", resWavOk.mime)
            assertEquals(RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, resWavOk.verdict.deliveryKind)
        } finally {
            serve.set(false)
            try { server.close() } catch (_: Throwable) {}
            PlayerDependencies.publishPlaybackEvidenceOccurrence(prevOccurrence)
            flacFile.delete()
            wavFile.delete()
        }
    }

    /**
     * R45-02: Real ExoPlayer gapless queue `[A, A]` (same FLAC file, distinct queue entries
     * and windowSequenceNumbers) verifies isolated strict FLAC MD5 MATCH and observed MIME
     * on both occurrences.
     */
    @Test
    fun r45_duplicateQueueItemsIsolatedByWindowSequenceNumber() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainHandler = Handler(Looper.getMainLooper())
        val fileA = buildRealFlac16Stereo(File(ctx.cacheDir, "r45_dup_a.flac"), blocks = 6)
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { SystemClock.elapsedRealtime() })
        val tracker = SignalTruthTracker(
            elapsedClockMs = { SystemClock.elapsedRealtime() },
            postDspPcmObserver = observer,
        )
        val endedLatch = CountDownLatch(1)
        var capturedError: Throwable? = null
        var playerRef: ExoPlayer? = null
        var sawSecondItem = false
        var firstStatus: SignalFlacIntegrityStatus? = null
        var firstEpoch = 0L
        val prevOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value

        val trackA = Track(
            id = "dup-a", title = "Dup A", artist = "Test", album = "R45",
            format = "flac", bitrate = 1536, sampleRate = 48_000, channels = 2,
            filepath = fileA.absolutePath, source = TrackSource.LOCAL, sourceId = "test",
        )
        fun itemFor(queueId: String): MediaItem {
            val extras = android.os.Bundle().apply {
                putString(PlaybackMediaMetadata.EXTRA_TRACK_ID, trackA.id)
                putString(PlaybackMediaMetadata.EXTRA_SOURCE_ID, trackA.sourceId)
                putString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID, queueId)
            }
            return MediaItem.Builder()
                .setUri(Uri.fromFile(fileA))
                .setMediaId(queueId)
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build())
                .build()
        }

        try {
            val setupLatch = CountDownLatch(1)
            mainHandler.post {
                try {
                    val sink = DefaultAudioSink.Builder(ctx).setAudioProcessors(arrayOf(observer)).build()
                    val rf = RenderersFactory { h, _, l, _, _ ->
                        arrayOf(
                            Wave2PrecisionCodecAudioRenderer(ctx, MediaCodecSelector.DEFAULT, h, l, sink).also { r ->
                                tracker.attachFlacMd5Verifier(r.flacMd5Verifier)
                                tracker.attachObservedStreamMimeTracker(r.observedStreamMimeTracker)
                            },
                        )
                    }
                    val player = ExoPlayer.Builder(ctx, rf).build()
                    playerRef = player

                    PlayerDependencies.publishPlaybackEvidenceOccurrence(
                        SignalTruthPlaybackOccurrence("e2e-dup", 320L, "q-dup-1", trackA.id, trackA.sourceId),
                    )
                    tracker.onMediaItemTransitionPending(trackA.id, 320L, "e2e-dup", "q-dup-1")
                    tracker.onTrackFileMetadata(trackA, null, 320L)
                    tracker.setPlaybackActive(true)
                    observer.beginMediaEpoch(320L)
                    tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 320L, 1L)
                    tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 1L)
                    tracker.onAudioTrackPlaybackSample(1L)

                    player.addListener(object : Player.Listener {
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            if (mediaItem?.mediaId == "q-dup-2" && !sawSecondItem) {
                                sawSecondItem = true
                                tracker.recompute()
                                firstStatus = tracker.observation.value.flacMd5Status
                                firstEpoch = tracker.observation.value.flacMd5MediaEpoch

                                PlayerDependencies.publishPlaybackEvidenceOccurrence(
                                    SignalTruthPlaybackOccurrence("e2e-dup", 321L, "q-dup-2", trackA.id, trackA.sourceId),
                                )
                                tracker.onMediaItemTransitionPending(trackA.id, 321L, "e2e-dup", "q-dup-2")
                                tracker.onTrackFileMetadata(trackA, null, 321L)
                                observer.beginMediaEpoch(321L)
                                tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 321L, 2L)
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
                    player.setMediaItems(listOf(itemFor("q-dup-1"), itemFor("q-dup-2")))
                    player.prepare()
                    player.play()
                } catch (t: Throwable) {
                    capturedError = t
                    endedLatch.countDown()
                } finally {
                    setupLatch.countDown()
                }
            }
            assertTrue("Duplicate setup timed out", setupLatch.await(10, TimeUnit.SECONDS))
            assertTrue("Duplicate [A, A] playback timed out", endedLatch.await(20, TimeUnit.SECONDS))
            capturedError?.let { throw AssertionError("Duplicate [A, A] ExoPlayer failed: ${it.message}", it) }
            assertTrue("Expected transition to q-dup-2", sawSecondItem)
            assertEquals("First occurrence must preserve MATCH", SignalFlacIntegrityStatus.MATCH, firstStatus)
            assertEquals(320L, firstEpoch)
            val obs2 = tracker.observation.value
            assertEquals(
                "Second occurrence must finish with strict MATCH (samples=${obs2.flacMd5SamplesVerified}/${obs2.flacMd5ExpectedSamples})",
                SignalFlacIntegrityStatus.MATCH,
                obs2.flacMd5Status,
            )
            assertEquals(321L, obs2.flacMd5MediaEpoch)
            assertEquals("audio/flac", obs2.observedStreamInputMime)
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
