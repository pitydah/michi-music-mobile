package org.michimusic.mobile.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Album
import org.michimusic.core.models.Track
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord
import org.michimusic.data.cache.LibraryEntity
import org.michimusic.data.cache.LibraryTrackCrossRef
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackIdentityEntity
import org.michimusic.data.cache.TrackLocationEntity
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.*
import org.michimusic.mobile.artist.artwork.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Actual two-database tests. Run with the repository's Robolectric/Room toolchain.
 * These are deliberately not counted as passed by isolated Kotlin tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistRoomBatchCommitLeaseTest {
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistArtworkStore
    private val id="05072650-4b05-4e8b-83d0-dba2576e306a"
    private val track=Track("t1","Song",artist="Artist",album="Album",albumId="a",duration=100,filepath="content://tracks/1")
    private val visible=listOf(LocalAlbum(Album("a","Album","Artist",trackCount=1),listOf(track)))
    private val destination=ArtistContextDestination("lib",setOf(ArtistContextOccurrence("a","t1")))
    private lateinit var receipt:ArtistDestinationReceipt
    private val anchor=ArtistIdentityAnchor("lib","artist","group",id,"Q48284","Artist")
    @Before fun setup(){
        val context:Context=ApplicationProvider.getApplicationContext()
        music=Room.inMemoryDatabaseBuilder(context,MichiDatabase::class.java).build()
        artist=Room.inMemoryDatabaseBuilder(context,ArtistEnrichmentCacheDatabase::class.java).build()
        store=RoomArtistArtworkStore(artist,context,clock={5L})
        val root=store.currentRootStamp()
        receipt=ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot(root.sourceId,root.epoch,1,1,"Artist"),listOf(destination)),destination,"Artist")
    }
    @After fun cleanup(){artist.close();music.close()}
    private suspend fun seed(){
        music.libraryDao().insertLibrary(LibraryEntity("lib","Test","USER_CUSTOM"))
        music.trackIdentityDao().insertIdentity(TrackIdentityEntity("t1","Song","Artist","Album",100))
        music.trackLocationDao().insertLocation(TrackLocationEntity("loc","t1","SAF",track.filepath))
        music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib","t1"))
        val dao=artist.artistEnrichmentDao()
        dao.put(ArtistEnrichmentRecord("lib","artist","identity",id,"""{"mbid":"$id","wikidataQid":"Q48284"}""",1,1000,
            "musicbrainz-manual-selection",null,null,null,null,null))
        dao.putDurableAssociation(DurableArtistAssociationRecord("lib","artist","group","identity",1,1))
        dao.putAlbumCreditBinding(ArtistAlbumCreditBindingRecord("lib","a","artist","group","EXPLICIT",1))
    }
    private fun factory(current:()->Boolean={true})=ArtistRoomBatchCommitLeaseFactory(music,visible,{current()})
    private suspend fun save(){
        val c=ArtistArtworkCandidate(ArtworkSource.COMMONS_P18,"commons:artist.jpg",id,"Q48284",
            "https://commons.wikimedia.org/wiki/File:Artist.jpg","https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist.jpg",
            800,800,"image/jpeg","CC BY-SA 2.0","https://creativecommons.org/licenses/by-sa/2.0/","Author","Author",
            ArtworkEvidence.VERIFIED_QID_REFERENCE,ArtworkRights.VERIFIED_ALLOWED)
        store.saveBatchGuarded(anchor,c,ArtworkSlot.ARTIST_THUMB,DownloadedArtwork(relativePath="artist-artwork/a.jpg",sha256="a".repeat(64),width=800,height=800,mimeType="image/jpeg"),
            ArtworkFocus(),listOf("a"),ArtistManualArtworkSnapshot(null,null),store.currentRootStamp())
    }
    private suspend fun slot()=artist.artistEnrichmentDao().artworkSelectionForExactSlot("lib","artist","group",ArtworkSlot.ARTIST_THUMB.name)
    @Test fun exactCatalogueAndArtistCasCommit()=runBlocking {
        seed();requireNotNull(factory().capture(receipt)).restricted(ArtistBatchCommitPurpose.ARTWORK) { true }.commit{save()};assertNotNull(slot())
    }
    @Test fun directBatchStoreCallWithoutLeaseDenied()=runBlocking {
        seed();assertTrue(runCatching{save()}.isFailure);assertNull(slot())
    }
    @Test fun membershipRemovedAfterCaptureRejectsArtistCommit()=runBlocking {
        seed();val lease=requireNotNull(factory().capture(receipt)).restricted(ArtistBatchCommitPurpose.ARTWORK) { true };music.libraryMembershipDao().removeMembership("lib","t1")
        assertTrue(runCatching{lease.commit{save()}}.isFailure);assertNull(slot())
    }
    @Test fun guestOrAliasAddedToSameAlbumPreventsCapture()=runBlocking {
        seed();music.trackIdentityDao().insertIdentity(TrackIdentityEntity("t2","Other","Guest","Album",100));music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib","t2"))
        assertNull(factory().capture(receipt));assertNull(slot())
    }
    @Test fun changedLocationRejectsCapturedLease()=runBlocking {
        seed();val lease=requireNotNull(factory().capture(receipt)).restricted(ArtistBatchCommitPurpose.ARTWORK) { true };music.trackLocationDao().insertLocation(TrackLocationEntity("loc","t1","SAF","content://tracks/new"))
        assertTrue(runCatching{lease.commit{save()}}.isFailure);assertNull(slot())
    }
    @Test fun competingCatalogueRemovalWaitsUntilArtistCasReturns()=runBlocking {
        seed();val lease=requireNotNull(factory().capture(receipt)).restricted(ArtistBatchCommitPurpose.ARTWORK) { true };val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val removalStarted=CompletableDeferred<Unit>();val removed=CompletableDeferred<Unit>()
        coroutineScope {
            val commit=async(Dispatchers.IO){lease.commit{entered.complete(Unit);release.await();save()}}
            try {
                withTimeout(3_000){entered.await()}
                val mutation=async(Dispatchers.IO){removalStarted.complete(Unit);music.libraryMembershipDao().removeMembership("lib","t1");removed.complete(Unit)}
                removalStarted.await();assertNull(withTimeoutOrNull(150){removed.await()})
                release.complete(Unit);commit.await();mutation.await();assertNotNull(slot())
                assertNull(factory().capture(receipt))
            } finally {release.complete(Unit)}
        }
    }
}
