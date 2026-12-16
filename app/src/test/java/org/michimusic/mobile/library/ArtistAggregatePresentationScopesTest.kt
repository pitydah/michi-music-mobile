package org.michimusic.mobile.library

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistContextCoverage
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistProfileScope

class ArtistAggregatePresentationScopesTest {
    private val epoch = ArtistContextEpoch("root", 1, 2, 3)
    private fun group(id: String, credit: String, trackId: String, literal: String = credit) =
        LocalAlbum(Album(id, id, credit), listOf(Track(trackId, trackId, artist = literal, album = id)))
    private val a = group("a", "Artist", "a1")
    private val b = group("b", "Other", "b1")
    private val row = ArtistContextOccurrence("a", "a1")
    private val coverage = ArtistContextCoverage(setOf(row), mapOf("phone" to setOf(row)), setOf("phone", "nas"))
    private val memberships = ArtistIdentityMemberships(true, emptyMap(), contexts = mapOf("Artist" to coverage), observedEpoch = epoch)
    private fun all(vararg albums: LocalAlbum) = ArtistScopedCollection(true, albums.toList(), "legacy-default", LibraryScope.All)
    @Test fun mixedCollectionReadsOnlyProvenOwnerNotDefaultDevice() {
        assertEquals(mapOf("Artist" to listOf(ArtistProfileScope("phone", "Artist", listOf("a")))),
            artistAggregatePresentationScopes(all(a,b), memberships, epoch))
    }
    @Test fun guestAppearanceElsewhereBlocksBothLiteralAlbumOwners() {
        val guest = group("b", "Other", "b1", "Artist")
        assertTrue(artistCompleteLiteralAlbums(all(a, guest)).isEmpty())
        assertTrue(artistAggregatePresentationScopes(all(a, guest), memberships, epoch).isEmpty())
    }
    @Test fun staleEpochNeverProducesPresentationScope() {
        assertTrue(artistAggregatePresentationScopes(all(a), memberships, epoch.copy(selectionEpoch = 4)).isEmpty())
    }
    @Test fun duplicateIdentityCannotBeReducedToAConfirmedCredit() {
        assertTrue(artistCompleteLiteralAlbums(all(a, a)).isEmpty())
        assertTrue(artistCompleteLiteralAlbums(all(a, group("b", "Other", "a1"))).isEmpty())
    }
    @Test fun multipleCompleteDestinationsRetainEveryScopeWithoutImplicitSelection() {
        val both = memberships.copy(contexts = mapOf("Artist" to coverage.copy(byLibrary = mapOf("phone" to setOf(row), "nas" to setOf(row)))))
        assertEquals(listOf(ArtistProfileScope("nas", "Artist", listOf("a")), ArtistProfileScope("phone", "Artist", listOf("a"))),
            artistAggregatePresentationScopes(all(a), both, epoch)["Artist"])
    }
    @Test fun blankTrackCreditUsesAlbumCreditButEmptyAlbumCannotAuthorize() {
        assertEquals(setOf("Artist"), artistCompleteLiteralAlbums(all(group("a", "Artist", "a1", ""))).keys)
        assertTrue(artistCompleteLiteralAlbums(all(a.copy(tracks = emptyList()))).isEmpty())
    }
}
