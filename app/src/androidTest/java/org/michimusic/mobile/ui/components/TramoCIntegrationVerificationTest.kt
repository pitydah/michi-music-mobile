package org.michimusic.mobile.ui.components

import android.media.AudioDeviceInfo
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.MichiTestFixtureCleanup
import org.michimusic.mobile.playback.RemoteReceiverAckReceipt
import org.michimusic.mobile.playback.RtpEvidenceLiveness
import org.michimusic.mobile.playback.RtpSenderTelemetrySample
import org.michimusic.mobile.playback.SignalDestination
import org.michimusic.mobile.playback.SignalTruthRtpSessionLedger
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.UsbDacManager
import org.michimusic.player.Wave2Tier2UiControls
import org.michimusic.player.wave2.Wave2CodecEvidence
import org.michimusic.player.wave2.Wave2GaplessPcmStitcher
import org.michimusic.player.wave2.Wave2NativeGaplessTrimmer
import org.michimusic.player.wave2.Wave2PublicBluetoothProfileQuery
import org.michimusic.player.wave2.Wave2UsbHostClassifier
import org.michimusic.player.wave2.Wave2UsbHostEndpointFacts
import org.michimusic.player.wave2.Wave2UsbHostInterfaceFacts
import org.michimusic.player.wave2.Wave2WirelessSignalObservation
import org.michimusic.player.wave2.Wave2WirelessSignalPolicy
import org.michimusic.player.wave2.Wave2WirelessTransport

