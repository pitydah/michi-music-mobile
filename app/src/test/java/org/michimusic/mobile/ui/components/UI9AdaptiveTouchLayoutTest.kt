package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9AdaptiveTouchLayoutTest {
    @Test fun smallWindowWinsOverTabletConfiguration() {
        val p = ui9PlayerViewport(320f, 600f, 1f, 1200, 1000)
        assertTrue(p.compact); assertTrue(p.scroll); assertEquals(206, p.artworkHeightDp)
    }
    @Test fun largeFontAlwaysEnablesScroll() {
        assertTrue(ui9PlayerViewport(800f, 1000f, 2f, 800, 1000).scroll)
    }
    @Test fun artworkCannotExceedNarrowWindow() {
        assertEquals(124, ui9PlayerViewport(160f, 800f, 1f, 1200, 1000).artworkHeightDp)
    }
    @Test fun nonFiniteConstraintsUseConfigurationFallback() {
        assertFalse(ui9PlayerViewport(Float.POSITIVE_INFINITY, Float.NaN, 1f, 400, 800).scroll)
    }
    @Test fun tabletControlsRemainInCentralReachZone() {
        val p = ui9TransportLayout(1200f)
        assertEquals(420f, p.widthDp, 0f); assertFalse(p.compact)
        assertTrue(p.sideSlotDp >= 48f); assertTrue(p.playSlotDp >= 48f)
    }
    @Test fun compactPrimaryTargetsDoNotOverlap() {
        for (w in listOf(144f, 160f, 240f, 279f, 280f, 320f)) {
            val p = ui9TransportLayout(w)
            assertFalse(p.vertical); assertTrue(p.sideSlotDp >= 48f); assertTrue(p.playSlotDp >= 48f)
        }
    }
    @Test fun veryNarrowWindowUsesSeparateRows() {
        assertTrue(ui9TransportLayout(143f).vertical)
        assertFalse(ui9TransportLayout(144f).vertical)
    }
    @Test fun miniPlayerReservesTextSpaceBeforeArt() {
        val compact = ui9MiniPlayerLayout(280f, 1f)
        val normal = ui9MiniPlayerLayout(360f, 1f)
        assertTrue(compact.artDp < normal.artDp); assertTrue(compact.rowPaddingDp < normal.rowPaddingDp)
        assertTrue(compact.endpointMaxDp < normal.endpointMaxDp)
        assertEquals(0, ui9MiniPlayerLayout(230f, 1f).artDp)
        assertEquals(compact, ui9MiniPlayerLayout(360f, 2f))
    }
    @Test fun measuredWindowCanGrowBeyondStaleConfiguration() {
        val p = ui9PlayerViewport(800f, 900f, 1f, 320, 500)
        assertFalse(p.compact); assertFalse(p.scroll); assertEquals(240, p.artworkHeightDp)
    }
    @Test fun narrowWindowStacksTransportBeforeOpeningTargetCollapses() {
        assertTrue(ui9MiniPlayerLayout(180f, 1f).stackedTransport)
        assertFalse(ui9MiniPlayerLayout(280f, 1f).stackedTransport)
        assertTrue(ui9MiniPlayerLayout(220f, 2f).stackedTransport)
    }
    @Test fun veryNarrowWindowSeparatesAllThreeTargets() {
        val p = ui9MiniPlayerLayout(80f, 1f)
        assertTrue(p.stackedTransport); assertTrue(p.verticalTransport)
        assertEquals(0, p.artDp)
    }
    @Test fun measuredOpeningBudgetSurvivesFontAndWidthMatrix() {
        for (width in 48..720) for (scale in listOf(1f, 1.3f, 1.5f, 2f, Float.NaN)) {
            val p = ui9MiniPlayerLayout(width.toFloat(), scale)
            val usable = width - p.rowPaddingDp * 2
            assertTrue(usable >= 48)
            if (!p.stackedTransport) assertTrue(usable - 102 >= 96)
            if (!p.verticalTransport) assertTrue(usable >= 96)
            if (p.artDp > 0) {
                val title = usable - (if (p.stackedTransport) 0 else 102) - p.artDp - p.gapDp
                assertTrue(title >= 48)
            }
        }
    }
}
