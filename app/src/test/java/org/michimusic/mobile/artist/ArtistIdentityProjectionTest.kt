package org.michimusic.mobile.artist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord

class ArtistIdentityProjectionTest {

    private fun ahaProjection(): ArtistIdentityProjectionMap = ArtistIdentityProjectionMap.from(
        groups = listOf(
            ArtistIdentityGroupRecord(
                libraryId = "lib-1",
                identityId = "id-aha",
                preferredName = "a-ha",
                externalMbid = null,
                origin = "LOCAL_USER",
                provenance = "USER_EXPLICIT",
                evidenceLevel = "LOCAL_ONLY",
                userLocked = true,
                revision = 1L,
                updatedAtMs = 1_000L,
            ),
        ),
        aliases = listOf(
            ArtistIdentityAliasRecord("lib-1", "a-ha", "a-ha", "id-aha", 1, 1L),
            ArtistIdentityAliasRecord("lib-1", "A-ha", "A-ha", "id-aha", 1, 1L),
        ),
    )

    @Test
    fun `search collapses unified local aliases and matches either alias or preferred name`() {
        val tracks = listOf(
            Track(id = "t1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"),
            Track(id = "t2", title = "Scoundrel Days", artist = "A-ha", source = TrackSource.LOCAL, sourceId = "ms"),
        )
        val projection = ahaProjection()

        val byLower = projectSearchArtistResults(tracks, "a-ha", projection)
        assertEquals(1, byLower.size)
        assertEquals("unified:id-aha", byLower[0].identityKey)
        assertEquals("a-ha", byLower[0].artist)
        assertEquals(2, byLower[0].trackCount)
        assertTrue(byLower[0].aliasCredits.containsAll(listOf("a-ha", "A-ha")))
    }

    @Test
    fun `synced tracks never inherit local unified aliases`() {
        val tracks = listOf(
            Track(id = "l1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"),
            Track(id = "s1", title = "Remote Track", artist = "A-ha", source = TrackSource.SYNCED, sourceId = "srv"),
        )
        val results = projectSearchArtistResults(tracks, "a-ha", ahaProjection())
        assertEquals(2, results.size)
        assertTrue(results.any { it.identityKey == "unified:id-aha" && it.trackCount == 1 })
        assertTrue(results.any { it.identityKey == "literal:A-ha" && it.identityId == null && it.trackCount == 1 })
    }

    @Test
    fun `homonyms with distinct identityIds sharing preferredName stay separate`() {
        val projection = ArtistIdentityProjectionMap.from(
            groups = listOf(
                ArtistIdentityGroupRecord("lib-1", "id-1", "Phoenix", null, "LOCAL_USER", "USER_EXPLICIT", "LOCAL_ONLY", true, 1L, 1L),
                ArtistIdentityGroupRecord("lib-1", "id-2", "Phoenix", null, "LOCAL_USER", "USER_EXPLICIT", "LOCAL_ONLY", true, 1L, 1L),
            ),
            aliases = listOf(
                ArtistIdentityAliasRecord("lib-1", "Phoenix (FR)", "Phoenix (FR)", "id-1", 1, 1L),
                ArtistIdentityAliasRecord("lib-1", "Phoenix (US)", "Phoenix (US)", "id-2", 1, 1L),
            ),
        )
        val tracks = listOf(
            Track(id = "1", title = "1901", artist = "Phoenix (FR)", source = TrackSource.LOCAL, sourceId = "ms"),
            Track(id = "2", title = "Desert Song", artist = "Phoenix (US)", source = TrackSource.LOCAL, sourceId = "ms"),
        )
        val results = projectSearchArtistResults(tracks, "phoenix", projection)
        assertEquals(2, results.size)
        assertEquals(setOf("unified:id-1", "unified:id-2"), results.map { it.identityKey }.toSet())
    }

    @Test
    fun `resolveUnifiedArtistDetailProjection returns all alias credits for mapped artist and null otherwise`() {
        val detail = resolveUnifiedArtistDetailProjection("A-ha", ahaProjection())
        assertNotNull(detail)
        assertEquals("id-aha", detail!!.identityId)
        assertEquals("a-ha", detail.preferredName)
        assertEquals(listOf("a-ha", "A-ha"), detail.aliasCredits)
        assertNull(resolveUnifiedArtistDetailProjection("Unknown Artist", ahaProjection()))
    }
}
