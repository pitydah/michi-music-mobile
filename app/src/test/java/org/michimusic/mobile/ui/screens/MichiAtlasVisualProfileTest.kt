package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

class MichiAtlasVisualProfileTest {
    @Test fun stickyToolbarLeavesRoomForReadingInShortOrLargeTypeWindows() {
        assertFalse(atlasStickyToolbarAllowed(359f, 1f, 1))
        assertTrue(atlasStickyToolbarAllowed(360f, 1f, 1))
        assertFalse(atlasStickyToolbarAllowed(479f, 1f, 2))
        assertTrue(atlasStickyToolbarAllowed(480f, 1f, 2))
        assertFalse(atlasStickyToolbarAllowed(440f, 2f, 1))
        assertTrue(atlasStickyToolbarAllowed(600f, 2f, 1))
        assertFalse(atlasStickyToolbarAllowed(Float.POSITIVE_INFINITY, 1f, 1))
        assertFalse(atlasStickyToolbarAllowed(600f, Float.NaN, 1))
        assertFalse(atlasStickyToolbarAllowed(600f, 1f, 9))
    }

    @Test fun editorialPairsRequireRealContentWidthAndReadableTypeScale() {
        assertFalse(atlasUsesEditorialPair(320f, 1f, 680f))
        assertFalse(atlasUsesEditorialPair(679f, 1f, 680f))
        assertTrue(atlasUsesEditorialPair(680f, 1f, 680f))
        assertTrue(atlasUsesEditorialPair(840f, 1.25f, 680f))
        assertFalse(atlasUsesEditorialPair(840f, 1.3f, 680f))
        assertFalse(atlasUsesEditorialPair(840f, 2f, 600f))
        assertFalse(atlasUsesEditorialPair(Float.POSITIVE_INFINITY, 1f, 600f))
        assertFalse(atlasUsesEditorialPair(840f, Float.NaN, 600f))
        assertFalse(atlasUsesEditorialPair(840f, 1f, 0f))
    }

    @Test fun exactIdentitySelectsArtDirection() {
        assertEquals(AtlasVisualGrammar.INLAY, atlasVisualProfile("tango").grammar)
        assertEquals(AtlasVisualGrammar.GRID, atlasVisualProfile("techno").grammar)
        assertEquals(AtlasVisualGrammar.RHYTHM, atlasVisualProfile("cumbia").grammar)
        assertEquals(AtlasVisualGrammar.NEUTRAL, atlasVisualProfile("Techno").grammar)
        assertEquals(AtlasVisualGrammar.NEUTRAL, atlasVisualProfile("unmapped-style").grammar)
    }

    @Test fun libraryGenerationDoesNotChangeDiskIdentity() {
        val first = atlasCardStableScope("library-a|1")!!
        val second = atlasCardStableScope("library-a|2")!!
        assertEquals(atlasCardFileName(first, "techno"), atlasCardFileName(second, "techno"))
        assertNotEquals(atlasCardFileName(first, "techno"), atlasCardFileName("library-b", "techno"))
        assertNotEquals(atlasCardFileName(first, "techno"), atlasCardFileName(first, "tango"))
        assertNull(atlasCardStableScope("|1"))
        assertNull(atlasCardStableScope("library-a|invalid"))
        assertNull(atlasCardStableScope("library-a|-1"))
        assertEquals("library-a", atlasCardStableScope("library-a|0"))
    }
    @Test fun adaptiveVariantsHaveDistinctStableKeys() {
        assertEquals(AtlasCardVariant.COMPACT, atlasCardVariant(1.3f))
        assertEquals(AtlasCardVariant.STANDARD, atlasCardVariant(1.8f))
        assertEquals(AtlasCardVariant.WIDE, atlasCardVariant(3.0f))
        assertEquals(AtlasCardVariant.STANDARD, atlasCardVariant(Float.NaN))
        val names = AtlasCardVariant.values().map { atlasCardFileName("library-a", "techno", it) }
        assertEquals(3, names.distinct().size)
    }
    @Test fun membershipMemoReusesNamesAndSeparatesScopes() {
        val session = AtlasCardCacheSession()
        try {
            val ids = setOf("techno", "pop")
            val first = requireNotNull(session.namesFor("library-a", ids))
            assertEquals(6, first.size)
            assertTrue(atlasCardFileName("library-a", "techno", AtlasCardVariant.WIDE) in first)
            assertSame(first, session.namesFor("library-a", setOf("pop", "techno")))
            val second = requireNotNull(session.namesFor("library-a", setOf("pop")))
            assertEquals(3, second.size)
            assertFalse(atlasCardFileName("library-a", "techno") in second)
            val third = requireNotNull(session.namesFor("library-b", setOf("pop")))
            assertTrue(second.intersect(third).isEmpty())
        } finally { session.close() }
    }

