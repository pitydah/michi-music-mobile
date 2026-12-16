package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

class MichiAtlasGenreRegistryTest {
    private val seeds = MichiAtlasEditorialCatalog.curatedKeys().sorted()

    @Test fun exactIdentityAndDigestAreIndependentOfInputOrder() {
        val ids = seeds + listOf("fixture-alpha", "fixture beta", "fixture-é")
        val a = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", ids))
        val b = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", ids.reversed()))
        assertEquals(a.sha256, b.sha256)
        assertEquals(a.exportJson(), b.exportJson())
        assertTrue(a.containsExact("fixture-alpha"))
        assertFalse(a.containsExact("Fixture-alpha"))
        assertFalse(a.containsExact("fixture alpha"))
        assertFalse(a.containsExact(" fixture-alpha"))
        assertTrue(a.exportJson().contains("\\u00e9"))
        assertTrue(a.sha256.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun rejectsDuplicateMalformedAndIncompleteRegistry() {
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("", seeds))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", seeds + seeds.first()))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", seeds.drop(1)))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", seeds + " padded"))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", seeds + "bad\u0000id"))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", seeds + "\uD800"))
        assertNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", seeds + (0..1024).map { "fixture-$it" }))
    }

    @Test fun snapshotCopiesInputAndRevisionIsPartOfDigest() {
        val ids = (seeds + "fixture").toMutableList()
        val a = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v1", ids))
        val b = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry("fixture-v2", ids))
        ids.clear()
        assertTrue(a.containsExact("fixture"))
        assertNotEquals(a.sha256, b.sha256)
    }
    @Test fun canonicalShapeDoesNotNormalizeOrAcceptMalformedIdentities() {
        assertTrue(atlasCanonicalIdShape("fixture-é🎵"))
        assertFalse(atlasCanonicalIdShape(" fixture"))
        assertFalse(atlasCanonicalIdShape("fixture\u00a0"))
        assertFalse(atlasCanonicalIdShape("bad\uD800"))
        assertFalse(atlasCanonicalIdShape("bad\tkey"))
    }
}
