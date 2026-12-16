package org.michimusic.mobile.library

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistContextCoverage
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistExactMembershipSnapshot
import org.michimusic.mobile.artist.ArtistExactTrackMember
import org.michimusic.mobile.artist.exactArtistTrackIdentity

class ArtistVariantPresentationOwnerTest {
    private val id = "12345678-1234-4234-8234-123456789abc"
    private val epoch = ArtistContextEpoch("root",1,2,3)
    private fun group(id: String, credit: String) = LocalAlbum(Album(id,id,credit),listOf(Track("t-$id","t-$id",artist=credit,album=id)))
    private val a=group("a","a-ha")
    private val b=group("b","A-ha")
    private fun coverage(g: LocalAlbum, owner: String): ArtistContextCoverage {
        val row=ArtistContextOccurrence(g.album.id,g.tracks.single().id)
        return ArtistContextCoverage(setOf(row),mapOf(owner to setOf(row)),setOf("phone","nas"))
    }
    private val proof=ArtistIdentityMemberships(true,emptyMap(),contexts=mapOf("a-ha" to coverage(a,"phone"),"A-ha" to coverage(b,"phone")),observedEpoch=epoch)
    private fun all(vararg groups: LocalAlbum)=ArtistScopedCollection(true,groups.toList(),"phone",LibraryScope.All)
    private fun one(vararg groups: LocalAlbum)=ArtistScopedCollection(true,groups.toList(),"phone",LibraryScope.One("phone"))
    private val snapshot=ArtistExactMembershipSnapshot("phone","a-ha",listOf("a-ha","A-ha"),id,listOf(a,b).map{g ->
        ArtistExactTrackMember(g.album.id,g.album.artist,exactArtistTrackIdentity(g.tracks.single()))},"digest")
    @Test fun oneAllowsVerifiedUnion() { assertEquals("phone",artistVariantPresentationScope(snapshot,one(a,b))?.libraryId) }
    @Test fun allRequiresUniqueFreshOwnerProof() { assertNull(artistVariantPresentationScope(snapshot,all(a,b))); assertEquals("phone",artistVariantPresentationScope(snapshot,all(a,b),memberships=proof,epoch=epoch)?.libraryId) }
    @Test fun aggregateReadTicketCanRecoverWithoutBecomingOwner() { assertEquals("phone",artistVariantPresentationScope(snapshot.copy(libraryId=null),all(a,b),memberships=proof,epoch=epoch)?.libraryId) }
    @Test fun oneRejectsAggregateTicket() { assertNull(artistVariantPresentationScope(snapshot.copy(libraryId=null),one(a,b))) }
    @Test fun staleEpochRejectsAll() { assertNull(artistVariantPresentationScope(snapshot,all(a,b),memberships=proof,epoch=epoch.copy(selectionEpoch=4))) }
    @Test fun multipleOwnersRejectAll() { val mixed=proof.copy(contexts=mapOf("a-ha" to coverage(a,"phone"),"A-ha" to coverage(b,"nas"))); assertNull(artistVariantPresentationScope(snapshot,all(a,b),memberships=mixed,epoch=epoch)) }
    @Test fun wrongOwnerRejectsAll() { assertNull(artistVariantPresentationScope(snapshot.copy(libraryId="nas"),all(a,b),memberships=proof,epoch=epoch)) }
    @Test fun incompleteAlbumRejectsOne() { assertNull(artistVariantPresentationScope(snapshot,one(a,b.copy(tracks=emptyList())))) }
}
