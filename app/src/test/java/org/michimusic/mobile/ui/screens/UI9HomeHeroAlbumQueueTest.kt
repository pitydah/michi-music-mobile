package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.Playlist
import org.michimusic.mobile.playback.ui9ActionFileEvidence

class UI9HomeHeroAlbumQueueTest {
    private val a = Track(id = "a", title = "A", filepath = "content://ui9/a")
    private val b = Track(id = "b", title = "B", filepath = "content://ui9/b")
    private val album = HomeHeroItem("album:1", HomeHeroKind.ALBUM, "1", "Album", "Artist", "2", emptyList(), a.filepath, listOf("a", "b"), "Escuchar",
        trackEvidence = listOf(a, b).map(::ui9ActionFileEvidence))
    @Test fun preservesExactAlbumOrder() {
        assertEquals(listOf(a, b), ui9HomeHeroAlbumQueue(album, listOf(b, a)))
    }
    @Test fun missingMemberCannotShiftFirstTrack() {
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(b)))
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(a)))
    }
    @Test fun exactEvidenceDisambiguatesSameIdButRejectsExactDuplicatesAndChangedAnchor() {
        assertEquals(listOf(a, b), ui9HomeHeroAlbumQueue(album, listOf(a, a.copy(filepath = "content://ui9/other"), b)))
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(a, a, b)))
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(a.copy(filepath = "content://ui9/replaced"), b)))
    }
    @Test fun laterMemberReplacementIsRejectedEvenWithSameAnchor() {
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(a, b.copy(filepath = "content://ui9/replaced"))))
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(a, b.copy(sourceId = "other"))))
        assertNull(ui9HomeHeroAlbumQueue(album, listOf(a, b.copy(size = 100L))))
    }
    @Test fun missingOrReorderedRenderedEvidenceRejects() {
        assertNull(ui9HomeHeroAlbumQueue(album.copy(trackEvidence = emptyList()), listOf(a, b)))
        assertNull(ui9HomeHeroAlbumQueue(album.copy(trackEvidence = album.trackEvidence.reversed()), listOf(a, b)))
    }
    @Test fun trackUsesExactRevisionNotBareIdOrAnchorOnly() {
        val item = album.copy(kind = HomeHeroKind.TRACK, sourceId = "a", trackIds = listOf("a"), trackEvidence = listOf(ui9ActionFileEvidence(a)))
        assertEquals(1, ui9HomeHeroTrackIndex(item, listOf(a.copy(filepath = "content://ui9/other"), a)))
        assertNull(ui9HomeHeroTrackIndex(item, listOf(a.copy(contentHash = "changed"))))
        assertNull(ui9HomeHeroTrackIndex(item, listOf(a, a)))
    }
    @Test fun playlistNavigationDoesNotSelectAnotherOwner() {
        val item = album.copy(kind = HomeHeroKind.PLAYLIST, sourceId = "p", playlistOwner = "owner")
        val p = Playlist(id = "p", name = "P", sourceId = "owner")
        assertEquals(true, ui9HomeHeroPlaylistCurrent(item, listOf(p)))
        assertEquals(false, ui9HomeHeroPlaylistCurrent(item, listOf(p.copy(sourceId = "other"))))
        assertEquals(false, ui9HomeHeroPlaylistCurrent(item, listOf(p, p.copy(sourceId = "other"))))
    }
}
