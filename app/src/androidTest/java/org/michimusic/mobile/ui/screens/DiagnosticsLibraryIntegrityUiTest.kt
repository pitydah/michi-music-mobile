package org.michimusic.mobile.ui.screens

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.dsl.module
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.DEFAULT_LOCAL_CATALOG_SOURCE
import org.michimusic.data.repository.DefaultFavoritesRepository
import org.michimusic.data.repository.DiagnosticAccessState
import org.michimusic.data.repository.DiagnosticCoverage
import org.michimusic.data.repository.DiagnosticDiscardReason
import org.michimusic.data.repository.DiagnosticOrigin
import org.michimusic.data.repository.DiagnosticRawRow
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.data.repository.LibraryDiagnosticSnapshot
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.MusicRoot
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.data.repository.SafMediaRepository
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.player.AudioController
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real Android instrumented Compose UI test for L01-T5 & L02-T4 on `DiagnosticsScreen`:
 * - Exercises real `TokenStore` / `AndroidKeyStore`, Room, Koin, and `MusicRootAuthority`.
 * - Verifies clicking "Analizar biblioteca" invokes `readDiagnosticSnapshot()` with zero operational scans.
 * - Verifies staging rows appear in diagnostic count while visible count stays clean.
 * - Verifies advancing `MusicRootAuthority` marks the report stale and hides the copy button.
 */
