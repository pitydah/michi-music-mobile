package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaCoverage
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.screens.SearchFilter
import org.michimusic.mobile.screens.SearchViewModel
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistIdentityIsolationTest {

    private lateinit var ctx: Context
    private lateinit var artistDb: ArtistEnrichmentCacheDatabase
    private lateinit var musicDb: MichiDatabase
    private lateinit var musicRepo: DefaultMusicLibraryRepository
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        ctx = ApplicationProvider.getApplicationContext()
        artistDb = Room.inMemoryDatabaseBuilder(ctx, ArtistEnrichmentCacheDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        musicDb = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        musicRepo = DefaultMusicLibraryRepository(
            libraryDao = musicDb.libraryDao(),
            identityDao = musicDb.trackIdentityDao(),
            locationDao = musicDb.trackLocationDao(),
            membershipDao = musicDb.libraryMembershipDao(),
        )
    }

    @After
    fun tearDown() {
        artistDb.close()
        musicDb.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `A01_T1_same_variants_in_owners_A_and_B_stay_strictly_isolated`() {
        val gA = ArtistIdentityGroupRecord("lib_A", "id-A", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val gB = ArtistIdentityGroupRecord("lib_B", "id-B", "A-HA", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val aliases = listOf(
            ArtistIdentityAliasRecord("lib_A", "a-ha", "a-ha", "id-A", 1, 1L),
            ArtistIdentityAliasRecord("lib_A", "A-ha", "A-ha", "id-A", 1, 1L),
            ArtistIdentityAliasRecord("lib_B", "a-ha", "a-ha", "id-B", 1, 1L),
            ArtistIdentityAliasRecord("lib_B", "A-ha", "A-ha", "id-B", 1, 1L),
        )
        val projA = ArtistIdentityProjectionMap.from(listOf(gA, gB), aliases, ownerLibraryId = "lib_A", scopeEpoch = 1L, projectionRevision = 10L)
        val projB = ArtistIdentityProjectionMap.from(listOf(gA, gB), aliases, ownerLibraryId = "lib_B", scopeEpoch = 2L, projectionRevision = 11L)

        val tracks = listOf(
            Track(id = "tA", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"),
            Track(id = "tB", title = "Scoundrel Days", artist = "A-ha", source = TrackSource.LOCAL, sourceId = "ms"),
        )
        val hitsA = projectSearchArtistResults(tracks, "a-ha", projA, ownedLocalTrackIds = setOf("tA"))
        assertEquals(2, hitsA.size)
        val unifiedA = hitsA.single { it.identityKey == "unified:lib_A:id-A" }
        assertEquals(listOf("tA"), unifiedA.tracks.map { it.id })
        assertEquals("lib_A", unifiedA.ownerLibraryId)
        val unowned = hitsA.single { it.identityKey == "literal:A-ha" }
        assertNull(unowned.identityId)
        assertNull(unowned.ownerLibraryId)

        val hitsB = projectSearchArtistResults(tracks, "a-ha", projB, ownedLocalTrackIds = setOf("tB"))
        val unifiedB = hitsB.single { it.identityKey == "unified:lib_B:id-B" }
        assertEquals(listOf("tB"), unifiedB.tracks.map { it.id })
        assertEquals("lib_B", unifiedB.ownerLibraryId)
    }

    @Test
    fun `A01_T2_missing_ownership_proof_fails_closed_to_literal_even_for_local_source`() {
        val g = ArtistIdentityGroupRecord("lib_A", "id-A", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val a = ArtistIdentityAliasRecord("lib_A", "a-ha", "a-ha", "id-A", 1, 1L)
        val proj = ArtistIdentityProjectionMap.from(listOf(g), listOf(a), ownerLibraryId = "lib_A")
        val tracks = listOf(Track(id = "t1", title = "Take On Me", artist = "a-ha", source = TrackSource.LOCAL, sourceId = "ms"))
        val hits = projectSearchArtistResults(tracks, "a-ha", proj, ownedLocalTrackIds = null)
        assertEquals(1, hits.size)
        assertEquals("literal:a-ha", hits[0].identityKey)
        assertNull(hits[0].identityId)
    }

    @Test
    fun `A01_T3_conflicting_trimmed_aliases_become_ambiguous_never_first_wins`() {
        val g1 = ArtistIdentityGroupRecord("lib_A", "id-1", "Phoenix", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val g2 = ArtistIdentityGroupRecord("lib_A", "id-2", "Phoenix", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L)
        val aliases = listOf(
            ArtistIdentityAliasRecord("lib_A", "Phoenix", "Phoenix", "id-1", 1, 1L),
            ArtistIdentityAliasRecord("lib_A", " Phoenix ", "Phoenix", "id-2", 1, 1L),
        )
        val proj = ArtistIdentityProjectionMap.from(listOf(g1, g2), aliases, ownerLibraryId = "lib_A")
        assertTrue("Phoenix" in proj.ambiguousCreditKeys)
        assertNull(proj.resolveGroup("Phoenix"))
        assertNull(proj.resolveGroup(" Phoenix "))
    }

    @Test
    fun `A01_T4_T6_T7_searchViewModel_with_real_room_and_scope_store_isolates_A_to_B_to_A_and_stamps_revisions`() = runTest {
        val libA = "lib_device_local"
        val libB = "lib_other"
        val t1 = Track(id = "local_1", title = "Take On Me", artist = "a-ha", album = "Hunting", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val t2 = Track(id = "local_2", title = "Scoundrel Days", artist = "A-ha", album = "Scoundrel", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(t1, t2), libraryId = libA, origin = "LOCAL").isSuccess)

        val dao = artistDb.artistIdentityDao()
        dao.insertGroupIfAbsent(ArtistIdentityGroupRecord(libA, "id-A", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L))
        dao.upsertAliases(
            listOf(
                ArtistIdentityAliasRecord(libA, "a-ha", "a-ha", "id-A", 1, 1L),
                ArtistIdentityAliasRecord(libA, "A-ha", "A-ha", "id-A", 1, 1L),
            ),
        )
        dao.insertGroupIfAbsent(ArtistIdentityGroupRecord(libB, "id-B", "A-HA OTHER", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L))
        dao.upsertAliases(listOf(ArtistIdentityAliasRecord(libB, "a-ha", "a-ha", "id-B", 1, 1L)))

        val localRepo = object : LocalMediaRepository(context = null) {
            override suspend fun fetchTracksResult(): MediaResult<List<Track>> =
                MediaResult.Success(listOf(t1, t2), MediaCoverage.FULL)
        }
        val syncedRepo = mockk<SyncedTrackRepository>(relaxed = true).also {
            every { it.getAllSynced() } returns MutableStateFlow(emptyList())
        }
        val scopeStore = LibraryScopeStore(musicDb.appDao(), musicRepo, backgroundScope)
        scopeStore.setScope(LibraryScope.One(libA))
        advanceUntilIdle()
        val vm = SearchViewModel(
            localRepo = localRepo,
            syncedRepo = syncedRepo,
            ioDispatcher = testDispatcher,
            artistIdentityDao = dao,
            scopeStore = scopeStore,
            musicLibraryRepository = musicRepo,
        )
        vm.loadLocalTracks()
        vm.setFilter(SearchFilter.ARTISTS)
        vm.setQuery("a-ha")
        advanceUntilIdle()

        val snapA = vm.structuredResults.value
        assertEquals(libA, snapA.ownerLibraryId)
        assertEquals(1, snapA.artists.size)
        val firstHit = snapA.artists[0]
        assertEquals("unified:$libA:id-A", firstHit.identityKey)
        assertEquals(2, firstHit.trackCount)
        assertTrue(firstHit.projectionRevision > 0L)

        // Switch scope A -> B -> A and verify old projection snapshot revision is invalidated
        val prevRev = firstHit.projectionRevision
        val prevEpoch = firstHit.scopeEpoch
        scopeStore.setScope(LibraryScope.One(libB))
        advanceUntilIdle()
        val snapB = vm.structuredResults.value
        assertEquals(libB, snapB.ownerLibraryId)
        assertTrue(snapB.artists.all { it.identityId == null }) // libB does NOT own t1/t2
        assertTrue(snapB.projectionRevision > prevRev)
        assertTrue(snapB.scopeEpoch > prevEpoch)

        scopeStore.setScope(LibraryScope.One(libA))
        advanceUntilIdle()
        val snapA2 = vm.structuredResults.value
        assertEquals(libA, snapA2.ownerLibraryId)
        assertTrue(snapA2.projectionRevision > prevRev)
        assertTrue(snapA2.scopeEpoch > prevEpoch)
        // Old captured SearchArtistResult cannot match the new epoch/revision even on A->B->A!
        assertFalse(firstHit.scopeEpoch == vm.currentScopeEpoch && firstHit.projectionRevision == snapA2.projectionRevision)
    }

    @Test
    fun `A01_T6_coherent_getGroupsAndAliasesSnapshot_returns_consistent_owner_rows`() = runBlocking {
        val dao = artistDb.artistIdentityDao()
        dao.insertGroupIfAbsent(ArtistIdentityGroupRecord("lib_A", "id-A", "a-ha", null, "LOCAL_USER", "USER", "LOCAL_ONLY", true, 1L, 1L))
        dao.upsertAliases(listOf(ArtistIdentityAliasRecord("lib_A", "a-ha", "a-ha", "id-A", 1, 1L)))
        val (groups, aliases) = dao.getGroupsAndAliasesSnapshot("lib_A")
        assertEquals(1, groups.size)
        assertEquals(1, aliases.size)
        val detail = resolveUnifiedArtistDetailProjection(
            "a-ha",
            ArtistIdentityProjectionMap.from(groups, aliases, ownerLibraryId = "lib_A", scopeEpoch = 7L, projectionRevision = 9L),
        )
        assertNotNull(detail)
        assertEquals("lib_A", detail!!.ownerLibraryId)
        assertEquals(7L, detail.scopeEpoch)
        assertEquals(9L, detail.projectionRevision)
    }
}
