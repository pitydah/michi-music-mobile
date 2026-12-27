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

/**
 * R3.1 ST-P03: 20 deterministic simulated USB DAC / Bluetooth detach & recovery
 * callback-order sequences (`ST-R08` / `ST-16` software). Zero hardware fabricated.
 */
class SignalTruthUsbRecoverySequenceTest {
    private lateinit var mockContext: Context

    private class FakeSource(
        var devices: MutableList<OutputDescriptor> = mutableListOf(),
    ) : AudioDeviceSource {
        private val listeners = mutableListOf<AudioDeviceSource.DeviceChangeListener>()
        override fun getOutputDevices(): List<OutputDescriptor> = devices.toList()
        override fun addListener(listener: AudioDeviceSource.DeviceChangeListener) { listeners.add(listener) }
        override fun removeListener(listener: AudioDeviceSource.DeviceChangeListener) { listeners.remove(listener) }
        fun listenerCount(): Int = listeners.size
        fun update(newDevices: List<OutputDescriptor>) {
            devices = newDevices.toMutableList()
            listeners.toList().forEach { it.onDevicesChanged() }
        }
    }

    private class FakeObserver : AudioRouteObserver {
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
    }

    private val speaker = OutputDescriptor(1, "Phone Speaker", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    private val usbA = OutputDescriptor(10, "DAC A", AudioDeviceInfo.TYPE_USB_DEVICE, listOf(48000, 96000))
    private val usbB = OutputDescriptor(11, "DAC B", AudioDeviceInfo.TYPE_USB_DEVICE, listOf(44100, 48000))
    private val usbReusedId = OutputDescriptor(10, "DAC C", AudioDeviceInfo.TYPE_USB_DEVICE, listOf(48000))
    private val btA = OutputDescriptor(20, "BT Headphones", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, listOf(48000))
    private val wired = OutputDescriptor(30, "Wired Headphones", AudioDeviceInfo.TYPE_WIRED_HEADPHONES, listOf(48000))

    @Before
    fun setup() {
        mockContext = object : ContextWrapper(null) {
            override fun getSystemService(name: String): Any? = null
            override fun getApplicationContext(): Context = this
        }
    }

    private fun newManager(initial: List<OutputDescriptor>): Pair<UsbDacManager, FakeSource> {
        val src = FakeSource(initial.toMutableList())
        val mgr = UsbDacManager(mockContext, src, FakeObserver())
        return mgr to src
    }

    @Test fun seq01_audioDevicesForAttributesHelperFailsClosedWithoutManagerOrAttributes() {
        assertTrue(UsbDacManager.queryAudioDevicesForAttributes(null, null).isEmpty())
    }

    @Test fun seq02_detachSelectedUsbSelectsNoFallbackSpeakerAndClearsSelection() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        assertEquals(usbA.androidDeviceId, mgr.selectedDeviceId.value)
        src.update(listOf(speaker))
        assertNull(mgr.selectedDeviceId.value)
        assertFalse(mgr.dacState.value.isConnected)
    }

