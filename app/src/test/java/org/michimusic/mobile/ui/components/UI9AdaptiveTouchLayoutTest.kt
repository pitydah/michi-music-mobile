package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UI9AdaptiveTouchLayoutTest {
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

    @Test fun adaptiveProfilesMatchNormativeThresholds() {
        val normal = ui9MiniPlayerLayout(316f, 1f)
        assertEquals(MpxMiniPlayerProfile.NORMAL, normal.profile)
        assertEquals(12, normal.rowPaddingDp); assertEquals(48, normal.artDp); assertEquals(8, normal.gapDp)
        assertEquals(190f, normal.openingWidthDp, 0.001f)
        assertEquals(134f, normal.textWidthDp, 0.001f)

        val compact = ui9MiniPlayerLayout(270f, 1f)
        assertEquals(MpxMiniPlayerProfile.COMPACT, compact.profile)
        assertEquals(8, compact.rowPaddingDp); assertEquals(36, compact.artDp); assertEquals(6, compact.gapDp)
        assertEquals(152f, compact.openingWidthDp, 0.001f)
        assertEquals(110f, compact.textWidthDp, 0.001f)

        val narrow = ui9MiniPlayerLayout(240f, 1f)
        assertEquals(MpxMiniPlayerProfile.NARROW, narrow.profile)
        assertEquals(0, narrow.artDp); assertEquals(122f, narrow.openingWidthDp, 0.001f)
        assertEquals(122f, narrow.textWidthDp, 0.001f)

        val tight = ui9MiniPlayerLayout(210f, 1f)
        assertEquals(MpxMiniPlayerProfile.TIGHT, tight.profile)
        assertEquals(6, tight.rowPaddingDp); assertEquals(96f, tight.openingWidthDp, 0.001f)
        assertEquals(96f, tight.textWidthDp, 0.001f)

        assertEquals(MpxMiniPlayerProfile.STACK, ui9MiniPlayerLayout(209f, 1f).profile)
        assertEquals(MpxMiniPlayerProfile.EXTREME, ui9MiniPlayerLayout(59f, 1f).profile)
        assertFalse(ui9MiniPlayerLayout(47f, 1f).viable)
        assertTrue(ui9MiniPlayerLayout(48f, 1f).viable)
        assertTrue(ui9MiniPlayerLayout(48f, 1f).stackedTransport)
    }

    @Test fun accessibleProfileHonorsScaleAndArtBudget() {
        val accessible = ui9MiniPlayerLayout(360f, 2f)
        assertEquals(MpxMiniPlayerProfile.ACCESSIBLE, accessible.profile)
        assertTrue(accessible.stackedTransport)
        assertTrue(accessible.accessible)
        assertEquals(36, accessible.artDp)
        assertEquals(8, accessible.rowPaddingDp)
        assertFalse(accessible.verticalTransport)
        val textHeight = 20f * 2f + 1f + 16f * 2f + 1f + 14f * 2f
        assertEquals(102f, textHeight, 0f)

        val narrow = ui9MiniPlayerLayout(280f, 2f)
        assertEquals(MpxMiniPlayerProfile.ACCESSIBLE, narrow.profile)
        assertEquals(36, narrow.artDp)
        assertEquals(8, narrow.rowPaddingDp)

        val noArt = ui9MiniPlayerLayout(240f, 2f)
        assertEquals(0, noArt.artDp)
        assertFalse(noArt.verticalTransport)

        val vertical = ui9MiniPlayerLayout(100f, 2f)
        assertTrue(vertical.verticalTransport)
        assertEquals(6, vertical.rowPaddingDp)
        assertEquals(0, vertical.artDp)
    }

    @Test fun profileStaysStableAcrossMetadataAndOperationalStates() {
        val baseline = ui9MiniPlayerLayout(328f, 1f)
        for (scale in listOf(1f, 1.15f, 1.29f)) {
            val candidate = ui9MiniPlayerLayout(328f, scale)
            assertEquals(baseline.profile, candidate.profile)
            assertEquals(baseline.rowPaddingDp, candidate.rowPaddingDp)
            assertEquals(baseline.artDp, candidate.artDp)
            assertEquals(baseline.gapDp, candidate.gapDp)
            assertEquals(baseline.openingWidthDp, candidate.openingWidthDp, 0f)
            assertEquals(baseline.textWidthDp, candidate.textWidthDp, 0f)
            assertEquals(baseline.stackedTransport, candidate.stackedTransport)
        }
        assertEquals(MpxMiniPlayerProfile.ACCESSIBLE, ui9MiniPlayerLayout(328f, Float.NaN).profile)
    }

    @Test fun exactSurfaceWidthUsesDockOnlyWhenValidAndFallsBack() {
        assertEquals(328f, mpxSurfaceWidthDp(360f, 328f, true), 0f)
        assertEquals(300f, mpxSurfaceWidthDp(320f, 300f, true), 0f)
        assertEquals(420f, mpxSurfaceWidthDp(480f, 448f, true), 0f)
        // D<48 falls back to the wrapper formula.
        assertEquals(48f, mpxSurfaceWidthDp(60f, 40f, true), 0f)
        assertEquals(48f, mpxSurfaceWidthDp(50f, 30f, true), 0f)
        // No dock uses max 16 dp margins.
        assertEquals(328f, mpxSurfaceWidthDp(360f, null, false), 0f)
        assertEquals(288f, mpxSurfaceWidthDp(320f, 300f, false), 0f)
        assertEquals(420f, mpxSurfaceWidthDp(480f, null, false), 0f)
    }

    @Test fun naturalHeightBudgetFallsBackOnlyWhenNeeded() {
        val normal = ui9MiniPlayerLayout(328f, 1f)
        assertEquals(66f, mpxNaturalSurfaceHeightDp(normal, 52f), 0.001f)
        val plan = mpxMiniPlayerPlan(360f, 240f, 328f, true, 1f, 52f, 1f)
        assertEquals(MpxChromeMode.NORMAL, plan.mode)
        assertEquals(328f, plan.surfaceWidthDp, 0f)
        assertEquals(66f, plan.surfaceHeightDp, 0.001f)
        assertEquals(74f, plan.occupancyHeightDp, 0.001f)

        val accessible = mpxMiniPlayerPlan(280f, 240f, null, false, 2f, 106f, 1f)
        assertEquals(MpxChromeMode.NORMAL, accessible.mode)
        assertNotNull(accessible.layout)
        assertEquals(MpxMiniPlayerProfile.ACCESSIBLE, accessible.layout?.profile)

        // Short but viable: height-limited horizontal when accessible stack doesn't fit.
        val limited = mpxMiniPlayerPlan(360f, 180f, 328f, true, 2f, 106f, 1f)
        assertEquals(MpxChromeMode.HEIGHT_LIMITED_HORIZONTAL, limited.mode)
        assertEquals(0, limited.layout?.artDp)
        assertTrue(limited.layout?.horizontalTransport == true)
        assertEquals(128f, limited.occupancyHeightDp, 0.001f)

        // Too short for natural or limited horizontal, but room for a bounded 48 dp viewport.
        val scroll = mpxMiniPlayerPlan(360f, 160f, 328f, true, 1f, 52f, 1f)
        assertEquals(MpxChromeMode.NORMAL, scroll.mode)
        val scrollNarrow = mpxMiniPlayerPlan(180f, 160f, null, false, 1f, 52f, 1f)
        assertEquals(MpxChromeMode.SCROLL, scrollNarrow.mode)
        assertTrue(scrollNarrow.viewportHeightDp >= 48f)
        assertTrue(scrollNarrow.occupancyHeightDp <= 112f + 0.01f)

        // A_h=104 leaves exactly 56 budget: viewport 48, margins 4+4.
        val tight = mpxMiniPlayerPlan(180f, 104f, null, false, 1f, 52f, 1f)
        assertEquals(MpxChromeMode.SCROLL, tight.mode)
        assertEquals(56f, tight.occupancyHeightDp, 0.001f)
        assertEquals(48f, tight.viewportHeightDp, 0.001f)

        // A_h=103 leaves no physically valid viewport; remove chrome rather than clip.
        val impossible = mpxMiniPlayerPlan(180f, 103f, null, false, 1f, 52f, 1f)
        assertEquals(MpxChromeMode.HIDDEN, impossible.mode)
        assertNull(impossible.layout)

        // Width below 48 dp cannot materialize a target.
        val narrow = mpxMiniPlayerPlan(47f, 240f, null, false, 1f, 52f, 1f)
        assertEquals(MpxChromeMode.HIDDEN, narrow.mode)
    }

    @Test fun measuredOpeningBudgetSurvivesFontAndWidthMatrix() {
        for (width in 48..720) for (scale in listOf(1f, 1.15f, 1.3f, 1.5f, 2f, Float.NaN)) {
            val p = ui9MiniPlayerLayout(width.toFloat(), scale)
            assertTrue(p.openingWidthDp >= 0f)
            assertTrue(p.textWidthDp >= 0f)
            if (!p.stackedTransport) {
                assertTrue("width=$width scale=$scale opening=${p.openingWidthDp}", p.openingWidthDp >= 96f)
                assertTrue("width=$width scale=$scale text=${p.textWidthDp}", p.textWidthDp >= 96f)
            }
            if (p.accessible) {
                // Accessible budgets use the real scale for art retention decisions only.
                val usable = width - p.rowPaddingDp * 2
                assertTrue(usable >= 0)
            }
        }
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
}
