package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

class UI9PlaylistFrameGestureTest {
    @Test fun tapAndJitterDoNotMoveCrop() {
        val g = UI9PlaylistFrameGesture(200, 100, 10f)
        assertFalse(g.update(3f, 4f, 1f, true, false).consume)
        assertFalse(g.update(3f, 4f, 1f, true, true).consume)
        assertTrue(g.finished)
    }

    @Test fun explicitAdjustmentOwnsVerticalAndHorizontalAfterSlop() {
        val horizontal = UI9PlaylistFrameGesture(200, 100, 10f)
        assertEquals(-.1f, horizontal.update(30f, 0f, 1f, true, false).delta!!.x, .0001f)
        val vertical = UI9PlaylistFrameGesture(200, 100, 10f)
        assertEquals(-.2f, vertical.update(0f, 30f, 1f, true, false).delta!!.y, .0001f)
    }

    @Test fun scaleChangeDoesNotResetOwnedGesture() {
        val g = UI9PlaylistFrameGesture(100, 100, 10f)
        assertEquals(-.2f, g.update(30f, 0f, 1f, true, false).delta!!.x, .0001f)
        assertEquals(-.1f, g.update(50f, 0f, 2f, true, false).delta!!.x, .0001f)
        assertEquals(-.1f, g.update(80f, 0f, 3f, true, false).delta!!.x, .0001f)
    }

    @Test fun revokedAuthorityIsTerminalEvenIfItReturns() {
        val g = UI9PlaylistFrameGesture(100, 100, 10f)
        assertTrue(g.update(30f, 0f, 1f, true, false).consume)
        assertFalse(g.update(50f, 0f, 1f, false, false).consume)
        assertTrue(g.finished)
        assertNull(g.update(70f, 0f, 1f, true, true).delta)
    }

    @Test fun invalidScaleGeometryAndCoordinatesNeverEdit() {
        for (g in listOf(UI9PlaylistFrameGesture(0, 100, 10f), UI9PlaylistFrameGesture(100, 100, Float.NaN))) {
            assertFalse(g.update(30f, 0f, 1f, true, false).consume)
        }
        assertFalse(UI9PlaylistFrameGesture(100, 100, 10f).update(30f, 0f, Float.NaN, true, false).consume)
        assertFalse(UI9PlaylistFrameGesture(100, 100, 10f).update(Float.POSITIVE_INFINITY, 0f, 1f, true, false).consume)
    }

    @Test fun releaseIsConsumedOnceAndOnlyWhileOwned() {
        val g = UI9PlaylistFrameGesture(100, 100, 10f)
        g.update(30f, 0f, 1f, true, false)
        val end = g.update(40f, 0f, 1f, true, true)
        assertTrue(end.consume)
        assertEquals(-.1f, end.delta!!.x, .0001f)
        assertFalse(g.update(50f, 0f, 1f, true, true).consume)
    }
}
