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
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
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

/** Two real Room databases; prepared for the integration environment, not JVM-certified. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistContextAssociationRoomTest {
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var receipt: ArtistDestinationReceipt
    private val dao get() = artist.artistEnrichmentDao()
    private val sourceMbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val visible = listOf(
        LocalAlbum(Album("a", "First", "Artist", trackCount = 1),
            listOf(Track("t1", "One", artist = "Artist", album = "First", albumId = "a", duration = 100, filepath = "content://tracks/1"))),
        LocalAlbum(Album("b", "Second", "Artist", trackCount = 1),
            listOf(Track("t2", "Two", artist = "Artist", album = "Second", albumId = "b", duration = 100, filepath = "content://tracks/2"))),
    )
    private var now = 5L
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        music = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java).build()
        artist = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        val prefs = MusicRootPreferences(context)
        store = RoomArtistEnrichmentSelectionStore(artist, clock = { now }, rootStampProvider = { prefs.currentRootStamp() })
        val root = prefs.currentRootStamp()
        val d = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2")))
        receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(
            ArtistContextSnapshot(root.sourceId, root.epoch, 1, 1, "literal:Artist"), listOf(d)), d, "Artist")
    }
    @After fun cleanup() { artist.close(); music.close() }
    private val targetMbid = "22222222-2222-4222-8222-222222222222"
    private suspend fun seed(mode: ArtistContextAssociationMode): ArtistContextAssociationRequest {
        music.libraryDao().insertLibrary(LibraryEntity("lib", "Test", "USER_CUSTOM"))
        visible.flatMap { it.tracks }.forEach { t ->
            music.trackIdentityDao().insertIdentity(TrackIdentityEntity(t.id, t.title, t.artist, t.album, t.duration))
            music.trackLocationDao().insertLocation(TrackLocationEntity("loc-${t.id}", t.id, "SAF", t.filepath))
            music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib", t.id))
        }
        val a = requireNotNull(store.confirmNewIdentity("lib", "Artist", listOf("a"), sourceMbid).associationGroupKey)
        val b = requireNotNull(store.confirmNewIdentity("lib", "Artist", listOf("b"), targetMbid).associationGroupKey)
        return ArtistContextAssociationRequest("lib", "Artist", listOf("a", "b"),
            if (mode == ArtistContextAssociationMode.REPLACE) listOf("a") else listOf("a", "b"),
            if (mode == ArtistContextAssociationMode.REPLACE) a else null, b, targetMbid, mode)
    }
    private fun engine() = ArtistContextAssociationMutator(receipt, store,
        ArtistRoomBatchCommitLeaseFactory(music, visible) { it == receipt }, { true }, {}, certified = true)
    private suspend fun prepare(r: ArtistContextAssociationRequest) = engine().prepare(r.libraryId, r.credit,
        r.selectedAlbums, r.sourceId, r.targetId, r.targetMbid, r.mode)
    @Test fun replacementPreservesBothIdentitiesAndSiblingBinding() = runBlocking {
        val r = seed(ArtistContextAssociationMode.REPLACE)
        val before = requireNotNull(store.readContextAssociation(r)); val ticket = prepare(r)
        now = 10L; val result = ticket.commit(); val after = requireNotNull(store.readContextAssociation(r))
        assertEquals(before.identities, after.identities)
        assertEquals(before.bindings.single { it.albumKey == "b" }, after.bindings.single { it.albumKey == "b" })
        assertEquals(r.targetId, after.bindings.single { it.albumKey == "a" }.associationId)
        assertFalse(result.needsConfirmation)
    }
    @Test fun resolveOnlyWritesExactDecision() = runBlocking {
        val r = seed(ArtistContextAssociationMode.RESOLVE_VIEW)
        val before = requireNotNull(store.readContextAssociation(r)); val ticket = prepare(r)
        now = 10L; val result = ticket.commit(); val after = requireNotNull(store.readContextAssociation(r))
        assertEquals(before.bindings, after.bindings); assertEquals(before.identities, after.identities)
        assertEquals(r.targetId, after.decisions.single().row.chosenAlbumGroupKey)
        assertTrue(result.needsConfirmation)
    }
    @Test fun newDecisionAfterPreparationRefusesReplacement() = runBlocking {
        val r = seed(ArtistContextAssociationMode.REPLACE); val ticket = prepare(r)
        now = 6L
        store.resolveAssociation(r.libraryId, r.credit, r.visibleAlbums, r.targetId, r.targetMbid)
        val changed = requireNotNull(store.readContextAssociation(r)); now = 10L
        assertTrue(runCatching { ticket.commit() }.isFailure)
        assertEquals(changed, store.readContextAssociation(r))
    }
    @Test fun directCommitWithoutAuthorityRefused() = runBlocking {
        val r = seed(ArtistContextAssociationMode.REPLACE); val before = requireNotNull(store.readContextAssociation(r))
        val root = receipt.plan.snapshot
        assertTrue(runCatching { store.commitContextAssociation(r, root.rootSourceId, root.rootEpoch, before) }.isFailure)
        assertEquals(before, store.readContextAssociation(r))
    }
}