    @Test fun encodedSnapshotRejectsChangedLengthAndOversizedInput() {
        fun read(bytes: ByteArray, expected: Long) = atlasReadCardSnapshot(
            java.io.ByteArrayInputStream(bytes), expected)
        assertArrayEquals(byteArrayOf(1, 2), read(byteArrayOf(1, 2), 2))
        assertNull(read(byteArrayOf(1), 2))
        assertNull(read(byteArrayOf(1, 2), 1))
        assertNull(read(byteArrayOf(1), 512L * 1024 + 1))
        assertNull(read(byteArrayOf(), 0))
    }

    @Test fun snapshotAndWarmMemoHonorCancellation() {
        var checks = 0
        val failure = runCatching {
            atlasReadCardSnapshot(java.io.ByteArrayInputStream(byteArrayOf(1)), 1) {
                if (++checks == 3) throw kotlinx.coroutines.CancellationException("fixture")
            }
        }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        val session = AtlasCardCacheSession()
        try {
            val ids = setOf("pop")
            assertNotNull(session.namesFor("scope", ids))
            assertTrue(runCatching { session.namesFor("scope", ids) {
                throw kotlinx.coroutines.CancellationException("fixture")
            } }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        } finally { session.close() }
    }

    @Test fun membershipMemoIsBoundedAndDisposalCancelsIt() {
        val session = AtlasCardCacheSession()
        assertNull(session.namesFor("scope", (0..1024).map { "fixture-$it" }.toSet()))
        val failure = runCatching { session.namesFor("scope", setOf("pop")) { session.close() } }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertTrue(runCatching { session.namesFor("scope", setOf("pop")) }.exceptionOrNull()
            is kotlinx.coroutines.CancellationException)
    }

    @Test fun visualMembershipIndexRejectsMalformedIdsAndCannotBeModified() {
        val session = AtlasCardCacheSession()
        try {
            val ids = setOf("pop", " pop", "bad\n")
            val names = requireNotNull(session.namesFor("fixture", ids))
            assertEquals(AtlasCardVariant.values().size, names.size)
            assertTrue(runCatching { (names as MutableSet<*>).clear() }.isFailure)
            assertSame(names, session.namesFor("fixture", ids))
            assertTrue(atlasCardFileName("fixture", "pop") in names)
        } finally { session.close() }
    }
    @Test fun boundedEncoderChecksCancellationBeforeEveryChunk() {
        val bytes = java.io.ByteArrayOutputStream()
        var cancelled = false
        val output = AtlasBoundedOutput(bytes, 4) {
            if (cancelled) throw kotlinx.coroutines.CancellationException("fixture")
        }
        output.write(byteArrayOf(1, 2), 0, 2)
        cancelled = true
        assertTrue(runCatching { output.write(3) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertArrayEquals(byteArrayOf(1, 2), bytes.toByteArray())
        cancelled = false
        assertTrue(runCatching { output.write(byteArrayOf(3, 4, 5), 0, 3) }.exceptionOrNull() is java.io.IOException)
        output.write(byteArrayOf(3, 4), 0, 2)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), bytes.toByteArray())
    }

    @Test fun membershipMemoPreservesCanonicalNamesAcrossAllVariants() {
        val session = AtlasCardCacheSession()
        try {
            val ids = setOf("new wave", "bossa nova", "techno")
            val expected = ids.flatMap { id -> AtlasCardVariant.values().map { atlasCardFileName("scope", id, it) } }.toSet()
            assertEquals(expected, session.namesFor("scope", ids))
        } finally { session.close() }
    }


    @Test fun malformedScopeCannotCollideThroughUtf8Replacement() {
        assertNull(atlasCardStableScope("owner\uD800|1"))
        assertNull(atlasCardStableScope("owner\n|1"))
        assertEquals("owner|sub", atlasCardStableScope("owner|sub|1"))
    }
}
