package org.michimusic.mobile.library

import org.junit.Assert.assertEquals
import org.junit.Test
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.LibraryType
import org.michimusic.core.models.MusicLibrary
import org.michimusic.core.models.ResolvedTrack
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackIdentity
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistContextResolution

class ArtistContextMembershipAdapterTest {
    private val phone = MusicLibrary("phone", "Phone", LibraryType.DEVICE_LOCAL)
    private val nas = MusicLibrary("nas", "NAS", LibraryType.SYNCED)
    private val a = Track("track-a", "A", artist = "Artist A", album = "Album A")
    private val b = Track("track-b", "B", artist = "Artist B", album = "Album B")
    private val epoch = ArtistContextEpoch("root", 1, 2, 3)
    private fun local(t: Track) = LocalAlbum(Album(t.album, t.album, t.artist), listOf(t))
    private fun res(t: Track) = ResolvedTrack(TrackIdentity(t.id, t.title, t.artist, t.album, 5000L), emptyList(), null)
    private fun resolve(libraries: List<MusicLibrary>, records: Map<String,List<ResolvedTrack>>,
        registered: List<ResolvedTrack> = listOf(res(a),res(b)), originals: List<LocalAlbum> = listOf(local(a),local(b))) =
        resolveArtistIdentityMemberships(
            resolveArtistScopedCollection(originals, LibraryScope.All, libraries, registered),
            originals, libraries, records).copy(observedEpoch = epoch)

    @Test fun oneOwnerCanReadWholeAggregateWithoutChangingScope() {
        val result = resolve(listOf(phone),mapOf("phone" to listOf(res(a),res(b))))
        assertEquals("phone", result.uniqueCollectionLibraryId(epoch))
        assertEquals(ArtistContextResolution.Unique("phone",setOf(ArtistContextOccurrence(a.album,a.id))),
            result.resolveContext(a.artist,"artist-a-card",epoch))
    }
    @Test fun mixedCollectionResolvesEachArtistButNotTheWholeAggregate() {
        val result = resolve(listOf(phone,nas),mapOf("phone" to listOf(res(a)),"nas" to listOf(res(b))))
        assertEquals(null,result.uniqueCollectionLibraryId(epoch))
        assertEquals("phone",result.contexts.getValue(a.artist).uniqueLibraryId)
        assertEquals("nas",result.contexts.getValue(b.artist).uniqueLibraryId)
    }
    @Test fun epochChangeRevokesBothCollectionAndArtistCandidates() {
        val result = resolve(listOf(phone),mapOf("phone" to listOf(res(a),res(b))))
        for (next in listOf(epoch.copy(selectionEpoch=4),epoch.copy(rootEpoch=2),epoch.copy(catalogueRevision=3))) {
            assertEquals(null,result.uniqueCollectionLibraryId(next))
            assertEquals(ArtistContextResolution.Stale,result.resolveContext(a.artist,"artist-a-card",next))
        }
    }
    @Test fun legacyOrphanDoesNotBecomeARegisteredOwner() {
        val result = resolve(listOf(phone),mapOf("phone" to listOf(res(a))),registered=listOf(res(a)))
        assertEquals(null,result.uniqueCollectionLibraryId(epoch))
        assertEquals(ArtistContextResolution.Incomplete,result.resolveContext(b.artist,"artist-b-card",epoch))
    }
    @Test fun missingReadIsLoadingRatherThanAUniqueOwner() {
        val result = resolve(listOf(phone,nas),mapOf("phone" to listOf(res(a),res(b))))
        assertEquals(null,result.uniqueCollectionLibraryId(epoch))
        assertEquals(ArtistContextResolution.Loading,result.resolveContext(a.artist,"artist-a-card",epoch))
    }
    @Test fun duplicateRawTrackRowsAreNotHiddenByTheProjection() {
        val result = resolve(listOf(phone),mapOf("phone" to listOf(res(a),res(b))),originals=listOf(local(a),local(a),local(b)))
        assertEquals(null,result.uniqueCollectionLibraryId(epoch))
        assertEquals(ArtistContextResolution.ReadFailed,result.resolveContext(a.artist,"artist-a-card",epoch))
    }
}
