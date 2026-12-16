package org.michimusic.mobile.artist.artwork

import org.junit.Assert.*
import org.junit.Test

class ArtistArtworkSlotQualityTest {
    @Test fun squareFitsMosaicNotHero() {
        assertTrue(artistArtworkFitsSlot(ArtworkSlot.ARTIST_THUMB, 640, 640))
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 640, 640))
    }
    @Test fun landscapeFitsBoth() {
        assertTrue(artistArtworkFitsSlot(ArtworkSlot.ARTIST_THUMB, 1600, 900))
        assertTrue(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 1600, 900))
    }
    @Test fun rejectsInsufficientHeightAndWidth() {
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 800, 449))
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 799, 450))
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_THUMB, 319, 800))
    }
    @Test fun rejectsOversizedAndMalformed() {
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_THUMB, Int.MAX_VALUE, Int.MAX_VALUE))
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, -800, 450))
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 6000, 4000))
    }
    @Test fun boundariesAreInclusive() {
        assertTrue(artistArtworkFitsSlot(ArtworkSlot.ARTIST_THUMB, 320, 320))
        assertTrue(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 800, 640))
        assertFalse(artistArtworkFitsSlot(ArtworkSlot.ARTIST_HERO, 800, 641))
    }
}
