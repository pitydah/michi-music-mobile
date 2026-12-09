package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SignalTruthEditorsReadbackCoordinatorTest {

    @Test fun coordinatorTracksSliderDragCausalReceiptHalTrackGenAndRevokesOnContextChange() {
        val coord = SignalTruthEditorsReadbackCoordinator()
        val ctx = ControlFeedbackContext(true, ownerRevision = 4L, serviceSessionId = "srv-2", mediaEpoch = 9L, routeGeneration = 2L)

        coord.onSliderDragStateChanged(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, isDragging = true)
        val dragging = coord.projectForEditor(
            SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx, ControlReadbackEvidence(engineAcceptedConfig = true),
        )
        assertEquals(SignalTruthControlFeedbackState.IDLE, dragging.state) // no commit yet: avoid false CONFIGURED_LOCAL

        coord.recordCommittedWrite(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx, requestedRevision = 6L)
        val pending = coord.projectForEditor(
            SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx, ControlReadbackEvidence(engineAcceptedConfig = true, appliedRevision = 5L, framesProcessedInEpoch = 0L),
        )
        assertEquals(SignalTruthControlFeedbackState.PCM_PENDING, pending.state)

        val applied = coord.projectForEditor(
            SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx, ControlReadbackEvidence(engineAcceptedConfig = true, appliedRevision = 6L, framesProcessedInEpoch = 1024L, hasFreshPcmReceipt = true),
        )
        assertEquals(SignalTruthControlFeedbackState.APPLIED_CAUSAL, applied.state)

        val revoked = coord.projectForEditor(
            SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx.copy(mediaEpoch = 10L), ControlReadbackEvidence(engineAcceptedConfig = true, appliedRevision = 6L, framesProcessedInEpoch = 1024L, hasFreshPcmReceipt = true),
        )
        assertEquals(SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED, revoked.state)

        val idleAfterEviction = coord.projectForEditor(
            SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA, ctx.copy(mediaEpoch = 10L), ControlReadbackEvidence(engineAcceptedConfig = true),
        )
        assertEquals(SignalTruthControlFeedbackState.IDLE, idleAfterEviction.state)

        assertNull(coord.recordCommittedWrite(SignalTruthEditorKind.AUDIO_PROCESSING_MODE, ctx.copy(isLocalPhoneOwner = false), requestedRevision = 1L))

        coord.recordCommittedWrite(SignalTruthEditorKind.USB_MIXER_OR_TIER2, ctx, requestedRevision = 2L, requestedAudioTrackGeneration = 12L, requestedSampleRateHz = 96_000)
        val halOk = coord.projectForEditor(
            SignalTruthEditorKind.USB_MIXER_OR_TIER2, ctx, ControlReadbackEvidence(engineAcceptedConfig = true, halReadbackMatchesRequest = true, observedAudioTrackGeneration = 13L, observedAudioTrackSampleRateHz = 96_000),
        )
        assertEquals(SignalTruthControlFeedbackState.APPLIED_HAL_REQUESTED_NOT_PHYSICAL_DAC, halOk.state)

        coord.revokeAllOnSheetExitOrContextLoss()
        assertEquals(
            SignalTruthControlFeedbackState.IDLE,
            coord.projectForEditor(SignalTruthEditorKind.USB_MIXER_OR_TIER2, ctx, ControlReadbackEvidence(engineAcceptedConfig = true)).state,
        )
    }
}
