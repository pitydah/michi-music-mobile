package org.michimusic.core.models

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real kotlinx.serialization JSON tests: run by :core:testDebugUnitTest in Android Gradle. */
class SignalTruthEvidenceSerializationTest {
    private val json = Json { ignoreUnknownKeys = false }

    @Test fun v1ReceiptRoundTripsWithoutChangingOwnerOrTransport() {
        val epoch = SignalTruthEpoch(
            playbackSessionId = "opaque-session", trackGeneration = 11,
            decoderGeneration = 13, audioTrackGeneration = 17,
            routeGeneration = 19, endpointId = "local_phone", mediaEpoch = 23,
            sourceId = "source-token", queueEntryId = "queue-token",
            rtpSenderGeneration = 29, rtpSsrc = 37, transportSessionId = "stream-token",
        )
        val receipt = SignalTruthReceipt(
            epoch = epoch, stage = SignalTruthEvidenceStage.RTP_SENDER,
            authority = EvidenceAuthority.RTP_SENDER, state = EvidenceState.OBSERVED,
            observedAtElapsedMs = 1_000, expiresAtElapsedMs = 2_000,
            claim = "UDP local enviado",
        )
        val value = json.encodeToString(receipt)
        assertEquals(receipt, json.decodeFromString<SignalTruthReceipt>(value))
        assertTrue(SignalTruthEvidencePolicy.isObserved(receipt, epoch, 1_500))
    }

    @Test fun v1EpochWithoutNewTransportFieldsUsesSafeDefaults() {
        val raw = """{"playbackSessionId":"legacy-v1","trackGeneration":2,"decoderGeneration":0,"audioTrackGeneration":0,"routeGeneration":0,"endpointId":"local_phone","mediaEpoch":3}"""
        val epoch = json.decodeFromString<SignalTruthEpoch>(raw)
        assertEquals(1, epoch.schemaVersion)
        assertEquals(0L, epoch.rtpSenderGeneration)
        assertEquals(null, epoch.rtpSsrc)
        assertEquals(null, epoch.sourceId)
        assertEquals(null, epoch.queueEntryId)
        val r = SignalTruthReceipt(epoch, SignalTruthEvidenceStage.RTP_SENDER,
            EvidenceAuthority.RTP_SENDER, EvidenceState.OBSERVED,
            observedAtElapsedMs = 100, expiresAtElapsedMs = 200, claim = "send")
        assertFalse(SignalTruthEvidencePolicy.isObserved(r, epoch, 150))
    }
}
