package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.michimusic.mobile.library.captureIndividualConfirmationLease
import org.michimusic.mobile.library.captureVariantConfirmationLease
import org.michimusic.mobile.library.verifyVariantIdentityReadback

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

    private suspend fun seedMusic(albums: List<LocalAlbum> = visible) {
        music.libraryDao().insertLibrary(LibraryEntity("lib", "Test", "USER_CUSTOM"))
        albums.flatMap { it.tracks }.forEach { t ->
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

        // Fresh objects after reopen must be able to commit positively first.
        val reopenedRefresh = ArtistContextProfileRefresh(receipt, store, factory(), { true }, {})
        val positive = reopenedRefresh.prepare(after.saved)
        val reopenedReplacement = after.saved.profile.copy(name = "Artist Reopened")
        now = 15L
        positive.commit(reopenedReplacement)
        val live = requireNotNull(store.readContextProfile(scope))
        assertEquals(reopenedReplacement, live.saved.profile)
        assertEquals(saved.associationGroupKey, live.saved.associationGroupKey)

        // Stale catalogue after capture must reject without modifying the durable state.
        val pending = reopenedRefresh.prepare(live.saved)
        music.libraryMembershipDao().removeMembership("lib", "t1")
        val staleError = runCatching { pending.commit(live.saved.profile.copy(name = "Stale")) }.exceptionOrNull()
        assertTrue("expected revoked lease, was $staleError", staleError is ArtistBatchLeaseRevoked)
        assertEquals("Artist Reopened", requireNotNull(store.readContextProfile(scope)).saved.profile.name)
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
        // Recreate the authority objects against the reopened stores; never reuse a closed handle.
        val reopenedRefresh = ArtistContextProfileRefresh(receipt, store, factory(), { true }, {})
        val reopenedScope = ArtistProfileScope("lib", "Artist", listOf("a", "b"), mbid)
        val reopenedSaved = requireNotNull(store.readContextProfile(reopenedScope)).saved
        assertEquals(saved, reopenedRefresh.resolveIdentity(mbid, saved.associationGroupKey))
        assertTrue(runCatching { reopenedRefresh.resolveIdentity(uuidForTest(), null) }.isFailure)
        assertEquals(mbid, requireNotNull(store.readContextProfile(reopenedScope)).saved.profile.mbid)
        // A fresh identity creation on the reopened DB is positive proof of an open store.
        val freshTrack = Track("t3", "Three", artist = "Fresh Artist", album = "Third", albumId = "c",
            duration = 100, filepath = "content://tracks/3")
        val freshAlbum = LocalAlbum(Album("c", "Third", "Fresh Artist", trackCount = 1), listOf(freshTrack))
        music.trackIdentityDao().insertIdentity(TrackIdentityEntity(freshTrack.id, freshTrack.title,
            freshTrack.artist, freshTrack.album, freshTrack.duration))
        music.trackLocationDao().insertLocation(TrackLocationEntity("loc-t3", freshTrack.id, "SAF", freshTrack.filepath))
        music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib", freshTrack.id))
        val freshDestination = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("c", "t3")))
        val freshPlan = ArtistDestinationPlan.Ready(
            (receipt.plan as ArtistDestinationPlan.Ready).snapshot, listOf(freshDestination),
        )
        val freshDestinationReceipt = ArtistDestinationReceipt(freshPlan, freshDestination, "Fresh Artist")
        val freshRefresh = ArtistContextProfileRefresh(
            freshDestinationReceipt, store,
            ArtistRoomBatchCommitLeaseFactory(music, listOf(freshAlbum)) { it == freshDestinationReceipt },
            { true }, {},
        )
        val freshMbid = "33333333-3333-4333-8333-333333333333"
        val created = freshRefresh.resolveIdentity(freshMbid, null)
        assertEquals(freshMbid, created.profile.mbid)
        assertEquals(created.associationGroupKey,
            requireNotNull(store.readContextProfile(
                ArtistProfileScope("lib", "Fresh Artist", listOf("c"), freshMbid),
            )).saved.associationGroupKey)
        // Keep prior original reopened association untouched.
        assertEquals(reopenedSaved.associationGroupKey,
            requireNotNull(store.readContextProfile(reopenedScope)).saved.associationGroupKey)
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

    private val recordingId = "44444444-4444-4444-8444-444444444444"
    private val releaseId = "55555555-5555-4555-8555-555555555555"

    private fun variantAlbums(): List<LocalAlbum> = listOf(
        LocalAlbum(Album("a", "First", "a-ha", trackCount = 1),
            listOf(Track("t1", "One", artist = "a-ha", album = "First", albumId = "a", duration = 100, filepath = "content://tracks/1"))),
        LocalAlbum(Album("b", "Second", "A-ha", trackCount = 1),
            listOf(Track("t2", "Two", artist = "A-ha", album = "Second", albumId = "b", duration = 100, filepath = "content://tracks/2"))),
    )

    private fun variantReceipt(stamp: ArtistBatchStamp, album: LocalAlbum): ArtistDestinationReceipt {
        val credit = album.album.artist
        val destination = ArtistContextDestination("lib",
            album.tracks.map { ArtistContextOccurrence(album.album.id, it.id) }.toSet())
        return ArtistDestinationReceipt(
            ArtistDestinationPlan.Ready(
                ArtistContextSnapshot(stamp.root, stamp.epoch, stamp.revision, stamp.selection, "literal:$credit"),
                listOf(destination),
            ),
            destination, credit,
        )
    }

    private fun variantPlan(albums: List<LocalAlbum>, kind: ArtistIdentityReviewKind): ArtistVariantConfirmationPlan {
        val root = MusicRootPreferences(context).currentRootStamp()
        val stamp = ArtistBatchStamp(root.sourceId, root.epoch, 1, 1, "one:lib")
        val receipts = albums.map { variantReceipt(stamp, it) }
        val claims = receipts.flatMap { it.destination.occurrences }.associateWith {
            MusicBrainzCreditClaim(mbid, recordingId, releaseId, VerifiedCreditRole.TRACK_ARTIST)
        }
        return ArtistVariantConfirmationPlan(
            stamp, "lib", "a-ha", mbid, receipts, claims, kind,
        ).also { require(it.valid()) }
    }

    private fun variantInputs(plan: ArtistVariantConfirmationPlan) = plan.occurrences.map { (occurrence, credit) ->
        ArtistVariantTrackInput(occurrence, credit, EmbeddedArtistTags(
            artistMbids = setOf(mbid), creditedNames = listOf(credit),
            recordingMbids = setOf(recordingId), releaseMbids = setOf(releaseId),
        ))
    }

    @Test fun variantConfirmationPersistsAcrossReopenOnFileBackedRoom() = runBlocking {
        val albums = variantAlbums()
        seedMusic(albums)
        val plan = variantPlan(albums, ArtistIdentityReviewKind.CASE_VARIANTS)
        val inputs = variantInputs(plan)
        val consent = requireNotNull(ArtistVariantConfirmationConsent.explicit(plan, 1, 1, true))
        val result = runArtistVariantConfirmation(
            plan, consent, { 2L }, { true },
            { captureVariantConfirmationLease(plan, music, albums) { true } },
            { inputs },
            store,
            { verifyVariantIdentityReadback(plan, store) },
        )
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED, result)
        assertTrue(verifyVariantIdentityReadback(plan, store))
        val beforeClose = requireNotNull(store.load("lib", "a-ha", listOf("a", "b")))
        assertFalse(beforeClose.needsConfirmation)
        assertTrue(beforeClose.unboundAlbumIds.isEmpty())
        close()
        open()
        val a = requireNotNull(store.load("lib", "a-ha", listOf("a")))
        val b = requireNotNull(store.load("lib", "A-ha", listOf("b")))
        assertEquals(mbid, a.profile.mbid)
        assertEquals(a.associationGroupKey, b.associationGroupKey)
        assertFalse(b.needsConfirmation)
        assertEquals(1, artist.artistEnrichmentDao().getDurableAssociationsForCredit("lib", "a-ha").size)
        assertNotNull(music.trackIdentityDao().getTrackIdentity("t1"))
        assertNotNull(music.trackIdentityDao().getTrackIdentity("t2"))
        assertEquals(1, music.trackLocationDao().getLocationsForTrack("t1").size)
    }

    @Test fun variantConfirmationRejectsConflictingExistingIdentityOnFileBackedRoom() = runBlocking {
        val albums = variantAlbums()
        seedMusic(albums)
        store.confirmNewIdentity("lib", "a-ha", listOf("a"), otherMbid)
        val before = requireNotNull(store.load("lib", "a-ha", listOf("a")))
        val plan = variantPlan(albums, ArtistIdentityReviewKind.CASE_VARIANTS)
        val inputs = variantInputs(plan)
        val consent = requireNotNull(ArtistVariantConfirmationConsent.explicit(plan, 1, 1, true))
        val result = runArtistVariantConfirmation(
            plan, consent, { 2L }, { true },
            { captureVariantConfirmationLease(plan, music, albums) { true } },
            { inputs },
            store,
            { verifyVariantIdentityReadback(plan, store) },
        )
        assertEquals(ArtistVariantConfirmationResult.RECHECK, result)
        assertNull(artist.artistEnrichmentDao().getAlbumCreditBinding("lib", "b", "a-ha"))
        assertEquals(before, store.load("lib", "a-ha", listOf("a")))
        assertEquals(otherMbid, store.load("lib", "a-ha", listOf("a"))?.profile?.mbid)
    }

    @Test fun individualConfirmationPersistsAcrossReopenWithoutTouchingOtherAlbums() = runBlocking {
        val album = variantAlbums().first()
        seedMusic(listOf(album))
        val plan = variantPlan(listOf(album), ArtistIdentityReviewKind.SINGLE_CREDIT)
        val inputs = variantInputs(plan)
        val consent = requireNotNull(ArtistVariantConfirmationConsent.explicit(plan, 1, 1, true))
        val result = runArtistIndividualConfirmation(
            plan, consent, { 2L }, { true },
            { captureIndividualConfirmationLease(plan, music, listOf(album)) { true } },
            { inputs },
            store,
            { profile -> verifyArtistIndividualIdentityReadback(plan, profile, store) },
        )
        assertEquals(ArtistVariantConfirmationResult.CONFIRMED, result)
        val persisted = requireNotNull(store.load("lib", "a-ha", listOf("a")))
        assertEquals(mbid, persisted.profile.mbid)
        assertFalse(persisted.needsConfirmation)
        close()
        open()
        val reopened = requireNotNull(store.load("lib", "a-ha", listOf("a")))
        assertEquals(persisted.associationGroupKey, reopened.associationGroupKey)
        assertEquals(mbid, reopened.profile.mbid)
        assertEquals(1, artist.artistEnrichmentDao().getDurableAssociationsForCredit("lib", "a-ha").size)
        assertNotNull(music.trackIdentityDao().getTrackIdentity("t1"))

        // A replay of the consumed consent and a missing-tag reread are rejected.
        val replay = runArtistIndividualConfirmation(
            plan, consent, { 2L }, { true },
            { error("must not capture after consumed consent") },
            { inputs },
            store,
            { profile -> verifyArtistIndividualIdentityReadback(plan, profile, store) },
        )
        assertEquals(ArtistVariantConfirmationResult.BLOCKED, replay)
        val badConsent = requireNotNull(ArtistVariantConfirmationConsent.explicit(plan, 1, 1, true))
        val missingTags = runArtistIndividualConfirmation(
            plan, badConsent, { 2L }, { true },
            { captureIndividualConfirmationLease(plan, music, listOf(album)) { true } },
            { inputs.map { it.copy(tags = null) } },
            store,
            { profile -> verifyArtistIndividualIdentityReadback(plan, profile, store) },
        )
        assertEquals(ArtistVariantConfirmationResult.BLOCKED, missingTags)
        assertEquals(persisted.associationGroupKey, store.load("lib", "a-ha", listOf("a"))?.associationGroupKey)
    }

}
