package org.michimusic.mobile.ui.coverflow

import org.junit.Assert.*
import org.junit.Test

class UI9CoverFlowNavigationTest {
    @Test fun previousAndNextAreBoundedExactRequests() {
        val keys = listOf("a", "b", "c")
        val revision = Any()
        assertEquals(UI9CoverFlowIntent(revision, "b", 1), ui9CoverFlowStepIntent(revision, keys, keys, 0, 0, 1))
        assertEquals(UI9CoverFlowIntent(revision, "b", 1), ui9CoverFlowStepIntent(revision, keys, keys, 2, 2, -1))
        assertNull(ui9CoverFlowStepIntent(revision, keys, keys, 0, 0, -1))
        assertNull(ui9CoverFlowStepIntent(revision, keys, keys, 2, 2, 1))
    }
    @Test fun invalidatedFramesAmbiguousTargetsAndInvalidStepReject() {
        val keys = listOf("a", "b", "c")
        val revision = Any()
        assertNull(ui9CoverFlowStepIntent(revision, keys, keys.reversed(), 1, 1, 1))
        assertNull(ui9CoverFlowStepIntent(revision, keys, keys, 1, null, 1))
        assertNull(ui9CoverFlowStepIntent(revision, keys, keys, 1, 0, 1))
        assertNull(ui9CoverFlowStepIntent(revision, keys, keys, 0, 0, 2))
        val ambiguous = listOf("a", "b", "b")
        assertNull(ui9CoverFlowStepIntent(revision, ambiguous, ambiguous, 0, 0, 1))
    }
}
