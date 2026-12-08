package org.michimusic.mobile.playback

/** Legacy wire commands identify a host-owned track by ID only. A source from
 * another library or a different transport URI cannot authorize that ID. */
internal fun ui9HostOwnsTrack(identity: UI9ActionIdentity, endpointId: String, hostUri: String): Boolean =
    endpointId.isNotBlank() && ui9WireTrackId(identity.id) && identity.sourceId == endpointId &&
        identity.origin == "STREAMING" &&
        (identity.uri.isBlank() || (hostUri.isNotBlank() && identity.uri == hostUri))

internal sealed interface UI9RemoteEdit {
    data class Remove(val index: Int) : UI9RemoteEdit
    data class Move(val from: Int, val to: Int) : UI9RemoteEdit
    data object Clear : UI9RemoteEdit
}

/** A successful GET is not authority for an older row. Reordering or removal of
 * indistinguishable appearances is rejected rather than guessing an occurrence.
 * This is a preflight only: a legacy host still has no server-side CAS. */
internal fun ui9RemoteEditMatches(expected: List<UI9ActionIdentity>,
                                  observed: List<UI9ActionIdentity>,
                                  live: List<UI9ActionIdentity>,
                                  edit: UI9RemoteEdit): Boolean {
    if (expected != observed || expected != live || expected.any { it.id.isBlank() }) return false
    fun unique(index: Int): Boolean = index in expected.indices &&
        expected.count { it.id == expected[index].id } == 1
    return when (edit) {
        is UI9RemoteEdit.Remove -> unique(edit.index)
        is UI9RemoteEdit.Move -> edit.from != edit.to && unique(edit.from) && unique(edit.to)
        UI9RemoteEdit.Clear -> true
    }
}

/** Confirmation arguments are a pair. CANCEL without a ticket cannot cancel a
 * different pending request. A ticket without an action cannot start playback. */
internal fun ui9ConfirmationArgumentsValid(action: RemoteQueueAction?, hasTicket: Boolean): Boolean =
    (action != null) == hasTicket
