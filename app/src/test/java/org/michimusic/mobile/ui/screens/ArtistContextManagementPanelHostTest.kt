package org.michimusic.mobile.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.LibraryType
import org.michimusic.core.models.LocationAvailability
import org.michimusic.core.models.MusicLibrary
import org.michimusic.core.models.PlayableLocation
import org.michimusic.core.models.ResolvedTrack
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackIdentity
import org.michimusic.core.models.TrackLocation
import org.michimusic.core.models.TrackLocationType
import org.michimusic.data.cache.LibraryEntity
import org.michimusic.data.cache.LibraryTrackCrossRef
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackIdentityEntity
import org.michimusic.data.cache.TrackLocationEntity
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistMetadataOutcome
import org.michimusic.mobile.artist.RoomArtistEnrichmentSelectionStore
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.library.LibraryScopeResolution
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real panel + real two-database host paths for contextual G04–G07 operations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ArtistContextManagementPanelHostTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var koinApp: KoinApplication
    private lateinit var music: MichiDatabase
    private lateinit var rootAuthority: MusicRootAuthority
    private lateinit var scopeStore: LibraryScopeStore
    private lateinit var repository: MusicLibraryRepository
    private lateinit var library: MusicLibrary
    private lateinit var albums: List<LocalAlbum>
    private lateinit var aggregate: ArtistScopedCollection
    private lateinit var epoch: ArtistContextEpoch
    private var libraryId = ""
    private val credit = "Artist"
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val otherMbid = "22222222-2222-4222-8222-222222222222"

    private val artistStore: RoomArtistEnrichmentSelectionStore
        get() = ArtistEnrichmentPersistence.from(context) as RoomArtistEnrichmentSelectionStore

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        libraryId = "panel-host-${System.nanoTime()}"
        library = MusicLibrary(libraryId, "Teléfono", LibraryType.USER_CUSTOM)
        val localAlbums = listOf(
            album("a", "First", "t1", "One"),
            album("b", "Second", "t2", "Two"),
        )
        albums = localAlbums
        val resolved = listOf(
            resolved("t1", "One", "First", 1),
            resolved("t2", "Two", "Second", 2),
        )
        music = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java)
            .allowMainThreadQueries().build()
        runBlocking {
            music.libraryDao().insertLibrary(LibraryEntity(libraryId, "Teléfono", "USER_CUSTOM"))
            for (item in resolved) {
                val id = item.identity.id
                music.trackIdentityDao().insertIdentity(
                    TrackIdentityEntity(id, item.identity.title, credit, item.identity.album, 100),
                )
                music.trackLocationDao().insertLocation(
                    TrackLocationEntity("loc-$id", id, "SAF", requireNotNull(item.preferredLocation).uri),
                )
                music.libraryMembershipDao().addMembership(LibraryTrackCrossRef(libraryId, id))
            }
        }
        val root = MusicRootPreferences(context).currentRootStamp()
        rootAuthority = mockk(relaxed = true)
        every { rootAuthority.currentReviewStamp() } returns root
        every { rootAuthority.revision } returns MutableStateFlow(0L)
        scopeStore = mockk(relaxed = true)
        val scopeSnap = org.michimusic.mobile.library.LibraryScopeSnapshot(
            LibraryScopeResolution.Ready(LibraryScope.One(libraryId), persisted = true),
            0L,
        )
        every { scopeStore.resolution } returns MutableStateFlow(scopeSnap.resolution)
        every { scopeStore.snapshot } returns MutableStateFlow(scopeSnap)
        every { scopeStore.currentSnapshot() } returns scopeSnap
        every { scopeStore.currentSelectionEpoch() } returns 0L
        repository = FakeRepository(
            libraries = listOf(library),
            tracks = mapOf(libraryId to resolved),
        )
        aggregate = ArtistScopedCollection(
            ready = true,
            albums = albums,
            identityLibraryId = libraryId,
            scope = LibraryScope.One(libraryId),
            playableTrackIds = setOf("t1", "t2"),
        )
        epoch = ArtistContextEpoch(root.sourceId, root.epoch, 0L, 0L)
        koinApp = koinApplication { modules(module { single<MichiDatabase> { music } }) }
    }

    @After fun tearDown() {
        koinApp.close()
        music.close()
    }

    private fun album(albumId: String, title: String, trackId: String, trackTitle: String) =
        LocalAlbum(
            Album(albumId, title, credit, trackCount = 1),
            listOf(Track(id = trackId, title = trackTitle, artist = credit, album = title,
                albumId = albumId, duration = 100, filepath = "content://tracks/$trackId")),
        )

    private fun resolved(trackId: String, title: String, albumTitle: String, number: Int) =
        ResolvedTrack(
            TrackIdentity(trackId, title, credit, albumTitle, 100),
            listOf(TrackLocation("loc-$trackId", trackId, TrackLocationType.SAF,
                "content://tracks/$trackId", availability = LocationAvailability.AVAILABLE)),
            PlayableLocation("loc-$trackId", "content://tracks/$trackId", TrackLocationType.SAF),
        )

    private fun setPanel(gateway: ArtistEnrichmentGateway) {
        compose.setContent {
            KoinIsolatedContext(koinApp) {
                MichiTheme {
                    ArtistContextManagementPanel(
                        credit = credit,
                        entryKey = "literal:$credit",
                        aggregate = aggregate,
                        visibleAlbums = albums,
                        sourceAlbums = albums,
                        memberships = ArtistIdentityMemberships(true, emptyMap()),
                        libraries = listOf(library),
                        repository = repository,
                        rootAuthority = rootAuthority,
                        scopeStore = scopeStore,
                        epoch = epoch,
                        readContextCurrent = { true },
                        onRetry = {},
                        modifier = Modifier.fillMaxSize(),
                        gateway = gateway,
                    )
                }
            }
        }
    }

    @Test fun realPanelConfirmsNewContextualIdentityAndProfileFromExplicitCandidate() {
        val profile = ArtistExternalProfile(
            mbid = mbid,
            name = credit,
            type = "Group",
            area = "Australia",
            biography = "Biografía verificada para la prueba de panel.",
            biographySourceUrl = "https://es.wikipedia.org/wiki/Artist",
            wikidataQid = "Q48284",
            biographyOutcome = ArtistMetadataOutcome.SUCCESS,
            portraitOutcome = ArtistMetadataOutcome.NO_P18,
        )
        val gateway = FakeGateway(
            candidates = listOf(ArtistLookupCandidate(mbid, credit, "Grupo de prueba", "Group", "Australia")),
            profile = profile,
        )
        setPanel(gateway)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_artwork_primary_action").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_artwork_primary_action").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_enrichment_search").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_enrichment_search").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_candidate_$mbid").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_candidate_$mbid").performScrollTo().performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("MBID confirmado por selección: $mbid", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking {
            val loaded = requireNotNull(artistStore.load(libraryId, credit, listOf("a", "b")))
            assertEquals(mbid, loaded.profile.mbid)
            assertEquals(profile.biography, loaded.profile.biography)
            assertTrue(loaded.profilePersisted)
            assertNotNull(music.trackIdentityDao().getTrackIdentity("t1"))
            assertNotNull(music.trackIdentityDao().getTrackIdentity("t2"))
        }
        assertEquals(1, gateway.candidatesCount)
        assertTrue(gateway.refreshes >= 1)
    }

    @Test fun realPanelBindsPendingAlbumThroughContextMembershipAuthority() {
        runBlocking {
            artistStore.confirmNewIdentity(libraryId, credit, listOf("a"), mbid)
        }
        setPanel(FakeGateway(emptyList(), profile()))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_artwork_primary_action").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_artwork_primary_action").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_enrichment_needs_confirmation")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_enrichment_bind_albums").performScrollTo().performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("artist_enrichment_needs_confirmation")
                .fetchSemanticsNodes().isEmpty()
        }
        runBlocking {
            val dao = ArtistEnrichmentPersistence.database(context).artistEnrichmentDao()
            assertEquals(
                dao.getAlbumCreditBinding(libraryId, "a", "artist")?.associationId,
                dao.getAlbumCreditBinding(libraryId, "b", "artist")?.associationId,
            )
            assertNotNull(dao.getAlbumCreditBinding(libraryId, "b", "artist"))
            assertNotNull(music.trackIdentityDao().getTrackIdentity("t2"))
        }
    }

    @Test fun realPanelResolvesHistoricalAssociationWithoutRebindingAlbums() {
        val first = runBlocking {
            artistStore.confirmNewIdentity(libraryId, credit, listOf("a"), mbid)
        }
        val second = runBlocking {
            artistStore.confirmNewIdentity(libraryId, credit, listOf("b"), otherMbid)
        }
        val targetGroup = requireNotNull(second.associationGroupKey)
        setPanel(FakeGateway(emptyList(), profile()))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_artwork_primary_action").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_artwork_primary_action").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_association_candidate_$targetGroup")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_association_candidate_$targetGroup")
            .performScrollTo().performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("MBID confirmado por selección: $otherMbid", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking {
            val dao = ArtistEnrichmentPersistence.database(context).artistEnrichmentDao()
            val resolutions = dao.getAssociationResolutionsForCredit(libraryId, "artist")
            assertEquals(1, resolutions.size)
            assertEquals(targetGroup, resolutions.single().chosenAlbumGroupKey)
            assertEquals(otherMbid, resolutions.single().chosenMbid)
            assertEquals(first.associationGroupKey, dao.getAlbumCreditBinding(libraryId, "a", "artist")?.associationId)
            assertEquals(targetGroup, dao.getAlbumCreditBinding(libraryId, "b", "artist")?.associationId)
        }
    }

    @Test fun realPanelDeletesOnlyContextIdentityAndKeepsMusicRows() {
        runBlocking {
            artistStore.confirmNewIdentity(libraryId, credit, listOf("a", "b"), mbid)
        }
        setPanel(FakeGateway(emptyList(), profile()))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_identity_accordion").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_identity_accordion").performScrollTo().performClick()
        compose.onNodeWithTag("artist_enrichment_advanced").performScrollTo().performClick()
        compose.onNodeWithTag("artist_enrichment_clear").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_enrichment_delete_confirm")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_enrichment_delete_confirm").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Datos enriquecidos borrados.", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking {
            assertNull(artistStore.load(libraryId, credit, listOf("a", "b")))
            assertNotNull(music.trackIdentityDao().getTrackIdentity("t1"))
            assertNotNull(music.trackIdentityDao().getTrackIdentity("t2"))
            assertEquals(1, music.trackLocationDao().getLocationsForTrack("t1").size)
            assertNotNull(music.libraryDao().getLibraryById(libraryId))
            assertEquals(2, music.libraryMembershipDao().artistLeaseIdentityRows(
                libraryId, credit, listOf("First", "Second")).size)
        }
    }

    private fun profile() = ArtistExternalProfile(
        mbid = mbid,
        name = credit,
        biography = "Biografía verificada para la prueba de panel.",
        biographySourceUrl = "https://es.wikipedia.org/wiki/Artist",
        wikidataQid = "Q48284",
        biographyOutcome = ArtistMetadataOutcome.SUCCESS,
        portraitOutcome = ArtistMetadataOutcome.NO_P18,
    )

    private class FakeGateway(
        private val candidates: List<ArtistLookupCandidate>,
        private val profile: ArtistExternalProfile,
    ) : ArtistEnrichmentGateway {
        var candidateCalls = 0
        var refreshes = 0
        val candidatesCount: Int get() = candidateCalls
        override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
            candidateCalls++
            return candidates
        }
        override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
            refreshes++
            return profile.copy(mbid = mbid)
        }
        override suspend fun refreshProfile(mbid: String): ArtistExternalProfile {
            refreshes++
            return profile.copy(mbid = mbid)
        }
    }

    private class FakeRepository(
        private val libraries: List<MusicLibrary>,
        private val tracks: Map<String, List<ResolvedTrack>>,
    ) : MusicLibraryRepository {
        override fun observeLibraries() = flowOf(libraries)
        override fun observeTracks(scope: LibraryScope) = flowOf(
            when (scope) {
                is LibraryScope.One -> tracks[scope.libraryId].orEmpty()
                is LibraryScope.All -> tracks.values.flatten()
            },
        )
        override suspend fun createUserLibrary(name: String) = error("unused")
        override suspend fun renameLibrary(id: String, newName: String) = error("unused")
        override suspend fun deleteUserLibrary(id: String) = error("unused")
        override suspend fun addTrackToLibrary(libraryId: String, trackId: String) = error("unused")
        override suspend fun removeMembership(libraryId: String, trackId: String) = error("unused")
        override suspend fun resolvePreferredLocation(trackId: String) = error("unused")
        override suspend fun getTrackIdentity(trackId: String) = error("unused")
        override suspend fun registerTrackWithLocation(
            identity: TrackIdentity,
            location: TrackLocation,
            libraryId: String,
            origin: String,
        ) = error("unused")
    }
}
