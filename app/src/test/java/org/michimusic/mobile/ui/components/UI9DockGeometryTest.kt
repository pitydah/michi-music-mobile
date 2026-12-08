package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9DockGeometryTest {
    @Test fun measuredSplitWindowWinsOverTabletConfiguration() {
        assertEquals(320, ui9DockWindowWidth(320f, 900, 1f))
        assertEquals(520, ui9DockWindowWidth(1000f, 1000, 1f))
        assertEquals(720, ui9DockWindowWidth(1000f, 1000, 2f))
    }
    @Test fun unboundedConstraintsUseConfiguration() {
        assertEquals(320, ui9DockWindowWidth(Float.POSITIVE_INFINITY, 320, 1f))
        assertEquals(0, ui9DockWindowWidth(0f, 320, 1f))
    }
    @Test fun normal320DpHasFiveDisjoint48DpTargets() {
        val g = ui9DockGeometry(320, 700f, 1f, 5, false, 64)
        assertFalse(g.scroll)
        assertEquals(5, g.columns)
        assertTrue((g.surfaceWidth - g.innerPadding * 2) / g.columns >= 48)
        assertTrue(g.rowHeight >= 48)
    }
    @Test fun largeFontPreservesExistingTwoRowLayout() {
        val g = ui9DockGeometry(320, 700f, 2f, 5, true, 88)
        assertFalse(g.scroll)
        assertEquals(3, g.columns)
        assertEquals(190, g.height)
        assertTrue((g.surfaceWidth - g.innerPadding * 2) / g.columns - 4 >= 48)
        assertTrue(g.rowHeight >= 48)
    }
    @Test fun shortLandscapeUsesOneScrollableRow() {
        val g = ui9DockGeometry(320, 240f, 2f, 5, true, 88)
        assertTrue(g.scroll)
        assertTrue(g.height < 144)
        assertTrue(g.scrollTargetWidth >= 48)
        assertTrue(g.rowHeight >= 48)
    }
    @Test fun narrowSplitWindowNeverCompressesFiveTargets() {
        val g = ui9DockGeometry(160, 700f, 1f, 5, false, 64)
        assertTrue(g.scroll)
        assertTrue(g.scrollTargetWidth >= 48)
    }
    @Test fun widthsAndScalesRetainLegalSlots() {
        for (width in listOf(160,220,240,280,320,393,480,520,720)) {
            for (scale in listOf(1f,1.3f,1.5f,1.7f,2f)) {
                for (height in listOf(240f,700f)) {
                    for (stacked in listOf(false,true)) {
                        val g = ui9DockGeometry(width,height,scale,5,stacked,64)
                        assertTrue(g.rowHeight >= 48)
                        if (g.scroll) assertTrue(g.scrollTargetWidth >= 48)
                        else assertTrue((g.surfaceWidth - g.innerPadding * 2) / g.columns -
                            (if (g.columns < 5) 4 else 0) >= 48)
                    }
                }
            }
        }
    }
}
