package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9IndexedRevisionTest {
    @Test fun legacyRequestMayLackClockButNotInventOne() {
        assertTrue(ui9IndexRevisionMatches(null, 7L))
        assertFalse(ui9IndexRevisionMatches(7L, null))
        assertFalse(ui9IndexRevisionMatches(7L, 8L))
        assertTrue(ui9IndexRevisionMatches(7L, 7L))
    }
    @Test fun missingDurableClockAndZeroAreDistinct() {
        assertTrue(ui9SavedIndexRevisionMatches(-1L, null))
        assertFalse(ui9SavedIndexRevisionMatches(-1L, 0L))
        assertFalse(ui9SavedIndexRevisionMatches(0L, null))
        assertTrue(ui9SavedIndexRevisionMatches(0L, 0L))
    }
    @Test fun invalidClockCannotAuthorizeOrRestore() {
        assertFalse(ui9IndexRevisionMatches(-2L, -2L))
        assertFalse(ui9IndexRevisionMatches(null, -2L))
        assertFalse(ui9SavedIndexRevisionMatches(-2L, null))
        assertFalse(ui9SavedIndexRevisionMatches(-1L, -1L))
    }
}
