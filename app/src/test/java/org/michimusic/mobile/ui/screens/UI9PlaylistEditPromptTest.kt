package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.screens.PlaylistItem

class UI9PlaylistEditPromptTest {
    private val a = Track(id = "a", title = "A", sourceId = "root", source = TrackSource.LOCAL,
        filepath = "content://a", size = 10L)
    private val item = PlaylistItem("p", "mix", 1, listOf(a), listOf(a.id))
    @Test fun removalCannotRetargetSameIdAtAnotherUri() {
        val prompt = UI9PlaylistEditPrompt(item, UI9PlaylistEditKind.REMOVE, a)
        assertTrue(prompt.matches(item))
        assertFalse(prompt.matches(item.copy(tracks = listOf(a.copy(filepath = "content://replacement")))))
        assertFalse(prompt.matches(item.copy(tracks = listOf(a.copy(size = 11L)))))
    }
    @Test fun duplicateMembershipAndAmbiguousRowsReject() {
        val duplicate = item.copy(tracks = listOf(a, a), trackIds = listOf("a", "a"), trackCount = 2)
        assertFalse(UI9PlaylistEditPrompt(duplicate, UI9PlaylistEditKind.REMOVE, a).matches(duplicate))
        val ambiguous = item.copy(tracks = listOf(a, a.copy(filepath = "content://other")))
        assertFalse(UI9PlaylistEditPrompt(ambiguous, UI9PlaylistEditKind.REMOVE, a).matches(ambiguous))
    }
    @Test fun deletionAndRenameRequireDisplayedMembershipAndName() {
        val p = UI9PlaylistEditPrompt(item, UI9PlaylistEditKind.DELETE)
        assertTrue(p.matches(item))
        assertFalse(p.matches(item.copy(name = "new")))
        assertFalse(p.matches(item.copy(trackIds = listOf("b"))))
        assertFalse(p.matches(null))
    }
    @Test fun promptTransportsExactFileEvidenceToRepository() {
        val prompt = UI9PlaylistEditPrompt(item, UI9PlaylistEditKind.REMOVE, a)
        val evidence = requireNotNull(prompt.trackEvidence)
        assertEquals(org.michimusic.data.repository.UI9PlaylistTrackEvidence.capture(a), evidence)
        assertFalse(prompt.matches(item.copy(tracks = listOf(a.copy(sourceId = "other")))))
        assertFalse(prompt.matches(item.copy(tracks = listOf(a.copy(contentHash = "different")))))
    }
}
