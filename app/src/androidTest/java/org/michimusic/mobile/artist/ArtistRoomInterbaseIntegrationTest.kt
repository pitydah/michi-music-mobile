package org.michimusic.mobile.artist

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import org.michimusic.mobile.artist.artwork.ArtistArtworkCoordinator
import org.michimusic.mobile.artist.artwork.ArtworkHttp
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkDownloader
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.CommonsImageInfo
import org.michimusic.mobile.artist.artwork.OpenverseArtworkProvider
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.artist.artwork.WikidataArtworkLookup
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.michimusic.mobile.artist.artwork.verifyCachedArtwork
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
    private val artworkFiles = mutableListOf<File>()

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
                ArtistEnrichmentCacheDatabase.MIGRATION_19_20,
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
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
        artworkFiles.forEach { runCatching { it.delete() } }
        artworkFiles.clear()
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

    private fun g01PngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(960, 640, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(0xFF336699.toInt())
            val output = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            return output.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun g01ArtworkClient(imageBytes: ByteArray): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val url = chain.request().url
            val json = when {
                url.host == "www.wikidata.org" && url.queryParameter("action") == "wbgetentities" ->
                    """{"entities":{"Q48284":{"sitelinks":{}}}}"""
                url.host == "www.wikidata.org" && url.queryParameter("action") == "wbgetclaims" ->
                    when (url.queryParameter("property")) {
                        "P18" -> """{"claims":{"P18":[{"mainsnak":{"datavalue":{"value":"Artist G01.png"}}}]}}"""
                        else -> """{"claims":{}}"""
                    }
                url.host == "commons.wikimedia.org" && url.queryParameter("prop") == "imageinfo" ->
                    """{"query":{"pages":{"1":{"pageid":1,"ns":6,"title":"File:Artist G01.png","imageinfo":[{"thumburl":"https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist_G01.png","url":"https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist_G01.png","width":"960","height":"640","mime":"image/png","descriptionurl":"https://commons.wikimedia.org/wiki/File:Artist_G01.png","extmetadata":{"LicenseShortName":{"value":"CC BY-SA 4.0"},"LicenseUrl":{"value":"https://creativecommons.org/licenses/by-sa/4.0/"},"Attribution":{"value":"Fixture Author"}}}]}}}}"""
                url.host == "commons.wikimedia.org" && url.queryParameter("list") == "search" ->
                    """{"query":{"search":[]}}"""
                url.host == "commons.wikimedia.org" && url.queryParameter("prop") == "info" ->
                    """{"query":{"pages":{"1":{"pageid":1,"ns":6,"title":"File:Artist G01.png"}}}}"""
                url.host == "commons.wikimedia.org" && url.queryParameter("action") == "wbgetentities" ->
                    """{"entities":{}}"""
                url.host == "api.openverse.org" -> """{"results":[]}"""
                url.host == "upload.wikimedia.org" || url.host == "thumb.wikimedia.org" -> null
                else -> """{"error":"unexpected host"}"""
            }
            val body = if (json == null) imageBytes.toResponseBody("image/png".toMediaType())
                else json.toResponseBody("application/json".toMediaType())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Type", body.contentType().toString())
                .body(body).build()
        }).build()

    @Test fun g01DownloadPersistsProfileAndArtworkAcrossReopenOnFileBackedRoom() = runBlocking {
        seedMusic()
        store.confirmNewIdentity("lib", "Artist", listOf("a", "b"), mbid)
        val snapshot = receipt.plan.snapshot
        val stamp = ArtistBatchStamp(snapshot.rootSourceId, snapshot.rootEpoch,
            snapshot.catalogueRevision, snapshot.scopeGeneration, "one:lib")
        val plan = ArtistBatchPlan(stamp,
            listOf(ArtistBatchTask(ArtistBatchKey("Artist", "lib"), receipt)))
        val audit = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(
            ArtistBatchRow(plan.tasks.single().key, ArtistBatchRowStatus.PARTIAL,
                ArtistBatchCoverage(true, false, false, false), "MISSING_LOCAL_FIELDS"),
        ))
        val grants = ArtistBatchDownloadGrants(profile = true, artwork = true)
        val page = requireNotNull(artistDownloadPage(plan, audit, ArtistBatchState(),
            mode = ArtistBatchMode.INTELLIGENT, grants = grants))
        val consent = requireNotNull(ArtistBatchDownloadConsent.explicit(
            page, ArtistBatchMode.INTELLIGENT, grants, confirmed = true, now = 10L))
        val artworkStore = RoomArtistArtworkStore(artist, context) { 20L }
        val client = g01ArtworkClient(g01PngBytes())
        val http = ArtworkHttp(client)
        val coordinator = ArtistArtworkCoordinator(
            wikidata = WikidataArtworkLookup(http),
            commons = CommonsImageInfo(http),
            openverse = OpenverseArtworkProvider(http),
            http = http,
            downloader = ArtworkDownloader(context, client),
            store = artworkStore,
        )
        val profile = ArtistExternalProfile(
            mbid = mbid,
            name = "Artist",
            biography = "Biografía verificada de prueba para G01.",
            biographySourceUrl = "https://es.wikipedia.org/wiki/Artist",
            wikidataQid = "Q48284",
            biographyOutcome = ArtistMetadataOutcome.SUCCESS,
            portraitOutcome = ArtistMetadataOutcome.NO_P18,
        )
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                error("research is not authorized in G01")
            override suspend fun confirmedProfile(mbid: String) = profile
            override suspend fun refreshProfile(mbid: String) = profile
        }
        val batch = ArtistForegroundBatch { 10L }
        val admission = runArtistBatchDownload(
            coordinator = batch,
            full = plan,
            audit = audit,
            previous = ArtistBatchState(),
            page = page,
            retry = false,
            consent = consent,
            clock = { 10L },
            foreground = { true },
            currentStamp = { stamp },
            currentDestination = { true },
            store = store,
            gateway = gateway,
            artwork = coordinator.batchResolver(),
            artworkStore = artworkStore,
            verifySelection = { verifyCachedArtwork(context, it) },
            leaseFactory = factory(),
            profilePermitted = { true },
            artworkPermitted = { true },
            releaseGate = { ArtistBatchDownloadRelease.certified },
        )
        assertEquals(ArtistBatchAdmission.STARTED, admission)
        val row = batch.state.value.rows.single()
        assertEquals(ArtistBatchRowStatus.COMPLETE, row.status)
        val coverage = requireNotNull(row.coverage)
        assertTrue(coverage.identity && coverage.biography && coverage.thumb && coverage.hero)

        close()
        open()
        val reopenedProfile = requireNotNull(store.load("lib", "Artist", listOf("a", "b")))
        assertEquals(mbid, reopenedProfile.profile.mbid)
        assertEquals(profile.biography, reopenedProfile.profile.biography)
        assertEquals("Q48284", reopenedProfile.profile.wikidataQid)
        assertTrue(reopenedProfile.profilePersisted)
        val anchor = requireNotNull(artistIdentityAnchor("lib", "Artist",
            listOf("a", "b"), reopenedProfile.profile, reopenedProfile.associationGroupKey))
        val reopenedArtwork = RoomArtistArtworkStore(artist, context) { 30L }
        val slots = reopenedArtwork.load(anchor).associateBy { it.slot }
        val thumb = requireNotNull(slots[ArtworkSlot.ARTIST_THUMB])
        val hero = requireNotNull(slots[ArtworkSlot.ARTIST_HERO])
        for (selection in listOf(thumb, hero)) {
            assertEquals(ArtworkLoadStatus.READY, selection.status)
            assertEquals(ArtworkLoadStatus.READY, verifyCachedArtwork(context, selection).status)
            assertFalse(selection.manuallyChosen)
            val file = File(requireNotNull(selection.localImagePath))
            assertTrue("downloaded artwork file must exist after reopen", file.isFile)
            artworkFiles += file
            val actualHash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            assertEquals("sha256:$actualHash", selection.assetId)
            assertTrue(file.length() > 0L)
        }
        assertEquals("Fixture Author", thumb.attribution)
        assertEquals("CC BY-SA 4.0", thumb.licenseId)
        assertNotNull(music.trackIdentityDao().getTrackIdentity("t1"))
        assertNotNull(music.trackLocationDao().getLocationsForTrack("t2"))
    }

}