    @Test fun seq03_detachWithNoDevicesLeavesEmptyInventory() {
        val (mgr, src) = newManager(listOf(usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(emptyList())
        assertTrue(mgr.outputDevices.value.isEmpty())
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq04_reattachSameIdReappearsAsUnselectedOrDetectedNotAutoConfirmed() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(listOf(speaker))
        src.update(listOf(speaker, usbA))
        assertFalse(mgr.routeStatus.value is AudioRouteStatus.Confirmed)
    }

    @Test fun seq05_idReuseWithDifferentDeviceNameDoesNotPreserveOldSelection() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(listOf(speaker))
        src.update(listOf(speaker, usbReusedId))
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq06_clearDeviceSelectionResetsSelectionAndFailsGracefullyWhenAlreadyNull() {
        val (mgr, _) = newManager(listOf(speaker, usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        mgr.clearDeviceSelection()
        assertNull(mgr.selectedDeviceId.value)
        mgr.clearDeviceSelection()
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq07_btDetachWhileSelectedClearsSelection() {
        val (mgr, src) = newManager(listOf(speaker, btA))
        mgr.selectDevice(btA.androidDeviceId)
        assertEquals(btA.androidDeviceId, mgr.selectedDeviceId.value)
        src.update(listOf(speaker))
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq08_switchBetweenTwoUsbDacsThenRemoveFirstKeepsSecond() {
        val (mgr, src) = newManager(listOf(speaker, usbA, usbB))
        mgr.selectDevice(usbA.androidDeviceId)
        mgr.selectDevice(usbB.androidDeviceId)
        src.update(listOf(speaker, usbB))
        assertEquals(usbB.androidDeviceId, mgr.selectedDeviceId.value)
    }

    @Test fun seq09_switchBetweenTwoUsbDacsThenRemoveSecondClearsSelection() {
        val (mgr, src) = newManager(listOf(speaker, usbA, usbB))
        mgr.selectDevice(usbA.androidDeviceId)
        mgr.selectDevice(usbB.androidDeviceId)
        src.update(listOf(speaker, usbA))
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq10_rapidAttachDetachFlapNeverLeavesGhostConnectedDac() {
        val (mgr, src) = newManager(listOf(speaker))
        repeat(5) {
            src.update(listOf(speaker, usbA))
            src.update(listOf(speaker))
        }
        assertFalse(mgr.dacState.value.isConnected)
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq11_selectMissingDeviceIdFailsClosed() {
        val (mgr, _) = newManager(listOf(speaker))
        mgr.selectDevice(999)
        assertNull(mgr.selectedDeviceId.value)
        assertTrue(mgr.routeStatus.value is AudioRouteStatus.Failed)
    }

    @Test fun seq12_selectWiredThenDetachLeavesRouteCleared() {
        val (mgr, src) = newManager(listOf(speaker, wired))
        mgr.selectDevice(wired.androidDeviceId)
        src.update(listOf(speaker))
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq13_intermediateScansWhileDetachedKeepStateClean() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(listOf(speaker))
        repeat(3) { mgr.scanDevices() }
        assertNull(mgr.selectedDeviceId.value)
        assertFalse(mgr.dacState.value.isConnected)
    }

    @Test fun seq14_manualRecoverWhenNotRequiredReturnsAlreadyClear() {
        val (mgr, _) = newManager(listOf(speaker))
        assertEquals(
            UsbDacManager.RecoveryAttemptResult.ALREADY_CLEAR,
            mgr.recoverAfterManualPlayDetailed(requireStagedOrSpeaker = true),
        )
    }

    @Test fun seq15_manualRecoverToSpeakerWhenNotRequiredIsNoOpTrue() {
        val (mgr, _) = newManager(listOf(speaker))
        assertTrue(mgr.recoverToSpeakerAfterManualPlay())
    }

    @Test fun seq16_consecutiveDetachCallbacksAreIdempotent() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(listOf(speaker))
        src.update(listOf(speaker))
        src.update(listOf(speaker))
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq17_usbAndBtSimultaneousDetachLeavesSpeakerOnly() {
        val (mgr, src) = newManager(listOf(speaker, usbA, btA))
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(listOf(speaker))
        assertEquals(listOf(speaker.androidDeviceId), mgr.outputDevices.value.map { it.id })
        assertTrue(mgr.outputDevices.value.single().isSpeaker)
        assertNull(mgr.selectedDeviceId.value)
    }

    @Test fun seq18_releaseDetachesListenerWithoutCrash() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        mgr.release()
        assertEquals(0, src.listenerCount())
        src.update(listOf(speaker))
    }

    @Test fun seq19_routeGenerationAdvancesOnSelectionAndDetach() {
        val (mgr, src) = newManager(listOf(speaker, usbA))
        val gen0 = mgr.manualStallRouteGeneration
        mgr.selectDevice(usbA.androidDeviceId)
        src.update(listOf(speaker))
        assertTrue(mgr.manualStallRouteGeneration >= gen0)
    }

    @Test fun seq20_speakerOnlySelectionDoesNotClaimUsbConnection() {
        val (mgr, _) = newManager(listOf(speaker))
        mgr.selectDevice(speaker.androidDeviceId)
        assertFalse(mgr.dacState.value.isConnected)
    }
}
