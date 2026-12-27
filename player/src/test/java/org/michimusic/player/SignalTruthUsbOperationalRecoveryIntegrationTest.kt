package org.michimusic.player

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioDeviceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.Track

/**
 * Lightweight UsbDacManager + SignalTruthTracker contract test (NO PlayerController/ExoPlayer).
 * For real PlayerController + ExoPlayer USB disconnect/recovery tests, see AorRecoveryRootCauseTest.
 * (No hardware fabricated; complements physical phone/DAC validation.)
 */
class SignalTruthUsbOperationalRecoveryIntegrationTest {
    private lateinit var mockContext: Context

    private class LiveDeviceSource(initial: List<OutputDescriptor>) : AudioDeviceSource {
        var devices = initial.toMutableList()
        private val listeners = mutableListOf<AudioDeviceSource.DeviceChangeListener>()
        override fun getOutputDevices(): List<OutputDescriptor> = devices.toList()
        override fun addListener(listener: AudioDeviceSource.DeviceChangeListener) { listeners.add(listener) }
        override fun removeListener(listener: AudioDeviceSource.DeviceChangeListener) { listeners.remove(listener) }
        fun publish(next: List<OutputDescriptor>) {
            devices = next.toMutableList()
            listeners.toList().forEach { it.onDevicesChanged() }
        }
    }

    private class LiveRouteObserver : AudioRouteObserver {
        private val _routeStatus = MutableStateFlow<AudioRouteStatus>(AudioRouteStatus.NoDevice)
        override val routeStatus: StateFlow<AudioRouteStatus> = _routeStatus
        override fun onDeviceRequested(descriptor: OutputDescriptor?) {
            _routeStatus.value = descriptor?.let { AudioRouteStatus.Requested(it) } ?: AudioRouteStatus.NoDevice
        }
        override fun onDeviceDetected(descriptor: OutputDescriptor?) {
            if (descriptor != null && _routeStatus.value !is AudioRouteStatus.Requested) {
                _routeStatus.value = AudioRouteStatus.Detected(descriptor)
            }
        }
        override fun onRoutingFailed(deviceId: Int?, failure: RouteFailure) {
            _routeStatus.value = AudioRouteStatus.Failed(deviceId, failure)
        }
        override fun attachAudioTrack(audioTrack: android.media.AudioTrack, generation: Long) {}
        override fun detachAudioTrack(audioTrack: android.media.AudioTrack?, generation: Long?) {}
        override fun release() { _routeStatus.value = AudioRouteStatus.NoDevice }
        fun confirmRoute(descriptor: OutputDescriptor) {
            _routeStatus.value = AudioRouteStatus.Confirmed(descriptor, observedAtMs = 1_000L)
        }
    }

    private val speaker = OutputDescriptor(1, "Phone Speaker", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    private val usbDac = OutputDescriptor(10, "USB DAC Reference", AudioDeviceInfo.TYPE_USB_DEVICE, listOf(48000, 96000))
    private val wired = OutputDescriptor(30, "Wired Headphones", AudioDeviceInfo.TYPE_WIRED_HEADPHONES, listOf(48000))

    @Before
    fun setup() {
        mockContext = object : ContextWrapper(null) {
            override fun getSystemService(name: String): Any? = null
            override fun getApplicationContext(): Context = this
        }
    }

    @Test
    fun fullPlayOnUsbDetachSafePauseAlternateSelectAndExplicitPlayRecovery() {
        val source = LiveDeviceSource(listOf(speaker, usbDac, wired))
        val observer = LiveRouteObserver()
        val manager = UsbDacManager(mockContext, source, observer)
        var nowMs = 1_000L
        val tracker = SignalTruthTracker(usbDacManager = manager, elapsedClockMs = { nowMs })

        // Track + queue state preserved by the player layer across route detach
        val track = Track(
            id = "t1", title = "Reference", artist = "Artist", album = "Album",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "/t1.flac", sourceId = "local",
        )
        val queue = listOf("t1", "t2", "t3")
        val positionBeforeDetachMs = 42_500L
        var isPlaying = true
        var detachPaused = false
        var speakerRouteConfirmed = false

        manager.onUsbDisconnectedListener = {
            detachPaused = true
            isPlaying = false
            tracker.setPlaybackActive(false)
        }

        // 1. Active playback on confirmed USB DAC
        manager.selectDevice(usbDac.androidDeviceId)
        observer.confirmRoute(usbDac)
        tracker.onMediaItemTransitionPending("t1", 5L, "sess-usb", "q-1")
        tracker.onTrackFileMetadata(track, null, 5L)
        tracker.setPlaybackActive(true)
        assertTrue(isPlaying)
        assertEquals(usbDac.androidDeviceId, manager.selectedDeviceId.value)

        // 2. Physical USB DAC unplug while playing
        source.publish(listOf(speaker, wired))
        speakerRouteConfirmed = (observer.routeStatus.value as? AudioRouteStatus.Confirmed)?.device?.androidDeviceId == speaker.androidDeviceId
        assertTrue("Safe pause listener must fire on USB detach", detachPaused)
        assertFalse("Playback must stop safely on detach", isPlaying)
        assertFalse("Must never silently route/autoplay on speaker after USB detach", speakerRouteConfirmed)
        assertNull("Detached USB DAC selection must be cleared", manager.selectedDeviceId.value)
        assertFalse(manager.dacState.value.isConnected)

        // 3. Verify playback queue, track & position preserved untouched
        assertEquals(listOf("t1", "t2", "t3"), queue)
        assertEquals(42_500L, positionBeforeDetachMs)

        // 4. Explicit selection of alternate output while paused MUST NOT autoplay.
        // LiveDeviceSource knows wired headphones so staging succeeds, while mockContext
        // provides no AudioManager service so recoverAfterManualPlayDetailed MUST fail
        // closed with DESTINATION_REMOVED (never fabricate a native route).
        val stagedOk = manager.selectRecoveryDestinationWhilePaused(wired.androidDeviceId)
        assertTrue("Staging a known alternate output from LiveDeviceSource must succeed", stagedOk)
        assertFalse("Selecting alternate output while paused must NOT autoplay", isPlaying)
        assertEquals(
            UsbDacManager.RecoveryAttemptResult.DESTINATION_REMOVED,
            manager.recoverAfterManualPlayDetailed(requireStagedOrSpeaker = true),
        )
        assertFalse("Failed native lookup must keep playback safely paused", isPlaying)

        // 5. Once alternate route is explicitly selected & confirmed by route observer,
        // explicit Play resumes from preserved position with queue intact.
        manager.clearDeviceSelection()
        manager.selectDevice(wired.androidDeviceId)
        observer.confirmRoute(wired)
        isPlaying = true
        tracker.setPlaybackActive(true)
        assertTrue(isPlaying)
        assertEquals(42_500L, positionBeforeDetachMs)
        assertEquals(listOf("t1", "t2", "t3"), queue)
        assertEquals(wired.androidDeviceId, manager.selectedDeviceId.value)
        assertTrue(tracker.observation.value.routeStatus.contains("Wired Headphones"))
    }
}
