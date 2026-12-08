package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9ScrollAnchorTest {
    @Test fun insertionBeforeAnchorPreservesIdentityAndOffset() {
        val keys = UI9ScrollKeys.from(listOf("new", "a", "b", "c"))
        assertEquals(UI9ScrollPosition(2, 17), keys.restore(UI9ScrollAnchor("b", 1, 17)))
    }
    @Test fun removalBeforeAnchorPreservesIdentityAndOffset() {
        val keys = UI9ScrollKeys.from(listOf("b", "c"))
        assertEquals(UI9ScrollPosition(0, 12), keys.restore(UI9ScrollAnchor("b", 5, 12)))
    }
    @Test fun reorderingDoesNotUseOldIndex() {
        val keys = UI9ScrollKeys.from(listOf("c", "b", "a"))
        assertEquals(UI9ScrollPosition(2, 8), keys.restore(UI9ScrollAnchor("a", 0, 8)))
    }
    @Test fun missingAnchorUsesBoundedPositionWithoutOldOffset() {
        val keys = UI9ScrollKeys.from(listOf("a", "c"))
        assertEquals(UI9ScrollPosition(1, 0), keys.restore(UI9ScrollAnchor("b", 40, 28)))
    }
    @Test fun transientEmptyDataDoesNotConsumeSavedAnchor() {
        val saved = UI9ScrollAnchor("b", 1, 12)
        assertNull(UI9ScrollKeys.from(emptyList()).restore(saved))
        assertEquals(UI9ScrollPosition(0, 12), UI9ScrollKeys.from(listOf("b")).restore(saved))
    }
    @Test fun duplicateIdentitiesHaveUniqueKeysStableAgainstUnrelatedInsertion() {
        val before = ui9StableKeys("songs", listOf("a", "a", "b"))
        val after = ui9StableKeys("songs", listOf("new", "a", "b", "a"))
        assertEquals(3, before.toSet().size)
        assertEquals(before[0], after[1]); assertEquals(before[1], after[3]); assertEquals(before[2], after[2])
        assertNotEquals(before[0], ui9StableKeys("albums", listOf("a"))[0])
    }
    @Test fun keyFramingDoesNotCollideWithSeparators() {
        assertNotEquals(ui9StableKeys("a:b", listOf("c"))[0], ui9StableKeys("a", listOf("b:c"))[0])
        val keys = ui9StableKeys("track", listOf("x:0", "x", "x", "x:0"))
        assertEquals(keys.size, keys.toSet().size)
    }
    @Test fun dynamicHeadersAndUnkeyedIntervalsCountExactly() {
        val keys = UI9ScrollKeys().apply { add(1) { "warning" }; add(2, null); add(2) { listOf("a", "b")[it] } }
        assertEquals(5, keys.size)
        assertEquals(UI9ScrollPosition(4, 19), keys.restore(UI9ScrollAnchor("b", 2, 19)))
        assertNull(keys.keyAt(2)); assertNull(keys.keyAt(5))
    }
    @Test fun staleLayoutCannotOverwriteAnchor() {
        val keys = UI9ScrollKeys.from(listOf("b", "a"))
        assertNull(keys.capture("a", 0, 6)); assertNull(keys.capture("a", 1, -1))
        assertEquals(UI9ScrollAnchor("a", 1, 6), keys.capture("a", 1, 6))
    }
    @Test fun duplicateRawKeyDoesNotClaimUniqueRestoreAuthority() {
        val keys = UI9ScrollKeys.from(listOf("a", "b", "a"))
        assertEquals(UI9ScrollPosition(1, 0), keys.restore(UI9ScrollAnchor("a", 1, 7)))
    }
    @Test fun ownerMismatchAndMalformedSavedStateReset() {
        val memory = UI9ScrollMemory("library:A", UI9ScrollAnchor("a", 1, 10))
        assertEquals(memory.anchor, UI9ScrollMemory.restore("library:A", memory.save()).anchor)
        assertNull(UI9ScrollMemory.restore("library:B", memory.save()).anchor)
        assertNull(UI9ScrollMemory.restore("library:A", listOf("library:A", "a", -1, 0)).anchor)
        assertNull(UI9ScrollMemory.restore("library:A", listOf("library:A", "a", "1", 0)).anchor)
    }
    @Test fun saverPrefersMeasuredAnchorAndRetainsLastGoodDuringLoading() {
        val old = UI9ScrollAnchor("a", 1, 8)
        val live = UI9ScrollAnchor("b", 4, 9)
        val memory = UI9ScrollMemory("owner", old)
        memory.readCurrent = { live }
        assertEquals(live, UI9ScrollMemory.restore("owner", memory.save()).anchor)
        memory.readCurrent = { null }
        assertEquals(old, UI9ScrollMemory.restore("owner", memory.save()).anchor)
    }
    @Test fun largeCatalogOnlyResolvesKeysDuringRestoreOrCapture() {
        var calls = 0
        val keys = UI9ScrollKeys().apply { add(100_000) { calls++; "id-$it" } }
        assertEquals(0, calls)
        assertEquals("id-99999", keys.keyAt(99_999)); assertEquals(1, calls)
        assertEquals(UI9ScrollPosition(55_000, 3), keys.restore(UI9ScrollAnchor("id-55000", 0, 3)))
        assertEquals(100_001, calls)
    }
}
