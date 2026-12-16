package org.michimusic.mobile.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.*

class ArtistBatchCatalogueAndLocalEvidenceTest {
    private val epoch = ArtistContextEpoch("root",1,2,3)
    private val track = Track("t1","Song",artist="A-ha",album="Album").copy(filepath="content://source/1",source=TrackSource.LOCAL)
    private val album = LocalAlbum(Album("a","Album","A-ha"),listOf(track))
    private val occurrence = ArtistContextOccurrence("a","t1")
    private val memberships = ArtistIdentityMemberships(true,emptyMap(),contexts=mapOf("A-ha" to
        ArtistContextCoverage(setOf(occurrence),mapOf("phone" to setOf(occurrence)),setOf("phone","nas"))),observedEpoch=epoch)
    private fun all(albums:List<LocalAlbum> = listOf(album))=ArtistScopedCollection(true,albums,null,LibraryScope.All)
    private fun row(t:Track=track,group:LocalAlbum=album)=ArtistMembershipOccurrence(null,group.album.id,t.artist.ifBlank{group.album.artist},exactArtistTrackIdentity(t))
    private fun probe(action:(List<String>)->List<EmbeddedTrackEvidence>)=ArtistTagProbe{uris->EmbeddedArtistReview(uris.size,0,emptySet(),emptySet(),emptyList(),emptyList(),action(uris))}
    @Test fun aggregateEnumeratesActualOwnerAndOneUsesOnlyItsProjection(){
        val p=(planArtistBatchCatalogue(all(),memberships,epoch) as ArtistBatchPlanning.Ready).plan
        assertEquals(ArtistBatchKey("A-ha","phone"),p.tasks.single().key)
        val one=ArtistScopedCollection(true,listOf(album),"nas",LibraryScope.One("nas"))
        val q=(planArtistBatchCatalogue(one,ArtistIdentityMemberships(false,emptyMap()),epoch) as ArtistBatchPlanning.Ready).plan
        assertEquals(ArtistBatchKey("A-ha","nas"),q.tasks.single().key)
    }
    @Test fun guestsRemainExplicitReviewRows(){
        val mixed=album.copy(tracks=listOf(track,track.copy(id="t2",artist="Guest")))
        val plan=(planArtistBatchCatalogue(all(listOf(mixed)),memberships,epoch) as ArtistBatchPlanning.Ready).plan
        assertEquals(setOf("A-ha","Guest"),plan.tasks.map{it.key.credit}.toSet())
        assertTrue(plan.tasks.all{it.receipt==null})
    }
    @Test fun aggregateReadCannotReuseOldEpoch(){
        assertEquals(ArtistBatchPlanning.NotReady,planArtistBatchCatalogue(all(),memberships,epoch.copy(selectionEpoch=4)))
    }
    @Test fun exactLocalUriIsReadAndMissingRemoteLikeUriIsNotOpened()=runBlocking{
        val remote=track.copy(id="t2",filepath="https://example.invalid/audio")
        val group=album.copy(tracks=listOf(track,remote))
        val p=probe{uris->assertEquals(listOf(track.filepath),uris);listOf(EmbeddedTrackEvidence(track.filepath,EmbeddedArtistTags()))}
        val rows=readArtistVariantLocalEvidence(listOf(row(),row(remote,group)),listOf(group),p){true}
        assertEquals(2,rows.size);assertEquals(EmbeddedArtistTags(),rows.first().tags);assertNull(rows.last().tags)
    }
    @Test fun duplicateUriAndReplacedTrackNeverReachProbe()=runBlocking{
        var calls=0;val p=probe{calls++;emptyList()}
        val duplicate=track.copy(id="t2")
        assertTrue(runCatching{readArtistVariantLocalEvidence(listOf(row(),row(duplicate)),listOf(album.copy(tracks=listOf(track,duplicate))),p){true}}.isFailure)
        assertTrue(runCatching{readArtistVariantLocalEvidence(listOf(row()),listOf(album.copy(tracks=listOf(track.copy(filepath="content://other/1")))),p){true}}.isFailure)
        assertEquals(0,calls)
    }
    @Test fun forgedProbeUriOrRevocationCannotPublishEvidence()=runBlocking{
        val p=probe{listOf(EmbeddedTrackEvidence("content://other/1",EmbeddedArtistTags()))}
        assertTrue(runCatching{readArtistVariantLocalEvidence(listOf(row()),listOf(album),p){true}}.isFailure)
        var current=true
        val q=probe{current=false;listOf(EmbeddedTrackEvidence(track.filepath,EmbeddedArtistTags()))}
        assertTrue(runCatching{readArtistVariantLocalEvidence(listOf(row()),listOf(album),q){current}}.exceptionOrNull() is CancellationException)
    }
}
