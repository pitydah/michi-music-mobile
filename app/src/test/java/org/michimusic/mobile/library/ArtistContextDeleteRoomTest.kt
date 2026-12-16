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
import org.michimusic.data.artist.*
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

/** Prepared for the actual dual-Room integration environment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistContextDeleteRoomTest {
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var receipt: ArtistDestinationReceipt
    private val dao get() = artist.artistEnrichmentDao()
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val otherMbid = "22222222-2222-4222-8222-222222222222"
    private val visible = listOf(
        LocalAlbum(Album("a", "First", "Artist", trackCount = 1),
            listOf(Track("t1", "One", artist = "Artist", album = "First", albumId = "a", duration = 100, filepath = "content://tracks/1"))),
        LocalAlbum(Album("b", "Second", "Artist", trackCount = 1),
            listOf(Track("t2", "Two", artist = "Artist", album = "Second", albumId = "b", duration = 100, filepath = "content://tracks/2"))),
    )
    private var now = 5L
    private var scheduled = 0
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        music = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java).build()
        artist = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        val prefs = MusicRootPreferences(context)
        store = RoomArtistEnrichmentSelectionStore(artist, clock = { now }, rootStampProvider = { prefs.currentRootStamp() },
            afterDeletionCommitted = { scheduled++ })
        val root = prefs.currentRootStamp()
        val d = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2")))
        receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(
            ArtistContextSnapshot(root.sourceId, root.epoch, 1, 1, "literal:Artist"), listOf(d)), d, "Artist")
    }
    @After fun cleanup() { artist.close(); music.close() }
    private suspend fun seed(): ArtistContextDeleteRequest {
        music.libraryDao().insertLibrary(LibraryEntity("lib", "Test", "USER_CUSTOM"))
        visible.flatMap { it.tracks }.forEach { t ->
            music.trackIdentityDao().insertIdentity(TrackIdentityEntity(t.id, t.title, t.artist, t.album, t.duration))
            music.trackLocationDao().insertLocation(TrackLocationEntity("loc-${t.id}", t.id, "SAF", t.filepath))
            music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib", t.id))
        }
        val id = requireNotNull(store.confirmNewIdentity("lib", "Artist", listOf("a", "b"), mbid).associationGroupKey)
        return ArtistContextDeleteRequest("lib", "Artist", listOf("a", "b"), id, mbid)
    }
    private fun engine() = ArtistContextDeleteMutator(receipt, store,
        ArtistRoomBatchCommitLeaseFactory(music, visible) { it == receipt }, { true }, {}, certified = true)
    private suspend fun prepare(r: ArtistContextDeleteRequest) = engine().prepare(r.libraryId, r.credit, r.albums, r.associationId, r.mbid)
    @Test fun exactDeletePreservesOtherAssociationAndMusic() = runBlocking {
        val r = seed()
        val sibling = requireNotNull(store.confirmNewIdentity("lib", "Artist", listOf("c"), otherMbid).associationGroupKey)
        val original = dao.get("lib", "artist", sibling)
        val ticket = prepare(r); now = 10L
        assertEquals(ArtistDeletionCleanupStatus.COMPLETE, ticket.commit())
        assertNull(dao.get("lib", "artist", r.associationId))
        assertTrue(dao.bindingsForAssociation("lib", "artist", r.associationId).isEmpty())
        assertEquals(original, dao.get("lib", "artist", sibling))
        assertEquals(sibling, dao.getAlbumCreditBinding("lib", "c", "artist")!!.associationId)
        assertEquals(0, scheduled)
        assertTrue(runCatching { ticket.commit() }.isFailure)
    }
    @Test fun changedProfileAfterConfirmationCannotDelete() = runBlocking {
        val r = seed(); val ticket = prepare(r)
        now = 6L; store.refreshProfile("lib", "Artist", r.associationId, ArtistExternalProfile(mbid, "Updated"))
        val changed = store.readContextDeletion(r)
        now = 10L; assertTrue(runCatching { ticket.commit() }.isFailure)
        assertEquals(changed, store.readContextDeletion(r)); assertEquals(0, scheduled)
    }
    @Test fun additionalOwnedAlbumRefusesPartialDelete() = runBlocking {
        val r = seed(); now = 6L
        store.bindAlbumsToAssociation("lib", "Artist", listOf("c"), r.associationId, mbid, ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING)
        assertTrue(runCatching { prepare(r) }.isFailure)
        assertEquals(3, dao.bindingsForAssociation("lib", "artist", r.associationId).size)
    }
    @Test fun directCommitWithoutAuthorityRefused() = runBlocking {
        val r = seed(); val before = requireNotNull(store.readContextDeletion(r)); val root = receipt.plan.snapshot
        assertTrue(runCatching { store.commitContextDeletion(r, root.rootSourceId, root.rootEpoch, before) }.isFailure)
        assertEquals(before, store.readContextDeletion(r)); assertEquals(0, scheduled)
    }
}
