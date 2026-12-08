package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Track

class UI9TrackSelectionIdentityTest {
    private val a = Track(id = "42", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")

    @Test fun rowSelectionUsesSourceAndFileNotFirstId() {
        assertEquals(1, indexOfTrackOrNull(listOf(a, b), b))
        assertEquals(0, indexOfTrackOrNull(listOf(b, a), b))
        assertNull(indexOfTrackOrNull(listOf(a), b))
    }

    @Test fun bareIdsAndUnqualifiedOccurrencesFailClosed() {
        assertNull(indexOfTrackOrNull(listOf(a, b), a.id))
        assertNull(indexOfTrackOrNull(listOf(a, a), a))
        assertEquals(0, indexOfTrackOrNull(listOf(a), a.id))
    }
}