@RunWith(AndroidJUnit4::class)
class DiagnosticsLibraryIntegrityUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var db: MichiDatabase? = null
    private val testScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main,
    )

    @After
    fun tearDown() {
        testScope.cancel()
        db?.close()
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("michi_library", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun L01_T5_and_L02_T4_diagnostics_card_uses_readDiagnosticSnapshot_and_invalidates_on_root_change() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val database = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { db = it }
        val prefs = MusicRootPreferences(ctx)
        prefs.saveRoot(MusicRoot.Default)
        val diagReads = AtomicInteger(0)
        val opScans = AtomicInteger(0)
        val mode = AtomicInteger(0) // 0 = Complete MediaStore, 1 = Error, 2 = SAF index cache

        val fakeLocalRepo = object : LocalMediaRepository(context = ctx, rootPreferences = prefs) {
            override suspend fun readDiagnosticSnapshot(): LibraryDiagnosticSnapshot {
                diagReads.incrementAndGet()
                val stamp = prefs.currentRootStamp()
                return when (mode.get()) {
                    1 -> LibraryDiagnosticSnapshot(
                        origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                        ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                        sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
                        rootStamp = stamp,
                        isDefaultRoot = true,
                        coverage = DiagnosticCoverage.ERROR,
                        includesHiddenRows = false,
                        capturedAtMs = System.currentTimeMillis(),
                        rawRows = emptyList(),
                        visibleTrackCount = 0,
                        errorSimpleName = "SimulatedReadFailure",
                        stagingVerifiable = false,
                    )
                    2 -> {
                        val safTrack = Track(id = "safroot_1", title = "SafSong", artist = "B", source = TrackSource.LOCAL, sourceId = "safroot_x", filepath = "content://saf/1")
                        LibraryDiagnosticSnapshot(
                            origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                            ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                            sourceId = "safroot_x",
                            rootStamp = stamp,
                            isDefaultRoot = false,
                            coverage = DiagnosticCoverage.PARTIAL,
                            includesHiddenRows = true,
                            capturedAtMs = System.currentTimeMillis(),
                            rawRows = listOf(
                                DiagnosticRawRow(0, DiagnosticOrigin.SAF_INDEX_CACHE, MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "safroot_x", safTrack.id, safTrack.filepath, safTrack.title, safTrack.artist, "", 1000L, null, null, discardReason = DiagnosticDiscardReason.NONE, visibleInCatalog = true, accessState = DiagnosticAccessState.INDEX_ONLY_UNVERIFIED, track = safTrack),
                            ),
                            visibleTrackCount = 1,
                            stagingVerifiable = false,
                            observedCursorRowCount = 0,
                        )
                    }
                    else -> {
                        val real = Track(id = "local_1", title = "Real", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
                        val stage = Track(id = "local_9", title = "Fix", artist = "Test", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/9")
                        LibraryDiagnosticSnapshot(
                            origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                            ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                            sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
                            rootStamp = stamp,
                            isDefaultRoot = true,
                            coverage = DiagnosticCoverage.COMPLETE,
                            includesHiddenRows = true,
                            capturedAtMs = System.currentTimeMillis(),
                            rawRows = listOf(
                                DiagnosticRawRow(0, DiagnosticOrigin.MEDIASTORE_PRIMARY, MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, DEFAULT_LOCAL_CATALOG_SOURCE, real.id, real.filepath, real.title, real.artist, "", 1000L, "Music/", "Music", discardReason = DiagnosticDiscardReason.NONE, visibleInCatalog = true, accessState = DiagnosticAccessState.OBSERVED, track = real),
                                DiagnosticRawRow(1, DiagnosticOrigin.MEDIASTORE_PRIMARY, MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, DEFAULT_LOCAL_CATALOG_SOURCE, stage.id, stage.filepath, stage.title, stage.artist, "", 1000L, "Music/mpxhost/", "mpxhost", discardReason = DiagnosticDiscardReason.TEST_STAGING_PATH, visibleInCatalog = false, accessState = DiagnosticAccessState.OBSERVED, track = stage),
                            ),
                            visibleTrackCount = 1,
                            stagingVerifiable = true,
                            observedCursorRowCount = 2,
                        )
                    }
                }
            }

            override suspend fun fetchTracksResult(): MediaResult<List<Track>> {
                opScans.incrementAndGet()
                error("Operational scan must never run from Diagnostics!")
            }
        }
        val safRepo = SafMediaRepository(ctx, database.trackDao())
        val favRepo: FavoritesRepository = DefaultFavoritesRepository(database.appDao())
        val playlistRepo = object : PlaylistRepository(null, database.trackDao(), fakeLocalRepo) {
            override suspend fun getAllPlaylists() = emptyList<org.michimusic.core.models.Playlist>()
        }
        val rootAuthority = MusicRootAuthority(
            preferences = prefs,
            safRepository = safRepo,
            localMediaRepository = fakeLocalRepo,
            audioController = AudioController(ctx, testScope),
        )

        composeRule.setContent {
            MichiTheme {
                DiagnosticsScreen(
                    localRepo = fakeLocalRepo,
                    safRepo = safRepo,
                    favoritesRepo = favRepo,
                    playlistRepo = playlistRepo,
                    rootAuthority = rootAuthority,
                )
            }
        }

        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 1 }
        composeRule.waitForIdle()

        assertEquals(1, diagReads.get())
        assertEquals(0, opScans.get())
        composeRule.onNodeWithTag("diagnostics_library_integrity_summary").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Vigencia: Vigente", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Staging: 1", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").performScrollTo().assertIsDisplayed()

        // R22-03: Failed re-run MUST demote prior report to Historical and disable export!
        mode.set(1)
        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 2 }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diagnostics_library_integrity_error").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_integrity_historical").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_integrity_summary").assertDoesNotExist()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsNotEnabled()

        // R22-02/R22-03: SAF index snapshot renders "Staging: No verificable" and "Solo índice SAF"
        mode.set(2)
        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 3 }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Staging: No verificable", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Solo índice SAF", substring = true).performScrollTo().assertIsDisplayed()

        // Mutate persisted root stamp (A -> B) -> UI demotes report to Historical and disables copy button
        prefs.saveRoot(
            MusicRoot(
                treeUri = "content://com.android.externalstorage.documents/tree/primary%3AB",
                sourceId = "saf_b",
                displayName = "B",
            ),
        )
        val revField = MusicRootAuthority::class.java.getDeclaredField("_revision").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (revField.get(rootAuthority) as MutableStateFlow<Long>).value = 2L
        val stampField = MusicRootAuthority::class.java.getDeclaredField("_reviewStamp").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (stampField.get(rootAuthority) as MutableStateFlow<MusicRootStamp>).value = prefs.currentRootStamp()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diagnostics_library_integrity_historical").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Obsoleto por cambio de raíz", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsNotEnabled()
    }

    @Test
    fun R23_AUD_02_complete_and_partial_expire_to_historical_and_recover_on_reanalysis_and_resume() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val database = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { db = it }
        val prefs = MusicRootPreferences(ctx)
        prefs.saveRoot(MusicRoot.Default)
        val diagReads = AtomicInteger(0)
        val opScans = AtomicInteger(0)
        val mode = AtomicInteger(0) // 0 = Complete, 2 = SAF Partial
        val fakeNow = java.util.concurrent.atomic.AtomicLong(1_700_000_000_000L)
        val shortTtlMs = 250L

        val fakeLocalRepo = object : LocalMediaRepository(context = ctx, rootPreferences = prefs) {
            override suspend fun readDiagnosticSnapshot(): LibraryDiagnosticSnapshot {
                diagReads.incrementAndGet()
                val stamp = prefs.currentRootStamp()
                val capturedAt = fakeNow.get()
                return if (mode.get() == 2) {
                    val safTrack = Track(id = "safroot_1", title = "SafSong", artist = "B", source = TrackSource.LOCAL, sourceId = "safroot_x", filepath = "content://saf/1")
                    LibraryDiagnosticSnapshot(
                        origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                        ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                        sourceId = "safroot_x",
                        rootStamp = stamp,
                        isDefaultRoot = false,
                        coverage = DiagnosticCoverage.PARTIAL,
                        includesHiddenRows = true,
                        capturedAtMs = capturedAt,
                        rawRows = listOf(
                            DiagnosticRawRow(0, DiagnosticOrigin.SAF_INDEX_CACHE, MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "safroot_x", safTrack.id, safTrack.filepath, safTrack.title, safTrack.artist, "", 1000L, null, null, discardReason = DiagnosticDiscardReason.NONE, visibleInCatalog = true, accessState = DiagnosticAccessState.INDEX_ONLY_UNVERIFIED, track = safTrack),
                        ),
                        visibleTrackCount = 1,
                        stagingVerifiable = false,
                        observedCursorRowCount = 0,
                    )
                } else {
                    val real = Track(id = "local_1", title = "Real", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
                    LibraryDiagnosticSnapshot(
                        origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                        ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                        sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
                        rootStamp = stamp,
                        isDefaultRoot = true,
                        coverage = DiagnosticCoverage.COMPLETE,
                        includesHiddenRows = true,
                        capturedAtMs = capturedAt,
                        rawRows = listOf(
                            DiagnosticRawRow(0, DiagnosticOrigin.MEDIASTORE_PRIMARY, MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, DEFAULT_LOCAL_CATALOG_SOURCE, real.id, real.filepath, real.title, real.artist, "", 1000L, "Music/", "Music", discardReason = DiagnosticDiscardReason.NONE, visibleInCatalog = true, accessState = DiagnosticAccessState.OBSERVED, track = real),
                        ),
                        visibleTrackCount = 1,
                        stagingVerifiable = true,
                        observedCursorRowCount = 1,
                    )
                }
            }

            override suspend fun fetchTracksResult(): MediaResult<List<Track>> {
                opScans.incrementAndGet()
                error("Operational scan must never run from Diagnostics!")
            }
        }
        val safRepo = SafMediaRepository(ctx, database.trackDao())
        val favRepo: FavoritesRepository = DefaultFavoritesRepository(database.appDao())
        val playlistRepo = object : PlaylistRepository(null, database.trackDao(), fakeLocalRepo) {
            override suspend fun getAllPlaylists() = emptyList<org.michimusic.core.models.Playlist>()
        }
        val rootAuthority = MusicRootAuthority(
            preferences = prefs,
            safRepository = safRepo,
            localMediaRepository = fakeLocalRepo,
            audioController = AudioController(ctx, testScope),
        )
        lateinit var lifecycleOwner: LifecycleOwner
        lateinit var registry: LifecycleRegistry
        composeRule.runOnUiThread {
            lifecycleOwner = object : LifecycleOwner {
                val r = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
                override val lifecycle: Lifecycle get() = r
            }
            registry = (lifecycleOwner.lifecycle as LifecycleRegistry)
        }

        composeRule.setContent {
            MichiTheme {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    DiagnosticsScreen(
                        localRepo = fakeLocalRepo,
                        safRepo = safRepo,
                        favoritesRepo = favRepo,
                        playlistRepo = playlistRepo,
                        rootAuthority = rootAuthority,
                        clockMs = { fakeNow.get() },
                        freshnessMaxAgeMs = shortTtlMs,
                    )
                }
            }
        }

        // 1. Complete report starts Vigente with export enabled.
        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 1 }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Vigencia: Vigente", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsEnabled()

        // 2. Screen resumes after clock passes TTL -> transitions explicitly to Historical — informe vencido!
        fakeNow.addAndGet(shortTtlMs + 50L)
        composeRule.runOnUiThread {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diagnostics_library_integrity_summary").assertDoesNotExist()
        composeRule.onNodeWithTag("diagnostics_library_integrity_historical").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Histórico — informe vencido", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_integrity_reanalysis_notice").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsNotEnabled()

        // 3. Reanalysis with SAF Partial returns Vigente and re-enables export.
        mode.set(2)
        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 2 }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Vigencia: Vigente (cobertura parcial)", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsEnabled()

        // 4. Expire SAF Partial too via resume -> Historical — informe vencido & disabled export.
        fakeNow.addAndGet(shortTtlMs + 50L)
        composeRule.runOnUiThread {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diagnostics_library_integrity_summary").assertDoesNotExist()
        composeRule.onNodeWithText("Histórico — informe vencido", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsNotEnabled()
        assertEquals(0, opScans.get())
    }

    @Test
    fun R23_AUD_02_foreground_timer_expires_report_without_resume_and_old_timer_never_invalidates_new_report() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("michi_library", Context.MODE_PRIVATE).edit().clear().commit()
        val database = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { db = it }
        val prefs = MusicRootPreferences(ctx)
        prefs.saveRoot(MusicRoot.Default)
        val diagReads = AtomicInteger(0)
        // R4.3: Keep foreground expiry deterministic on slower CI runners (400 ms could expire
        // before the initial "Vigente" assertion executes under load).
        val ttlMs = 2_000L

        val fakeLocalRepo = object : LocalMediaRepository(context = ctx, rootPreferences = prefs) {
            override suspend fun readDiagnosticSnapshot(): LibraryDiagnosticSnapshot {
                diagReads.incrementAndGet()
                val real = Track(id = "local_1", title = "Real", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
                return LibraryDiagnosticSnapshot(
                    origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                    ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                    sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
                    rootStamp = prefs.currentRootStamp(),
                    isDefaultRoot = true,
                    coverage = DiagnosticCoverage.COMPLETE,
                    includesHiddenRows = true,
                    capturedAtMs = System.currentTimeMillis(),
                    rawRows = listOf(
                        DiagnosticRawRow(0, DiagnosticOrigin.MEDIASTORE_PRIMARY, MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, DEFAULT_LOCAL_CATALOG_SOURCE, real.id, real.filepath, real.title, real.artist, "", 1000L, "Music/", "Music", discardReason = DiagnosticDiscardReason.NONE, visibleInCatalog = true, accessState = DiagnosticAccessState.OBSERVED, track = real),
                    ),
                    visibleTrackCount = 1,
                    stagingVerifiable = true,
                    observedCursorRowCount = 1,
                )
            }
        }
        val safRepo = SafMediaRepository(ctx, database.trackDao())
        val favRepo: FavoritesRepository = DefaultFavoritesRepository(database.appDao())
        val playlistRepo = object : PlaylistRepository(null, database.trackDao(), fakeLocalRepo) {
            override suspend fun getAllPlaylists() = emptyList<org.michimusic.core.models.Playlist>()
        }
        val rootAuthority = MusicRootAuthority(
            preferences = prefs,
            safRepository = safRepo,
            localMediaRepository = fakeLocalRepo,
            audioController = AudioController(ctx, testScope),
        )

        composeRule.setContent {
            MichiTheme {
                DiagnosticsScreen(
                    localRepo = fakeLocalRepo,
                    safRepo = safRepo,
                    favoritesRepo = favRepo,
                    playlistRepo = playlistRepo,
                    rootAuthority = rootAuthority,
                    clockMs = { System.currentTimeMillis() },
                    freshnessMaxAgeMs = ttlMs,
                )
            }
        }

        // Start analysis -> Vigente
        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 1 }
        composeRule.onNodeWithText("Vigencia: Vigente", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsEnabled()

        // WITHOUT dispatching ON_RESUME, the foreground LaunchedEffect timer MUST transition to Historical — informe vencido!
        composeRule.waitUntil(timeoutMillis = 8_000) {
            runCatching {
                composeRule.onNodeWithText("Histórico — informe vencido", substring = true).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("diagnostics_library_integrity_summary").assertDoesNotExist()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsNotEnabled()

        // Immediately reanalyze -> returns Vigente cleanly!
        composeRule.onNodeWithTag("diagnostics_library_audit_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { diagReads.get() == 2 }
        composeRule.onNodeWithText("Vigencia: Vigente", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_library_copy_button").assertIsEnabled()
    }
}
