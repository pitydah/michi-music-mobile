package org.michimusic.player.wave2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DIAG04 (lab half): a single explicit lab command must carry fresh, route-bound,
 * independently verified attenuation evidence. Revocation is terminal and no
 * device name or cached value may substitute for a live safety observation.
 */
class Wave2Diag04LabArbitrationTest {
    private val address = "AA:BB:CC:DD:EE:FF"
    private val context = Wave2Tier2OwnerRuntime.Context(1, "lab", 2, 3, 9, address)
    private val profile = Tier2MixerProfileSpec(48_000, 2, 12, true)

    private fun observation(observedAt: Long = 1_000L, limit: Double = -6.0,
                            volume: Double = -12.0, attenuation: Boolean = true,
                            singleRoute: Boolean = true, usbKey: String? = null) =
        Wave2LabVolumeSafetyObservation(address, observedAt, attenuation, singleRoute,
            limit, volume, usbKey)

    private fun entry(probe: () -> Wave2LabVolumeSafetyObservation?) =
        Wave2Tier2LabEntry(profile, context, Wave2LabVolumeSafetyProbe { probe() })

    @Test fun labCommandIsConsumedExactlyOnce() {
        val entry = entry { observation() }
        assertTrue(entry.consume())
        assertFalse(entry.consume())
    }

    @Test fun unconsentedOrUnrefreshedEvidenceCannotAuthorize() {
        val entry = entry { observation() }
        assertFalse(entry.refreshVolume(1_000L))
        assertFalse(entry.cachedSafetyCurrent(1_000L))
        assertTrue(entry.consume())
        assertFalse(entry.cachedSafetyCurrent(1_000L))
    }

    @Test fun freshVerifiedRouteBoundEvidenceIsAccepted() {
        var now = 1_000L
        val entry = entry { observation(now, volume = -12.0, limit = -6.0) }
        assertTrue(entry.consume())
        assertTrue(entry.refreshVolume { now })
        assertTrue(entry.cachedSafetyCurrent(now))
        now = 3_000L // still within the 3 s window
        assertTrue(entry.cachedSafetyCurrent(now))
        now = 4_001L
        assertFalse(entry.cachedSafetyCurrent(now))
    }

    @Test fun everyUnprovenSafetyDimensionIsRejected() {
        val probes = listOf(
            observation(attenuation = false),
            observation(singleRoute = false),
            observation(volume = 0.0, limit = -6.0),
            observation(limit = 1.0),
            observation(limit = Double.NaN),
            observation(volume = Double.POSITIVE_INFINITY),
            observation().copy(deviceAddress = "11:22:33:44:55:66"),
            observation(observedAt = 2_000L),
        )
        for (sample in probes) {
            val entry = entry { sample }
            assertTrue(entry.consume())
            assertFalse(entry.refreshVolume(1_000L))
            assertFalse(entry.cachedSafetyCurrent(1_000L))
        }
    }

    @Test fun expectedUsbKeyMustMatchWhenSupplied() {
        val ok = observation().copy(usbDeviceKey = "usb-key")
        assertTrue(ok.matches(address, 1_000L, "usb-key"))
        assertFalse(ok.matches(address, 1_000L, "other-key"))
        assertFalse(observation().matches(address, 1_000L, "usb-key"))
    }

    @Test fun aMismatchRevokesEvenIfLaterSamplesLookValid() {
        var sample = observation(1_000L)
        var now = 1_000L
        val entry = entry { sample }
        assertTrue(entry.consume())
        assertTrue(entry.refreshVolume { now })
        // A stale sample that no longer matches the route must be terminal.
        sample = observation(1_000L).copy(deviceAddress = "11:22:33:44:55:66")
        now = 1_500L
        assertFalse(entry.refreshVolume { now })
        sample = observation(1_500L)
        now = 1_600L
        assertFalse(entry.refreshVolume { now })
        assertFalse(entry.cachedSafetyCurrent(now))
    }

    @Test fun aRegressingObservationCannotExtendASafetyWindow() {
        var sample = observation(2_000L)
        var now = 2_000L
        val entry = entry { sample }
        entry.consume()
        assertTrue(entry.refreshVolume { now })
        // A newer refresh whose sample timestamp is older is rejected and terminal.
        sample = observation(1_900L)
        now = 2_100L
        assertFalse(entry.refreshVolume { now })
        assertFalse(entry.cachedSafetyCurrent(now))
    }

    @Test fun aLouderOrAmbiguousLaterLimitCannotRaiseTheCeiling() {
        var sample = observation(1_000L, limit = -6.0)
        var now = 1_000L
        val entry = entry { sample }
        entry.consume()
        assertTrue(entry.refreshVolume { now })
        sample = observation(1_100L, limit = 0.0)
        now = 1_100L
        assertFalse(entry.refreshVolume { now })
        assertFalse(entry.cachedSafetyCurrent(now))
    }

    @Test fun revokeIsTerminal() {
        val entry = entry { observation() }
        entry.consume()
        assertTrue(entry.refreshVolume(1_000L))
        entry.revoke()
        assertFalse(entry.refreshVolume(1_000L))
        assertFalse(entry.cachedSafetyCurrent(1_000L))
    }

    @Test fun aThrowingInstrumentIsTreatedAsNoEvidence() {
        val entry = entry { error("instrument unavailable") }
        entry.consume()
        assertFalse(entry.refreshVolume(1_000L))
        assertFalse(entry.cachedSafetyCurrent(1_000L))
    }
}
