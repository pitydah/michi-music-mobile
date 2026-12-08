package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9RemoteTransportLayoutTest {
    @Test fun smallWindowsStackRatherThanCompressTransport() {
        assertTrue(ui9RemoteTransportLayout(160f).stacked)
        assertFalse(ui9RemoteTransportLayout(168f).stacked)
        assertEquals(0f, ui9RemoteTransportLayout(168f).paddingDp, 0f)
    }
    @Test fun expandedWindowsStayWithinReach() {
        assertEquals(420f, ui9RemoteTransportLayout(1200f).widthDp, 0f)
        assertEquals(16f, ui9RemoteTransportLayout(320f).paddingDp, 0f)
    }
    @Test fun allSupportedWidthsPreserveSlotBudget() {
        for (w in 48..1600) {
            val p = ui9RemoteTransportLayout(w.toFloat())
            assertTrue(p.widthDp <= w && p.widthDp <= 420f)
            if (!p.stacked) assertTrue(p.widthDp - p.paddingDp * 2f >= 168f)
            else assertTrue(p.widthDp >= 48f)
        }
    }
}
