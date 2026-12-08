package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9CatalogRevisionTest {
    private val revision = UI9CatalogRevision(ByteArray(32) { 1 })
    @Test fun sameCatalogEvidenceIsStableWithinProcess() {
        assertEquals(revision.token(100L, "hash"), revision.token(100L, "hash"))
        assertTrue(revision.token(100L, "hash").matches(Regex("[0-9a-f]{64}")))
    }
    @Test fun sameUriReplacementChangesRevisionWhenCatalogEvidenceChanges() {
        assertNotEquals(revision.token(100L, "hash-a"), revision.token(100L, "hash-b"))
        assertNotEquals(revision.token(100L, "hash-a"), revision.token(101L, "hash-a"))
    }
    @Test fun emptyDigestAndUnusualUnicodeDoNotAlias() {
        assertNotEquals(revision.token(100L, ""), revision.token(100L, "0"))
        assertNotEquals(revision.token(100L, "\uD800"), revision.token(100L, "\uD801"))
    }
    @Test fun processSecretsProduceDifferentTokens() {
        assertNotEquals(revision.token(100L, "hash"), UI9CatalogRevision(ByteArray(32) { 2 }).token(100L, "hash"))
    }
    @Test fun constructorCopiesKey() {
        val key = ByteArray(32) { 3 }
        val value = UI9CatalogRevision(key)
        val before = value.token(0L, "")
        key.fill(4)
        assertEquals(before, value.token(0L, ""))
    }
}
