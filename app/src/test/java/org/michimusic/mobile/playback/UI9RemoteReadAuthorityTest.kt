package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9RemoteReadAuthorityTest {
    private data class Client(val url: String)
    private val client = Client("same-host")
    private val owner = UI9RemoteReadOwner(true, 4L, "host", client, "queue", 8L, null)
    @Test fun retiredConnectionCannotReserveObservationEvenWithEqualUrl() {
        assertTrue(owner.admits("host", client, false))
        assertFalse(owner.admits("host", client.copy(), false))
        assertFalse(owner.admits("other", client, false))
        assertFalse(owner.copy(selected = false).admits("host", client, false))
    }
    @Test fun backgroundCannotCompeteWithPendingCommandOrOddFence() {
        assertFalse(owner.copy(pendingCommand = "cmd").admits("host", client, false))
        assertFalse(owner.copy(transportFence = 9L).admits("host", client, false))
        assertFalse(owner.admits("host", client, true))
        assertTrue(owner.copy(pendingCommand = "cmd", transportFence = 9L).admits("host", client, true))
    }
    @Test fun onlyLatestObservationCanPublish() {
        val lease = UI9RemoteReadLease(owner, 10L, false)
        assertTrue(lease.current(owner, 10L))
        assertFalse(lease.current(owner, 11L))
        assertFalse(lease.current(owner, 9L))
    }
    @Test fun endpointAndEpochAbaDoNotReviveRead() {
        val lease = UI9RemoteReadLease(owner, 10L, false)
        assertFalse(lease.current(owner.copy(endpoint = "other"), 10L))
        assertFalse(lease.current(owner.copy(epoch = 6L), 10L))
        assertFalse(lease.current(owner.copy(selected = false), 10L))
    }
    @Test fun reconnectionWithEqualAddressDoesNotReviveRead() {
        val lease = UI9RemoteReadLease(owner, 10L, false)
        assertFalse(lease.current(owner.copy(client = client.copy()), 10L))
        assertFalse(lease.current(owner.copy(client = null), 10L))
    }
    @Test fun newIntentOrCommandFenceInvalidatesBothReadHalves() {
        val lease = UI9RemoteReadLease(owner, 10L, false)
        assertFalse(lease.current(owner.copy(queueIntent = "new"), 10L))
        assertFalse(lease.current(owner.copy(transportFence = 10L), 10L))
        assertFalse(lease.current(owner.copy(pendingCommand = "cmd"), 10L))
    }
    @Test fun commandReadbackCannotBorrowAnotherPendingRecord() {
        val pending = owner.copy(pendingCommand = "A", transportFence = 9L)
        val lease = UI9RemoteReadLease(pending, 10L, true)
        assertTrue(lease.current(pending, 10L))
        assertFalse(lease.current(pending.copy(pendingCommand = "B"), 10L))
        assertFalse(lease.current(pending.copy(pendingCommand = null), 10L))
        assertFalse(lease.current(pending, 11L))
    }
    @Test fun receiverCreationResultRequiresOriginalIntentAndConnection() {
        val operation = UI9RemoteOperationOwner(4L, "phone", client, "queue")
        assertTrue(operation.current(4L, "phone", client, "queue"))
        assertFalse(operation.current(5L, "phone", client, "queue"))
        assertFalse(operation.current(4L, "other", client, "queue"))
        assertFalse(operation.current(4L, "phone", client.copy(), "queue"))
        assertFalse(operation.current(4L, "phone", client, "new"))
    }
}
