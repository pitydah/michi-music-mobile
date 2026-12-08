package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9ModalListGeometryTest {
    @Test fun finiteLandscapeWinsOverFallback() {
        val p = ui9ModalListGeometry(600f, 160f, true)
        assertEquals(160f, p.viewportHeightDp, 0f)
        assertNotNull(p.footerHeightLimitDp)
        assertTrue(p.footerHeightLimitDp!! >= 64f)
        assertTrue(p.viewportHeightDp - p.footerHeightLimitDp!! >= 64f)
    }
    @Test fun tinyViewportUsesSingleLazyList() {
        assertNull(ui9ModalListGeometry(260f, 143f, true).footerHeightLimitDp)
        assertNotNull(ui9ModalListGeometry(260f, 144f, true).footerHeightLimitDp)
    }
    @Test fun noFooterDoesNotReserveSpace() {
        assertNull(ui9ModalListGeometry(320f, 400f, false).footerHeightLimitDp)
    }
    @Test fun narrowPaddingCannotConsumeTheTarget() {
        assertEquals(0f, ui9ModalListGeometry(48f, 300f, true).horizontalPaddingDp, 0f)
        assertEquals(20f, ui9ModalListGeometry(320f, 300f, true).horizontalPaddingDp, 0f)
    }
    @Test fun invalidOrUnboundedParentProducesFiniteLimits() {
        val p = ui9ModalListGeometry(Float.NaN, Float.POSITIVE_INFINITY, true)
        assertEquals(720f, p.viewportHeightDp, 0f)
        assertTrue(p.footerHeightLimitDp!!.isFinite())
        assertEquals(0f, ui9ModalListGeometry(-1f, -1f, true).viewportHeightDp, 0f)
    }
    @Test fun measuredMatrixPreservesBothRegions() {
        for (width in 48..1600 step 8) for (height in 48..1200 step 8) {
            val p = ui9ModalListGeometry(width.toFloat(), height.toFloat(), true)
            assertTrue(width - 2f * p.horizontalPaddingDp >= 48f)
            assertTrue(p.viewportHeightDp <= height)
            val footer = p.footerHeightLimitDp
            if (footer != null) {
                assertTrue(footer - 2f * p.verticalPaddingDp >= 48f)
                assertTrue(p.viewportHeightDp - footer >= 64f)
            }
        }
    }
}
