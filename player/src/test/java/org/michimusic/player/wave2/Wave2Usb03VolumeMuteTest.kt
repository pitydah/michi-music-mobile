package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB03: UAC2 master volume/mute writes must be followed by an exact readback. */
class Wave2Usb03VolumeMuteTest {
    private val target = Wave2Uac2MasterVolumeTarget(0, 2, writableMute = true)

    @Test fun volumeWriteIsConfirmedOnlyByReadback() {
        val port = FakeUsbControl(volumeRaw = 0)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -18.0, 0.0) { true }
        assertEquals(Wave2Uac2MasterVolumeControl.Result.Confirmed(-4608), result)
        assertEquals(-4608, port.volumeRaw)
        assertTrue(port.writes.any { it.first == 0x21 })
    }

    @Test fun acceptedWriteWithoutReadbackChangeIsRejected() {
        val port = FakeUsbControl(volumeRaw = -4608, volumeHonorsWrite = false)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -12.0, 0.0) { true }
        val rejected = result as Wave2Uac2MasterVolumeControl.Result.Rejected
        assertEquals("master volume readback mismatch", rejected.reason)
        assertTrue(rejected.writeAttempted)
    }

    @Test fun digitalSilenceIsNeverTurnedIntoGain() {
        val port = FakeUsbControl(volumeRaw = Wave2UacVolumeCodec.SILENCE_RAW_Q88)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -18.0, 0.0) { true }
        val rejected = result as Wave2Uac2MasterVolumeControl.Result.Rejected
        assertEquals("master volume is silent", rejected.reason)
        assertFalse(rejected.writeAttempted)
    }

    @Test fun currentVolumeOutsideDeclaredRangeIsRejected() {
        val port = FakeUsbControl(volumeRaw = 2_000)
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, -18.0, 0.0) { true }
        assertEquals("master volume outside declared range",
            (result as Wave2Uac2MasterVolumeControl.Result.Rejected).reason)
    }

    @Test fun stereoOrInvalidTargetIsRefusedBeforeAnyTransfer() {
        val stereo = target.copy(stereoChannels = true)
        val port = FakeUsbControl()
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, stereo, -18.0, 0.0) { true }
        assertEquals("invalid volume request",
            (result as Wave2Uac2MasterVolumeControl.Result.Rejected).reason)
        assertTrue(port.writes.isEmpty())
        assertTrue(Wave2Uac2MasterVolumeControl.setVolume(port, target, Double.NaN, 0.0) { true }
            is Wave2Uac2MasterVolumeControl.Result.Rejected)
        assertTrue(Wave2Uac2MasterVolumeControl.setVolume(port, target, -18.0, 6.0) { true }
            is Wave2Uac2MasterVolumeControl.Result.Rejected)
    }

    @Test fun muteWriteIsConfirmedOnlyByReadback() {
        val port = FakeUsbControl(muted = false)
        val result = Wave2Uac2MasterMuteControl.setMute(port, target, true, 0.0) { true }
        assertEquals(Wave2Uac2MasterMuteControl.Result.Confirmed(true), result)
        assertTrue(port.muted)
    }

    @Test fun muteReadbackMismatchIsRejectedAsAttemptedWrite() {
        val port = FakeUsbControl(muted = false, muteHonorsWrite = false)
        val result = Wave2Uac2MasterMuteControl.setMute(port, target, true, 0.0) { true }
        val rejected = result as Wave2Uac2MasterMuteControl.Result.Rejected
        assertEquals("master mute readback mismatch", rejected.reason)
        assertTrue(rejected.writeAttempted)
    }

    @Test fun unmuteAboveTheSafetyCeilingIsRefusedWithoutWrite() {
        val port = FakeUsbControl(muted = true, volumeRaw = 0)
        val result = Wave2Uac2MasterMuteControl.setMute(port, target, false, -6.0) { true }
        val rejected = result as Wave2Uac2MasterMuteControl.Result.Rejected
        assertEquals("unmute gain unsafe or unknown", rejected.reason)
        assertFalse(rejected.writeAttempted)
    }

    @Test fun engineGesturePublishesOnlyAConfirmedVolume() {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val control = FakeUsbControl(currentRate = 48_000, volumeRaw = -4608)
        val host = FakeUsbHost(controlPort = control)
        val engine = Wave2UsbExclusiveEngine(host, FakeUsbIso())
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(), topology).phase)
        val result = engine.setMasterVolumeFromUserGesture("usb:test", 4L, -18.0, 0.0) { true }
        assertEquals(Wave2Uac2MasterVolumeControl.Result.Confirmed(-4608), result)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, engine.state.phase)
    }

    @Test fun engineClosesTheSessionWhenAVolumeWriteCannotBeConfirmed() {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val control = FakeUsbControl(currentRate = 48_000, volumeRaw = -4608, volumeHonorsWrite = false)
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = control), FakeUsbIso())
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(), topology).phase)
        val result = engine.setMasterVolumeFromUserGesture("usb:test", 4L, -12.0, 0.0) { true }
        val rejected = result as Wave2Uac2MasterVolumeControl.Result.Rejected
        assertEquals("master volume session closed", rejected.reason)
        assertTrue(rejected.writeAttempted)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
    }

    @Test fun engineGestureRequiresLiveLocalAuthority() {
        val topology = Wave2Uac2Topology.inspect(Wave2UsbDescriptors.uac2())
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), FakeUsbIso())
        engine.prepare(Wave2UsbDescriptors.request(), topology)
        val result = engine.setMasterVolumeFromUserGesture("usb:test", 4L, -18.0, 0.0) { false }
        assertEquals("volume authority unavailable",
            (result as Wave2Uac2MasterVolumeControl.Result.Rejected).reason)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, engine.state.phase)
    }

    @Test fun activeUiGestureIsConfirmedByPerChannelReadback() {
        val port = FakeUsbControl(volumeRaw = -4608)
        val command = Wave2UacActiveVolume.Command(Wave2UacActiveVolume.Action.LOWER, -4608, 1L)
        val receipt = Wave2UacActiveVolume.apply(port, target, command, -6.0) { true }
        assertEquals(Wave2UacActiveVolume.Receipt(-5376, "Volumen UAC confirmado"), receipt)
        assertEquals(-5376, port.volumeRaw)
    }

    @Test fun activeUiGestureRejectsAStaleObservationWithoutWriting() {
        val port = FakeUsbControl(volumeRaw = -4608)
        val command = Wave2UacActiveVolume.Command(Wave2UacActiveVolume.Action.LOWER, -4609, 1L)
        val receipt = Wave2UacActiveVolume.apply(port, target, command, -6.0) { true }
        assertEquals(Wave2UacActiveVolume.Receipt(-4608, "Registro cambió; repite el gesto"), receipt)
        assertTrue(port.writes.isEmpty())
    }

    @Test fun activeUiGestureIsTerminalWhenTheWriteIsNotObserved() {
        val port = FakeUsbControl(volumeRaw = -4608, volumeHonorsWrite = false)
        val command = Wave2UacActiveVolume.Command(Wave2UacActiveVolume.Action.LOWER, -4608, 1L)
        assertNull(Wave2UacActiveVolume.apply(port, target, command, -6.0) { true })
    }

    @Test fun activeUiMuteIsConfirmedOnlyByReadback() {
        val port = FakeUsbControl(volumeRaw = -4608, muted = false)
        val command = Wave2UacActiveVolume.Command(Wave2UacActiveVolume.Action.MUTE, -4608, 1L)
        val receipt = Wave2UacActiveVolume.apply(port, target, command, -6.0) { true }
        assertEquals(Wave2UacActiveVolume.Receipt(-4608, "Mute UAC confirmado"), receipt)
        assertTrue(port.muted)
    }

    @Test fun activeUiUnmuteCannotReviveDigitalSilence() {
        val port = FakeUsbControl(volumeRaw = Wave2UacVolumeCodec.SILENCE_RAW_Q88, muted = true)
        val command = Wave2UacActiveVolume.Command(Wave2UacActiveVolume.Action.UNMUTE,
            Wave2UacVolumeCodec.SILENCE_RAW_Q88, 1L)
        val receipt = Wave2UacActiveVolume.apply(port, target, command, -6.0) { true }
        assertEquals(Wave2UacActiveVolume.Receipt(Wave2UacVolumeCodec.SILENCE_RAW_Q88,
            "Silencio UAC conservado"), receipt)
        assertTrue(port.muted)
    }
}
