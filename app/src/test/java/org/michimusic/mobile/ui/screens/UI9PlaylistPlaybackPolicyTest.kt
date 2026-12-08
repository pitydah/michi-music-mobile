package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Track

class UI9PlaylistPlaybackPolicyTest {
    private val a = Track(id = "shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")

    @Test fun repeatedSongKeepsItsSecondOccurrence() {
        assertEquals(2, playlistPlaybackIndex(listOf(a, b, a), 2, a))
    }

    @Test fun sameIdDifferentSourceDoesNotCollapseToFirstRow() {
        assertEquals(1, playlistPlaybackIndex(listOf(a, b), 1, b))
        assertNull(playlistPlaybackIndex(listOf(a, b), 0, b))
    }

    @Test fun staleOrMissingRowIsRejectedInsteadOfSearchingElsewhere() {
        assertNull(playlistPlaybackIndex(listOf(b, a), 0, a))
        assertNull(playlistPlaybackIndex(listOf(a), 1, a))
        assertNull(playlistPlaybackIndex(listOf(a), -1, a))
    }
}
