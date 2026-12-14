package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB09: UAC1 master volume/mute through a proven Feature Unit and exact readback. */
class Wave2Usb09Uac1FeatureVolumeTest {
    private val target = Wave2Uac2MasterVolumeTarget(0, 2, writableMute = true,
        specVersion = UacSpecVersion.UAC1)

    @Test fun uac1VolumeRangeAndSetAreConfirmedByReadback() {
        val port = FakeUsbControl(uac1 = true, volumeRaw = 0)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -18.0, 0.0) { true }
        assertEquals(Wave2Uac2MasterVolumeControl.Result.Confirmed(-4608), result)
        assertEquals(-4608, port.volumeRaw)
    }

    @Test fun uac1VolumeReadbackMismatchIsRejectedAsAttemptedWrite() {
        val port = FakeUsbControl(uac1 = true, volumeRaw = 0, volumeHonorsWrite = false)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -12.0, 0.0) { true }
        val rejected = result as Wave2Uac2MasterVolumeControl.Result.Rejected
        assertEquals("master volume readback mismatch", rejected.reason)
        assertTrue(rejected.writeAttempted)
    }

    @Test fun uac1SilentMinimumRangeIsNeverUsed() {
        val port = FakeUsbControl(uac1 = true, volumeRaw = 0,
            volumeMinimum = Wave2UacVolumeCodec.SILENCE_RAW_Q88)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -18.0, 0.0) { true }
        assertEquals("invalid UAC1 volume range",
            (result as Wave2Uac2MasterVolumeControl.Result.Rejected).reason)
        assertTrue(port.writes.isEmpty())
    }

    @Test fun uac1MuteIsConfirmedByReadback() {
        val port = FakeUsbControl(uac1 = true, muted = false)
        val result = Wave2Uac2MasterMuteControl.setMute(port, target, true, 0.0) { true }
        assertEquals(Wave2Uac2MasterMuteControl.Result.Confirmed(true), result)
        assertTrue(port.muted)
    }

    @Test fun uac1MuteReadbackMismatchIsTerminal() {
        val port = FakeUsbControl(uac1 = true, muted = false, muteHonorsWrite = false)
        val result = Wave2Uac2MasterMuteControl.setMute(port, target, true, 0.0) { true }
        val rejected = result as Wave2Uac2MasterMuteControl.Result.Rejected
        assertEquals("master mute readback mismatch", rejected.reason)
        assertTrue(rejected.writeAttempted)
    }

    @Test fun uac1ActiveGestureLowersAndConfirmsEveryChannel() {
        val port = FakeUsbControl(uac1 = true, volumeRaw = -4608, muted = false)
        val command = Wave2UacActiveVolume.Command(Wave2UacActiveVolume.Action.LOWER, -4608, 1L)
        val receipt = Wave2UacActiveVolume.apply(port, target, command, -6.0) { true }
        assertEquals(Wave2UacActiveVolume.Receipt(-5376, "Volumen UAC confirmado"), receipt)
        assertEquals(-5376, port.volumeRaw)
    }

    @Test fun engineUac1GestureReachesTheVerifiedFeatureUnit() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val control = FakeUsbControl(uac1 = true, currentRate = 48_000, volumeRaw = 0)
        val engine = Wave2UsbExclusiveEngine(
            FakeUsbHost(controlPort = control), FakeUsbIso(speed = 2))
        val state = engine.prepareUac1(Wave2UsbDescriptors.request(), topology)
        assertEquals(state.reason, Wave2UsbExclusivePhase.PREPARED, state.phase)
        val result = engine.setMasterVolumeFromUserGesture("usb:test", 4L, -18.0, 0.0) { true }
        assertEquals(Wave2Uac2MasterVolumeControl.Result.Confirmed(-4608), result)
        assertEquals(-4608, control.volumeRaw)
    }

    @Test fun engineUac1MuteGestureIsConfirmed() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val control = FakeUsbControl(uac1 = true, currentRate = 48_000, muted = false)
        val engine = Wave2UsbExclusiveEngine(
            FakeUsbHost(controlPort = control), FakeUsbIso(speed = 2))
        engine.prepareUac1(Wave2UsbDescriptors.request(), topology)
        val result = engine.setMasterMuteFromUserGesture("usb:test", 4L, true, 0.0) { true }
        assertEquals(Wave2Uac2MasterMuteControl.Result.Confirmed(true), result)
        assertTrue(control.muted)
    }

    @Test fun uac1DescriptorProvesAnUnambiguousLinearFeatureChain() {
        val topology = Wave2Uac1Topology.inspect(Wave2UsbDescriptors.uac1())
        val alternate = topology.alternates.single()
        // Only an isolated USB input -> Feature Unit -> physical output chain yields a target.
        assertTrue(alternate.masterVolume != null)
        assertFalse(alternate.masterVolume!!.stereoChannels)
    }
}
