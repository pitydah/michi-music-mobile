package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * USB12: the real USB transport is activated only by an explicit, already prepared
 * user lease and only while an independent playout source is current. The exclusive
 * provider never falls back to the Android AudioTrack after that lease is issued or
 * revoked, and ordinary admission is a debug opt-in, never a release default.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@OptIn(UnstableApi::class)
class Wave2Usb12IndependentPlayoutActivationTest {
    private val source = Wave2UsbPcmInputContract(48_000, 2,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)
    private val format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setSampleRate(48_000)
        .setChannelCount(2)
        .setPcmEncoding(C.ENCODING_PCM_24BIT)
        .build()
    private val formatConfig = AudioOutputProvider.FormatConfig.Builder(format).build()

    private class IdlePort : Wave2UsbPcmPacketPort {
        var closed = false
        override fun prepared(deviceKey: String, queueEpoch: Long) = !closed
        override fun submitExact(bytes: ByteArray, length: Int, deviceKey: String, queueEpoch: Long,
                                 format: Wave2UsbPcmInputContract) =
            Wave2UsbExclusiveEngine.PacketAcceptance(true, length, 0L)
        override fun cleanupConfirmed() = true
        override fun close() { closed = true }
    }

    private fun provider(closed: MutableList<Boolean> = mutableListOf()) =
        Wave2UsbMedia3OutputProvider(
            androidOutput = mockk(relaxed = true),
            onExclusiveLeaseClosed = { closed.add(true) },
            exclusiveCleanupProof = { true })

    private fun lease(
        clock: () -> Long? = { 0L },
        authority: (() -> Boolean)? = null,
        port: Wave2UsbPcmPacketPort = IdlePort(),
    ) = Wave2UsbMedia3OutputProvider.ExclusiveLease(
        deviceKey = "usb:test",
        queueEpoch = 4L,
        localPlaybackAuthority = true,
        userConsented = true,
        sampleRateHz = 48_000,
        channels = 2,
        encoding = C.ENCODING_PCM_24BIT,
        bufferBytes = 6_144,
        verifiedPlayoutPositionUs = clock,
        pcmPortFactory = { port },
        source = source,
        independentClockAuthority = authority,
        onTerminal = {},
    )

    @Test fun independentPlayoutSourceIsMandatoryBeforeActivation() {
        val provider = provider()
        assertFalse("missing clock cannot arm", provider.armFromExplicitPreparedUserLease(lease(clock = { null })))
        assertFalse("revoked clock authority cannot arm",
            provider.armFromExplicitPreparedUserLease(lease({ 0L }, { false })))
        assertFalse("a fresh session must start at frame zero",
            provider.armFromExplicitPreparedUserLease(lease(clock = { 1L })))
        assertTrue(provider.armFromExplicitPreparedUserLease(lease()))
        assertTrue(provider.requiresNativeIntegerPipeline())
    }

    @Test fun explicitLocalAuthorityAndConsentAreMandatory() {
        assertFalse(provider().armFromExplicitPreparedUserLease(
            lease().copy(localPlaybackAuthority = false)))
        assertFalse(provider().armFromExplicitPreparedUserLease(
            lease().copy(userConsented = false)))
        assertFalse(provider().armFromExplicitPreparedUserLease(
            lease().copy(queueEpoch = -1L)))
        assertFalse(provider().armFromExplicitPreparedUserLease(
            lease().copy(bufferBytes = 6_145)))
        assertFalse("a float source is never admitted", provider().armFromExplicitPreparedUserLease(
            lease().copy(source = source.copy(
                encoding = Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE))))
    }

    @Test fun oneExplicitLeasePerProviderLifetime() {
        val provider = provider()
        assertTrue(provider.armFromExplicitPreparedUserLease(lease()))
        assertFalse("re-arming the same provider would be a second activation",
            provider.armFromExplicitPreparedUserLease(lease()))
    }

