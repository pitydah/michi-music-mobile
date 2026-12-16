package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistArtworkGalleryLayoutTest {
    @Test fun compactThresholdIsActualUsableWidth() {
        assertEquals(1, artistArtworkGalleryLayout(288f, 1f, false).columns)
        assertEquals(1, artistArtworkGalleryLayout(328f, 1f, false).columns)
        assertEquals(2, artistArtworkGalleryLayout(336f, 1f, false).columns)
        assertEquals(2, artistArtworkGalleryLayout(358f, 1f, false).columns)
    }
    @Test fun tabletsHaveThreeColumnsOnlyAboveThreshold() {
        assertEquals(2, artistArtworkGalleryLayout(607f, 1f, true).columns)
        assertEquals(3, artistArtworkGalleryLayout(608f, 1f, true).columns)
        assertEquals(3, artistArtworkGalleryLayout(808f, 1f, true).columns)
    }
    @Test fun accessibilityAlwaysUsesSingleColumnAtLargeScale() {
        for (width in listOf(288f, 358f, 808f)) assertEquals(1, artistArtworkGalleryLayout(width, 2f, true).columns)
        assertEquals(2, artistArtworkGalleryLayout(358f, 1.5f, false).columns)
    }
    @Test fun invalidDimensionsFailToOneColumn() {
        assertEquals(1, artistArtworkGalleryLayout(Float.POSITIVE_INFINITY, 1f, false).columns)
        assertEquals(1, artistArtworkGalleryLayout(808f, Float.NaN, false).columns)
        assertEquals(1, artistArtworkGalleryLayout(808f, 0f, false).columns)
    }
    @Test fun aspectRatioDoesNotChangeColumns() {
        val a = artistArtworkGalleryLayout(358f, 1f, false); val b = artistArtworkGalleryLayout(358f, 1f, true)
        assertEquals(a.columns, b.columns); assertEquals(1f, a.aspectRatio); assertEquals(16f / 9f, b.aspectRatio)
    }
    @Test fun focusDisplaysPercentAndNeverNaN() {
        assertEquals(0, artistArtworkFocusPercent(0f)); assertEquals(50, artistArtworkFocusPercent(.5f))
        assertEquals(100, artistArtworkFocusPercent(1f)); assertEquals(100, artistArtworkFocusPercent(1.2f))
        assertEquals(0, artistArtworkFocusPercent(-.1f)); assertEquals(50, artistArtworkFocusPercent(Float.NaN))
    }
}
