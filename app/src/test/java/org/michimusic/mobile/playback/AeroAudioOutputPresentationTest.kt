package org.michimusic.mobile.playback

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.player.AudioOutputDevice
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.OutputDescriptor
import org.michimusic.player.UsbDacInfo
import org.michimusic.player.UsbMixerState

class AeroAudioOutputPresentationTest {

    private val localHost = AeroHostIdentity("local_phone", "Este teléfono", isLocal = true, ownerEpoch = 1L)
    private val remoteHost = AeroHostIdentity("desktop_1", "Estudio PC", isLocal = false, ownerEpoch = 2L)

    @Test
    fun `filters out remote submix earpiece telephony and keeps eligible media outputs`() {
        val raw = listOf(
            AudioOutputDevice(1, "Speaker OEM", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true),
            AudioOutputDevice(2, "Earpiece", AudioDeviceInfo.TYPE_BUILTIN_EARPIECE),
            AudioOutputDevice(3, "remote-submix", AudioDeviceInfo.TYPE_REMOTE_SUBMIX),
            AudioOutputDevice(4, "Telephony", AudioDeviceInfo.TYPE_TELEPHONY),
            AudioOutputDevice(5, "SCO Call", AudioDeviceInfo.TYPE_BLUETOOTH_SCO),
            AudioOutputDevice(6, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE, isUsbDac = true, sampleRates = listOf(384000, 48000, 176400, 48000, 0, -1)),
            AudioOutputDevice(7, "Sony WH-1000XM5", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, isBluetooth = true),
        )
        val dacDesc = OutputDescriptor(6, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE, listOf(384000, 48000, 176400))
        val state = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = raw,
            selectedDeviceId = 6,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Confirmed(dacDesc, observedAtMs = 1_000L),
            dacInfo = UsbDacInfo(isConnected = true, deviceName = "HA01", deviceId = 6, sampleRates = listOf(384000, 48000, 176400, 0)),
            mixerState = UsbMixerState(deviceId = 6, supportedRates = listOf(384000, 48000), requestedRate = null),
            isPlaying = true,
            isRecoveryRequired = false,
            attachGeneration = 3L,
            sdkInt = 34,
        )

