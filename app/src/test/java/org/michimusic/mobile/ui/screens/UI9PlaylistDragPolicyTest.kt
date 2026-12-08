package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

class UI9PlaylistDragPolicyTest {
    private val a = UI9PlaylistRowIdentity("a", "id-a", "root", "LOCAL", "content://a")
    private val b = UI9PlaylistRowIdentity("b", "id-b", "root", "LOCAL", "content://b")
    private val c = UI9PlaylistRowIdentity("c", "id-c", "root", "LOCAL", "content://c")

    @Test fun stationaryFingerFindsNewDestinationAfterScroll() {
        val before = listOf(UI9PlaylistDragRow(0, "a", 40f), UI9PlaylistDragRow(1, "b", 100f))
        val after = listOf(UI9PlaylistDragRow(0, "a", -20f), UI9PlaylistDragRow(1, "b", 40f),
            UI9PlaylistDragRow(2, "c", 100f))
        assertEquals(1, ui9PlaylistDragGeometry("a", 100f, 60f, before, 0f, 120f, 30f).destination)
        val result = ui9PlaylistDragGeometry("a", 100f, 120f, after, 0f, 120f, 30f)
        assertEquals(2, result.destination)
        assertEquals(120f, result.translation, 0f)
        assertEquals(1, result.edge)
    }

    @Test fun offscreenOriginDoesNotResetViewportCenter() {
        val result = ui9PlaylistDragGeometry("a", 100f, 180f, listOf(UI9PlaylistDragRow(2, "c", 100f)),
            0f, 120f, 30f)
        assertEquals(2, result.destination)
        assertEquals(180f, result.translation, 0f)
    }

    @Test fun emptyViewportDoesNotInventDestination() {
        assertNull(ui9PlaylistDragGeometry("a", 50f, 10f, emptyList(), 0f, 0f, 52f).destination)
    }

    @Test fun dropRejectsReorderUriChangeAndWrongOwner() {
        val rows = listOf(a, b, c)
        assertTrue(ui9PlaylistDropAllowed(rows, rows, "a", 0, 2))
        assertFalse(ui9PlaylistDropAllowed(rows, listOf(b, a, c), "a", 0, 2))
        assertFalse(ui9PlaylistDropAllowed(rows, listOf(a.copy(uri = "content://other"), b, c), "a", 0, 2))
        assertFalse(ui9PlaylistDropAllowed(rows, rows, "b", 0, 2))
        assertFalse(ui9PlaylistDropAllowed(rows, rows, "a", 0, -1))
    }

    @Test fun semanticStepRejectsBoundariesAndUnrecognizedDirections() {
        val rows = listOf(a, b, c)
        assertEquals(1, ui9PlaylistStep(rows, rows, "a", 0, 1))
        assertEquals(0, ui9PlaylistStep(rows, rows, "b", 1, -1))
        assertNull(ui9PlaylistStep(rows, rows, "a", 0, -1))
        assertNull(ui9PlaylistStep(rows, rows, "c", 2, 1))
        assertNull(ui9PlaylistStep(rows, rows, "a", 0, 2))
        assertNull(ui9PlaylistStep(rows, rows, "a", -1, 1))
    }

    @Test fun semanticStepAndDragRejectRevisionAndDigestChanges() {
        val rows = listOf(a.copy(revision = 8, size = 123, digest = "old"), b, c)
        for (replacement in listOf(rows[0].copy(revision = 9), rows[0].copy(digest = "new"), rows[0].copy(size = 124))) {
            val current = listOf(replacement, b, c)
            assertNull(ui9PlaylistStep(rows, current, "a", 0, 1))
            assertFalse(ui9PlaylistDropAllowed(rows, current, "a", 0, 2))
        }
        assertNull(ui9PlaylistStep(rows, listOf(b, rows[0], c), "a", 0, 1))
    }

    @Test fun duplicateVisualKeysAndChangedFileEvidenceCannotAuthorizeStep() {
        val duplicateKeys = listOf(a, b.copy(key = a.key))
        val unknown = listOf(a.copy(uri = ""), b)
        assertNull(ui9PlaylistStep(duplicateKeys, duplicateKeys, "a", 0, 1))
        assertNull(ui9PlaylistStep(listOf(a,b), unknown, "a", 0, 1))
        assertNull(ui9PlaylistStep(listOf(a,b), listOf(a,b), "b", 0, 1))
    }

    @Test fun duplicateCanonicalIdsCannotAuthorizeReorder() {
        val rows = listOf(a, b.copy(id = a.id))
        assertFalse(ui9PlaylistDropAllowed(rows, rows, "a", 0, 1))
    }
}