/**
 * MW-T13 R1.3 Tramo C API 31 runtime verification (non-mocked production owners):
 * - FMT10: Wave2NativeGaplessTrimmer exact delay/padding trim and flush reset.
 * - DIAG05/UI08: Tier2 controls stay fail-closed without independent MW2V provision.
 * - DIAG07: Public Bluetooth query safely returns null without hidden APIs/crashes.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TramoCIntegrationVerificationTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun fmt10NativeGaplessTrimmerTrimsExactFramesAndResetsOnFlush() {
        val trimmer = Wave2NativeGaplessTrimmer()
        val format = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
        trimmer.setTrimFrameCount(/* trimStartFrames= */ 2, /* trimEndFrames= */ 3)
        trimmer.configure(format)
        trimmer.flush()

        // 10 stereo PCM16 frames = 40 bytes; expect frames [2..6] (5 frames = 20 bytes).
        val input = ByteBuffer.allocateDirect(40).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 10) {
            input.putShort((100 + i).toShort())
            input.putShort((200 + i).toShort())
        }
        input.flip()
        trimmer.queueInput(input)
        trimmer.queueEndOfStream()

        val out = trimmer.output
        assertEquals(20, out.remaining())
        out.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(102.toShort(), out.short)
        assertEquals(202.toShort(), out.short)
        // Consume remainder through frame 6.
        for (i in 3..6) {
            assertEquals((100 + i).toShort(), out.short)
            assertEquals((200 + i).toShort(), out.short)
        }
        assertEquals(0, out.remaining())

        // Flush must clear state cleanly for subsequent streams.
        trimmer.flush()
        assertEquals(0, trimmer.output.remaining())
    }

    @Test
    fun ui08AndDiag05StayFailClosedWithoutIndependentMw2vProvision() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = runBlocking { Wave2Tier2UiControls.snapshot() }
        assertNotEquals(
            "Tier2 must never self-report HAL_CONFIRMED without MW2V provision",
            Wave2Tier2UiControls.Status.HAL_CONFIRMED,
            snapshot.status,
        )
        assertTrue(
            "Unexpected Tier2 status: ${snapshot.status}",
            snapshot.status == Wave2Tier2UiControls.Status.UNAVAILABLE ||
                snapshot.status == Wave2Tier2UiControls.Status.IDLE,
        )
        val manager = UsbDacManager(ctx)
        rule.setContent {
            MichiTheme {
                UsbDacMixerControls(
                    manager = manager,
                    routeStatus = AudioRouteStatus.Unknown("test_no_route"),
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun diag07PublicBluetoothQueryFailsClosedWithoutCrashOrHiddenApis() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val query = Wave2PublicBluetoothProfileQuery(ctx)
        assertNull(query.inspect(routeId = 0, routeType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) { true })
        assertNull(query.inspect(routeId = 999, routeType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) { true })
        assertNull(query.inspect(routeId = 999, routeType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) { false })
    }

    @Test
    fun r13_01_fixtureCleanupPersistsVerifiesReadbackAndClearsConfirmedGone() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val key = "r14_cleanup_verify_${System.nanoTime()}"
        val nonexistentUri = Uri.parse("content://media/external/audio/media/999999999")
        assertTrue(MichiTestFixtureCleanup.register(ctx, key, nonexistentUri))
        assertTrue(nonexistentUri.toString() in MichiTestFixtureCleanup.readLedger(ctx, key))

        val result = MichiTestFixtureCleanup.cleanup(ctx, key, "Music/MPXHost")
        assertTrue("Ledger commit + readback verification must succeed", result.ledgerCommitted)
        assertEquals(0, result.retained)
        assertTrue(MichiTestFixtureCleanup.readLedger(ctx, key).isEmpty())
    }

    @Test
    fun fmt10MultiTrackGaplessStitcherContinuityAndMedia3Transition() {
        // 1. Sample-accurate continuity across 2 distinct track occurrences with delay + padding.
        val stitcher = Wave2GaplessPcmStitcher(sampleRateHz = 44_100, channels = 1)
        val delay = 3
        val padding = 4
        val t1Body = 20
        val t2Body = 16
        val t1Raw = FloatArray(delay + t1Body + padding) { idx ->
            when {
                idx < delay -> -99f
                idx >= delay + t1Body -> -77f
                else -> (idx - delay + 1).toFloat()
            }
        }
        val t2Raw = FloatArray(delay + t2Body + padding) { idx ->
            when {
                idx < delay -> -88f
                idx >= delay + t2Body -> -66f
                else -> (t1Body + idx - delay + 1).toFloat()
            }
        }
        stitcher.beginTrack(Wave2GaplessPcmStitcher.Track("occ-1", 44_100, 1, delay, padding, true))
        val out1 = stitcher.push(t1Raw)
        assertTrue(stitcher.endTrack())
        stitcher.beginTrack(Wave2GaplessPcmStitcher.Track("occ-2", 44_100, 1, delay, padding, true))
        val out2 = stitcher.push(t2Raw)
        assertTrue(stitcher.endTrack())
        val tail = stitcher.finishStream()

        val joined = out1 + out2 + tail
        assertEquals(t1Body + t2Body, joined.size)
        for (i in joined.indices) {
            assertEquals("Continuous gapless ramp broken at frame $i", (i + 1).toFloat(), joined[i], 0f)
        }
        assertEquals(2L, stitcher.tracksCompleted)

        // 2. Real ExoPlayer consecutive 2-track local WAV transition (no stall, no error).
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val f1 = File(ctx.cacheDir, "fmt10-gapless-1.wav").apply { writeBytes(mono16Wav(44_100, 4410, 440.0)) }
        val f2 = File(ctx.cacheDir, "fmt10-gapless-2.wav").apply { writeBytes(mono16Wav(44_100, 4410, 880.0)) }
        try {
            val transitions = AtomicInteger(0)
            val done = CountDownLatch(1)
            val playError = AtomicReference<Throwable?>(null)
            var player: ExoPlayer? = null
            instrumentation.runOnMainSync {
                player = ExoPlayer.Builder(ctx)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(ctx))
                    .build().apply {
                        addListener(object : Player.Listener {
                            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                transitions.incrementAndGet()
                            }
                            override fun onPlaybackStateChanged(state: Int) {
                                if (state == Player.STATE_ENDED) done.countDown()
                            }
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                playError.set(error)
                                done.countDown()
                            }
                        })
                        setMediaItems(
                            listOf(
                                MediaItem.fromUri(Uri.fromFile(f1)),
                                MediaItem.fromUri(Uri.fromFile(f2)),
                            ),
                        )
                        volume = 0f
                        playWhenReady = true
                        prepare()
                    }
            }
            try {
                assertTrue("Gapless 2-item playback timed out", done.await(20, TimeUnit.SECONDS))
            } finally {
                instrumentation.runOnMainSync { player?.release() }
            }
            assertNull("Gapless playback error: ${playError.get()}", playError.get())
            assertTrue("Expected at least 2 media item transitions (0 and 1), got ${transitions.get()}", transitions.get() >= 2)
        } finally {
            f1.delete()
            f2.delete()
        }
    }

    @Test
    fun usbWirelessAndRtpPositiveOperationalContracts() {
        // USB Host UAC2 ISO-OUT classification
        val usbClass = Wave2UsbHostClassifier.classify(
            listOf(
                Wave2UsbHostInterfaceFacts(
                    interfaceClass = 1,
                    interfaceSubclass = 2,
                    interfaceProtocol = 0x20,
                    alternateSetting = 1,
                    endpoints = listOf(Wave2UsbHostEndpointFacts(transferType = 1, direction = 0)),
                ),
            ),
        )
        assertTrue(usbClass.advertisesUac2Protocol)
        assertTrue(usbClass.hasIsoOutCandidate)
        assertEquals(1, usbClass.isochronousOutputEndpoints)

        // DIAG07 positive wireless projection (system-negotiated vs unverified user declaration)
        val btSystem = Wave2WirelessSignalPolicy.describe(
            isLocal = true,
            input = Wave2WirelessSignalObservation(
                transport = Wave2WirelessTransport.A2DP,
                routeObserved = true,
                negotiatedCodec = "LDAC",
                codecEvidence = Wave2CodecEvidence.SYSTEM_NEGOTIATED,
            ),
        )
        assertTrue(btSystem.isBluetoothRoute)
        assertEquals("LDAC", btSystem.codecLabel)
        assertFalse("System state alone must not claim external physical measurement", btSystem.isCodecVerified)

        val btUserGuess = Wave2WirelessSignalPolicy.describe(
            isLocal = true,
            input = Wave2WirelessSignalObservation(
                transport = Wave2WirelessTransport.A2DP,
                routeObserved = true,
                negotiatedCodec = "LDAC",
                codecEvidence = Wave2CodecEvidence.USER_DECLARED,
            ),
        )
        assertEquals("Códec negociado no observable", btUserGuess.codecLabel)

        // RTP05 / RTP06 positive receiver ACK acceptance vs stale/epoch-mismatch rejection
        val now = 10_000L
        val sender = RtpSenderTelemetrySample("sess-1", 7L, 0x1234L, 120L, now - 400L, true)
        val validAck = RemoteReceiverAckReceipt("sess-1", 42L, 0x1234L, 118L, 48_000, now - 300L, true)
        val okEval = SignalTruthRtpSessionLedger.evaluate(
            SignalDestination.MICHI_STREAM, "sess-1", 7L, 0x1234L, 42L, sender, validAck, now,
        )
        assertEquals(RtpEvidenceLiveness.OBSERVED, okEval.senderLiveness)
        assertEquals(RtpEvidenceLiveness.OBSERVED, okEval.receiverLiveness)
        assertEquals(RtpEvidenceLiveness.UNKNOWN, okEval.remoteDacLiveness)

        val wrongOccAck = validAck.copy(occurrenceId = 41L)
        val staleEval = SignalTruthRtpSessionLedger.evaluate(
            SignalDestination.MICHI_STREAM, "sess-1", 7L, 0x1234L, 42L, sender, wrongOccAck, now,
        )
        assertEquals(RtpEvidenceLiveness.UNKNOWN, staleEval.receiverLiveness)

        val expiredEval = SignalTruthRtpSessionLedger.evaluate(
            SignalDestination.MICHI_STREAM, "sess-1", 7L, 0x1234L, 42L, sender, validAck, now + 5_000L,
        )
        assertEquals(RtpEvidenceLiveness.STALE, expiredEval.receiverLiveness)
    }

    private fun mono16Wav(sampleRate: Int, frames: Int, freqHz: Double): ByteArray {
        val dataSize = frames * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (i in 0 until frames) {
            val v = (kotlin.math.sin(2.0 * Math.PI * freqHz * i / sampleRate) * 12_000.0).toInt().toShort()
            buf.putShort(v)
        }
        return buf.array()
    }
}
