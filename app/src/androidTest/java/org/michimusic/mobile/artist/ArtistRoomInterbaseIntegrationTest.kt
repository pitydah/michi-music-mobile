package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
import org.michimusic.mobile.library.ArtistRoomBatchCommitLeaseFactory

/**
 * C02/C06: two independent file-backed Room databases on a real Android runtime.
 * Proves the production lease + enrichment stores commit, readback, reject stale
 * catalogue authority and survive close/reopen without touching music rows.
 */
@RunWith(AndroidJUnit4::class)
class ArtistRoomInterbaseIntegrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val musicName = "artist-interbase-music-${System.nanoTime()}.db"
    private val artistName = "artist-interbase-cache-${System.nanoTime()}.db"
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val otherMbid = "22222222-2222-4222-8222-222222222222"
    private val visible = listOf(
        LocalAlbum(Album("a", "First", "Artist", trackCount = 1),
            listOf(Track("t1", "One", artist = "Artist", album = "First", albumId = "a", duration = 100, filepath = "content://tracks/1"))),
        LocalAlbum(Album("b", "Second", "Artist", trackCount = 1),
            listOf(Track("t2", "Two", artist = "Artist", album = "Second", albumId = "b", duration = 100, filepath = "content://tracks/2"))),
    )
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var receipt: ArtistDestinationReceipt
    private var now = 5L

    private fun openMusic(): MichiDatabase = Room.databaseBuilder(context, MichiDatabase::class.java, musicName)
        .addMigrations(
            MichiDatabase.MIGRATION_1_2, MichiDatabase.MIGRATION_2_3, MichiDatabase.MIGRATION_3_4,
            MichiDatabase.MIGRATION_4_5, MichiDatabase.MIGRATION_5_6, MichiDatabase.MIGRATION_6_7,
            MichiDatabase.MIGRATION_7_8, MichiDatabase.MIGRATION_8_9, MichiDatabase.MIGRATION_9_10,
            MichiDatabase.MIGRATION_10_11, MichiDatabase.MIGRATION_11_12, MichiDatabase.MIGRATION_12_13,
            MichiDatabase.MIGRATION_13_14, MichiDatabase.MIGRATION_14_15,
        ).build()

    private fun openArtist(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, artistName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_1_2, ArtistEnrichmentCacheDatabase.MIGRATION_2_3,
                ArtistEnrichmentCacheDatabase.MIGRATION_3_4, ArtistEnrichmentCacheDatabase.MIGRATION_4_5,
                ArtistEnrichmentCacheDatabase.MIGRATION_5_6, ArtistEnrichmentCacheDatabase.MIGRATION_6_7,
                ArtistEnrichmentCacheDatabase.MIGRATION_7_8, ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
                ArtistEnrichmentCacheDatabase.MIGRATION_9_10, ArtistEnrichmentCacheDatabase.MIGRATION_10_11,
                ArtistEnrichmentCacheDatabase.MIGRATION_11_12, ArtistEnrichmentCacheDatabase.MIGRATION_12_13,
                ArtistEnrichmentCacheDatabase.MIGRATION_13_14, ArtistEnrichmentCacheDatabase.MIGRATION_14_15,
                ArtistEnrichmentCacheDatabase.MIGRATION_15_16, ArtistEnrichmentCacheDatabase.MIGRATION_16_17,
                ArtistEnrichmentCacheDatabase.MIGRATION_17_18, ArtistEnrichmentCacheDatabase.MIGRATION_18_19,
            ).build()

    private fun open() {
        music = openMusic()
        artist = openArtist()
        val prefs = MusicRootPreferences(context)
        store = RoomArtistEnrichmentSelectionStore(
            artist, clock = { now }, rootStampProvider = { prefs.currentRootStamp() },
        )
        val root = prefs.currentRootStamp()
        val d = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2")))
        receipt = ArtistDestinationReceipt(
            ArtistDestinationPlan.Ready(
                ArtistContextSnapshot(root.sourceId, root.epoch, 1, 1, "literal:Artist"), listOf(d),
            ), d, "Artist",
        )
    }

    private fun close() {
        artist.close(); music.close()
    }

    @Before fun setUp() { open() }
    @After fun tearDown() {
        if (::artist.isInitialized) runCatching { close() }
        context.deleteDatabase(musicName); context.deleteDatabase(artistName)
    }

    private suspend fun seedMusic() {
        music.libraryDao().insertLibrary(LibraryEntity("lib", "Test", "USER_CUSTOM"))
        visible.flatMap { it.tracks }.forEach { t ->
            music.trackIdentityDao().insertIdentity(TrackIdentityEntity(t.id, t.title, t.artist, t.album, t.duration))
            music.trackLocationDao().insertLocation(TrackLocationEntity("loc-${t.id}", t.id, "SAF", t.filepath))
            music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib", t.id))
        }
    }

    private fun factory() = ArtistRoomBatchCommitLeaseFactory(music, visible) { it == receipt }

    @Test fun profileCommitRejectsStaleCatalogueAndSurvivesReopen() = runBlocking {
        seedMusic()
        val saved = store.confirmNewIdentity("lib", "Artist", listOf("a", "b"), mbid)
        val scope = ArtistProfileScope("lib", "Artist", listOf("a", "b"), mbid)
        val before = requireNotNull(store.readContextProfile(scope))
        val refresh = ArtistContextProfileRefresh(receipt, store, factory(), { true }, {})
        val ticket = refresh.prepare(before.saved)
        val replacement = before.saved.profile.copy(name = "Artist Updated")
        now = 10L
        ticket.commit(replacement)
        close()

        open()
        val after = requireNotNull(store.readContextProfile(scope))
        assertEquals(replacement, after.saved.profile)
        assertTrue(after.saved.profilePersisted)
        assertEquals(before.association, after.association)
        assertEquals(before.bindings, after.bindings)
        assertEquals(2, music.libraryMembershipDao().artistLeaseIdentityRows("lib", "Artist", listOf("First", "Second")).size)
        assertEquals(saved.associationGroupKey, after.saved.associationGroupKey)

        // Stale catalogue after capture must reject without modifying the durable state.
        val current = after.saved
        val pending = refresh.prepare(current)
        music.libraryMembershipDao().removeMembership("lib", "t1")
        assertTrue(runCatching { pending.commit(current.profile.copy(name = "Stale")) }.isFailure)
        assertEquals("Artist Updated", requireNotNull(store.readContextProfile(scope)).saved.profile.name)
        assertEquals(1, music.libraryMembershipDao().artistLeaseIdentityRows("lib", "Artist", listOf("First", "Second")).size)
    }

    @Test fun membershipAndDeletionPersistOnFilesAndPreserveMusicRows() = runBlocking {
        seedMusic()
        val first = store.confirmNewIdentity("lib", "Artist", listOf("a"), mbid)
        val group = requireNotNull(first.associationGroupKey)
        val membership = ArtistContextMembershipMutator(receipt, store, factory(), { true }, {})
        val bindTicket = membership.prepare("lib", "Artist", listOf("b"), group, mbid,
            ArtistContextMembershipMode.BIND_PENDING)
        now = 10L
        bindTicket.commit()
        assertEquals(group, requireNotNull(artist.artistEnrichmentDao().getAlbumCreditBinding("lib", "a", "artist")).associationId)
        assertEquals(group, requireNotNull(artist.artistEnrichmentDao().getAlbumCreditBinding("lib", "b", "artist")).associationId)

        val deleteMutator = ArtistContextDeleteMutator(receipt, store, factory(), { true }, {})
        val deleteTicket = deleteMutator.prepare("lib", "Artist", listOf("a", "b"), group, mbid)
        now = 20L
        deleteTicket.commit()
        close()

        open()
        assertNull(artist.artistEnrichmentDao().get("lib", "artist", group))
        assertTrue(artist.artistEnrichmentDao().bindingsForAssociation("lib", "artist", group).isEmpty())
        assertNotNull(music.libraryDao().getLibraryById("lib"))
        assertNotNull(music.trackIdentityDao().getTrackIdentity("t1"))
        assertNotNull(music.trackIdentityDao().getTrackIdentity("t2"))
        assertEquals(1, music.trackLocationDao().getLocationsForTrack("t1").size)
        assertEquals(1, music.trackLocationDao().getLocationsForTrack("t2").size)
        assertTrue(runCatching { deleteTicket.commit() }.isFailure)
    }

    @Test fun foreignPurposeAndDirectStoreWritesWithoutLeaseAreRejected() = runBlocking {
        seedMusic()
        store.confirmNewIdentity("lib", "Artist", listOf("a"), mbid)
        val scope = ArtistProfileScope("lib", "Artist", listOf("a"), mbid)
        val before = requireNotNull(store.readContextProfile(scope))
        val replacement = before.saved.profile.copy(name = "Forbidden")
        assertTrue(runCatching {
            store.commitContextProfile(scope, receipt.plan.snapshot.rootSourceId,
                receipt.plan.snapshot.rootEpoch, before, replacement)
        }.isFailure)
        val lease = requireNotNull(factory().capture(receipt))
            .restricted(ArtistBatchCommitPurpose.PROFILE) { true }
        assertTrue(runCatching {
            lease.commit {
                store.commitContextProfile(scope, receipt.plan.snapshot.rootSourceId,
                    receipt.plan.snapshot.rootEpoch, before, replacement)
            }
        }.isFailure)
        assertEquals(before, store.readContextProfile(scope))
    }

    @Test fun contextualIdentityResolvePersistsNewIdentityAndRejectsDuplicate() = runBlocking {
        seedMusic()
        val scope = ArtistProfileScope("lib", "Artist", listOf("a", "b"), mbid)
        assertNull(store.readContextProfile(scope))
        val refresh = ArtistContextProfileRefresh(receipt, store, factory(), { true }, {})
        val saved = refresh.resolveIdentity(mbid, null)
        now = 10L
        assertNotNull(saved.associationGroupKey)
        assertEquals(mbid, saved.profile.mbid)
        val after = requireNotNull(store.readContextProfile(scope))
        assertEquals(saved, after.saved)
        assertEquals(2, after.bindings.size)
        close()
        open()
        val reopened = requireNotNull(store.readContextProfile(scope))
        assertEquals(saved.associationGroupKey, reopened.saved.associationGroupKey)
        assertEquals(mbid, reopened.saved.profile.mbid)
        // Existing identity returns the durable row without writing; a different MBID is refused.
        assertEquals(saved, refresh.resolveIdentity(mbid, saved.associationGroupKey))
        assertTrue(runCatching { refresh.resolveIdentity(uuidForTest(), null) }.isFailure)
        assertEquals(mbid, requireNotNull(store.readContextProfile(scope)).saved.profile.mbid)
    }

    private fun uuidForTest() = "11111111-1111-4111-8111-111111111111"

    @Test fun contextualAssociationReplaceAndResolveViewPersistAcrossReopen() = runBlocking {
        seedMusic()
        val first = store.confirmNewIdentity("lib", "Artist", listOf("a"), mbid)
        val second = store.confirmNewIdentity("lib", "Artist", listOf("b"), otherMbid)
        val sourceId = requireNotNull(first.associationGroupKey)
        val targetId = requireNotNull(second.associationGroupKey)
        val mutator = ArtistContextAssociationMutator(receipt, store, factory(), { true }, {})

        // RESOLVE_VIEW applies to the mixed-owner view without rebinding either album.
        val view = ArtistContextAssociationRequest("lib", "Artist", listOf("a", "b"), listOf("a", "b"),
            null, targetId, otherMbid, ArtistContextAssociationMode.RESOLVE_VIEW)
        val beforeView = requireNotNull(store.readContextAssociation(view))
        val viewTicket = mutator.prepare(view.libraryId, view.credit, view.selectedAlbums,
            view.sourceId, view.targetId, view.targetMbid, view.mode)
        now = 10L
        viewTicket.commit()
        val afterView = requireNotNull(store.readContextAssociation(view))
        assertEquals(beforeView.identities, afterView.identities)
        assertEquals(beforeView.bindings, afterView.bindings)
        assertEquals(targetId, afterView.decisions.single().row.chosenAlbumGroupKey)

        // REPLACE only moves the explicitly selected album and keeps both identities.
        val replace = ArtistContextAssociationRequest("lib", "Artist", listOf("a", "b"), listOf("a"),
            sourceId, targetId, otherMbid, ArtistContextAssociationMode.REPLACE)
        val beforeReplace = requireNotNull(store.readContextAssociation(replace))
        val ticket = mutator.prepare(replace.libraryId, replace.credit, replace.selectedAlbums,
            replace.sourceId, replace.targetId, replace.targetMbid, replace.mode)
        now = 20L
        ticket.commit()
        val afterReplace = requireNotNull(store.readContextAssociation(replace))
        assertEquals(beforeReplace.identities, afterReplace.identities)
        assertEquals(targetId, afterReplace.bindings.single { it.albumKey == "a" }.associationId)
        assertEquals(targetId, afterReplace.bindings.single { it.albumKey == "b" }.associationId)
        assertTrue(afterReplace.decisions.isEmpty())
        close()
        open()
        val reopened = requireNotNull(store.readContextAssociation(replace))
        assertEquals(afterReplace.bindings, reopened.bindings)
        assertEquals(afterReplace.identities, reopened.identities)
        assertEquals(sourceId, reopened.identities.getValue(sourceId).association.associationId)
    }

}
