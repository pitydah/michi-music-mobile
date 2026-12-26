package org.michimusic.mobile

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.mobile.artist.ArtistExternalCandidateInput
import org.michimusic.mobile.artist.ArtistExternalMbidAccreditation
import org.michimusic.mobile.artist.ArtistExternalMbidProvenance
import org.michimusic.mobile.artist.ArtistExternalMbidReceipt
import org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel
import org.michimusic.mobile.artist.ArtistIdentityMergeCoordinator
import org.michimusic.mobile.artist.ArtistIdentityResolutionClass
import org.michimusic.mobile.artist.ArtistIdentityResolutionEngine
import org.michimusic.mobile.artist.ArtistLocalEvidenceInput
import org.michimusic.mobile.artist.ArtistMergeCommitResult
import org.michimusic.mobile.artist.ArtistMergeCreditInput
import org.michimusic.mobile.artist.ArtistUndoResult
import org.michimusic.mobile.playback.AeroAudioOutputPresentation
import org.michimusic.mobile.playback.AeroHostIdentity
import org.michimusic.mobile.playback.AeroRouteEvidenceLevel
import org.michimusic.mobile.ui.screens.eligibleHomeCollectionAgainstCatalog
import org.michimusic.mobile.ui.screens.eligibleHomePlaybackSnapshot
import org.michimusic.mobile.ui.screens.homeTrackIdentityKey
import org.michimusic.player.AudioOutputDevice
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.OutputDescriptor
import org.michimusic.player.RouteFailure
import org.michimusic.player.UsbDacInfo
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * OMEGA R1 Cross-Domain Convergence Suite (OX-01, OX-02, OX-03, OX-07, OX-08, OX-11, R4-REAL).
 *
 * Exercises a realistic 70-track / 62-album / 44-literal-context local library WITHOUT
 * preinjected MBIDs or manually seeded owner rows, proving end-to-end integrity across:
 *   F01 scanner->Room registration -> F02 non-MBID resolution -> F03 reversible merge/undo
 *   -> Home canonical live projection -> AOR post-detach/remote/offline states.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OmegaCrossDomainConvergenceTest {

    private lateinit var musicDb: MichiDatabase
    private lateinit var artistDb: ArtistEnrichmentCacheDatabase
    private lateinit var musicRepo: DefaultMusicLibraryRepository
    private lateinit var mergeCoordinator: ArtistIdentityMergeCoordinator

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        musicDb = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .addCallback(MichiDatabase.METADATA_REVISION_CALLBACK)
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
        mergeCoordinator = ArtistIdentityMergeCoordinator(
            dao = artistDb.artistIdentityDao(),
            enrichmentDao = artistDb.artistEnrichmentDao(),
        ) { 5_000L }
    }

    @After
    fun tearDown() {
        musicDb.close()
        artistDb.close()
    }

    private fun buildR4RealCatalog(): List<Track> {
        val tracks = mutableListOf<Track>()
        // a-ha (3 tracks across 2 albums) + A-ha (1 track matching album title), ZERO embedded MBIDs
        tracks += Track(id = "local_1", title = "Take On Me", artist = "a-ha", album = "Hunting High and Low", genre = "Synth-Pop", duration = 225_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/1", trackNumber = 1)
        tracks += Track(id = "local_2", title = "The Sun Always Shines", artist = "a-ha", album = "Hunting High and Low", genre = "Synth-Pop", duration = 306_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/2", trackNumber = 2)
        tracks += Track(id = "local_3", title = "Scoundrel Days", artist = "a-ha", album = "Scoundrel Days", genre = "New Wave", duration = 236_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/3", trackNumber = 1)
        tracks += Track(id = "local_4", title = "I've Been Losing You", artist = "A-ha", album = "Scoundrel Days", genre = "New Wave", duration = 264_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/4", trackNumber = 2)

        // Fill remaining 66 tracks / 60 distinct albums / 42 more distinct literal artist contexts -> 70 tracks, 62 albums, 44 contexts
        val genres = listOf("Rock", "Pop", "New Wave", "Synth-Pop", "Post-Punk")
        for (i in 1..42) {
            val id = 4 + i
            val album = "Album $i"
            val artist = if (i == 42) "Artist 41 feat. Guest" else "Artist $i"
            tracks += Track(
                id = "local_$id",
                title = "Track $id",
                artist = artist,
                album = album,
                genre = genres[i % genres.size],
                duration = 200_000L + i * 1_000L,
                source = TrackSource.LOCAL,
                sourceId = "local",
                filepath = "content://media/external/audio/media/$id",
                trackNumber = 1,
            )
        }
        for (i in 1..24) {
            val id = 46 + i
            val album = if (i <= 18) "Extra Album $i" else "Extra Album ${i - 18}"
            tracks += Track(
                id = "local_$id",
                title = "Extra Track $id",
                artist = "Artist ${(i % 40) + 1}",
                album = album,
                genre = genres[i % genres.size],
                duration = 210_000L,
                source = TrackSource.LOCAL,
                sourceId = "local",
                filepath = "content://media/external/audio/media/$id",
                trackNumber = 1,
            )
        }
        return tracks
    }

    @Test
    fun `ox01_r4Real_70Tracks_62Albums_44Contexts_scannerToMergeToUndoToHomeProjection`() = runBlocking {
        val catalog = buildR4RealCatalog()
        assertEquals(70, catalog.size)
        assertEquals(62, catalog.map { it.album }.toSet().size)
        assertEquals(44, catalog.map { it.artist }.toSet().size)

        // 1. Fresh v15 DB automatically owns DEFAULT_DEVICE_LIBRARY_ID and registers all 70 tracks.
        val registered = musicRepo.reconcileLocalLibraryTracks(catalog)
        assertTrue(registered.isSuccess)
        assertEquals(70, registered.getOrThrow())

        // 2. Verify a-ha / A-ha lease rows are unlocked with ZERO manual seedMusic()!
        val ahaRows = musicDb.libraryMembershipDao().artistLeaseIdentityRows(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            credit = "a-ha",
            albumTitles = listOf("Hunting High and Low", "Scoundrel Days"),
        )
        assertEquals(4, ahaRows.size)

        // 3. Non-MBID resolution classifies a-ha as ALTA_CONFIANZA (profile resolved, no fake track proof)
        //    and feat. collaboration as AMBIGUA_CONFLICTO.
        val ahaDecision = ArtistIdentityResolutionEngine.classify(
            local = ArtistLocalEvidenceInput(
                libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                literalCredit = "a-ha",
                albumTitles = setOf("Hunting High and Low", "Scoundrel Days"),
                trackTitles = setOf("Take On Me", "The Sun Always Shines", "Scoundrel Days"),
                trackDurationsMs = listOf(225_000L, 306_000L, 236_000L),
                embeddedArtistMbids = emptySet(),
                embeddedRecordingMbids = emptySet(),
                embeddedReleaseMbids = emptySet(),
                hasVerifiedLocalOwner = true,
            ),
            candidates = listOf(
                ArtistExternalCandidateInput(
                    mbid = "7364dea6-ca9a-48e3-be01-b44ad0d19852",
                    name = "a-ha",
                    releaseGroupTitles = setOf("Hunting High & Low", "Scoundrel Days"),
                    recordingTitles = setOf("Take On Me"),
                ),
            ),
        )
        assertEquals(ArtistIdentityResolutionClass.ALTA_CONFIANZA, ahaDecision.resolutionClass)
        assertEquals(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED, ahaDecision.evidenceLevel)

        val collabDecision = ArtistIdentityResolutionEngine.classify(
            local = ArtistLocalEvidenceInput(
                libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                literalCredit = "Artist 41 feat. Guest",
                albumTitles = setOf("Album 42"),
                trackTitles = setOf("Track 46"),
                trackDurationsMs = listOf(242_000L),
                embeddedArtistMbids = emptySet(),
                embeddedRecordingMbids = emptySet(),
                embeddedReleaseMbids = emptySet(),
                hasVerifiedLocalOwner = true,
            ),
            candidates = emptyList(),
        )
        assertEquals(ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO, collabDecision.resolutionClass)

        // 4. Merge a-ha (3) + A-ha (1) -> 1 unified identity preserving all 4 occurrences.
        val ahaMbid = requireNotNull(ahaDecision.proposedMbid)
        val ahaAccreditation = ArtistExternalMbidAccreditation(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            mbid = ahaMbid,
            provenance = ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE,
            receipt = ArtistExternalMbidReceipt(
                receiptId = "rcpt_ox01_aha",
                libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                mbid = ahaMbid,
                provenance = ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE,
                issuedAtMs = 1_000L,
            ),
            evidenceLevel = ahaDecision.evidenceLevel,
        )
        val preview = mergeCoordinator.buildPreview(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            preferredName = "a-ha",
            credits = listOf(ArtistMergeCreditInput("a-ha", 3), ArtistMergeCreditInput("A-ha", 1)),
            accreditation = ahaAccreditation,
            catalogueEpoch = 1L,
        )!!
        val applied = mergeCoordinator.commitMerge(preview, catalogueEpoch = 1L) as ArtistMergeCommitResult.Applied
        assertEquals(4, applied.preservedOccurrences)
        assertEquals(setOf(applied.targetIdentityId), mergeCoordinator.searchIdentityIds(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "A-ha"))

        // 5. Home canonical live projection keeps all 70 tracks intact and replaces stale metadata.
        val homeQueue = eligibleHomePlaybackSnapshot(catalog)
        assertEquals(70, homeQueue.size)
        val staleAha = catalog[0].copy(title = "OLD STALE TITLE")
        val projected = eligibleHomeCollectionAgainstCatalog(listOf(staleAha), homeQueue)
        assertEquals("Take On Me", projected.single().title)

        // 6. Reversible Undo restores exact prior state cleanly.
        val undone = mergeCoordinator.undoMerge(applied.journalId)
        assertTrue(undone is ArtistUndoResult.Undone)
        assertTrue(artistDb.artistIdentityDao().getAliases(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID).isEmpty())
    }

    @Test
    fun `ox02_ghostFixtureAndStaleUriExcludedWhileCueSegmentsAndAhaPreserved`() {
        val aha = Track(id = "local_1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/1")
        val cue1 = Track(id = "cue-v1-abcd-1", title = "Suite I", artist = "Yes", source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/album.flac")
        val cue2 = Track(id = "cue-v1-abcd-2", title = "Suite II", artist = "Yes", source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/album.flac")
        val ghostBlankPath = Track(id = "local_ghost", title = "Ghost", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "local", filepath = "")
        val staleUri = aha.copy(filepath = "content://media/1-deleted")

        val live = eligibleHomePlaybackSnapshot(listOf(aha, cue1, cue2, ghostBlankPath))
        assertEquals(listOf(aha, cue1, cue2), live)
        assertTrue(homeTrackIdentityKey(cue1) != homeTrackIdentityKey(cue2))
        assertEquals(listOf(aha), eligibleHomeCollectionAgainstCatalog(listOf(aha, staleUri, ghostBlankPath), live))
    }

    @Test
    fun `ox03_ox07_ox08_detachRecoveryRemoteSwitchAndOfflineMergeStayConsistent`() = runBlocking {
        // Local detach recovery state exposes single-tap CTA and hides mixer.
        val localHost = AeroHostIdentity("local_phone", "Este teléfono", isLocal = true, ownerEpoch = 1L)
        val speaker = AudioOutputDevice(1, "Altavoz", AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, isSpeaker = true)
        val detachedState = AeroAudioOutputPresentation.build(
            host = localHost,
            rawDevices = listOf(speaker),
            selectedDeviceId = null,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Failed(101, RouteFailure.DISCONNECTED),
            dacInfo = UsbDacInfo(),
            mixerState = null,
            isPlaying = false,
            isRecoveryRequired = true,
            attachGeneration = 2L,
        )
        assertEquals(AeroRouteEvidenceLevel.DISCONNECTED_RECOVERY, detachedState.evidenceLevel)
        assertNotNull(detachedState.recovery)
        assertNull(detachedState.mixer)

        // Switching owner to remote hides local USB/speaker options and cancels recovery card.
        val remoteHost = AeroHostIdentity("desktop_1", "Desktop", isLocal = false, ownerEpoch = 2L)
        val remoteState = AeroAudioOutputPresentation.build(
            host = remoteHost,
            rawDevices = listOf(speaker, AudioOutputDevice(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE, isUsbDac = true)),
            selectedDeviceId = 101,
            stagedRecoveryDeviceId = null,
            routeStatus = AudioRouteStatus.Confirmed(OutputDescriptor(101, "HA01", AudioDeviceInfo.TYPE_USB_DEVICE), observedAtMs = 1L),
            dacInfo = UsbDacInfo(isConnected = true, deviceId = 101, deviceName = "HA01"),
            mixerState = null,
            isPlaying = true,
            isRecoveryRequired = true,
            attachGeneration = 3L,
        )
        assertNull(remoteState.recovery)
        assertTrue(remoteState.otherEligibleOptions.isEmpty())
        assertFalse(remoteState.showActiveSignatureRail)

        // Offline local-only merge works without any network or pseudo-MBID.
        val offlinePreview = mergeCoordinator.buildPreview(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            preferredName = "Local Artist",
            credits = listOf(ArtistMergeCreditInput("Local Artist", 2), ArtistMergeCreditInput("local artist", 1)),
            accreditation = null,
            catalogueEpoch = 9L,
        )!!
        assertTrue(offlinePreview.isLocalOnly)
        val offlineApplied = mergeCoordinator.commitMerge(offlinePreview, catalogueEpoch = 9L)
        assertTrue(offlineApplied is ArtistMergeCommitResult.Applied)
    }
}
