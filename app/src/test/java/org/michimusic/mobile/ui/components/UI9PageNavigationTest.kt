package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9PageNavigationTest {
    @Test fun navigationDoesNotWrapOrClampToAnotherPage() {
        val keys = listOf("a", "b", "c")
        assertNull(ui9AdjacentPageKey(keys, 0, -1))
        assertEquals("b", ui9AdjacentPageKey(keys, 0, 1))
        assertEquals("a", ui9AdjacentPageKey(keys, 1, -1))
        assertNull(ui9AdjacentPageKey(keys, 2, 1))
    }
    @Test fun duplicateAndStalePagesCannotNavigate() {
        assertNull(ui9AdjacentPageKey(listOf("a", "b", "b"), 0, 1))
        assertNull(ui9AdjacentPageKey(listOf("a", "a", "b"), 1, 1))
        assertNull(ui9AdjacentPageKey(listOf("a"), 2, -1))
    }
    @Test fun indicatorWindowIsBoundedAndContainsCurrentPage() {
        assertEquals(0..6, ui9PageIndicatorWindow(10000, 0))
        assertEquals(9993..9999, ui9PageIndicatorWindow(10000, 9999))
        assertTrue(500 in ui9PageIndicatorWindow(10000, 500))
        assertTrue(ui9PageIndicatorWindow(0, 0).isEmpty())
    }
}