    @Test fun issuedExclusiveOutputNeverFallsBackToAndroid() {
        val closed = mutableListOf<Boolean>()
        val android = mockk<AudioOutputProvider>(relaxed = true)
        val provider = Wave2UsbMedia3OutputProvider(android, onExclusiveLeaseClosed = { closed.add(true) },
            exclusiveCleanupProof = { true })
        assertTrue(provider.armFromExplicitPreparedUserLease(lease()))
        assertEquals(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY,
            provider.getFormatSupport(formatConfig).supportLevel)
        val config = provider.getOutputConfig(formatConfig)
        val output = provider.getAudioOutput(config)
        assertTrue(output is Wave2UsbMedia3AudioOutput)
        provider.revoke()
        assertEquals(1, closed.size)
        verify(exactly = 0) { android.getAudioOutput(any()) }
        assertEquals(AudioOutputProvider.FORMAT_UNSUPPORTED,
            provider.getFormatSupport(formatConfig).supportLevel)
        try {
            provider.getOutputConfig(formatConfig)
            fail("a revoked exclusive lease must not create another output")
        } catch (_: AudioOutputProvider.ConfigurationException) {
            // Expected: no speaker fallback, no resurrection.
        }
        verify(exactly = 0) { android.getAudioOutput(any()) }
    }

    @Test fun activationRequiresAnExplicitlyPreparedLeaseNotAnAndroidRoute() {
        val android = mockk<AudioOutputProvider>(relaxed = true)
        io.mockk.every { android.getFormatSupport(any()) } returns AudioOutputProvider.FormatSupport.UNSUPPORTED
        val provider = Wave2UsbMedia3OutputProvider(android, exclusiveCleanupProof = { true })
        // Before an explicit arm the provider only delegates capability probes; it
        // never opens the USB transport by presence of a route or device.
        assertEquals(AudioOutputProvider.FORMAT_UNSUPPORTED,
            provider.getFormatSupport(formatConfig).supportLevel)
        verify(exactly = 1) { android.getFormatSupport(any()) }
        verify(exactly = 0) { android.getAudioOutput(any()) }
        assertFalse(provider.requiresNativeIntegerPipeline())
    }

    @Test fun realTransportIsDebugOptInOnly() {
        // Release builds, lab grants, native qualification and Tier2 provisioning
        // are mutually exclusive: ordinary USB cannot inherit any of them.
        assertTrue(Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
            debug = true, optIn = true, legacyLab = false,
            nativeQualification = false, tier2Provision = false))
        assertFalse(Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
            debug = false, optIn = true, legacyLab = false,
            nativeQualification = false, tier2Provision = false))
        assertFalse(Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
            debug = true, optIn = false, legacyLab = false,
            nativeQualification = false, tier2Provision = false))
        assertFalse(Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
            debug = true, optIn = true, legacyLab = true,
            nativeQualification = false, tier2Provision = false))
        assertFalse(Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
            debug = true, optIn = true, legacyLab = false,
            nativeQualification = true, tier2Provision = false))
        assertFalse(Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
            debug = true, optIn = true, legacyLab = false,
            nativeQualification = false, tier2Provision = true))
        assertFalse(Wave2UsbProductionAdmission.distributionApproved())
    }

    @Test fun revokedLeaseCannotBeRevivedByClockRecovery() {
        val provider = provider()
        var clock: Long? = 0L
        assertTrue(provider.armFromExplicitPreparedUserLease(lease(clock = { clock })))
        clock = null
        assertEquals(AudioOutputProvider.FORMAT_UNSUPPORTED,
            provider.getFormatSupport(formatConfig).supportLevel)
        clock = 0L
        assertNotNull(provider.getFormatSupport(formatConfig))
        // The probe may recover, but the exclusive output was not issued; activation
        // still needs one explicit prepared lease, and this provider already consumed it.
        assertFalse(provider.armFromExplicitPreparedUserLease(lease(clock = { 0L })))
    }
}
