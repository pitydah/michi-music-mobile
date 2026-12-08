package org.michimusic.mobile.ui.coverflow

import org.junit.Assert.*
import org.junit.Test

class UI9CoverFlowAuthorityTest {
    @Test fun sideIntentBelongsToExactRevisionEvenAcrossAba() {
        val a = Any(); val b = Any(); val again = Any()
        val request = UI9CoverFlowIntent(a, "b", 1)
        assertTrue(request.matches(a, listOf("a", "b")))
        assertFalse(request.matches(b, listOf("a", "b")))
        assertFalse(request.matches(again, listOf("a", "b")))
    }
    @Test fun changedOrderOrDeletedAlbumRevokesRequest() {
        val revision = Any(); val request = UI9CoverFlowIntent(revision, "b", 1)
        assertFalse(request.matches(revision, listOf("b", "a")))
        assertFalse(request.matches(revision, listOf("a", "c")))
    }
    @Test fun duplicateAndBlankIdentityCannotAuthorize() {
        val r = Any()
        assertFalse(UI9CoverFlowIntent(r, "b", 1).matches(r, listOf("b", "b")))
        assertFalse(UI9CoverFlowIntent(r, "", 1).matches(r, listOf("a", "")))
    }
    @Test fun currentPageDuringDragIsNotSettledEvidence() {
        assertNull(ui9CoverFlowCenteredIndex(1, 0, .1f, true, true, 3))
        assertNull(ui9CoverFlowCenteredIndex(1, 1, 0f, true, true, 3))
    }
    @Test fun noMeasuredMatchingPageMeansNoPublication() {
        assertNull(ui9CoverFlowCenteredIndex(1, 1, 0f, false, false, 3))
    }
    @Test fun partiallyOffsetOrNonFinitePageIsNotCentered() {
        for (offset in listOf(.01f, -.01f, Float.NaN, Float.POSITIVE_INFINITY))
            assertNull(ui9CoverFlowCenteredIndex(1, 1, offset, false, true, 3))
    }
    @Test fun centeredValidIndexIsPublishedAndInvalidIndexIsRejected() {
        assertEquals(1, ui9CoverFlowCenteredIndex(1, 1, 0f, false, true, 3))
        assertNull(ui9CoverFlowCenteredIndex(3, 3, 0f, false, true, 3))
        assertNull(ui9CoverFlowCenteredIndex(0, 0, 0f, false, true, 0))
    }
    @Test fun sideReservationWinsOverOldCenteredObservation() {
        val r = UI9CoverFlowIntent(Any(), "b", 1)
        assertEquals(UI9CoverFlowEvent.Select(r), ui9CoverFlowEvent(r, 0))
        assertEquals(UI9CoverFlowEvent.Centered(1), ui9CoverFlowEvent(null, 1))
        assertNull(ui9CoverFlowEvent(null, null))
    }
}
