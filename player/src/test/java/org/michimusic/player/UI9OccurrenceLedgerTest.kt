package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9OccurrenceLedgerTest {
    @Test fun reorderAndDuplicateMusicalFilesAreLegitimate() {
        val ledger = UI9OccurrenceLedger<String>()
        assertTrue(ledger.observe(listOf("first" to "A/r1", "second" to "A/r1")))
        assertTrue(ledger.observe(listOf("second" to "A/r1", "first" to "A/r1")))
    }
    @Test fun sameOccurrenceCannotChangeRevisionOnSecondObservation() {
        val ledger = UI9OccurrenceLedger<String>()
        assertTrue(ledger.observe(listOf("a" to "old")))
        repeat(3) { assertFalse(ledger.observe(listOf("a" to "new"))) }
        assertTrue(ledger.observe(listOf("a" to "old")))
    }
    @Test fun invalidVectorCannotEraseKnownBindings() {
        val ledger = UI9OccurrenceLedger<String>()
        assertTrue(ledger.observe(listOf("a" to "old")))
        assertFalse(ledger.observe(listOf("a" to "old", "a" to "old")))
        assertFalse(ledger.observe(listOf("" to "old")))
        assertFalse(ledger.observe(listOf("a" to "new")))
    }
    @Test fun checkDoesNotPublishNewBinding() {
        val ledger = UI9OccurrenceLedger<String>()
        assertTrue(ledger.accepts(listOf("a" to "old")))
        assertTrue(ledger.observe(listOf("a" to "new")))
        assertFalse(ledger.accepts(listOf("a" to "old")))
    }
    @Test fun confirmedRemovalReleasesOldBinding() {
        val ledger = UI9OccurrenceLedger<String>()
        assertTrue(ledger.observe(listOf("a" to "old")))
        assertTrue(ledger.observe(emptyList()))
        assertTrue(ledger.observe(listOf("b" to "new")))
    }
    @Test fun quarantinedOccurrenceCannotReviveAfterVisibleListIsCleared() {
        val ledger = UI9OccurrenceLedger<String>()
        ledger.reject(setOf("a"))
        assertFalse(ledger.observe(listOf("a" to "new")))
        assertTrue(ledger.observe(listOf("b" to "other")))
        assertTrue(ledger.observe(listOf("b" to "other", "c" to "new")))
    }
    @Test fun twoRejectedObservationsCannotReviveAnOlderToken() {
        val ledger = UI9OccurrenceLedger<String>()
        ledger.reject(setOf("a"))
        ledger.reject(setOf("b"))
        assertFalse(ledger.observe(listOf("a" to "new-a")))
        assertFalse(ledger.observe(listOf("b" to "new-b")))
        assertTrue(ledger.observe(listOf("c" to "valid")))
    }
    @Test fun pathologicalInvalidHistoryFailsClosedUntilEmptyQueue() {
        val ledger = UI9OccurrenceLedger<String>()
        ledger.reject((0..4096).map { "bad-$it" }.toSet())
        assertFalse(ledger.observe(listOf("new" to "value")))
        assertTrue(ledger.observe(emptyList()))
        assertTrue(ledger.observe(listOf("new" to "value")))
    }
    @Test fun partialConflictingUpdateDoesNotReplaceAnyBinding() {
        val ledger = UI9OccurrenceLedger<String>()
        assertTrue(ledger.observe(listOf("a" to "old", "b" to "old-b")))
        assertFalse(ledger.observe(listOf("a" to "new", "c" to "new-c")))
        assertFalse(ledger.observe(listOf("b" to "new-b")))
        assertTrue(ledger.observe(listOf("a" to "old", "c" to "other-c")))
    }
}
