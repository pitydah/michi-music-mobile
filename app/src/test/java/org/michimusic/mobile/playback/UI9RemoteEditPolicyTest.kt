package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9RemoteEditPolicyTest {
    private val a = UI9ActionIdentity("a", "host", "STREAMING", "https://host/api/v1/stream/a")
    private val b = a.copy(id = "b", uri = "https://host/api/v1/stream/b")
    private val c = a.copy(id = "c", uri = "https://host/api/v1/stream/c")
    private val queue = listOf(a,b,c)
    @Test fun exactHostIdentityIsRequired() {
        assertTrue(ui9HostOwnsTrack(a,"host",a.uri))
        assertFalse(ui9HostOwnsTrack(a.copy(sourceId="other"),"host",a.uri))
        assertFalse(ui9HostOwnsTrack(a.copy(origin="LOCAL"),"host",a.uri))
        assertFalse(ui9HostOwnsTrack(a.copy(uri="content://a"),"host",a.uri))
        assertTrue(ui9HostOwnsTrack(a.copy(uri=""),"host",""))
        assertFalse(ui9HostOwnsTrack(a.copy(uri="",sourceId=""),"host",""))
        assertFalse(ui9HostOwnsTrack(a.copy(origin="SYNCED"),"host",a.uri))
        assertFalse(ui9HostOwnsTrack(a.copy(id=""),"host",a.uri))
        assertFalse(ui9HostOwnsTrack(a.copy(id="content://media/1",uri=""),"host",""))
    }
    @Test fun verifiedRemoveAndMoveAndClear() {
        assertTrue(ui9RemoteEditMatches(queue,queue,queue,UI9RemoteEdit.Remove(1)))
        assertTrue(ui9RemoteEditMatches(queue,queue,queue,UI9RemoteEdit.Move(0,2)))
        assertTrue(ui9RemoteEditMatches(queue,queue,queue,UI9RemoteEdit.Clear))
    }
    @Test fun hostReorderOrReplacementRejectsAllMutations() {
        for (edit in listOf(UI9RemoteEdit.Remove(1), UI9RemoteEdit.Move(0,2), UI9RemoteEdit.Clear)) {
            assertFalse(ui9RemoteEditMatches(queue,listOf(b,a,c),queue,edit))
            assertFalse(ui9RemoteEditMatches(queue,listOf(a,b.copy(uri="wrong"),c),queue,edit))
            assertFalse(ui9RemoteEditMatches(queue,queue,listOf(a,c),edit))
        }
    }
    @Test fun duplicateIdsAreNotUniqueOccurrences() {
        val repeated = listOf(a,b,a.copy(uri="other"))
        assertFalse(ui9RemoteEditMatches(repeated,repeated,repeated,UI9RemoteEdit.Remove(0)))
        assertFalse(ui9RemoteEditMatches(repeated,repeated,repeated,UI9RemoteEdit.Move(1,2)))
        assertTrue(ui9RemoteEditMatches(repeated,repeated,repeated,UI9RemoteEdit.Remove(1)))
        assertTrue(ui9RemoteEditMatches(repeated,repeated,repeated,UI9RemoteEdit.Clear))
    }
    @Test fun invalidIndicesBlankIdentityAndNoOpAreRejected() {
        assertFalse(ui9RemoteEditMatches(queue,queue,queue,UI9RemoteEdit.Remove(-1)))
        assertFalse(ui9RemoteEditMatches(queue,queue,queue,UI9RemoteEdit.Move(0,3)))
        assertFalse(ui9RemoteEditMatches(queue,queue,queue,UI9RemoteEdit.Move(1,1)))
        val broken = listOf(a.copy(id=""))
        assertFalse(ui9RemoteEditMatches(broken,broken,broken,UI9RemoteEdit.Clear))
    }
    @Test fun confirmationRequiresActionAndTicketTogether() {
        assertTrue(ui9ConfirmationArgumentsValid(null,false))
        assertFalse(ui9ConfirmationArgumentsValid(null,true))
        for (action in RemoteQueueAction.values()) {
            assertFalse(ui9ConfirmationArgumentsValid(action,false))
            assertTrue(ui9ConfirmationArgumentsValid(action,true))
        }
    }
}
