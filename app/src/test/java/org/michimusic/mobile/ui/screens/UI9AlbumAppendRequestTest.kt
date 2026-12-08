package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track

class UI9AlbumAppendRequestTest {
    private val a = Track(id = "a", title = "A", filepath = "content://music/a", size = 10)
    private val b = a.copy(id = "b", filepath = "content://music/b")
    @Test fun orderAndAllMembersAreFrozen() {
        val rows = mutableListOf(a,b); val request = UI9AlbumAppendRequest("album", rows)
        rows.reverse()
        assertEquals(listOf(a,b), request.tracks)
        assertTrue(request.matches("album", listOf(a,b)))
        assertFalse(request.matches("album", rows))
        assertFalse(request.matches("album", listOf(a)))
    }
    @Test fun secondMemberCannotChangeBehindSameCover() {
        val request = UI9AlbumAppendRequest("album", listOf(a,b))
        assertFalse(request.matches("album", listOf(a,b.copy(size=11))))
        assertFalse(request.matches("album", listOf(a,b.copy(filepath="content://other/b"))))
        assertFalse(request.matches("album", listOf(a,b.copy(sourceId="different"))))
        assertFalse(request.matches("album", listOf(a,b.copy(contentHash="different"))))
    }
    @Test fun ownerAndCardinalityAreExact() {
        val request = UI9AlbumAppendRequest("album", listOf(a,b))
        assertFalse(request.matches("other", listOf(a,b)))
        assertFalse(request.matches("album", listOf(a,b,a)))
        assertFalse(UI9AlbumAppendRequest("album", listOf(a,a)).valid)
        assertFalse(UI9AlbumAppendRequest("album", emptyList()).valid)
        assertFalse(UI9AlbumAppendRequest("", listOf(a)).valid)
    }
    @Test fun cosmeticMetadataDoesNotRetargetAnAlbum() {
        assertTrue(UI9AlbumAppendRequest("album", listOf(a,b)).matches("album", listOf(a.copy(title="new"),b)))
    }
}
