package org.michimusic.player.wave2

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.player.BuildConfig
import java.util.concurrent.Executor

/** Read-only qualification of the real Android SDK adapter and reviewed v3 instrument.
 * No service, renderer, AudioTrack, HAL mutation, playback or admission is created.
 * The context below is a qualification identity, NOT an actual playback occurrence.
 * This test is opt-in on an independently reviewed non-listening physical fixture. */
@RunWith(AndroidJUnit4::class)
class Wave2Tier2InstrumentQualificationTest {
    @Test
    fun readOnlyRealInstrument() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        // Normal connectedAndroidTest must not contact a hardware endpoint.
        assumeTrue("Explicit qualification run only", args.containsKey("wave2QualificationToken"))
        val nonce = requireNotNull(args.getString("wave2QualificationToken"))
        require(nonce.matches(Regex("[0-9a-f]{32}")))
        require(args.getString("wave2NonListeningFixture") == "REVIEWED")
        require(BuildConfig.DEBUG && !BuildConfig.WAVE2_EXCLUSIVE_LAB && !BuildConfig.WAVE2_NATIVE_LOSSLESS)
        assertFalse(Wave2Tier2ProductionReleaseGate.approved())
        require(Build.VERSION.SDK_INT in 34..35)
        val provision = requireNotNull(Wave2Tier2InstrumentProvision.parse(
            BuildConfig.WAVE2_TIER2_PROVISION, BuildConfig.WAVE2_TIER2_PROVISION_SHA256))
        require(args.getString("wave2ProvisionSha256") == provision.digest)
        val audio = requireNotNull(instrumentation.targetContext.getSystemService(AudioManager::class.java))
        fun endpoints(): List<Triple<Int, Int, String>> = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            .map { Triple(it.id, it.type, it.address) }
            .sortedBy { it.first }
        val initial = endpoints()
        // One USB endpoint only; do not infer that it is the current playback route.
        val endpoint = initial.single()
        val context = Wave2Tier2OwnerRuntime.Context(0L, "qualification:$nonce", 0L, 0L,
            endpoint.first, endpoint.third)
        require(provision.matches(context))
        val port = AndroidTier2PlatformMixerPort(audio, Executor { it.run() })
        fun profileFence() {
            check(endpoints() == initial) { "USB inventory changed" }
            check(port.getSupportedMixerProfiles(context.deviceId).count { it == provision.profile } == 1) {
                "Exact reviewed BIT_PERFECT profile unavailable or ambiguous"
            }
            check(port.getPreferredMixerProfile(context.deviceId) == null) { "Existing HAL preference; do not disturb" }
            check(endpoints() == initial) { "USB inventory changed during HAL query" }
        }
        profileFence()
        val probe = requireNotNull(provision.open(context, SystemClock::elapsedRealtime))
        try {
            val first = requireNotNull(probe.read()) { "First independent signed exchange rejected" }
            assertTrue(first.matches(context.deviceAddress, SystemClock.elapsedRealtime()))
            profileFence()
            val second = requireNotNull(probe.read()) { "Second independent signed exchange rejected" }
            assertTrue(second.matches(context.deviceAddress, SystemClock.elapsedRealtime()))
            check(second.observedElapsedMs >= first.observedElapsedMs)
            profileFence()
            assertFalse(Wave2Tier2ProductionReleaseGate.approved())
        } finally {
            probe.revoke()
        }
        // Do not send addresses, keys, calibration values, samples or signed frames to logcat.
        instrumentation.sendStatus(0, Bundle().apply {
            putString("wave2QualificationReceipt", "$nonce:${provision.digest}:READ_ONLY_TWO_SIGNED_EXCHANGES")
        })
    }
}
