package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9SelectedFilePolicyTest {
    @Test fun matchingKnownLengthAccepted() { assertTrue(ui9ReadableFileEvidence(123L, true, 123L)) }
    @Test fun changedLengthRejected() { assertFalse(ui9ReadableFileEvidence(123L, true, 124L)) }
    @Test fun deniedReadRejectedEvenWithMatchingLength() { assertFalse(ui9ReadableFileEvidence(123L, false, 123L)) }
    @Test fun unknownProviderLengthIsNotZero() { assertTrue(ui9ReadableFileEvidence(123L, true, null)) }
    @Test fun emptyFileRejectedEvenWithoutCatalogLength() { assertFalse(ui9ReadableFileEvidence(0L, true, 0L)) }
    @Test fun unknownCatalogLengthUsesActualNonemptyFile() { assertTrue(ui9ReadableFileEvidence(0L, true, 123L)) }
    @Test fun negativeFactsRejected() { assertFalse(ui9ReadableFileEvidence(-1L, true, 123L)); assertFalse(ui9ReadableFileEvidence(0L, true, -1L)) }
}
