package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9MediaIdGrammarTest {
    @Test fun canonicalSongForms() {
        for (id in listOf("song/id", "album/a/song/id", "playlist/p/song/id", "artist/a/song/id", "artist/a/album/b/song/id"))
            assertEquals("id", ui9SongMediaId(id))
    }
    @Test fun contextNamedSongDoesNotStealSelector() {
        assertEquals("id", ui9SongMediaId("album/song/song/id"))
        assertEquals("id", ui9SongMediaId("artist/song/album/song/song/id"))
    }
    @Test fun malformedSongCannotBecomeAlbum() {
        for (id in listOf("album/a/song", "album/a/song/id/extra", "song/", "other/song/id", "album//song/id")) {
            assertNull(ui9SongMediaId(id)); assertFalse(ui9CollectionMediaId(id))
        }
    }
    @Test fun validCollectionsRetained() {
        for (id in listOf("albums", "artists", "songs", "playlists", "smart_last_added", "smart_top_tracks", "album/a", "artist/a", "artist/a/album/b", "playlist/p", "album/song")) {
            assertNull(ui9SongMediaId(id)); assertTrue(ui9CollectionMediaId(id))
        }
    }
}
