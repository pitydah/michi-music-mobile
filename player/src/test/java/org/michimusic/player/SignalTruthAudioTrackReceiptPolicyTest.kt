package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM contracts for the exact generation correlated with Media3 callbacks. */
class SignalTruthAudioTrackReceiptPolicyTest {
    private fun candidate(gen: Long, key: String = "pcm", initialized: Boolean = false,
        released: Boolean = false, nativeUninitialized: Boolean = false) =
        SignalTruthAudioTrackCandidate(gen, key, initialized, released, nativeUninitialized)

    @Test fun uniqueUninitializedProviderInstanceCanPublish() {
        assertEquals(12L, SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
            "pcm", listOf(candidate(11L, initialized = true), candidate(12L))))
    }

    @Test fun duplicatePendingProviderInstancesNeverGuessMostRecent() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
            "pcm", listOf(candidate(21), candidate(22))))
    }

    @Test fun noProviderInstanceNeverBorrowsLastGeneration() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
            "pcm", listOf(candidate(33L, initialized = true))))
    }

    @Test fun releasedInstanceNeverMatchesInitialization() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
            "pcm", listOf(candidate(44L, released = true))))
    }

    @Test fun zeroGenerationCannotBeEvidence() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
            "pcm", listOf(candidate(0L))))
    }

    @Test fun configMismatchNeverBecomesPhysicalReceipt() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.initializationGeneration(
            "pcm", listOf(candidate(1L, key = "float"))))
    }

    @Test fun releaseSelectsNativeUninitializedWhenConfigsRepeat() {
        assertEquals(51L, SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(50L, initialized = true),
                candidate(51L, initialized = true, nativeUninitialized = true))))
    }

    @Test fun releaseAmbiguousWhenMultipleNativeInstancesStopped() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(60L, nativeUninitialized = true),
                candidate(61L, nativeUninitialized = true))))
    }

    @Test fun releaseAmbiguousWhenIdenticalInstancesRemainActive() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(70L, initialized = true), candidate(71L, initialized = true))))
    }

    @Test fun uniqueTrackedInstanceCanReleaseBeforeNativeStateUpdates() {
        assertEquals(80L, SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(80L, initialized = true))))
    }

    @Test fun alreadyReleasedInstanceCannotBeReleasedAgain() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(90L, released = true))))
    }

    @Test fun releaseNeverBorrowsUnrelatedConfiguration() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(100L, key = "passthrough", nativeUninitialized = true))))
    }

    @Test fun releaseIgnoresZeroGenerationEvenWithNativeState() {
        assertNull(SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(0L, nativeUninitialized = true))))
    }

    @Test fun releaseWithOneStoppedAndOneDifferentConfigIsUnique() {
        assertEquals(105L, SignalTruthAudioTrackReceiptPolicy.releaseGeneration("pcm",
            listOf(candidate(105L, nativeUninitialized = true),
                candidate(106L, key = "other", nativeUninitialized = true))))
    }
}
