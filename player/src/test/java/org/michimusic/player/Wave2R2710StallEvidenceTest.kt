package org.michimusic.player

import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals

class Wave2R2710StallEvidenceTest {
    private val key = Wave2BufferingStallWatchdog.Identity(1,2,0,"a","occ","content://a",2,3,4,5,0,10000)
    private val id = ManualStallPlaybackIdentity("a","occ","content://a",0,1,"local_phone",true,2,3,true,false,4,5,false)
    private fun sample(t: Long, pos: Long = 500, identity: Wave2BufferingStallWatchdog.Identity = key) =
        Wave2BufferingStallWatchdog.Sample(identity,t,pos,3000,true,true,true,false,false)
    private fun stalled() = Wave2BufferingStallWatchdog().also { w ->
        for (t in 0L..2500L step 250L) w.observe(sample(t))
        assertTrue(w.isCurrentStall(sample(2501)))
    }
    @Test fun positionChangeBetweenPollAndPlayRejectsOldEvidence() {
        val w=stalled(); assertFalse(w.isCurrentStall(sample(2501,501)))
        w.observe(sample(2750,501)); assertFalse(w.isCurrentStall(sample(2751,501)))
    }
    @Test fun staleOrRegressedClockCannotAuthorize() {
        val w=stalled(); assertFalse(w.isCurrentStall(sample(2499))); assertFalse(w.isCurrentStall(sample(4501)))
    }
    @Test fun routeAndClipChangesRevokeEvenWithSameTrack() {
        val w=stalled(); assertFalse(w.isCurrentStall(sample(2501,identity=key.copy(routeGeneration=5))))
        assertFalse(w.isCurrentStall(sample(2501,identity=key.copy(clipEndMs=9000))))
        assertFalse(w.isCurrentStall(sample(2501,identity=key.copy(routeDeviceId=6))))
    }
    @Test fun resetPreventsAtoBtoAReuse() {
        val w=stalled();w.reset();assertFalse(w.isCurrentStall(sample(2600)))
        w.observe(sample(2600));assertFalse(w.isCurrentStall(sample(2601)))
    }
    @Test fun pauseAndLossOfBufferImmediatelyRevoke() {
        val w=stalled();assertFalse(w.isCurrentStall(sample(2501).copy(playWhenReady=false)))
        assertFalse(w.isCurrentStall(sample(2501).copy(bufferedDurationMs=999)))
        assertFalse(w.isCurrentStall(sample(2501).copy(usbRecoveryRequired=true)))
    }
    @Test fun invalidRouteAndExpiredOfferAreRejected() {
        val gate=ManualStallRetryGate();assertFalse(gate.offer(id.copy(routeDeviceId=null),1))
        assertTrue(gate.offer(id,10));assertTrue(gate.retainCurrent(id,30010));assertFalse(gate.retainCurrent(id,30011))
        assertFalse(gate.hasPendingTicket())
    }
    @Test fun mismatchedRouteRevokesBeforeConsume() {
        val gate=ManualStallRetryGate();assertTrue(gate.offer(id,10));assertFalse(gate.retainCurrent(id.copy(routeGeneration=5),11))
        assertEquals(ManualStallRetryDecision.REJECT_NO_ACTIVE_TICKET,gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON,id,12))
    }
    @Test fun nonHumanCommandCannotConsumeCurrentOffer() {
        val gate=ManualStallRetryGate();gate.offer(id,10)
        assertEquals(ManualStallRetryDecision.REJECT_NON_HUMAN_OR_UNAUTHORIZED_ORIGIN,gate.consume(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,id,11))
        assertTrue(gate.retainCurrent(id,12))
        assertEquals(ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY,gate.consume(PlayCommandOrigin.IN_APP_UI_BUTTON,id,13))
        assertFalse(gate.hasPendingTicket())
    }
    @Test fun pausePrecedesStopSeekAndPrepare() {
        var armed=true;val steps=mutableListOf<String>()
        val ok=UsbHotplugRendererRecovery.reinitializePaused(2,0,500,
            pausePlayback={steps+="pause";armed=false},isPlayRequested={armed},
            resetRenderer={steps+="stop"},restorePosition={_,_->steps+="seek"},
            prepare={steps+="prepare"},stillAuthorized={true})
        assertTrue(ok);assertEquals(listOf("pause","stop","seek","prepare"),steps)
    }
    @Test fun pauseFailureOrRevocationForbidsPrepare() {
        var armed=true;var resets=0
        assertFalse(UsbHotplugRendererRecovery.reinitializePaused(2,0,500,
            pausePlayback={},isPlayRequested={armed},resetRenderer={resets++},
            restorePosition={_,_->error("seek forbidden")},prepare={error("prepare forbidden")},stillAuthorized={true}))
        assertEquals(0,resets)
        assertFalse(UsbHotplugRendererRecovery.reinitializePaused(2,0,500,
            pausePlayback={armed=false},isPlayRequested={armed},resetRenderer={resets++;armed=true},
            restorePosition={_,_->error("seek forbidden")},prepare={error("prepare forbidden")},stillAuthorized={true}))
        assertEquals(1,resets)
    }
    @Test fun cancellationDuringPauseOrPrepareAbortsTheTransaction() {
        var allowed=true;var armed=true;var resets=0
        assertFalse(UsbHotplugRendererRecovery.reinitializePaused(2,0,500,
            pausePlayback={armed=false;allowed=false},isPlayRequested={armed},resetRenderer={resets++},
            restorePosition={_,_->error("seek forbidden")},prepare={error("prepare forbidden")},stillAuthorized={allowed}))
        assertEquals(0,resets)
        allowed=true;armed=true
        assertFalse(UsbHotplugRendererRecovery.reinitializePaused(2,0,500,
            pausePlayback={armed=false},isPlayRequested={armed},resetRenderer={resets++},
            restorePosition={_,_->},prepare={allowed=false},stillAuthorized={allowed}))
        assertEquals(1,resets)
    }

}
