package org.michimusic.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalTruthAudioRouteGenerationPolicyTest {
    @Test fun aNewerProviderGenerationMayAttach() =
        assertTrue(SignalTruthAudioRouteGenerationPolicy.canAttach(8L, 9L, false))

    @Test fun anOlderProviderGenerationMustNeverReplaceNewRoute() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.canAttach(9L, 8L, false))

    @Test fun sameGenerationDifferentTrackCannotReplaceActiveTrack() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.canAttach(9L, 9L, false))

    @Test fun sameGenerationSameTrackIsIdempotent() =
        assertTrue(SignalTruthAudioRouteGenerationPolicy.canAttach(9L, 9L, true))

    @Test fun callbackWithMatchingGenerationAndIdentityCanPublish() =
        assertTrue(SignalTruthAudioRouteGenerationPolicy.callbackIsCurrent(8L, 8L, true))

    @Test fun oldRoutingCallbackCannotPublish() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.callbackIsCurrent(9L, 8L, false))

    @Test fun callbackWithWrongPhysicalTrackCannotPublish() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.callbackIsCurrent(9L, 9L, false))

    @Test fun futureReleaseMustNotDetachCurrentTrack() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.canDetach(8L, 9L))

    @Test fun oldReleaseMustNotDetachCurrentTrack() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.canDetach(8L, 7L))

    @Test fun releaseForExactlyCurrentGenerationIsAllowed() =
        assertTrue(SignalTruthAudioRouteGenerationPolicy.canDetach(8L, 8L))

    @Test fun unspecifiedGenerationRetainsLegacyExplicitRelease() =
        assertTrue(SignalTruthAudioRouteGenerationPolicy.canDetach(8L, null))
    @Test fun providerGenerationsRemainMonotonicAcrossControllerInstances() {
        val firstController = SignalTruthAudioRouteGenerationPolicy.nextProviderGeneration()
        val secondController = SignalTruthAudioRouteGenerationPolicy.nextProviderGeneration()
        assertTrue(secondController > firstController)
    }

    @Test fun explicitZeroGenerationCannotDetachMeasuredTrack() =
        assertFalse(SignalTruthAudioRouteGenerationPolicy.canDetach(8L, 0L))

}
