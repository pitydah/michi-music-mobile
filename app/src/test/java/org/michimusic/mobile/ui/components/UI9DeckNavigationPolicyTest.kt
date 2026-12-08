package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9DeckNavigationPolicyTest {
    @Test fun normalAndExpandedWindowsReserveThreeSeparateSlots() {
        for (width in 144..1600) {
            val g = ui9DeckNavigationGeometry(width.toFloat())
            assertFalse(g.stacked); assertEquals(48, g.heightDp)
            assertTrue(width - 96 >= 48)
        }
    }
    @Test fun narrowAndInvalidWindowsNeverAssumeThreeSlots() {
        for (width in listOf(48f, 80f, 143.9f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val g = ui9DeckNavigationGeometry(width)
            assertTrue(g.stacked); assertEquals(144, g.heightDp)
        }
    }
    @Test fun onlyCurrentFrontAndOrderedKeysCanNavigate() {
        val ids = listOf("a", "b", "c")
        assertTrue(ui9DeckNavigationCurrent("a", "a", ids, ids, true, false))
        assertFalse(ui9DeckNavigationCurrent("a", "b", ids, ids, true, false))
        assertFalse(ui9DeckNavigationCurrent("a", "a", ids, ids.reversed(), true, false))
        assertFalse(ui9DeckNavigationCurrent("a", "a", ids, listOf("a", "b", "d"), true, false))
    }
    @Test fun dragSettleDisabledAndAmbiguousFrontReject() {
        val ids = listOf("a", "b")
        assertFalse(ui9DeckNavigationCurrent("a", "a", ids, ids, true, true))
        assertFalse(ui9DeckNavigationCurrent("a", "a", ids, ids, false, false))
        assertFalse(ui9DeckNavigationCurrent("a", "a", listOf("a"), listOf("a"), true, false))
        assertFalse(ui9DeckNavigationCurrent("a", "a", listOf("a", "a"), listOf("a", "a"), true, false))
    }
}
