package org.michimusic.player

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AorRecoveryRootCauseTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var appContext: Context
    private lateinit var usbContext: Context
    private lateinit var mockAudioManager: AudioManager
    private lateinit var source: FakeDeviceSource
    private lateinit var observer: FakeRouteObserver
    private lateinit var usbManager: UsbDacManager
    private lateinit var playerCtrl: PlayerController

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

    private fun nativeDevice(id: Int, type: Int): AudioDeviceInfo = mockk(relaxed = true) {
        every { this@mockk.id } returns id
        every { this@mockk.type } returns type
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        appContext = ApplicationProvider.getApplicationContext()
        mockAudioManager = mockk(relaxed = true)
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns emptyArray()
        usbContext = object : ContextWrapper(appContext) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.AUDIO_SERVICE) mockAudioManager else super.getSystemService(name)
        }
        source = FakeDeviceSource()
        observer = FakeRouteObserver()
        usbManager = UsbDacManager(usbContext, source, observer)
        PlayerDependencies.publishOutputAuthority("local_phone", true)
        playerCtrl = PlayerController(context = appContext, usbDacManager = usbManager)
    }

    @After
    fun tearDown() {
        Wave2InAppManualPlayLease.invalidate()
        playerCtrl.release()
        usbManager.release()
        Dispatchers.resetMain()
    }

    private fun armLease() {
        Wave2InAppManualPlayLease.arm(
            android.os.SystemClock.elapsedRealtime(),
            ManualPlayLeaseContext(
                ownerRevision = PlayerDependencies.outputAuthority.value.revision,
                routeGeneration = usbManager.manualStallRouteGeneration,
                attachGeneration = usbManager.routeAttachGeneration,
            ),
        )
    }

    @Test
    fun `empty device inventory never fabricates synthetic id 1 speaker`() {
        source.update(emptyList())
        assertTrue(usbManager.outputDevices.value.isEmpty())
    }

    @Test
    fun `admitLocalPlay with armed lease executes recovery transaction instead of bypassing`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz del teléfono", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val dacDesc = OutputDescriptor(101, "USB-Audio · HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
        source.update(listOf(speakerDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-1", title = "AOR Test", filepath = "http://fake.local/a.mp3", duration = 30_000L)),
            0,
        )

        // Detach HA01 -> recoveryRequired = true, safe pause
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        assertTrue(usbManager.isRecoveryRequired)

        // One human tap arms the lease and calls admitLocalPlay.
        // Previously, admitLocalPlay returned Allowed without calling onAuthorizedSensitivePlayResult,
        // causing the listener to fail recovery and reject playback!
        armLease()
        val admission = playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(LocalPlayAdmission.PlaybackHandled, admission)
        assertFalse(usbManager.isRecoveryRequired)
        assertEquals(speakerDesc.androidDeviceId, usbManager.selectedDeviceId.value)
        assertNull(playerCtrl.lastLocalPlayRejectionReason)
        val playerField = playerCtrl.javaClass.getDeclaredField("player").apply { isAccessible = true }
        val exoPlayer = playerField.get(playerCtrl) as androidx.media3.common.Player
        assertTrue("onPlayWhenReadyChanged must NOT re-pause after authorized recovery", exoPlayer.playWhenReady)
    }

    @Test
    fun `admitLocalPlay with no eligible destination rejects with NO_MEDIA_DESTINATION`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
        source.update(listOf(speakerDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-2", title = "AOR Empty", filepath = "http://fake.local/b.mp3", duration = 30_000L)),
            0,
        )

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns emptyArray()
        source.update(emptyList())
        assertTrue(usbManager.isRecoveryRequired)

        armLease()
        val admission = playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON)
        assertEquals(LocalPlayAdmission.Rejected, admission)
        assertEquals(LocalPlayRejectionReason.NO_MEDIA_DESTINATION, playerCtrl.lastLocalPlayRejectionReason)
        assertNotNull(playerCtrl.lastLocalPlayRejectionReason?.userMessageEs)
    }

    @Test
    fun `staging alternative recovery route while paused never autoplays and recovers to it`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-3", title = "AOR BT", filepath = "http://fake.local/c.mp3", duration = 30_000L)),
            0,
        )

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.isRecoveryRequired)

        // Staging BT while paused must keep recoveryRequired = true (no autoplay).
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))
        assertTrue(usbManager.isRecoveryRequired)
        assertEquals(btDesc.androidDeviceId, usbManager.selectedRecoveryDestinationId)
        assertEquals("Sony WH-1000XM5", usbManager.recoveryTargetDisplayName())

        // Remote-submix must be rejected as a recovery destination.
        val submix = OutputDescriptor(99, "remote-submix", AudioDeviceInfo.TYPE_REMOTE_SUBMIX)
        source.update(listOf(speakerDesc, btDesc, submix))
        assertFalse(usbManager.selectRecoveryDestinationWhilePaused(submix.androidDeviceId))

        // One manual Play recovers cleanly to staged BT.
        armLease()
        val admission = playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON)
        assertEquals(LocalPlayAdmission.PlaybackHandled, admission)
        assertFalse(usbManager.isRecoveryRequired)
        assertEquals(btDesc.androidDeviceId, usbManager.selectedDeviceId.value)
    }

    @Test
    fun `20 deterministic hotplug cycles keep owner and attachGeneration monotonic`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-cycle", title = "Cycle", filepath = "http://fake.local/d.mp3", duration = 30_000L)),
            0,
        )

        var prevGen = usbManager.routeAttachGeneration
        repeat(20) {
            every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
            source.update(listOf(speakerDesc, dacDesc))
            usbManager.selectDevice(dacDesc.androidDeviceId)

            every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
            source.update(listOf(speakerDesc))
            assertTrue(usbManager.isRecoveryRequired)
            assertTrue(usbManager.routeAttachGeneration > prevGen)
            prevGen = usbManager.routeAttachGeneration

            armLease()
            assertEquals(LocalPlayAdmission.PlaybackHandled, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
            assertFalse(usbManager.isRecoveryRequired)
        }
    }

    @Test
    fun `unarmed lease and double-tap after detach reject with GESTURE_REQUIRED`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
        source.update(listOf(speakerDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-lease", title = "AOR Lease", filepath = "http://fake.local/l.mp3", duration = 30_000L)),
            0,
        )

        // Detach DAC -> recoveryRequired = true.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        assertTrue(usbManager.isRecoveryRequired)

        // Without an armed lease, IN_APP_UI_BUTTON must be demoted and fail closed with GESTURE_REQUIRED.
        Wave2InAppManualPlayLease.invalidate()
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.GESTURE_REQUIRED, playerCtrl.lastLocalPlayRejectionReason)
        assertTrue(usbManager.isRecoveryRequired)

        // Armed Tap 1 consumes the lease and succeeds; immediate double-tap (unleased) rejects with GESTURE_REQUIRED.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
        source.update(listOf(speakerDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))

        armLease()
        assertEquals(LocalPlayAdmission.PlaybackHandled, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertFalse(usbManager.isRecoveryRequired)

        // Trigger detach again and verify stale consumed lease cannot authorize recovery.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
        source.update(listOf(speakerDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.GESTURE_REQUIRED, playerCtrl.lastLocalPlayRejectionReason)
    }

    @Test
    fun `vanished staged bluetooth route fails closed with DESTINATION_REMOVED instead of speaker fallback`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-vanish", title = "AOR Vanish", filepath = "http://fake.local/v.mp3", duration = 30_000L)),
            0,
        )

        // Detach DAC and stage BT while paused.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))

        // BT disappears right before recoverAfterManualPlayDetailed runs (even without an extra scan).
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        val result = usbManager.recoverAfterManualPlayDetailed(requireStagedOrSpeaker = true)
        assertEquals(UsbDacManager.RecoveryAttemptResult.DESTINATION_REMOVED, result)
        assertTrue(usbManager.isRecoveryRequired)
        assertEquals(null, usbManager.selectedRecoveryDestinationId)
    }

    @Test
    fun `recycled nativeId with changed identity tuple bumps attachGeneration and invalidates staged target`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))
        val genBefore = usbManager.routeAttachGeneration

        // Device ID 42 is recycled by a DIFFERENT device (wired headset instead of Sony BT).
        val recycled = OutputDescriptor(42, "Other Headset", AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDevice(42, AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        source.update(listOf(speakerDesc, recycled))

        assertTrue(usbManager.routeAttachGeneration > genBefore)
        assertEquals(null, usbManager.selectedRecoveryDestinationId)
        assertTrue(usbManager.isRecoveryDestinationRemoved)
        assertTrue(usbManager.isRecoveryRequired)
    }

    @Test
    fun `intermediate scanDevices after staged BT removal preserves DESTINATION_REMOVED and never falls back to speaker`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-tombstone", title = "AOR Tombstone", filepath = "http://fake.local/t.mp3", duration = 30_000L)),
            0,
        )

        // Detach DAC and stage BT.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))

        // Intermediate scanDevices() observes BT removed, ONLY phone speaker remains!
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))

        assertTrue(usbManager.isRecoveryRequired)
        assertTrue(usbManager.isRecoveryDestinationRemoved)
        assertEquals(null, usbManager.recoveryTargetDisplayName())

        // Manual Play MUST fail closed with DESTINATION_REMOVED (ZERO implicit speaker fallback!).
        armLease()
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.DESTINATION_REMOVED, playerCtrl.lastLocalPlayRejectionReason)
        assertTrue(usbManager.isRecoveryRequired)

        // Second tap STILL fails closed until the user explicitly picks a valid destination!
        armLease()
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.DESTINATION_REMOVED, playerCtrl.lastLocalPlayRejectionReason)

        // Once user explicitly chooses phone speaker while paused, manual Play succeeds!
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(speakerDesc.androidDeviceId))
        assertFalse(usbManager.isRecoveryDestinationRemoved)
        armLease()
        assertEquals(LocalPlayAdmission.PlaybackHandled, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertFalse(usbManager.isRecoveryRequired)
    }

    @Test
    fun `clearDeviceSelection never releases recoveryRequired and owner switch invalidates staged target`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.isRecoveryRequired)
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))

        // clearDeviceSelection() MUST keep recoveryRequired latched.
        usbManager.clearDeviceSelection()
        assertTrue(usbManager.isRecoveryRequired)

        // Owner switch invalidates lease and clears old staged authorization.
        armLease()
        usbManager.onOutputOwnerChanged()
        assertEquals(null, usbManager.selectedRecoveryDestinationId)
        assertFalse(Wave2InAppManualPlayLease.consume(android.os.SystemClock.elapsedRealtime()))
        assertTrue(usbManager.isRecoveryRequired)
    }

    @Test
    fun `disconnect and reconnect of identical BT ID invalidates staged route with DESTINATION_REMOVED`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-reconnect", title = "Reconnect", filepath = "http://fake.local/r.mp3", duration = 30_000L)),
            0,
        )

        // Detach DAC and stage BT.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))

        // BT disconnects briefly then reconnects with the EXACT same id/type/name.
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))

        assertTrue(usbManager.isRecoveryRequired)
        assertTrue(usbManager.isRecoveryDestinationRemoved)
        armLease()
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.DESTINATION_REMOVED, playerCtrl.lastLocalPlayRejectionReason)
    }

    @Test
    fun `context-bound lease rejects stale route or owner revision`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val btDesc = OutputDescriptor(42, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeBt = nativeDevice(42, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt, nativeDac)
        source.update(listOf(speakerDesc, btDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-lease-ctx", title = "LeaseCtx", filepath = "http://fake.local/l.mp3", duration = 30_000L)),
            0,
        )

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeBt)
        source.update(listOf(speakerDesc, btDesc))
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(btDesc.androidDeviceId))

        val ownerRev = PlayerDependencies.outputAuthority.value.revision
        Wave2InAppManualPlayLease.arm(
            android.os.SystemClock.elapsedRealtime(),
            ManualPlayLeaseContext(
                ownerRevision = ownerRev + 99L,
                routeGeneration = usbManager.manualStallRouteGeneration,
                attachGeneration = usbManager.routeAttachGeneration,
            ),
        )
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.GESTURE_REQUIRED, playerCtrl.lastLocalPlayRejectionReason)
        assertTrue(usbManager.isRecoveryRequired)

        // Unbound arm(now) MUST be rejected when consumed with a non-null context.
        val now = android.os.SystemClock.elapsedRealtime()
        Wave2InAppManualPlayLease.arm(now)
        assertFalse(
            Wave2InAppManualPlayLease.consume(
                now,
                ManualPlayLeaseContext(
                    ownerRevision = ownerRev,
                    routeGeneration = usbManager.manualStallRouteGeneration,
                    attachGeneration = usbManager.routeAttachGeneration,
                ),
            ),
        )
    }

    @Test
    fun `usb detach during buffering pauses safely and allows single explicit resume to speaker`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val dacDesc = OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeDac = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDac)
        source.update(listOf(speakerDesc, dacDesc))
        usbManager.selectDevice(dacDesc.androidDeviceId)

        playerCtrl.playQueue(
            listOf(Track(id = "aor-buf", title = "BufferingTrack", filepath = "http://fake.local/b.mp3", duration = 60_000L)),
            0,
        )
        val playerField = playerCtrl.javaClass.getDeclaredField("player").apply { isAccessible = true }
        val exoPlayer = playerField.get(playerCtrl) as androidx.media3.common.Player
        // Detach DAC while playback is buffering/preparing (playWhenReady = true, not yet emitting audio):
        // must pause & require explicit recovery (no implicit speaker playback).
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(usbManager.isRecoveryRequired)
        assertFalse(exoPlayer.playWhenReady)
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK))
        assertEquals(LocalPlayRejectionReason.GESTURE_REQUIRED, playerCtrl.lastLocalPlayRejectionReason)

        // Single explicit user tap selecting speaker resumes cleanly without losing queue/recovery safety.
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(speakerDesc.androidDeviceId))
        armLease()
        val admission = playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(LocalPlayAdmission.PlaybackHandled, admission)
        assertFalse(usbManager.isRecoveryRequired)
        assertEquals(speakerDesc.androidDeviceId, usbManager.selectedDeviceId.value)
        assertTrue("onPlayWhenReadyChanged must NOT re-pause after authorized recovery", exoPlayer.playWhenReady)
    }

    // ST-AUD09: Reconnect same DAC, different DAC with reused Android ID, repeated Play, and PlayCommandOrigin checks
    @Test
    fun `stAud09 reconnect same dac different dac id reuse and repeated play origins`() {
        val speakerDesc = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val dacA = OutputDescriptor(101, "HA01-A", AudioDeviceInfo.TYPE_USB_DEVICE)
        val dacBReusedId = OutputDescriptor(101, "HA01-B-DIFFERENT", AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeSpeaker = nativeDevice(7, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val nativeDacA = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)
        val nativeDacB = nativeDevice(101, AudioDeviceInfo.TYPE_USB_DEVICE)

        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDacA)
        source.update(listOf(speakerDesc, dacA))
        usbManager.selectDevice(dacA.androidDeviceId)
        val queue = listOf(
            Track(id = "r42-1", title = "T1", filepath = "http://fake.local/1.mp3", duration = 60_000L),
            Track(id = "r42-2", title = "T2", filepath = "http://fake.local/2.mp3", duration = 60_000L),
        )
        playerCtrl.playQueue(queue, 0)
        val playerField = playerCtrl.javaClass.getDeclaredField("player").apply { isAccessible = true }
        val exoPlayer = playerField.get(playerCtrl) as androidx.media3.common.Player
        val mediaCountBefore = exoPlayer.mediaItemCount

        // Detach DAC A -> safe pause, recovery required
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(usbManager.isRecoveryRequired)
        assertFalse(exoPlayer.playWhenReady)

        // Stage speaker and test repeated/automatic Play origins
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(speakerDesc.androidDeviceId))
        // Automatic focus callback must NEVER resume during recovery
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK))
        assertEquals(LocalPlayRejectionReason.GESTURE_REQUIRED, playerCtrl.lastLocalPlayRejectionReason)

        // Single explicit UI Play handles recovery and preserves queue
        armLease()
        assertEquals(LocalPlayAdmission.PlaybackHandled, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(usbManager.isRecoveryRequired)
        assertEquals(mediaCountBefore, exoPlayer.mediaItemCount)

        // Repeated Play without new recovery lease while already cleared stays safe
        assertEquals(LocalPlayAdmission.Allowed, playerCtrl.admitLocalPlay(PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON))

        // Select DAC A again, detach, then plug in a DIFFERENT DAC reusing ID 101:
        // staged selection of the old DAC MUST be rejected with DESTINATION_REMOVED
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDacA)
        source.update(listOf(speakerDesc, dacA))
        usbManager.selectDevice(dacA.androidDeviceId)
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        assertTrue(usbManager.isRecoveryRequired)
        // Re-appear with different product/name sharing ID 101
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDacB)
        source.update(listOf(speakerDesc, dacBReusedId))
        assertTrue(usbManager.selectRecoveryDestinationWhilePaused(dacBReusedId.androidDeviceId))
        // Remove dacB before Play -> DESTINATION_REMOVED
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker)
        source.update(listOf(speakerDesc))
        every { mockAudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) } returns arrayOf(nativeSpeaker, nativeDacB)
        source.update(listOf(speakerDesc, dacBReusedId))
        armLease()
        assertEquals(LocalPlayAdmission.Rejected, playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON))
        assertEquals(LocalPlayRejectionReason.DESTINATION_REMOVED, playerCtrl.lastLocalPlayRejectionReason)
        assertEquals(mediaCountBefore, exoPlayer.mediaItemCount)
    }
}
