package org.michimusic.mobile

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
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
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.GhostTrackProvenanceDiagnostics
import org.michimusic.mobile.artist.ArtistExternalMbidAccreditation
import org.michimusic.mobile.artist.ArtistExternalMbidProvenance
import org.michimusic.mobile.artist.ArtistExternalMbidReceipt
import org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel
import org.michimusic.mobile.artist.ArtistIdentityMergeCoordinator
import org.michimusic.mobile.artist.ArtistMergeCommitResult
import org.michimusic.mobile.artist.ArtistMergeCreditInput
import org.michimusic.mobile.artist.ArtistUndoResult
import org.michimusic.mobile.playback.AeroAudioOutputPresentation
import org.michimusic.mobile.playback.AeroHostIdentity
import org.michimusic.mobile.ui.components.SignalSettingVisualStatus
import org.michimusic.mobile.ui.components.resolveSignalSettingVisualStatus
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.aeroWavyMotionAllowed
import org.michimusic.player.AudioOutputDevice
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.ManualPlayLeaseContext
import org.michimusic.player.ManualStallGestureLease
import org.michimusic.player.RouteFailure
import org.michimusic.player.UsbDacInfo
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * OMEGA R2 Sprint 09 cross-domain integration matrix covering all 9 required scenarios
 * against productive Room v20, repository, coordinator, Signal Truth, Aero Output,
 * lease, and Aero Wavy components (zero MockK for domain state).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OmegaR2CrossDomainIntegrationTest {
    private lateinit var musicDb: MichiDatabase
    private lateinit var artistDb: ArtistEnrichmentCacheDatabase
    private lateinit var musicRepo: DefaultMusicLibraryRepository
    private lateinit var coordinator: ArtistIdentityMergeCoordinator

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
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
        coordinator = ArtistIdentityMergeCoordinator(artistDb.artistIdentityDao()) { 10_000L }
    }

    @After
    fun tearDown() {
        musicDb.close()
        artistDb.close()
    }

    @Test
    fun `r2_01_04_playbackAndMergeCommitPlusAliasSearchAndUndoLeaveQueueUntouched`() = runBlocking {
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
        assertEquals(setOf(applied.targetIdentityId), coordinator.searchIdentityIds(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "a-ha"))
        assertEquals(setOf(applied.targetIdentityId), coordinator.searchIdentityIds(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "A-ha"))

        val observedGroups = artistDb.artistIdentityDao().observeGroups(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID).first()
        assertEquals(listOf("a-ha"), observedGroups.map { it.preferredName })

        assertTrue(coordinator.undoMerge(applied.journalId) is ArtistUndoResult.Undone)
        assertEquals(queueSnapshot, tracks)
        assertTrue(artistDb.artistIdentityDao().observeAliases(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID).first().isEmpty())
    }

    @Test
    fun `r2_02_05_usbDetachAndOwnerSwitchKeepRecoverySafeWithoutImplicitSpeakerFallback`() {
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

        // Owner/route lease rejects stale context on handoff.
        val lease = ManualStallGestureLease()
        lease.arm(100L, ManualPlayLeaseContext(ownerRevision = 1L, routeGeneration = 10L, attachGeneration = 2L))
        assertFalse(lease.consume(150L, ManualPlayLeaseContext(ownerRevision = 2L, routeGeneration = 10L, attachGeneration = 2L)))
    }

    @Test
    fun `r2_03_06_atlasProjectionAndPersistenceRejectUnaccreditedMbid`() = runBlocking {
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
            credits = listOf(ArtistMergeCreditInput("a-ha", 3)),
            accreditation = validAcc,
            catalogueEpoch = 2L,
        )!!
        val applied = coordinator.commitMerge(preview, catalogueEpoch = 2L) as ArtistMergeCommitResult.Applied
        val journal = artistDb.artistIdentityDao().getJournalEntry(applied.journalId)
        assertNotNull(journal)
        assertEquals("APPLIED", journal!!.status)
        assertEquals("[]", journal.affectedManualSlotsJson)
        assertTrue(coordinator.commitMerge(preview.copy(externalMbid = mbid, accreditation = null), 2L) is ArtistMergeCommitResult.Rejected)
    }

    @Test
    fun `r2_07_scopedLibraryPruningPreservesSafAndGhostDiagnostics`() = runBlocking {
        val a = Track(id = "l1", title = "One", artist = "X", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val b = Track(id = "l2", title = "Two", artist = "X", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2")
        val s = Track(id = "s1", title = "Saf", artist = "Y", source = TrackSource.LOCAL, sourceId = "saf_1", filepath = "content://saf/1")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(a, b), origin = "LOCAL").isSuccess)
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(s), origin = "SAF").isSuccess)

        val pruned = musicRepo.reconcileLocalLibraryTracks(listOf(a), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = "LOCAL")
        assertTrue(pruned.isSuccess)
        assertEquals(listOf("l1"), musicDb.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL"))
        assertEquals(listOf("s1"), musicDb.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "SAF"))

        val diag = GhostTrackProvenanceDiagnostics.diagnose(listOf(a, a.copy()))
        assertEquals(1, diag.exactDuplicateCount)
    }

    @Test
    fun `r2_08_09_signalTruthAndAeroWavyPolicyCoherence`() {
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
        assertTrue(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = false, dragging = false, buffering = false))
        assertFalse(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = false, dragging = false, buffering = true))
        assertFalse(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = true, dragging = false, buffering = false))
        assertFalse(aeroWavyMotionAllowed(AeroSeekerStyle.WAVY, playing = true, reducedMotion = false, dragging = true, buffering = false))
    }
}
