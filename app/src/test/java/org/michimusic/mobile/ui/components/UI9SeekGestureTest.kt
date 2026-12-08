package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9SeekGestureTest {
    private fun gesture() = UI9SeekGesture(10f, 10f, 100f, 8f)
    @Test fun tapCommitsExactlyOnce() {
        val g = gesture()
        assertEquals(.1f, g.preview!!, .001f)
        assertEquals(.12f, g.update(12f, 10f, false, false, false)!!, .001f)
        assertNull(g.update(12f, 10f, false, false, false))
        assertNull(g.preview)
    }
    @Test fun horizontalDragPreviewsAndCommitsFinalPositionOnly() {
        val g = gesture()
        assertNull(g.update(35f, 11f, true, false, false))
        assertEquals(UI9SeekGesture.Phase.HORIZONTAL, g.phase)
        assertEquals(.35f, g.preview!!, .001f)
        assertNull(g.update(80f, 15f, true, false, false))
        assertEquals(.9f, g.update(90f, 15f, false, false, false)!!, .001f)
    }
    @Test fun verticalOrDiagonalScrollCancels() {
        for (x in listOf(11f, 30f)) {
            val g = gesture()
            assertNull(g.update(x, 30f, true, false, false))
            assertEquals(UI9SeekGesture.Phase.CANCELLED, g.phase)
            assertNull(g.update(80f, 30f, false, false, false))
        }
    }
    @Test fun competingPointerOrConsumedEventCancelsEvenDuringDrag() {
        for (competing in listOf(true, false)) {
            val g = gesture()
            g.update(40f, 10f, true, false, false)
            assertNull(g.update(80f, 10f, true, competing, !competing))
            assertNull(g.update(90f, 10f, false, false, false))
        }
    }
    @Test fun cancellationAndInvalidGeometryNeverCommit() {
        val g = gesture(); g.cancel()
        assertNull(g.update(80f, 10f, false, false, false))
        assertNull(UI9SeekGesture(10f, 10f, 0f, 8f).update(10f, 10f, false, false, false))
        assertNull(gesture().update(Float.NaN, 10f, false, false, false))
    }
    @Test fun extremesClampToPhysicalChronologicalAxis() {
        assertEquals(0f, gesture().update(-20f, 10f, false, false, false)!!, 0f)
        assertEquals(1f, gesture().update(120f, 10f, false, false, false)!!, 0f)
    }
}
