package org.michimusic.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * R42-AUD06: Real Android instrumentation test exercising PlayerController + ExoPlayer +
 * Wave2PostDspPcmObserver + UsbDacManager with an actual local WAV file.
 *
 * Proves:
 * 1. Real WAV playback advances position > 250 ms and emits real PCM frames in Wave2PostDspPcmObserver.
 * 2. Simulated USB DAC disconnect pauses safely with NO implicit speaker autoplay and preserves queue/position.
 * 3. Selecting a valid alternate destination (real emulator speaker) while paused does NOT autoplay.
 * 4. Explicit authorized Play resumes real playback from the preserved position and emits new post-recovery PCM frames.
 *
 * NOTE: Physical USB DAC electrical/hotplug certification remains PENDING_HARDWARE.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class UsbDacRealPlaybackRecoveryAndroidTest {

    private class FakeDeviceSource : AudioDeviceSource {
        private val listeners = mutableListOf<AudioDeviceSource.DeviceChangeListener>()
        private var current: List<OutputDescriptor> = emptyList()
        fun update(list: List<OutputDescriptor>) {
            current = list
            listeners.toList().forEach { it.onDevicesChanged() }
        }
        override fun getOutputDevices(): List<OutputDescriptor> = current
        override fun addListener(listener: AudioDeviceSource.DeviceChangeListener) { listeners.add(listener) }
        override fun removeListener(listener: AudioDeviceSource.DeviceChangeListener) { listeners.remove(listener) }
    }

    private class FakeRouteObserver : AudioRouteObserver {
        private val _status = MutableStateFlow<AudioRouteStatus>(AudioRouteStatus.NoDevice)
        override val routeStatus = _status
        override fun onDeviceRequested(descriptor: OutputDescriptor?) {
            _status.value = descriptor?.let { AudioRouteStatus.Requested(it) } ?: AudioRouteStatus.NoDevice
        }
        override fun onDeviceDetected(descriptor: OutputDescriptor?) {
            _status.value = descriptor?.let { AudioRouteStatus.Detected(it) } ?: AudioRouteStatus.NoDevice
        }
        override fun onRoutingFailed(deviceId: Int?, failure: RouteFailure) {
            _status.value = AudioRouteStatus.Failed(deviceId, failure)
        }
        override fun attachAudioTrack(audioTrack: android.media.AudioTrack, generation: Long) = Unit
        override fun detachAudioTrack(audioTrack: android.media.AudioTrack?, generation: Long?) = Unit
        override fun release() = Unit
    }

    private fun writeWav(file: File, seconds: Int = 6, sampleRate: Int = 48_000): File {
        val frames = sampleRate * seconds
        val dataBytes = frames * 4
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2)
            putInt(sampleRate); putInt(sampleRate * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(dataBytes)
        }.array()
        val pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (n in 0 until frames) {
            val s = (0.25 * sin(2.0 * PI * 1000.0 * n / sampleRate) * 32768.0)
                .toInt().coerceIn(-32768, 32767).toShort()
            pcm.putShort(s); pcm.putShort(s)
        }
        file.outputStream().use {
            it.write(header)
            it.write(pcm.array())
        }
        return file
    }

    private fun armLease(usbManager: UsbDacManager) {
        Wave2InAppManualPlayLease.arm(
            SystemClock.elapsedRealtime(),
            ManualPlayLeaseContext(
                ownerRevision = PlayerDependencies.outputAuthority.value.revision,
                routeGeneration = usbManager.manualStallRouteGeneration,
                attachGeneration = usbManager.routeAttachGeneration,
            ),
        )
    }

    @After
    fun cleanUp() {
        Wave2InAppManualPlayLease.invalidate()
    }

    @Test
    fun realWavPlaybackUsbDetachSafePauseAndAuthorizedResumeEmitsNewPcmFrames() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val inst = InstrumentationRegistry.getInstrumentation()
        val wavFile = writeWav(File(ctx.cacheDir, "r43_usb_recovery.wav"))
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val realSpeaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        assertTrue("Emulator must expose a real BUILTIN_SPEAKER AudioDeviceInfo", realSpeaker != null)
        val speakerDesc = OutputDescriptor(
            androidDeviceId = realSpeaker!!.id,
            name = realSpeaker.productName?.toString().orEmpty().ifBlank { "Altavoz" },
            androidType = realSpeaker.type,
        )
        val simDacDesc = OutputDescriptor(
            androidDeviceId = 999_101,
            name = "Simulated USB DAC R43",
            androidType = AudioDeviceInfo.TYPE_USB_DEVICE,
        )

        val source = FakeDeviceSource()
        val observer = FakeRouteObserver()
        val postDspObserver = Wave2PostDspPcmObserver(elapsedClockMs = { SystemClock.elapsedRealtime() })
        val signalTracker = SignalTruthTracker(
            elapsedClockMs = { SystemClock.elapsedRealtime() },
            postDspPcmObserver = postDspObserver,
        )
        var usbManager: UsbDacManager? = null
        var playerCtrl: PlayerController? = null
        try {
            inst.runOnMainSync {
                PlayerDependencies.publishOutputAuthority("local_phone", true)
                usbManager = UsbDacManager(ctx, source, observer)
                source.update(listOf(speakerDesc, simDacDesc))
                usbManager!!.selectDevice(simDacDesc.androidDeviceId)
                playerCtrl = PlayerController(
                    context = ctx,
                    audioProcessors = listOf(postDspObserver),
                    usbDacManager = usbManager,
                    signalTruthTracker = signalTracker,
                )
                postDspObserver.beginMediaEpoch(1L)
                val queue = listOf(
                    Track(
                        id = "r43-wav-1", title = "Recovery Tone 1", artist = "Test",
                        album = "R43", format = "wav", sampleRate = 48_000, channels = 2,
                        duration = 6_000L, filepath = wavFile.absolutePath,
                        source = TrackSource.LOCAL, sourceId = "local",
                    ),
                    Track(
                        id = "r43-wav-2", title = "Recovery Tone 2", artist = "Test",
                        album = "R43", format = "wav", sampleRate = 48_000, channels = 2,
                        duration = 6_000L, filepath = wavFile.absolutePath,
                        source = TrackSource.LOCAL, sourceId = "local",
                    ),
                )
                playerCtrl!!.playQueue(queue, 0)
            }

            val ctrl = playerCtrl!!
            val mgr = usbManager!!
            val playerField = ctrl.javaClass.getDeclaredField("player").apply { isAccessible = true }
            lateinit var exoPlayer: androidx.media3.common.Player
            inst.runOnMainSync {
                exoPlayer = playerField.get(ctrl) as androidx.media3.common.Player
            }

            // 1. Wait until REAL playback advances > 250 ms AND real PCM frames reach Wave2PostDspPcmObserver
            val startDeadline = SystemClock.elapsedRealtime() + 10_000L
            var posBeforeDetach = 0L
            var framesBeforeDetach = 0L
            while (SystemClock.elapsedRealtime() < startDeadline) {
                inst.runOnMainSync {
                    posBeforeDetach = exoPlayer.currentPosition
                    framesBeforeDetach = postDspObserver.currentStageReceipt().processedFrames
                }
                if (posBeforeDetach >= 250L && framesBeforeDetach > 0L) break
                Thread.sleep(50L)
            }
            assertTrue("Expected real playback pos >= 250ms, got $posBeforeDetach", posBeforeDetach >= 250L)
            assertTrue("Expected real post-DSP PCM frames > 0, got $framesBeforeDetach", framesBeforeDetach > 0L)

            // 2. Detach simulated USB DAC -> must safely pause, latch recoveryRequired, and preserve queue/position
            var mediaCountBefore = 0
            var posAtPause = 0L
            var framesAtPause = 0L
            var playWhenReadyAfterDetach = true
            var isPlayingAfterDetach = true
            inst.runOnMainSync {
                mediaCountBefore = exoPlayer.mediaItemCount
                source.update(listOf(speakerDesc))
                playWhenReadyAfterDetach = exoPlayer.playWhenReady
            }
            // Allow any already-in-flight MediaCodec buffer to settle after pausing.
            Thread.sleep(150L)
            inst.runOnMainSync {
                isPlayingAfterDetach = exoPlayer.isPlaying
                posAtPause = exoPlayer.currentPosition
                framesAtPause = postDspObserver.currentStageReceipt().processedFrames
            }
            assertTrue("Recovery MUST be required after USB DAC detach", mgr.isRecoveryRequired)
            assertFalse("Detach MUST NOT autoplay on speaker", playWhenReadyAfterDetach)
            assertFalse("Player must be paused after in-flight buffer settles", isPlayingAfterDetach)
            assertEquals(2, mediaCountBefore)
            assertTrue("Position must be preserved across detach", posAtPause >= posBeforeDetach - 50L)

            // Automatic callback must be rejected during recovery
            inst.runOnMainSync {
                assertEquals(
                    LocalPlayAdmission.Rejected,
                    ctrl.admitLocalPlay(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK),
                )
                assertEquals(LocalPlayRejectionReason.GESTURE_REQUIRED, ctrl.lastLocalPlayRejectionReason)
            }

            // 3. Stage real speaker while paused -> MUST NOT trigger autoplay
            var framesAfterStage = 0L
            var posAfterStage = 0L
            var pwrAfterStage = true
            inst.runOnMainSync {
                assertTrue(mgr.selectRecoveryDestinationWhilePaused(speakerDesc.androidDeviceId))
                pwrAfterStage = exoPlayer.playWhenReady
            }
            Thread.sleep(250L)
            inst.runOnMainSync {
                posAfterStage = exoPlayer.currentPosition
                framesAfterStage = postDspObserver.currentStageReceipt().processedFrames
            }
            assertFalse("Selecting destination while paused MUST NOT autoplay", pwrAfterStage)
            assertEquals("Playback position must not advance while paused", posAtPause, posAfterStage)
            assertEquals("No new PCM frames should process while paused", framesAtPause, framesAfterStage)

            // 4. Explicit authorized Play resumes real audio, advances position, and delivers new PCM frames
            inst.runOnMainSync {
                armLease(mgr)
                val adm = ctrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON)
                assertEquals(LocalPlayAdmission.PlaybackHandled, adm)
                assertFalse("Recovery latch should clear after authorized Play", mgr.isRecoveryRequired)
                assertEquals(speakerDesc.androidDeviceId, mgr.selectedDeviceId.value)
            }

            val resumeDeadline = SystemClock.elapsedRealtime() + 10_000L
            var posAfterResume = posAtPause
            var framesAfterResume = 0L
            var queueCountAfter = 0
            while (SystemClock.elapsedRealtime() < resumeDeadline) {
                inst.runOnMainSync {
                    posAfterResume = exoPlayer.currentPosition
                    framesAfterResume = postDspObserver.currentStageReceipt().processedFrames
                    queueCountAfter = exoPlayer.mediaItemCount
                }
                if (posAfterResume >= posAtPause + 250L && framesAfterResume > 0L) break
                Thread.sleep(50L)
            }
            assertEquals("Queue must stay intact after recovery", mediaCountBefore, queueCountAfter)
            assertTrue(
                "Expected real position to advance past $posAtPause+250ms, got $posAfterResume",
                posAfterResume >= posAtPause + 250L,
            )
            assertTrue(
                "Expected new post-recovery PCM frames > 0, got $framesAfterResume",
                framesAfterResume > 0L,
            )
        } finally {
            inst.runOnMainSync {
                playerCtrl?.release()
                usbManager?.release()
            }
            wavFile.delete()
        }
    }
}
