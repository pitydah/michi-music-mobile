package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9SelectionRevisionTest {
    @Test fun indexIsExactAndOrdered() {
        val r = UI9SelectionRevision(listOf("b", "a", "c")) { it }
        assertEquals(1, r.index("a")); assertEquals("c", r.row("c")); assertNull(r.index("d"))
    }
    @Test fun duplicateKeyCannotSelectAnyOccurrence() {
        val r = UI9SelectionRevision(listOf("a1", "a2", "b1", "a3")) { it.first() }
        assertNull(r.index('a')); assertEquals(2, r.index('b'))
    }
    @Test fun snapshotIsIndependentOfMutableInput() {
        val input = mutableListOf("a", "b"); val r = UI9SelectionRevision(input) { it }
        input.reverse(); input.add("c"); assertEquals(listOf("a", "b"), r.rows); assertEquals(0, r.index("a"))
    }
    @Test fun replacementWithSameValuesIsNotSameRevision() {
        val a = UI9SelectionRevision(listOf("x")) { it }; val b = UI9SelectionRevision(listOf("x")) { it }
        assertFalse(b.canDispatch(a)); assertTrue(b.canDispatch(b)); a.retire(); assertFalse(a.canDispatch(a))
    }
    @Test fun retiredSnapshotNeverResolvesRow() {
        val r = UI9SelectionRevision(listOf("x")) { it }; r.retire(); assertNull(r.index("x")); assertNull(r.row("x"))
    }
    @Test fun identityCanIncludeOwnerAndBytes() {
        data class Row(val id: String, val owner: String, val size: Long)
        val a = Row("x", "one", 3); val b = Row("x", "two", 3)
        val r = UI9SelectionRevision(listOf(a,b)) { it }
        assertEquals(1, r.index(b)); assertNull(r.index(a.copy(size = 4)))
    }
    @Test fun emptyCollectionCannotSelect() {
        val r = UI9SelectionRevision(emptyList<String>()) { it }; assertNull(r.index("x"))
    }
    @Test fun semanticActionCannotStealAnotherRowsPhysicalRelease() {
        val a = UI9TouchArbiter(); a.begin(1); a.observe(1,true)
        assertFalse(a.claim(false)); assertTrue(a.claim(true)); assertFalse(a.claim(true))
    }
    @Test fun physicalReleaseCannotBeAdmittedWithoutContactGroup() {
        val a = UI9TouchArbiter(); assertFalse(a.claim(true)); assertTrue(a.claim(false))
    }
    @Test fun rootMultitouchCannotBeBypassedBySemanticAction() {
        val root = UI9WindowContactAuthority(); root.begin(1); root.observe(2,false); root.observe(1,true)
        assertFalse(root.claim(false)); assertFalse(root.claim(true)); root.reset(); assertTrue(root.claim(false))
    }
    @Test fun physicalClaimRequiresMatchingWindowGroup() {
        val root = UI9WindowContactAuthority(); val child = UI9WindowContactAuthority()
        root.begin(1); root.childOpened(child); assertFalse(child.claim(true)); assertTrue(child.claim(false))
        root.childClosed(child); root.observe(1,true); assertFalse(root.claim(true))
    }
}
