package org.michimusic.mobile.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistBatchSlotArtworkRunner
import org.michimusic.mobile.artist.ArtistCandidateDiscographyEvidence
import org.michimusic.mobile.artist.ArtistCandidateRecordingEvidence
import org.michimusic.mobile.artist.ArtistCandidateReleaseEvidence
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistMetadataOutcome
import org.michimusic.mobile.artist.RoomArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.ui.theme.MichiTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicInteger

/**
 * Isolated component persistence test (runs directly in single-process CI without phase skips).
 * Verifies Room v22 + ArtistBatchCenterHost state/artwork persistence across offline reopen.
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR515ComponentPersistenceAndroidTest {

    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "r515_component_persistence.db"
    private val libraryId = "lib-r515-comp"
    private val scopeKey = "one:$libraryId"
    private val mbidA = "00000515-0000-4000-8000-000000000c01"
    private val bioText = "Norwegian synth-pop band formed in Oslo."
    private val bioUrl = "https://en.wikipedia.org/wiki/A-ha"

    private fun artDir(): File = File(context.filesDir, "artist-artwork").apply { mkdirs() }
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun bioDigest(text: String, url: String): String {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace("\r\n", "\n").replace('\r', '\n')
        return sha256("$norm|$url".toByteArray(Charsets.UTF_8))
    }

    private fun makePngBytes(width: Int, height: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun track(id: String, title: String, artist: String, album: String) = Track(
        id = id, title = title, artist = artist, album = album,
        duration = 210_000L, trackNumber = 1, filepath = "/lab/comp/$id.flac", source = TrackSource.LOCAL,
    )

    private fun scopedFixture(): ArtistScopedCollection = ArtistScopedCollection(
        ready = true,
        albums = listOf(
            LocalAlbum(
                Album("D1", "Hunting High and Low", "a-ha", 1985, 2),
                listOf(
                    track("A1", "Take On Me", "a-ha", "Hunting High and Low"),
                    track("A2", "The Sun Always Shines on T.V.", "a-ha", "Hunting High and Low"),
                ),
            ),
            LocalAlbum(Album("D2", "Scoundrel Days", "a-ha", 1986, 1), listOf(track("A3", "Cry Wolf", "a-ha", "Scoundrel Days"))),
            LocalAlbum(Album("D3", "Stay on These Roads", "A-ha", 1988, 1), listOf(track("A4", "Stay on These Roads", "A-ha", "Stay on These Roads"))),
        ),
        identityLibraryId = libraryId,
        scope = LibraryScope.One(libraryId),
    )

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(ArtistEnrichmentCacheDatabase.MIGRATION_20_21, ArtistEnrichmentCacheDatabase.MIGRATION_21_22)
            .build()

    @After
    fun teardown() {
        ArtistEnrichmentBatchCoordinator.setTestingOverride(null)
        context.deleteDatabase(dbName)
    }

    @Test
    fun componentPersistAndRestoreOffline() {
        context.deleteDatabase(dbName)
        val db = openDb()
        val store = RoomArtistEnrichmentSelectionStore(db)
        val artworkStore = RoomArtistArtworkStore(db, context)
        val portraitBytes = makePngBytes(128, 128, Color.rgb(35, 210, 231))
        val heroBytes = makePngBytes(256, 144, Color.rgb(255, 81, 103))
        val portraitHash = sha256(portraitBytes)
        val heroHash = sha256(heroBytes)
        assertNotEquals(portraitHash, heroHash)

        val searchCalls = AtomicInteger(0)
        val profileCalls = AtomicInteger(0)
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searchCalls.incrementAndGet()
                return listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                artistMbid = mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence("11111111-1111-4111-8111-111111111111", "Hunting High and Low"),
                    ArtistCandidateReleaseEvidence("22222222-2222-4222-8222-222222222222", "Scoundrel Days"),
                    ArtistCandidateReleaseEvidence("33333333-3333-4333-8333-333333333333", "Stay on These Roads"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444441", "Take On Me"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444442", "The Sun Always Shines on T.V."),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444443", "Cry Wolf"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444444", "Stay on These Roads"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                profileCalls.incrementAndGet()
                return ArtistExternalProfile(mbid = mbid, name = "a-ha", biography = bioText, biographySourceUrl = bioUrl, biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q1001")
            }
        }
        val artRunner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val isThumb = slot == ArtworkSlot.ARTIST_THUMB
                val bytes = if (isThumb) portraitBytes else heroBytes
                val hash = if (isThumb) portraitHash else heroHash
                val w = if (isThumb) 128 else 256
                val h = if (isThumb) 128 else 144
                val f = File(artDir(), "r515comp_${anchor.confirmedMbid}_${slot.name}.png").apply { writeBytes(bytes) }
                val relPath = "artist-artwork/${f.name}"
                val cand = ArtistArtworkCandidate(
                    ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid,
                    anchor.verifiedQid, "https://commons.wikimedia.org/wiki/File:Aha_$slot.png",
                    "https://upload.wikimedia.org/Aha_$slot.png", w, h, "image/png", "CC BY-SA 4.0",
                    "https://creativecommons.org/licenses/by-sa/4.0/", "Lab", "Lab",
                    ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, relPath, hash,
                )
                saved[slot] = artworkStore.save(anchor, cand, slot, DownloadedArtwork(relPath, hash, w, h, "image/png"), ArtworkFocus(), false)
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gateway }, artworkSlotRunnerProvider = { artRunner },
            verifySelection = { it }, networkPermitted = { true }, storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)
        val scoped = scopedFixture()
        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1, onOpenRequestConsumed = {}, scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = ArtistContextEpoch("root", 1, 1, 1), contextCurrent = { true },
                    selectionStore = store, artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true }, onOpenArtist = { false },
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_primary_cta").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, searchCalls.get())
        assertEquals(0, profileCalls.get())
        compose.onNodeWithTag("artist_batch_primary_cta").assertIsEnabled().performClick()
        compose.waitUntil(10_000) { coordinator.state.value.status == ArtistEnrichmentSessionStatus.AWAITING_APPROVAL }
        compose.onNodeWithTag("artist_centre_tab_revisar").performClick()
        compose.waitForIdle()
        val proposal = coordinator.state.value.reliableProposals.single()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_proposals_card"))
        compose.onNodeWithTag("ae_proposal_avatar_${proposal.unitId}").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ae_compare_back").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("ae_proposal_toggle_${proposal.unitId}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_approve_proposals").assertIsEnabled().performClick()
        compose.waitUntil(10_000) {
            coordinator.state.value.status == ArtistEnrichmentSessionStatus.COMPLETED &&
                coordinator.state.value.progress.fieldsReady == 3
        }
        val finalSnap = coordinator.state.value
        val unit = finalSnap.confirmedUnits.single()
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.heroStatus)

        val savedProfile = runBlocking { store.load(libraryId, "a-ha", listOf("D1", "D2", "D3")) }
        assertNotNull(savedProfile)
        assertEquals(bioDigest(bioText, bioUrl), bioDigest(savedProfile!!.profile.biography.orEmpty(), savedProfile.profile.biographySourceUrl.orEmpty()))
        val pFile = File(artDir(), "r515comp_${mbidA}_ARTIST_THUMB.png")
        val hFile = File(artDir(), "r515comp_${mbidA}_ARTIST_HERO.png")
        assertEquals(portraitHash, sha256(pFile.readBytes()))
        assertEquals(heroHash, sha256(hFile.readBytes()))
        assertNotNull(BitmapFactory.decodeFile(pFile.absolutePath))
        assertNotNull(BitmapFactory.decodeFile(hFile.absolutePath))
        val offlineAttempts = AtomicInteger(0)
        val offline = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = {
                object : ArtistEnrichmentGateway {
                    override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> { offlineAttempts.incrementAndGet(); error("offline") }
                    override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile { offlineAttempts.incrementAndGet(); error("offline") }
                }
            },
            networkPermitted = { false },
        )
        val restored = runBlocking { offline.restoreSession(scopeKey) }
        assertEquals(finalSnap.sessionId, restored.sessionId)
        assertEquals(0, offlineAttempts.get())
        pFile.delete()
        hFile.delete()
        db.close()
    }
}
