package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.link.dto.UI9QueueRevision
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class UI9RemoteStartPolicyTest {
    private val a = Track(id = "a", title = "A", sourceId = "host", source = TrackSource.STREAMING, filepath = "https://host/a")
    private val b = a.copy(id = "b", filepath = "https://host/b")
    private val r = UI9QueueRevision("boot", "queue", 0, listOf("a1","b1"), listOf("a","b"))
    @Test fun pausedOrStoppedUniqueRequiresExplicitTrack() {
        for (state in listOf("paused", "stopped")) assertEquals(UI9RemoteStartPlan.EXPLICIT_TRACK, ui9RemoteStartPlan(r, 1, state, true))
    }
    @Test fun playingUsesObservedOrExactJump() {
        assertEquals(UI9RemoteStartPlan.OBSERVED, ui9RemoteStartPlan(r, 1, "playing", true))
        assertEquals(UI9RemoteStartPlan.JUMP, ui9RemoteStartPlan(r, 1, "playing", false))
    }
    @Test fun duplicateCannotStartViaBareTrack() {
        val duplicates = r.copy(trackIds = listOf("a","a"))
        assertEquals(UI9RemoteStartPlan.REJECT, ui9RemoteStartPlan(duplicates, 1, "paused", true))
        assertEquals(UI9RemoteStartPlan.JUMP, ui9RemoteStartPlan(duplicates, 1, "playing", false))
    }
    @Test fun unknownOrIncompatibleStateCannotStart() {
        assertEquals(UI9RemoteStartPlan.REJECT, ui9RemoteStartPlan(null, 0, "paused", true))
        assertEquals(UI9RemoteStartPlan.REJECT, ui9RemoteStartPlan(r, 1, "preparing", true))
        assertEquals(UI9RemoteStartPlan.REJECT, ui9RemoteStartPlan(r, 1, "paused", false))
        assertEquals(UI9RemoteStartPlan.REJECT, ui9RemoteStartPlan(r, 2, "playing", true))
    }
    @Test fun remoteCatalogMetadataDoesNotMakeQueueIdentityAmbiguous() {
        assertEquals(UI9PlayNowDecision.Existing(0), ui9RemotePlayNowDecision(listOf(a,b), a.copy(size=100L,contentHash="hash"), r, "host", a.filepath))
    }
    @Test fun remoteOwnerAndRevisionRequired() {
        assertEquals(UI9PlayNowDecision.Rejected, ui9RemotePlayNowDecision(listOf(a,b), a.copy(sourceId="other"), r, "host", a.filepath))
        assertEquals(UI9PlayNowDecision.Rejected, ui9RemotePlayNowDecision(listOf(b,a), a, r, "host", a.filepath))
        assertEquals(UI9PlayNowDecision.Rejected, ui9RemotePlayNowDecision(listOf(a,b), a, null, "host", a.filepath))
    }
    @Test fun duplicateHostOccurrenceNeverSelectsFirst() {
        assertEquals(UI9PlayNowDecision.Rejected, ui9RemotePlayNowDecision(listOf(a,a), a, r.copy(trackIds=listOf("a","a")), "host", a.filepath))
    }
    @Test fun absentHostTrackUsesConfirmationPath() {
        val onlyB = r.copy(itemIds=listOf("b1"),trackIds=listOf("b"))
        assertEquals(UI9PlayNowDecision.NewQueue, ui9RemotePlayNowDecision(listOf(b), a, onlyB, "host", a.filepath))
    }
}
