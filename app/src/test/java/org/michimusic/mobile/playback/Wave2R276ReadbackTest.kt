package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class Wave2R276ReadbackTest {
    val ctx = ControlFeedbackContext(true,4L,"srv-2",9L,2L)
    @Test fun commitReportsPendingThenFreshPcmCausal() {
        val c=SignalTruthEditorsReadbackCoordinator()
        c.recordCommittedWrite(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA,ctx,6L)
        val pending=c.projectForEditor(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA,ctx,ControlReadbackEvidence(true,5L,0,false))
        assertEquals(SignalTruthControlFeedbackState.PCM_PENDING,pending.state)
        val applied=c.projectForEditor(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA,ctx,ControlReadbackEvidence(true,6L,1024,true))
        assertEquals(SignalTruthControlFeedbackState.APPLIED_CAUSAL,applied.state)
    }
    @Test fun contextChangeRevokesAndEvictsTicket() {
        val c=SignalTruthEditorsReadbackCoordinator()
        c.recordCommittedWrite(SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP,ctx,1L)
        val rejected=c.projectForEditor(SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP,ctx.copy(routeGeneration=3L),ControlReadbackEvidence(true,1L,128,true))
        assertEquals(SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED,rejected.state)
        assertEquals(SignalTruthControlFeedbackState.IDLE,c.projectForEditor(SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP,ctx,ControlReadbackEvidence(true)).state)
    }
    @Test fun halRequiresNewTrackAndDoesNotClaimPhysicalDac() {
        val c=SignalTruthEditorsReadbackCoordinator()
        c.recordCommittedWrite(SignalTruthEditorKind.USB_MIXER_OR_TIER2,ctx,1L,12L,96000)
        assertEquals(SignalTruthControlFeedbackState.CONFIGURED_LOCAL,c.projectForEditor(SignalTruthEditorKind.USB_MIXER_OR_TIER2,ctx,ControlReadbackEvidence(true,halReadbackMatchesRequest=true,observedAudioTrackGeneration=12L,observedAudioTrackSampleRateHz=96000)).state)
        assertEquals(SignalTruthControlFeedbackState.APPLIED_HAL_REQUESTED_NOT_PHYSICAL_DAC,c.projectForEditor(SignalTruthEditorKind.USB_MIXER_OR_TIER2,ctx,ControlReadbackEvidence(true,halReadbackMatchesRequest=true,observedAudioTrackGeneration=13L,observedAudioTrackSampleRateHz=96000)).state)
    }
    @Test fun invalidContextRejectedAndSliderDoesNotClaimSuccess() {
        val c=SignalTruthEditorsReadbackCoordinator()
        assertNull(c.recordCommittedWrite(SignalTruthEditorKind.AUDIO_PROCESSING_MODE,ctx.copy(serviceSessionId=""),1L))
        c.onSliderDragStateChanged(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA,true)
        assertEquals(SignalTruthControlFeedbackState.IDLE,c.projectForEditor(SignalTruthEditorKind.HEADPHONE_PEQ_OR_OPRA,ctx,ControlReadbackEvidence(true)).state)
    }
}
