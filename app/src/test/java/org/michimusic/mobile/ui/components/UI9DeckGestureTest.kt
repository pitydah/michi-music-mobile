package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UI9DeckGestureTest {
    private val horizontal = UI9DeckAxis.HORIZONTAL
    private val vertical = UI9DeckAxis.VERTICAL

    @Test fun tapAndJitterDoNotClaim() {
        assertEquals(UI9DeckClaim.WAIT, ui9DeckClaim(horizontal, 3f, 4f, 8f))
        assertEquals(UI9DeckClaim.WAIT, ui9DeckClaim(vertical, 0f, 0f, 8f))
    }
    @Test fun wrongAxisAndAmbiguousDiagonalRejectBeforeConsumption() {
        assertEquals(UI9DeckClaim.REJECT, ui9DeckClaim(horizontal, 8f, 40f, 8f))
        assertEquals(UI9DeckClaim.REJECT, ui9DeckClaim(horizontal, 20f, 19f, 8f))
        assertEquals(UI9DeckClaim.REJECT, ui9DeckClaim(vertical, -40f, -8f, 8f))
    }
    @Test fun validSignedAxesCanClaim() {
        assertEquals(UI9DeckClaim.OWN, ui9DeckClaim(horizontal, -12f, 4f, 8f))
        assertEquals(UI9DeckClaim.OWN, ui9DeckClaim(vertical, 4f, 12f, 8f))
    }
    @Test fun lateDiagonalCancelsEvenAfterHorizontalClaim() {
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(120f, 100f, 2200f, 0f), 400f, 300f, 1f))
        assertFalse(UI9DeckRelease(120f, 100f, 0f, 2000f).isDirectional(vertical))
    }
    @Test fun bothPlaylistSwipeDirectionsPreserveCircularAdvance() {
        for (dx in listOf(-80f, 80f)) {
            assertTrue(ui9PlaylistSwipeAccepted(UI9DeckRelease(dx, 0f, 0f, 0f), 400f, 300f, 1f))
        }
    }
    @Test fun flingRequiresMinimumTravelMatchingVelocityAndDensityNormalization() {
        assertTrue(ui9PlaylistSwipeAccepted(UI9DeckRelease(-24f, 0f, -1500f, 0f), 400f, 300f, 1f))
        assertTrue(ui9PlaylistSwipeAccepted(UI9DeckRelease(48f, 0f, 3000f, 0f), 800f, 600f, 2f))
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(48f, 0f, 1500f, 0f), 800f, 600f, 2f))
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(24f, 0f, -2000f, 0f), 400f, 300f, 1f))
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(23f, 0f, 2000f, 0f), 400f, 300f, 1f))
    }
    @Test fun invalidGeometryAndNonfiniteEvidenceReject() {
        assertEquals(UI9DeckClaim.REJECT, ui9DeckClaim(horizontal, Float.NaN, 0f, 8f))
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(80f, 0f, 0f, 0f), 0f, 300f, 1f))
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(80f, 0f, Float.NaN, 0f), 400f, 300f, 1f))
        assertFalse(ui9PlaylistSwipeAccepted(UI9DeckRelease(80f, 0f, 0f, 0f), 400f, 300f, 0f))
    }
}
