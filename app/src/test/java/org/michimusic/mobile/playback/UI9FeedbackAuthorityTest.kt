package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9FeedbackAuthorityTest {
    @Test fun noTicketWithoutForegroundOwner() {
        val authority = UI9FeedbackAuthority()
        assertNull(authority.reserve())
        assertFalse(authority.consume(null, Any()))
    }
    @Test fun resultIsConsumedOnlyOnce() {
        val authority = UI9FeedbackAuthority(); val owner = Any()
        authority.open(owner); val ticket = authority.reserve()
        assertTrue(authority.consume(ticket, owner)); assertFalse(authority.consume(ticket, owner))
    }
    @Test fun newerGestureInvalidatesPriorFeedbackBeforeIo() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val a = authority.reserve(); val b = authority.reserve()
        assertFalse(authority.consume(a, owner)); assertTrue(authority.consume(b, owner))
    }
    @Test fun focusLossAndReturnDoesNotRevivePendingTicket() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val a = authority.reserve(); authority.close(owner); authority.open(owner)
        assertFalse(authority.consume(a, owner)); assertTrue(authority.consume(authority.reserve(), owner))
    }
    @Test fun staleCollectorCannotCloseOrConsumeNewOwner() {
        val authority = UI9FeedbackAuthority(); val a = Any(); val b = Any()
        authority.open(a); val old = authority.reserve(); authority.open(b)
        val live = authority.reserve(); authority.close(a)
        assertFalse(authority.consume(old, b)); assertFalse(authority.consume(live, a)); assertTrue(authority.consume(live, b))
    }
    @Test fun queueReplacementRetiresFeedbackWithoutClosingWindow() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val old = authority.reserve(); authority.retire()
        assertFalse(authority.current(old)); assertTrue(authority.consume(authority.reserve(), owner))
    }
    @Test fun openingSameOwnerIsIdempotent() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val ticket = authority.reserve(); authority.open(owner); assertTrue(authority.consume(ticket, owner))
    }
    @Test fun concurrentConsumersCannotBothReceiveOneEffect() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val ticket = authority.reserve(); val count = java.util.concurrent.atomic.AtomicInteger()
        val threads = List(12) { Thread { if (authority.consume(ticket, owner)) count.incrementAndGet() } }
        threads.forEach { it.start() }; threads.forEach { it.join() }; assertEquals(1, count.get())
    }
    @Test fun commandStatusAndQueueIntentMustStillMatch() {
        val event = UI9RemoteFeedbackEvent("c", 3, "host", UI9ResultFeedback.CONFIRMED, queueIntent = "q")
        assertTrue(ui9RemoteFeedbackCurrent(event,"c",3,"host",RemoteCommandStatus.CONFIRMED,"q"))
        assertFalse(ui9RemoteFeedbackCurrent(event,"c",3,"host",RemoteCommandStatus.ACCEPTED,"q"))
        assertFalse(ui9RemoteFeedbackCurrent(event,"c",3,"host",RemoteCommandStatus.OBSOLETE,"q"))
        assertFalse(ui9RemoteFeedbackCurrent(event,"c",3,"host",RemoteCommandStatus.CONFIRMED,"new"))
        assertFalse(ui9RemoteFeedbackCurrent(event,"c",4,"host",RemoteCommandStatus.CONFIRMED,"q"))
    }
    @Test fun initialSelectionGetsNoticeWithoutInventingAnActiveTrack() {
        assertEquals("Preparando la canción seleccionada…", ui9EmptyPlaybackNotice(false,false,true,"old"))
        assertEquals("Archivo no disponible", ui9EmptyPlaybackNotice(false,false,false,"Archivo no disponible"))
        assertNull(ui9EmptyPlaybackNotice(false,false,false,"  "))
        assertNull(ui9EmptyPlaybackNotice(false,false,false,null))
    }
    @Test fun emptyNoticeNeverDuplicatesMiniPlayerOrRemoteState() {
        assertNull(ui9EmptyPlaybackNotice(true,false,true,"error"))
        assertNull(ui9EmptyPlaybackNotice(false,true,true,"error"))
    }
    @Test fun pendingNeverDisplaysAnOldConfirmation() {
        val old = "Modo de reproducción verificado"
        assertEquals("Preparando la canción seleccionada…", ui9TransportNotice(true,false,false,false,old))
        assertEquals("Preparando el destino de reproducción…", ui9TransportNotice(false,true,false,false,old))
        assertEquals("Orden en curso; resultado pendiente de verificar", ui9TransportNotice(false,false,false,true,old))
        assertEquals("Preparando reproducción…", ui9TransportNotice(false,false,true,false,old))
        assertEquals(old, ui9TransportNotice(false,false,false,false,old))
        assertNull(ui9TransportNotice(false,false,false,false,null))
    }
    @Test fun staleReservationCannotDisplaceNewOwner() {
        val a = UI9FeedbackAuthority(); val old = Any(); val live = Any()
        a.open(old); val obsolete = a.reserveFor(old); a.open(live); val ticket = a.reserveFor(live)
        assertNull(a.reserveFor(old)); assertFalse(a.consume(obsolete, live)); assertTrue(a.consume(ticket, live))
    }
    @Test fun staleModalCannotReserveAfterWindowClosed() {
        val a = UI9FeedbackAuthority(); val owner = Any(); a.open(owner); val ticket = a.reserveFor(owner)
        a.close(owner); assertNull(a.reserveFor(owner)); a.open(owner); assertFalse(a.consume(ticket, owner))
    }
    @Test fun selectionProofAndOperationMustStillBeCurrentAtDelivery() {
        val authority = UI9FeedbackAuthority(); val owner = Any(); authority.open(owner)
        val ticket = authority.reserve()!!
        var exact = true
        val event = UI9SelectionFeedbackEvent(UI9QueueLaunchStamp("op", 4, "phone"), ticket,
            UI9ResultFeedback.CONFIRMED) { exact }
        assertTrue(ui9SelectionFeedbackCurrent(event, "op", 4, "phone"))
        assertFalse(ui9SelectionFeedbackCurrent(event, "new", 4, "phone"))
        assertFalse(ui9SelectionFeedbackCurrent(event, "op", 5, "phone"))
        assertFalse(ui9SelectionFeedbackCurrent(event, "op", 4, "host"))
        exact = false
        assertFalse(ui9SelectionFeedbackCurrent(event, "op", 4, "phone"))
    }
    @Test fun newModalAttemptRetiresPreviousOutcome() {
        val a = UI9FeedbackAuthority(); val owner = Any(); a.open(owner)
        val first = a.reserveFor(owner); val second = a.reserveFor(owner)
        assertFalse(a.consume(first, owner)); assertTrue(a.consume(second, owner)); assertFalse(a.consume(second, owner))
    }
    @Test fun remoteOutcomeRequiresLiveProofAtDelivery() {
        var proof = true
        val event = UI9RemoteFeedbackEvent("c", 3, "host", UI9ResultFeedback.CONFIRMED,
            queueIntent = "q", proof = { proof })
        assertTrue(ui9RemoteFeedbackCurrent(event, "c", 3, "host", RemoteCommandStatus.CONFIRMED, "q"))
        proof = false
        assertFalse(ui9RemoteFeedbackCurrent(event, "c", 3, "host", RemoteCommandStatus.CONFIRMED, "q"))
    }
}
