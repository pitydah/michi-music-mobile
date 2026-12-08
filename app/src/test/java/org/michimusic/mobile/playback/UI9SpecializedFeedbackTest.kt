package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.player.UI9LocalControlResult

class UI9SpecializedFeedbackTest {
    @Test fun exactChangedVectorAndQueueIdentityRequired() {
        val a = listOf("a", "b", "c"); val b = listOf("c", "a", "b")
        assertTrue(ui9ObservedQueueEdit(a,b,b,"q","q"))
        assertFalse(ui9ObservedQueueEdit(a,b,b,"q","other"))
        assertFalse(ui9ObservedQueueEdit(a,b,b,null,null))
        assertFalse(ui9ObservedQueueEdit(a,b,a,"q","q"))
        assertFalse(ui9ObservedQueueEdit(a,b,null,"q","q"))
        assertFalse(ui9ObservedQueueEdit(a,a,a,"q","q"))
    }
    @Test fun duplicatesNeverClaimAnOccurrence() {
        assertFalse(ui9ObservedQueueEdit(listOf("a","a"),listOf("a"),listOf("a"),"q","q"))
        assertFalse(ui9ObservedQueueEdit(listOf("a"),listOf("a","a"),listOf("a","a"),"q","q"))
    }
    @Test fun insertRemoveAndClearAreVerifiedOnlyByExactPostimage() {
        assertTrue(ui9ObservedQueueEdit(listOf("a"),listOf("a","b"),listOf("a","b"),"q","q"))
        assertTrue(ui9ObservedQueueEdit(listOf("a","b"),listOf("b"),listOf("b"),"q","q"))
        assertTrue(ui9ObservedQueueEdit(listOf("a"),emptyList(),emptyList(),"q","q"))
        assertFalse(ui9ObservedQueueEdit(emptyList<String>(),emptyList(),emptyList(),"q","q"))
    }
    @Test fun proofIsRecheckedAtConsumptionAndTicketIsOneShot() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        var proof = true
        val event = UI9SpecializedFeedbackEvent(authority.reserve()!!, UI9ResultFeedback.CONFIRMED) { proof }
        assertTrue(event.current(authority)); proof = false; assertFalse(event.current(authority))
        proof = true; assertTrue(authority.consume(event.ticket,owner)); assertFalse(event.current(authority))
    }
    @Test fun newIntentDuringProofCannotEmitOldEffect() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val event = UI9SpecializedFeedbackEvent(authority.reserve()!!, UI9ResultFeedback.CONFIRMED) { authority.reserve(); true }
        assertFalse(event.current(authority))
    }
    @Test fun focusAndExceptionDoNotReviveEffect() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val event = UI9SpecializedFeedbackEvent(authority.reserve()!!, UI9ResultFeedback.CONFIRMED) { true }
        authority.close(owner); authority.open(owner); assertFalse(event.current(authority))
        assertFalse(UI9SpecializedFeedbackEvent(authority.reserve()!!,UI9ResultFeedback.REJECTED) { error("lost") }.current(authority))
    }
    @Test fun uncertainNoticeIsNotASuccessNotice() {
        assertEquals("Cambio de cola verificado",ui9QueueEditNotice(UI9LocalControlResult.CONFIRMED))
        assertEquals("Cambio de cola no autorizado",ui9QueueEditNotice(UI9LocalControlResult.REJECTED))
        assertEquals("Orden enviada; cambio de cola no confirmado",ui9QueueEditNotice(UI9LocalControlResult.ACCEPTED))
    }
}
