package org.michimusic.mobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistContextCoverage
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistDestinationBlock
import org.michimusic.mobile.artist.ArtistDestinationPlan
import org.michimusic.mobile.artist.ArtistDestinationReceipt

class ArtistContextDestinationReadTest {
    private val artist = "Artist"
    private val epoch = ArtistContextEpoch("root",1,2,3)
    private val track = Track("t1","Song",artist=artist,album="Album").copy(filepath="content://source/1")
    private val group = LocalAlbum(Album("a","Album",artist),listOf(track))
    private val other = LocalAlbum(Album("b","Other","Other"),listOf(Track("t2","Other",artist="Other",album="Other")))
    private val row = ArtistContextOccurrence("a","t1")
    private val memberships = ArtistIdentityMemberships(true,emptyMap(),contexts=mapOf(artist to
        ArtistContextCoverage(setOf(row),mapOf("phone" to setOf(row)),setOf("phone","nas"))),observedEpoch=epoch)
    private fun all(albums: List<LocalAlbum>) = ArtistScopedCollection(true,albums,null,LibraryScope.All)
    private fun one(albums: List<LocalAlbum>, id: String="phone") = ArtistScopedCollection(true,albums,id,LibraryScope.One(id))
    private fun plan(aggregate: List<LocalAlbum> = listOf(group,other), visible: List<LocalAlbum> = listOf(group), current: ArtistContextEpoch=epoch) =
        planArtistContextDestinations(artist,"card",all(aggregate),visible,memberships,current)
    private fun receipt(): ArtistDestinationReceipt {
        val p=plan() as ArtistDestinationPlan.Ready
        return ArtistDestinationReceipt(p,requireNotNull(p.select(null)),artist)
    }
    @Test fun unrelatedArtistDoesNotBlockDestinationAndOnlySelectedOwnerProjectionIsPassed() {
        val receipt=receipt()
        assertEquals("phone",receipt.destination.libraryId)
        assertEquals(listOf(group),artistContextDestinationAlbums(receipt,one(listOf(group,other))))
        assertNull(artistContextDestinationAlbums(receipt,one(listOf(group),"nas")))
        assertNull(artistContextDestinationAlbums(receipt,all(listOf(group))))
    }
    @Test fun guestCreditElsewhereAndMixedAlbumRemainReadOnly() {
        val guest=other.copy(tracks=listOf(other.tracks.single().copy(artist=artist)))
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT),plan(aggregate=listOf(group,guest)))
        val mixed=group.copy(tracks=listOf(track,other.tracks.single()))
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT),plan(aggregate=listOf(mixed),visible=listOf(mixed)))
    }
    @Test fun exactReadSubsetCannotBecomeWholeAlbumDestination() {
        val full=group.copy(tracks=listOf(track,track.copy(id="t3")))
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT),plan(aggregate=listOf(full)))
    }
    @Test fun selectedProjectionCannotIntroduceUnseenAlbumsOrTracks() {
        val receipt=receipt()
        assertNull(artistContextDestinationAlbums(receipt,one(listOf(group.copy(tracks=listOf(track,track.copy(id="t3")))))))
        assertNull(artistContextDestinationAlbums(receipt,one(listOf(group,other.copy(album=other.album.copy(artist=artist))))))
    }
    @Test fun sourcePathChangesInvalidateShapeEvenWhenTrackCountDoesNotChange() {
        val replacement=group.copy(tracks=listOf(track.copy(filepath="content://source/2")))
        assertFalse(artistContextAlbumShape(listOf(group))==artistContextAlbumShape(listOf(replacement)))
    }
    @Test fun staleEpochCannotProduceDestination() {
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.STALE),plan(current=epoch.copy(selectionEpoch=4)))
    }
    @Test fun ownerProjectionRejectsGuestCreditOutsideReceipt() {
        val guest = other.copy(tracks = listOf(other.tracks.single().copy(artist = artist)))
        assertNull(artistContextDestinationAlbums(receipt(), one(listOf(group, guest))))
    }
    @Test fun anotherCreditCannotDuplicateSelectedTrackIdentity() {
        val collision = other.copy(tracks = listOf(other.tracks.single().copy(id = track.id)))
        assertNull(artistContextDestinationAlbums(receipt(), one(listOf(group, collision))))
    }
    @Test fun loadingAndReadFailureDoNotBecomePartialCredit() {
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.LOADING),
            planArtistContextDestinations(artist, "card", all(emptyList()).copy(ready = false), emptyList(), memberships, epoch))
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.READ_FAILED),
            planArtistContextDestinations(artist, "card", all(emptyList()).copy(ready = false, errorMessage = "failed"), emptyList(), memberships, epoch))
        assertNull(artistContextDestinationAlbums(receipt(), one(listOf(group)).copy(errorMessage = "failed")))
    }
    @Test fun concreteLibraryDoesNotDependOnAllOwnerReads() {
        val p = planArtistContextDestinations(artist,"card",one(listOf(group,other)),listOf(group),
            memberships.copy(ready=false),epoch) as ArtistDestinationPlan.Ready
        assertEquals("phone",requireNotNull(p.select(null)).libraryId)
        assertEquals(listOf(group),artistContextDestinationAlbums(ArtistDestinationReceipt(p,requireNotNull(p.select(null)),artist),one(listOf(group,other))))
    }
    @Test fun concreteLibraryStillRejectsForeignOwnerAndDuplicateTrack() {
        val wrong=one(listOf(group)).copy(identityLibraryId="nas")
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.NO_MEMBERSHIP),planArtistContextDestinations(artist,"card",wrong,listOf(group),memberships,epoch))
        val collision=other.copy(tracks=listOf(other.tracks.single().copy(id=track.id)))
        assertEquals(ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT),planArtistContextDestinations(artist,"card",one(listOf(group,collision)),listOf(group),memberships,epoch))
    }

}
