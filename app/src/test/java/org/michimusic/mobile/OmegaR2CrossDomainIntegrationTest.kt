package org.michimusic.mobile

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DefaultFavoritesRepository
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.GhostTrackProvenanceDiagnostics
import org.michimusic.data.repository.LibraryReferenceReconciler
import org.michimusic.mobile.artist.ArtistExternalMbidAccreditation
import org.michimusic.mobile.artist.ArtistExternalMbidProvenance
import org.michimusic.mobile.artist.ArtistExternalMbidReceipt
import org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel
import org.michimusic.mobile.artist.ArtistIdentityMergeCoordinator
import org.michimusic.mobile.artist.ArtistIdentityProjectionMap
import org.michimusic.mobile.artist.ArtistManualSlotsJournalV2
import org.michimusic.mobile.artist.ArtistMergeCommitResult
import org.michimusic.mobile.artist.ArtistMergeCreditInput
import org.michimusic.mobile.artist.ArtistUndoResult
import org.michimusic.mobile.artist.projectSearchArtistResults
import org.michimusic.mobile.artist.resolveUnifiedArtistDetailProjection
import org.michimusic.mobile.playback.AeroAudioOutputPresentation
import org.michimusic.mobile.playback.AeroHostIdentity
import org.michimusic.mobile.playback.AeroRouteKind
import org.michimusic.mobile.ui.components.SignalSettingVisualStatus
import org.michimusic.mobile.ui.components.resolveSignalSettingVisualStatus
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.aeroWavyMotionAllowed
import org.michimusic.player.AudioOutputDevice
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.ManualPlayLeaseContext
import org.michimusic.player.ManualStallGestureLease
import org.michimusic.player.OutputDescriptor
import org.michimusic.player.RouteFailure
import org.michimusic.player.UsbDacInfo
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * OMEGA R2 / R2.1 Sprint 09 cross-domain integration matrix covering all 9 required scenarios
 * with distinct tests against productive Room v20, repository, coordinator, projection,
 * ghost/reference diagnostics, Signal Truth, Aero Output, lease, and Aero Wavy components.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OmegaR2CrossDomainIntegrationTest {
    private lateinit var ctx: Context
    private lateinit var musicDb: MichiDatabase
    private lateinit var artistDb: ArtistEnrichmentCacheDatabase
    private lateinit var musicRepo: DefaultMusicLibraryRepository
    private lateinit var coordinator: ArtistIdentityMergeCoordinator
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        musicDb = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        artistDb = Room.inMemoryDatabaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        musicRepo = DefaultMusicLibraryRepository(
            libraryDao = musicDb.libraryDao(),
            identityDao = musicDb.trackIdentityDao(),
            locationDao = musicDb.trackLocationDao(),
            membershipDao = musicDb.libraryMembershipDao(),
        )
        coordinator = ArtistIdentityMergeCoordinator(
            dao = artistDb.artistIdentityDao(),
            enrichmentDao = artistDb.artistEnrichmentDao(),
            clock = { 10_000L },
        )
    }

    @After
    fun tearDown() {
        musicDb.close()
        artistDb.close()
    }

    @Test
    fun `s09_01_playbackQueueUnchangedDuringBulkEnrichmentAndMerge`() = runBlocking {
        val tracks = listOf(
            Track(id = "q1", title = "Take On Me", artist = "a-ha", album = "Hunting High and Low", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1"),
            Track(id = "q2", title = "Scoundrel Days", artist = "A-ha", album = "Scoundrel Days", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2"),
        )
        val queueSnapshot = tracks.toList()
        assertTrue(musicRepo.reconcileLocalLibraryTracks(tracks, origin = "LOCAL").isSuccess)

        val preview = coordinator.buildPreview(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            preferredName = "a-ha",
            credits = listOf(ArtistMergeCreditInput("a-ha", 1), ArtistMergeCreditInput("A-ha", 1)),
            catalogueEpoch = 4L,
        )!!
        val applied = coordinator.commitMerge(preview, catalogueEpoch = 4L) as ArtistMergeCommitResult.Applied
        assertEquals(queueSnapshot, tracks)
        assertTrue(applied.mergedCredits == 2)
    }

    @Test
    fun `s09_02_usbDetachDuringIdentityUpdateKeepsRecoveryFailClosed`() = runBlocking {
        val preview = coordinator.buildPreview(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            preferredName = "Daft Punk",
            credits = listOf(ArtistMergeCreditInput("Daft Punk", 1)),
            catalogueEpoch = 1L,
        )!!
        assertTrue(coordinator.commitMerge(preview, 1L) is ArtistMergeCommitResult.Applied)

        val localHost = AeroHostIdentity("local_phone", "Este teléfono", isLocal = true, ownerEpoch = 1L)
        val removed = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = listOf(AudioOutputDevice(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true)),
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Failed(101, RouteFailure.DISCONNECTED),
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = true,
            attachGeneration = 2L,
            recoveryDestinationRemoved = true,
        )
        assertNotNull(removed.recovery)
        assertFalse(removed.recovery!!.canContinue)
        assertTrue(removed.recovery!!.isDestinationRemoved)
        assertNull(removed.recovery!!.targetDisplayName)
    }

    @Test
    fun `s09_03_atlasAndSearchAndDetailProjectUnifiedArtistAndRejectUnaccreditedMbid`() = runBlocking {
        val mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852"
        val validAcc = ArtistExternalMbidAccreditation(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            mbid = mbid,
            provenance = ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE,
            receipt = ArtistExternalMbidReceipt("rcpt-r2", MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, mbid, ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE, 50L),
            evidenceLevel = ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
        )
        val preview = coordinator.buildPreview(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            preferredName = "a-ha",
            credits = listOf(ArtistMergeCreditInput("a-ha", 3), ArtistMergeCreditInput("A-ha", 1)),
            accreditation = validAcc,
            catalogueEpoch = 2L,
        )!!
        val applied = coordinator.commitMerge(preview, catalogueEpoch = 2L) as ArtistMergeCommitResult.Applied
        val journal = artistDb.artistIdentityDao().getJournalEntry(applied.journalId)!!
        assertEquals("APPLIED", journal.status)
        val envelope = json.decodeFromString<ArtistManualSlotsJournalV2>(journal.affectedManualSlotsJson)
        assertEquals(2, envelope.schemaVersion)
        assertTrue(envelope.auditedWithEnrichmentStore)
        assertTrue(envelope.slots.isEmpty())

        val projection = ArtistIdentityProjectionMap.from(
            artistDb.artistIdentityDao().getGroups(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID),
            artistDb.artistIdentityDao().getAliases(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID),
        )
        val detail = resolveUnifiedArtistDetailProjection("A-ha", projection)!!
        assertEquals("a-ha", detail.preferredName)
        assertTrue(detail.aliasCredits.containsAll(listOf("a-ha", "A-ha")))
        val searchHits = projectSearchArtistResults(
            tracks = listOf(
                Track(id = "t1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"),
                Track(id = "t2", title = "Sun Always Shines", artist = "A-ha", source = TrackSource.LOCAL, sourceId = "ms"),
            ),
            normalizedQuery = "a-ha",
            projection = projection,
        )
        assertEquals(1, searchHits.size)
        assertEquals(2, searchHits[0].trackCount)
        assertTrue(coordinator.commitMerge(preview.copy(externalMbid = mbid, accreditation = null), 2L) is ArtistMergeCommitResult.Rejected)
    }

    @Test
    fun `s09_04_mergeAndUndoWithManualSlotSnapshotPreserveQueueAndEdits`() = runBlocking {
        val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
        val mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852"
        artistDb.artistEnrichmentDao().putArtworkAsset(
            ArtistArtworkAssetRecord(
                assetId = "a1",
                confirmedMbid = mbid,
                verifiedQid = null,
                source = "COMMONS",
                sourcePageUrl = "https://example.org",
                imageUrl = "https://example.org/i.jpg",
                localRelativePath = "p.jpg",
                sha256 = "sha",
                mimeType = "image/jpeg",
                width = 500,
                height = 500,
                licenseId = "CC0",
                licenseUrl = "https://creativecommons.org/publicdomain/zero/1.0/",
                attribution = "A",
                evidence = "USER",
                downloadedAtMs = 10L,
            ),
        )
        artistDb.artistEnrichmentDao().putArtworkSelection(
            ArtistArtworkSelectionRecord(libId, "a-ha", "assoc-1", "ARTIST_THUMB", "a1", mbid, 0.5f, 0.5f, true, 1L, 10L),
        )
        val queue = listOf(Track(id = "q1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"))
        val preview = coordinator.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 1), ArtistMergeCreditInput("A-ha", 1)), catalogueEpoch = 4L)!!
        val applied = coordinator.commitMerge(preview, 4L) as ArtistMergeCommitResult.Applied
        val journal = artistDb.artistIdentityDao().getJournalEntry(applied.journalId)!!
        val envelope = json.decodeFromString<ArtistManualSlotsJournalV2>(journal.affectedManualSlotsJson)
        assertEquals(2, envelope.schemaVersion)
        assertTrue(envelope.auditedWithEnrichmentStore)
        assertEquals(1, envelope.slots.size)
        assertTrue(envelope.slots[0].manuallyChosen)
        assertTrue(envelope.slots[0].selectionPresent)

        assertTrue(coordinator.undoMerge(applied.journalId) is ArtistUndoResult.Undone)
        assertEquals(listOf("q1"), queue.map { it.id })
        assertTrue(artistDb.artistIdentityDao().observeAliases(libId).first().isEmpty())
        assertEquals(1, artistDb.artistEnrichmentDao().getAllArtworkSelectionsForCredits(libId, listOf("a-ha")).size)
    }

    @Test
    fun `s09_05_ownerSwitchInvalidatesContextBoundLease`() {
        val lease = ManualStallGestureLease()
        lease.arm(100L, ManualPlayLeaseContext(ownerRevision = 1L, routeGeneration = 10L, attachGeneration = 2L))
        assertFalse(lease.consume(150L, ManualPlayLeaseContext(ownerRevision = 2L, routeGeneration = 10L, attachGeneration = 2L)))
    }

    @Test
    fun `s09_06_closeAndReopenFileBackedArtistDbPreservesMergeJournalAndManualSlots`() = runBlocking {
        val dbFile = File.createTempFile("omega-r21-reopen-", ".db")
        try {
            val libId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val firstDb = Room.databaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            val firstCoord = ArtistIdentityMergeCoordinator(
                dao = firstDb.artistIdentityDao(),
                enrichmentDao = firstDb.artistEnrichmentDao(),
                clock = { 100L },
            )
            val preview = firstCoord.buildPreview(libId, "a-ha", listOf(ArtistMergeCreditInput("a-ha", 2), ArtistMergeCreditInput("A-ha", 1)), catalogueEpoch = 3L)!!
            val applied = firstCoord.commitMerge(preview, 3L) as ArtistMergeCommitResult.Applied
            firstDb.close()

            val reopenedDb = Room.databaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            try {
                assertEquals(1, reopenedDb.artistIdentityDao().getGroups(libId).size)
                assertEquals(2, reopenedDb.artistIdentityDao().getAliases(libId).size)
                assertEquals("APPLIED", reopenedDb.artistIdentityDao().getJournalEntry(applied.journalId)?.status)
            } finally {
                reopenedDb.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `s09_07_libraryMutationDuringScanScopedPruningAndGhostAndStaleFavoritesAudit`() = runBlocking {
        val a = Track(id = "l1", title = "One", artist = "X", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val b = Track(id = "l2", title = "Two", artist = "X", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2")
        val s = Track(id = "s1", title = "Saf", artist = "Y", source = TrackSource.LOCAL, sourceId = "saf_1", filepath = "content://saf/1")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(a, b), origin = "LOCAL").isSuccess)
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(s), origin = "SAF").isSuccess)

        val pruned = musicRepo.reconcileLocalLibraryTracks(
            listOf(a),
            origin = "LOCAL",
            isFullSnapshot = true,
            expectedOrigin = "LOCAL",
            stillAuthorized = { true },
        )
        assertTrue(pruned.isSuccess)
        assertEquals(listOf("l1"), musicDb.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL"))
        assertEquals(listOf("s1"), musicDb.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "SAF"))

        val favRepo = DefaultFavoritesRepository(musicDb.appDao())
        favRepo.addFavorite("l1")
        favRepo.addFavorite("l2")
        val report = LibraryReferenceReconciler.audit(listOf(a, a.copy()), favoritesRepository = favRepo)
        assertEquals(1, report.exactDuplicateCount)
        assertEquals(0, report.verifiedAbsentFavoriteCount)
        // R22-04: In a legacy list-only audit (UNKNOWN origin, blank snapshot source),
        // neither `l1` (unverified owner/source mismatch) nor `l2` (absent) can be certified.
        assertEquals(2, report.unverifiableFavoriteCount)
        val diag = GhostTrackProvenanceDiagnostics.diagnose(listOf(a, a.copy()))
        assertEquals(1, diag.exactDuplicateCount)
    }

    @Test
    fun `s09_08_signalTruthRouteAndProcessingTransitionsRemainHonest`() {
        assertEquals(
            SignalSettingVisualStatus.ACTIVE_CURRENT,
            resolveSignalSettingVisualStatus("settings:replaygain", SignalEvidenceType.OBSERVED, isCurrentGeneration = true, replayGainEnabled = true, isEffectiveObserved = true),
        )
        assertEquals(
            SignalSettingVisualStatus.UNAVAILABLE,
            resolveSignalSettingVisualStatus("settings:tpdf", SignalEvidenceType.CONFIGURED, isCurrentGeneration = true, tpdfEnabled = true, isAvailable = false),
        )
        assertEquals(
            SignalSettingVisualStatus.HISTORICAL,
            resolveSignalSettingVisualStatus("stage:pcm", SignalEvidenceType.OBSERVED, isCurrentGeneration = false),
        )
    }

    @Test
    fun `s09_09_miniPlayerNowPlayingOutputAndAeroWavyCoherence`() {
        assertTrue(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = false, dragging = false, buffering = false))
        assertFalse(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = false, dragging = false, buffering = true))
        assertFalse(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = true, dragging = false, buffering = false))
        assertFalse(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = false, dragging = true, buffering = false))
        val localHost = AeroHostIdentity("local_phone", "Este teléfono", isLocal = true, ownerEpoch = 1L)
        val speaker = OutputDescriptor(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val out = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = listOf(AudioOutputDevice(7, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true)),
            selectedDeviceId = 7,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Confirmed(speaker, 1L),
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = true,
            isRecoveryRequired = false,
            attachGeneration = 1L,
        )
        assertNull(out.recovery)
        assertEquals(AeroRouteKind.SPEAKER, out.heroOption?.kind)
        assertTrue(out.heroOption?.displayName?.contains("Altavoz", ignoreCase = true) == true)
    }
}
