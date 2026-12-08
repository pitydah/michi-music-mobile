package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9TransportLeaseTest {
    private val client = Any()
    private val stamp = UI9HostStamp(7, "host", client)
    @Test fun exactConnectionAndIntentAreRequired() {
        assertTrue(ui9TransportLeaseCurrent(stamp, 7, "host", client, "a", "a"))
        assertFalse(ui9TransportLeaseCurrent(stamp, 7, "host", client, "a", "b"))
        assertFalse(ui9TransportLeaseCurrent(stamp, 7, "host", Any(), "a", "a"))
        assertFalse(ui9TransportLeaseCurrent(stamp, 8, "host", client, "a", "a"))
        assertFalse(ui9TransportLeaseCurrent(stamp, 7, "other", client, "a", "a"))
    }
    @Test fun missingConnectionCannotBeAuthority() {
        assertFalse(ui9ConnectionCurrent(null, null))
        assertFalse(ui9ConnectionCurrent(client, null))
    }
    @Test fun equalButDistinctClientsCannotBorrowLease() {
        val a = String(charArrayOf('x')); val b = String(charArrayOf('x'))
        assertEquals(a, b); assertFalse(ui9ConnectionCurrent(a,b))
    }
    @Test fun unavailableShuffleNeverAuthorizesToggle() {
        assertNull(UI9HostBatch().resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE, null, UI9HostSnapshot(false, null, 0)))
        assertFalse(UI9HostCommand("set_shuffle_mode", UI9HostField.SHUFFLE, 0).observed(UI9HostSnapshot(false,null,0)))
    }
    @Test fun aNewClientCannotInheritUncertainOldTarget() {
        val batch = UI9HostBatch()
        val snapshot = UI9HostSnapshot(false,false,0)
        val cmd = batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE,null,snapshot)!!
        batch.finished(stamp,cmd,null)
        assertNull(batch.resolve(stamp, UI9HostAction.TOGGLE_SHUFFLE,null,snapshot))
        assertEquals(1,batch.resolve(stamp.copy(clientIdentity=Any()),UI9HostAction.TOGGLE_SHUFFLE,null,snapshot)?.value)
    }
    @Test fun receiverAckRequiresExplicitPausedField() {
        val owner = UI9ReceiverAuthority(UI9ReceiverCommandStamp(1,"rx","token"),"session","q")
        val intent = UI9ReceiverIntent(owner, UI9ReceiverAction.PLAY,false,"entry")
        assertFalse(ui9ReceiverAckMatches(intent,"session",null))
        assertFalse(ui9ReceiverAckMatches(intent,"other",false))
        assertTrue(ui9ReceiverAckMatches(intent,"session",false))
    }
}