        assertEquals(AeroRouteEvidenceLevel.OBSERVED_CURRENT, state.evidenceLevel)
        assertTrue(state.showActiveSignatureRail)
        assertEquals("HA01", state.heroOption?.displayName)
        assertEquals("HA01 · USB", state.miniPlayerRouteLabel)
        assertEquals(AeroRouteKind.USB_DAC, state.heroOption?.kind)
        // Active hero must NOT be duplicated in otherEligibleOptions.
        assertTrue(state.otherEligibleOptions.none { it.nativeId == 6 })
        assertEquals(setOf(1, 7), state.otherEligibleOptions.map { it.nativeId }.toSet())
        // Excluded virtual/telephony routes stay strictly in read-only diagnostic list.
        assertEquals(setOf(2, 3, 4, 5), state.diagnosticInternalOptions.map { it.nativeId }.toSet())
        // Rates sorted ascending, distinct, positive only.
        assertEquals(listOf(48000, 176400, 384000), state.heroOption?.declaredRatesHz)
        assertEquals(listOf(48000, 384000), state.mixer?.configurableRatesHz)
        assertEquals("44,1 kHz", AeroAudioOutputPresentation.formatRateKhz(44100))
        assertEquals("176,4 kHz", AeroAudioOutputPresentation.formatRateKhz(176400))
        assertEquals("48 kHz", AeroAudioOutputPresentation.formatRateKhz(48000))
        assertEquals("—", AeroAudioOutputPresentation.formatRateKhz(0))
    }

    @Test
    fun `disambiguates duplicate OEM USB DAC names without merging physical IDs`() {
        val raw = listOf(
            AudioOutputDevice(1, "Speaker", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true),
            AudioOutputDevice(10, "USB-Audio", AudioDeviceInfo.TYPE_USB_DEVICE, isUsbDac = true),
            AudioOutputDevice(20, "USB-Audio", AudioDeviceInfo.TYPE_USB_DEVICE, isUsbDac = true),
        )
        val state = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = raw,
            selectedDeviceId = 10,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.NoDevice,
            dacInfo = UsbDacInfo(isConnected = true, deviceName = "USB-Audio", deviceId = 10),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = false,
            attachGeneration = 5L,
            sdkInt = 31,
        )
        assertEquals("USB-Audio (1)", state.heroOption?.displayName)
        assertEquals("USB-Audio (1) · USB (detectado)", state.miniPlayerRouteLabel)
        assertEquals("USB-Audio (2)", state.otherEligibleOptions.first { it.nativeId == 20 }.displayName)
        assertFalse(state.mixer!!.isApi34Supported)
        assertTrue(state.mixer!!.configurableRatesHz.isEmpty())
        assertFalse(state.showActiveSignatureRail)
    }

    @Test
    fun `empty inventory produces unavailable state with zero fabricated speaker`() {
        val state = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = emptyList(),
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.NoDevice,
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = false,
            attachGeneration = 1L,
        )
        assertEquals(AeroRouteEvidenceLevel.UNAVAILABLE, state.evidenceLevel)
        assertNull(state.heroOption)
        assertTrue(state.otherEligibleOptions.isEmpty())
        assertFalse(state.showActiveSignatureRail)
    }

    @Test
    fun `recovery state exposes single-tap continue label and hides USB mixer`() {
        val raw = listOf(AudioOutputDevice(1, "Speaker", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true))
        val state = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = raw,
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Failed(6, org.michimusic.player.RouteFailure.DISCONNECTED),
            dacInfo = UsbDacInfo(),
            mixerState = UsbMixerState(deviceId = 6, supportedRates = listOf(48000)),
            isPlaying = false,
            isRecoveryRequired = true,
            attachGeneration = 4L,
            sdkInt = 34,
        )
        assertEquals(AeroRouteEvidenceLevel.DISCONNECTED_RECOVERY, state.evidenceLevel)
        assertNotNull(state.recovery)
        assertEquals("", state.recovery?.detail)
        assertEquals("Continuar en este teléfono", state.recovery?.continueLabel)
        assertEquals("DAC desconectado · Pausa", state.miniPlayerRouteLabel)
        assertNull(state.mixer)
        assertFalse(state.showActiveSignatureRail)
    }

    @Test
    fun `remote host hides local USB devices and speaker options`() {
        val raw = listOf(AudioOutputDevice(6, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE, isUsbDac = true))
        val state = AeroAudioOutputPresentation.build(
            host = remoteHost,
            rawDevices = raw,
            selectedDeviceId = 6,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.NoDevice,
            dacInfo = UsbDacInfo(isConnected = true, deviceName = "HA01", deviceId = 6),
            mixerState = null,
            isPlaying = true,
            isRecoveryRequired = false,
            attachGeneration = 1L,
        )
        assertEquals("REPRODUCTOR REMOTO", state.heroEyebrow)
        assertEquals("Reproducción en Estudio PC", state.heroStatusText)
        assertTrue(state.otherEligibleOptions.isEmpty())
        assertNull(state.mixer)
        assertFalse(state.showActiveSignatureRail)
    }

    @Test
    fun `recovery without eligible speaker or with removed staged route disables continue and never fabricates phone`() {
        val emptyState = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = emptyList(),
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Failed(6, org.michimusic.player.RouteFailure.DISCONNECTED),
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = true,
            attachGeneration = 5L,
        )
        assertFalse(emptyState.recovery!!.canContinue)
        assertNull(emptyState.recovery!!.targetDisplayName)
        assertFalse(emptyState.recovery!!.continueLabel.contains("este teléfono", ignoreCase = true))

        val removedState = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = listOf(AudioOutputDevice(1, "Speaker", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true)),
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Failed(6, org.michimusic.player.RouteFailure.DISCONNECTED),
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = true,
            attachGeneration = 6L,
            recoveryDestinationRemoved = true,
        )
        assertTrue(removedState.recovery!!.isDestinationRemoved)
        assertFalse(removedState.recovery!!.canContinue)
        assertNull(removedState.recovery!!.targetDisplayName)
        assertFalse(removedState.recovery!!.continueLabel.contains("este teléfono", ignoreCase = true))
    }
}
