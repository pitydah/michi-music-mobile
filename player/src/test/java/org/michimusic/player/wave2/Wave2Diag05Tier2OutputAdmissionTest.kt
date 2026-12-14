package org.michimusic.player.wave2

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * DIAG05: the Media3 AudioOutput provider may not open an Android AudioTrack under a
 * Tier 2 route without a live renderer admission. Presence of a route is not consent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@OptIn(UnstableApi::class)
class Wave2Diag05Tier2OutputAdmissionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val config: AudioOutputProvider.OutputConfig =
        AudioOutputProvider.OutputConfig.Builder()
            .setSampleRate(48_000)
            .setChannelMask(12)
            .setEncoding(C.ENCODING_PCM_24BIT)
            .setBufferSize(8_192)
            .build()

    private fun provider(
        required: Boolean,
        guard: (Long) -> Wave2Tier2RendererGuard? = { null },
        authorized: () -> Boolean = { false },
        defaultProvider: AudioTrackAudioOutputProvider = mockk(relaxed = true),
    ) = Wave2SwitchingAudioOutputProvider(
        context = context,
        routeObserver = null,
        signalTruthTracker = null,
        defaultProvider = defaultProvider,
        usbExclusiveDelegate = null,
        isUsbExclusiveAuthorized = authorized,
        captureTier2Guard = guard,
        requiresTier2Admission = { required },
    )

    private fun guard(canInit: Boolean = true, permits: Boolean = true) =
        object : Wave2Tier2RendererGuard {
            var failed = false
            var released = false
            override fun canInitialize() = canInit
            override fun permitsOutputConfig(sampleRate: Int, encoding: Int, channelMask: Int,
                                             offload: Boolean, tunneling: Boolean,
                                             playbackParameters: Boolean) = permits
            override fun acceptFormat(initialized: Boolean, sampleRate: Int, encoding: Int,
                                      channelMask: Int, channelIndexMask: Int) = canInit
            override fun isCurrent() = canInit && !failed && !released
            override fun acceptPlaybackRoute(deviceId: Int, address: String, usb: Boolean) = false
            override fun fail() { failed = true }
            override fun beginRelease() = Unit
            override fun release() { released = true }
        }

    private fun expectInitializationFailure(block: () -> Unit): String {
        try {
            block()
            fail("the provider must fail closed instead of opening an Android AudioTrack")
        } catch (expected: AudioOutputProvider.InitializationException) {
            return expected.message.orEmpty()
        }
        return ""
    }

    @Test fun requiredTier2AdmissionWithoutGuardCannotCreateOutput() {
        val p = provider(required = true)
        try {
            val message = expectInitializationFailure { p.getAudioOutput(config) }
            assertTrue(message.contains("Tier2 output admission unavailable"))
        } finally { p.release() }
    }

    @Test fun nonInitializableGuardCannotCreateOutputAndIsReleased() {
        val g = guard(canInit = false)
        val p = provider(required = true, guard = { g })
        try {
            val message = expectInitializationFailure { p.getAudioOutput(config) }
            assertTrue(message.contains("Tier2 output admission unavailable"))
            assertTrue(g.failed)
            assertTrue(g.released)
        } finally { p.release() }
    }

    @Test fun incompatibleNegotiatedShapeIsRejectedBeforeHardware() {
        val g = guard(permits = false)
        val p = provider(required = true, guard = { g })
        try {
            val message = expectInitializationFailure { p.getAudioOutput(config) }
            assertTrue(message.contains("Tier2 output configuration incompatible"))
            assertTrue(g.failed)
        } finally { p.release() }
    }

    @Test fun tier2RequirementIsFailClosedWhenTheQueryThrows() {
        val p = Wave2SwitchingAudioOutputProvider(
            context = context,
            routeObserver = null,
            signalTruthTracker = null,
            defaultProvider = mockk(relaxed = true),
            usbExclusiveDelegate = null,
            isUsbExclusiveAuthorized = { false },
            captureTier2Guard = { null },
            requiresTier2Admission = { error("authority query failed") },
        )
        try {
            assertTrue(p.tier2NativePcmRequired())
        } finally { p.release() }
    }

    @Test fun tier2RequirementIsNotInventedWhenTheQuerySaysNo() {
        val p = provider(required = false)
        try {
            assertFalse(p.tier2NativePcmRequired())
        } finally { p.release() }
    }

    @Test fun unreadableUsbAuthorityRevokesRatherThanFallingBack() {
        val p = provider(required = false, authorized = { error("authority lost") })
        try {
            val message = expectInitializationFailure { p.getAudioOutput(config) }
            assertTrue(message.contains("Renderer backend unavailable"))
        } finally { p.release() }
    }

    @Test fun providerReleaseIsIdempotentAndKeepsTheDeclaredRequirement() {
        val p = provider(required = false)
        p.release()
        p.release()
        assertFalse(p.tier2NativePcmRequired())
    }
}
