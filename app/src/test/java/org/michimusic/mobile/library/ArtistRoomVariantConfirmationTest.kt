package org.michimusic.mobile.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Album
import org.michimusic.core.models.Track
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.cache.LibraryEntity
import org.michimusic.data.cache.LibraryTrackCrossRef
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackIdentityEntity
import org.michimusic.data.cache.TrackLocationEntity
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.mobile.artist.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Prepared for the actual Android/Room build. No isolated JVM substitute certifies this. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistRoomVariantConfirmationTest {
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var plan: ArtistVariantConfirmationPlan
    private val id="05072650-4b05-4e8b-83d0-dba2576e306a"
    private val other="11111111-1111-4111-8111-111111111111"
    private val recording="22222222-2222-4222-8222-222222222222"
    private val release="33333333-3333-4333-8333-333333333333"
    private val visible=listOf(
        LocalAlbum(Album("a","First","a-ha",trackCount=1), listOf(Track("t1","One",artist="a-ha",album="First",albumId="a",duration=100,filepath="content://tracks/1"))),
        LocalAlbum(Album("b","Second","A-ha",trackCount=1), listOf(Track("t2","Two",artist="A-ha",album="Second",albumId="b",duration=100,filepath="content://tracks/2"))),
    )
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        music=Room.inMemoryDatabaseBuilder(context,MichiDatabase::class.java).build()
        artist=Room.inMemoryDatabaseBuilder(context,ArtistEnrichmentCacheDatabase::class.java).build()
        val prefs=MusicRootPreferences(context)
        store=RoomArtistEnrichmentSelectionStore(artist,rootStampProvider={prefs.currentRootStamp()})
        val root=prefs.currentRootStamp()
        val stamp=ArtistBatchStamp(root.sourceId,root.epoch,1,1,"one:lib")
        val receipts=visible.map{group->
            val credit=group.album.artist
            val d=ArtistContextDestination("lib",group.tracks.map{ArtistContextOccurrence(group.album.id,it.id)}.toSet())
            ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot(stamp.root,stamp.epoch,1,1,"literal:$credit"),listOf(d)),d,credit)
        }
        plan=ArtistVariantConfirmationPlan(stamp,"lib","a-ha",id,receipts,receipts.flatMap{it.destination.occurrences}.associateWith{MusicBrainzCreditClaim(id,recording,release,VerifiedCreditRole.TRACK_ARTIST)})
    }
    @After fun cleanup(){artist.close();music.close()}
    private suspend fun seed(){
        music.libraryDao().insertLibrary(LibraryEntity("lib","Test","USER_CUSTOM"))
        visible.flatMap{it.tracks}.forEach{t->
            music.trackIdentityDao().insertIdentity(TrackIdentityEntity(t.id,t.title,t.artist,t.album,t.duration))
            music.trackLocationDao().insertLocation(TrackLocationEntity("loc-${t.id}",t.id,"SAF",t.filepath))
            music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib",t.id))
        }
    }
    private suspend fun lease()=requireNotNull(captureVariantConfirmationLease(plan,music,visible){true})
    private suspend fun confirm(mbid:String=id)=store.confirmReviewedVariantIdentity(plan.libraryId,plan.creditKey,plan.albumIds,plan.stamp.root,plan.stamp.epoch,mbid)
    @Test fun caseVariantsCreateOneDurableIdentityAcrossExactAlbums()=runBlocking {
        seed();lease().commit{confirm()};assertTrue(verifyVariantIdentityReadback(plan,store));assertEquals(1,artist.artistEnrichmentDao().getDurableAssociationsForCredit("lib","a-ha").size)
    }
    @Test fun compatibleExistingAssociationIsPreservedAndOnlyMissingAlbumAttached()=runBlocking {
        seed();val before=store.confirmNewIdentity("lib","a-ha",listOf("a"),id)
        val first=artist.artistEnrichmentDao().getAlbumCreditBinding("lib","a","a-ha")
        lease().commit{confirm()};assertEquals(before.associationGroupKey,store.load("lib","A-ha",listOf("b"))?.associationGroupKey)
        assertEquals(first,artist.artistEnrichmentDao().getAlbumCreditBinding("lib","a","a-ha"));assertTrue(verifyVariantIdentityReadback(plan,store))
    }
    @Test fun incompatibleExistingIdentityNeverReplaced()=runBlocking {
        seed();store.confirmNewIdentity("lib","a-ha",listOf("a"),other)
        assertTrue(runCatching{lease().commit{confirm()}}.isFailure)
        assertNull(artist.artistEnrichmentDao().getAlbumCreditBinding("lib","b","a-ha"));assertEquals(other,store.load("lib","a-ha",listOf("a"))?.profile?.mbid)
    }
    @Test fun absentAuthorityAndWrongCandidateBothFailClosed()=runBlocking {
        seed();assertTrue(runCatching{confirm()}.isFailure);assertTrue(runCatching{lease().commit{confirm(other)}}.isFailure)
        assertTrue(artist.artistEnrichmentDao().getAllForCredit("lib","a-ha").isEmpty())
    }
    @Test fun membershipRemovedAfterCaptureRejectsWholeGroup()=runBlocking {
        seed();val captured=lease();music.libraryMembershipDao().removeMembership("lib","t2")
        assertTrue(runCatching{captured.commit{confirm()}}.isFailure);assertTrue(artist.artistEnrichmentDao().getAllForCredit("lib","a-ha").isEmpty())
    }
    @Test fun thirdCaseVariantAddedAfterCaptureInvalidatesLease()=runBlocking {
        seed();val captured=lease();music.trackIdentityDao().insertIdentity(TrackIdentityEntity("t3","Three","A-HA","Third",100));music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib","t3"))
        assertTrue(runCatching{captured.commit{confirm()}}.isFailure);assertTrue(artist.artistEnrichmentDao().getAllForCredit("lib","a-ha").isEmpty())
    }
    private suspend fun selectSingle() {
        seed(); music.libraryMembershipDao().removeMembership("lib","t2")
        val first=plan.destinations.first()
        plan=plan.copy(destinations=listOf(first), claims=plan.claims.filterKeys { it in first.destination.occurrences },
            kind=ArtistIdentityReviewKind.SINGLE_CREDIT)
        assertTrue(plan.valid())
    }
    private suspend fun confirmIndividual(mbid:String=id)=store.confirmReviewedIndividualIdentity(plan.libraryId,plan.creditKey,plan.albumIds,plan.stamp.root,plan.stamp.epoch,mbid)
    @Test fun singleAlbumCandidateCanCommitAndReadBackWithoutCreatingSecondAssociation()=runBlocking {
        selectSingle();val captured=requireNotNull(captureIndividualConfirmationLease(plan,music,listOf(visible.first())){true})
        val committed=captured.commit{confirmIndividual()};assertTrue(verifyArtistIndividualIdentityReadback(plan,committed,store))
        assertFalse(verifyArtistIndividualIdentityReadback(plan,committed.copy(associationGroupKey="different"),store))
        assertEquals(1,artist.artistEnrichmentDao().getDurableAssociationsForCredit("lib","a-ha").size)
        assertNull(artist.artistEnrichmentDao().getAlbumCreditBinding("lib","b","a-ha"))
    }
    @Test fun singleCandidateCannotIgnoreCaseVariantRestoredAfterCapture()=runBlocking {
        selectSingle();val captured=requireNotNull(captureIndividualConfirmationLease(plan,music,listOf(visible.first())){true})
        music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib","t2"))
        assertTrue(runCatching{captured.commit{confirmIndividual()}}.isFailure)
        assertTrue(artist.artistEnrichmentDao().getAllForCredit("lib","a-ha").isEmpty())
    }
    @Test fun individualCannotAttachToIdentityCreatedAfterCaptureEvenWithSameMbid()=runBlocking {
        selectSingle();val captured=requireNotNull(captureIndividualConfirmationLease(plan,music,listOf(visible.first())){true})
        store.confirmNewIdentity("lib","a-ha",listOf("a"),id)
        val before=store.load("lib","a-ha",listOf("a"))
        assertNotNull(before)
        assertTrue(runCatching{captured.commit{confirmIndividual()}}.isFailure)
        assertEquals(before,store.load("lib","a-ha",listOf("a")))
    }
    @Test fun individualAndVariantAuthoritiesCannotBeSubstituted()=runBlocking {
        selectSingle();assertNull(captureVariantConfirmationLease(plan,music,listOf(visible.first())){true})
        val captured=requireNotNull(captureIndividualConfirmationLease(plan,music,listOf(visible.first())){true})
        assertTrue(runCatching{captured.commit{confirm()}}.isFailure)
        assertTrue(runCatching{confirmIndividual()}.isFailure)
        assertTrue(artist.artistEnrichmentDao().getAllForCredit("lib","a-ha").isEmpty())
    }

}
