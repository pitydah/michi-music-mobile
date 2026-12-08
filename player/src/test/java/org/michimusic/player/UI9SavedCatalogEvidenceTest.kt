package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9SavedCatalogEvidenceTest {
    private val old = UI9CatalogRevision(ByteArray(32) { 23 })
    private val first = old.token(100L, "alpha")
    private val second = old.token(200L, "beta")
    private fun restored(values: List<String> = listOf(first, second)) =
        requireNotNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), values, values.size, List(values.size) { UI9_NO_INDEX_REVISION }))

    @Test fun independentProcessCanVerifyOldPrivateSnapshot() {
        val snapshot = restored()
        assertTrue(snapshot.matches(0, 100L, "alpha"))
        assertTrue(snapshot.matches(1, 200L, "beta"))
        assertNotEquals(first, UI9CatalogRevision(ByteArray(32) { 24 }).token(100L, "alpha"))
    }
    @Test fun rejectsChangedSizeHashAndIndex() {
        val snapshot = restored()
        assertFalse(snapshot.matches(0, 101L, "alpha"))
        assertFalse(snapshot.matches(0, 100L, "beta"))
        assertFalse(snapshot.matches(1, 100L, "alpha"))
        assertFalse(snapshot.matches(-1, 100L, "alpha"))
        assertFalse(snapshot.matches(2, 100L, "alpha"))
    }
    @Test fun rejectsLegacyMalformedTruncatedAndEmptyVectors() {
        assertNull(UI9SavedCatalogEvidence.restore(null, listOf(first), 1, listOf(UI9_NO_INDEX_REVISION)))
        assertNull(UI9SavedCatalogEvidence.restore("not-a-key", listOf(first), 1, listOf(UI9_NO_INDEX_REVISION)))
        assertNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), listOf("a"), 1, listOf(UI9_NO_INDEX_REVISION)))
        assertNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), listOf(first), 2, listOf(UI9_NO_INDEX_REVISION)))
        assertNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), emptyList(), 0, emptyList()))
    }
    @Test fun wrongKeyDoesNotConfirmAnyKnownRevision() {
        val wrong = UI9CatalogRevision(ByteArray(32) { 9 })
        val snapshot = requireNotNull(UI9SavedCatalogEvidence.restore(wrong.privateStateKey(), listOf(first), 1, listOf(UI9_NO_INDEX_REVISION)))
        assertFalse(snapshot.matches(0, 100L, "alpha"))
    }
    @Test fun repeatedOccurrenceDoesNotCompressOrDeduplicateVector() {
        val snapshot = restored(listOf(first, second, first))
        assertEquals(3, snapshot.count)
        assertTrue(snapshot.matches(0, 100L, "alpha"))
        assertTrue(snapshot.matches(2, 100L, "alpha"))
    }
    @Test fun durableClockIsExactIncludingAbsence() {
        val known = requireNotNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), listOf(first), 1, listOf(7L)))
        assertTrue(known.matches(0, 100L, "alpha", 7L))
        assertFalse(known.matches(0, 100L, "alpha", 8L))
        assertFalse(known.matches(0, 100L, "alpha"))
        assertFalse(restored().matches(0, 100L, "alpha", 0L))
    }
    @Test fun durableVectorMustBeCompleteAndValid() {
        assertNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), listOf(first), 1, emptyList()))
        assertNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), listOf(first), 1, listOf(-2L)))
    }
    @Test fun restoredDurableVectorIsDefensiveCopy() {
        val clocks = mutableListOf(7L)
        val snapshot = requireNotNull(UI9SavedCatalogEvidence.restore(old.privateStateKey(), listOf(first), 1, clocks))
        clocks[0] = 8L
        assertTrue(snapshot.matches(0, 100L, "alpha", 7L))
    }
    @Test fun restoredVectorIsFrozenAgainstCallerMutation() {
        val revisions = mutableListOf(first, second)
        val snapshot = restored(revisions)
        revisions[0] = second
        assertTrue(snapshot.matches(0, 100L, "alpha"))
    }
}
