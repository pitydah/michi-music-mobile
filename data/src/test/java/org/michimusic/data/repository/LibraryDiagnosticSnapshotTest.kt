package org.michimusic.data.repository

import android.Manifest
import android.app.Application
import android.content.Context
import android.database.MatrixCursor
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackIdentity
import org.michimusic.core.models.TrackLocation
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.EmbeddedTagEvidence
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.ReplayGainDao
import org.michimusic.data.cache.ReplayGainEntity
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LibraryDiagnosticSnapshotTest {

    private lateinit var ctx: Context
    private lateinit var db: MichiDatabase
    private lateinit var musicRepo: DefaultMusicLibraryRepository

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        musicRepo = DefaultMusicLibraryRepository(
            libraryDao = db.libraryDao(),
            identityDao = db.trackIdentityDao(),
            locationDao = db.trackLocationDao(),
            membershipDao = db.libraryMembershipDao(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun rawRow(
        index: Int,
        track: Track,
        relPath: String? = "Music/Pop/",
        bucket: String? = "Pop",
        discard: DiagnosticDiscardReason = DiagnosticDiscardReason.NONE,
        visible: Boolean = discard == DiagnosticDiscardReason.NONE,
        access: DiagnosticAccessState = DiagnosticAccessState.OBSERVED,
        cueId: String? = null,
        occId: String? = null,
        origin: DiagnosticOrigin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
    ) = DiagnosticRawRow(
        rowIndex = index,
        origin = origin,
        ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
        trackId = track.id,
        uri = track.filepath,
        title = track.title,
        artist = track.artist,
        album = track.album,
        durationMs = track.duration,
        relativePath = relPath,
        bucketDisplayName = bucket,
        cueSegmentId = cueId,
        playlistOccurrenceId = occId,
        discardReason = discard,
        visibleInCatalog = visible,
        accessState = access,
        track = track,
    )

    @Test
    fun `L01_T1_to_T3_diagnoseRawRows_classifies_staging_duplicates_variants_cue_and_playlist_occurrences`() {
        val staging = Track(id = "local_9", title = "Fixture", artist = "Test", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/9")
        val t1 = Track(id = "local_1", title = "Song", artist = "Art", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val t1Variant = Track(id = "local_2", title = "Song", artist = "Art", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/2")
        val cueBase = Track(id = "cue-v1-1", title = "Cue A", artist = "Band", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/10")
        val cueOther = Track(id = "cue-v1-2", title = "Cue B", artist = "Band", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/10")

        val rows = listOf(
            rawRow(0, staging, relPath = "Music/mpxhost/", bucket = "mpxhost", discard = DiagnosticDiscardReason.TEST_STAGING_PATH),
            rawRow(1, t1),
            rawRow(2, t1.copy(), discard = DiagnosticDiscardReason.DUPLICATE_ALIAS),
            rawRow(3, t1Variant),
            rawRow(4, cueBase, cueId = "seg-0-120"),
            rawRow(5, cueOther, cueId = "seg-120-240"),
            rawRow(6, t1, occId = "occ-0"),
            rawRow(7, t1, occId = "occ-1"),
        )
        val report = GhostTrackProvenanceDiagnostics.diagnoseRawRows(rows)
        assertEquals(1, report.stagingArtifactCount)
        assertEquals(1, report.exactDuplicateCount)
        assertEquals(1, report.legitimateVariantCount)
        assertEquals(2, report.playlistOccurrenceCount)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.TEST_STAGING_ARTIFACT, report.entries[0].classification)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.UNIQUE, report.entries[4].classification)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.UNIQUE, report.entries[5].classification)
        // Visible catalog rows exclude staging and duplicate alias.
        val visibleRows = rows.filter { it.visibleInCatalog }
        assertTrue(visibleRows.none { it.trackId == "local_9" })
    }

    @Test
    fun `L01_T4_and_L01_T6_index_only_hidden_and_redacted_summary`() = runBlocking {
        val t1 = Track(id = "saf_1", title = "Track", artist = "Artist", source = TrackSource.LOCAL, sourceId = "saf_root", filepath = "content://saf/1")
        val snap = LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.SAF_INDEX_CACHE,
            ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            sourceId = "saf_root",
            rootStamp = MusicRootStamp("saf_root", 2L),
            isDefaultRoot = false,
            coverage = DiagnosticCoverage.PARTIAL,
            includesHiddenRows = true,
            capturedAtMs = 1_000L,
            rawRows = listOf(
                rawRow(0, t1, relPath = null, bucket = null, access = DiagnosticAccessState.INDEX_ONLY_UNVERIFIED, origin = DiagnosticOrigin.SAF_INDEX_CACHE),
            ),
            visibleTrackCount = 1,
        )
        val report = LibraryReferenceReconciler.auditSnapshot(
            snapshot = snap,
            reconciliationWarning = "user=alice /home/alice/music/x.flac content://doc/1 token=xyz123",
        )
        assertFalse(report.isCompleteCoverage)
        assertEquals(1, report.unverifiedAccessCount)
        val summary = LibraryReferenceReconciler.formatRedactedSummary(report)
        assertTrue(summary.contains("origin=SAF_INDEX_CACHE"))
        assertTrue(summary.contains("coverage=PARTIAL"))
        assertTrue(summary.contains("unverified_access=1"))
        assertFalse(summary.contains("alice"))
        assertFalse(summary.contains("content://doc/1"))
        assertFalse(summary.contains("xyz123"))
    }

    @Test
    fun `L02_T1_to_T3_readDiagnosticSnapshot_never_writes_daos_or_notifies_or_touches_cache`() = runBlocking {
        val replayGainWrites = AtomicInteger(0)
        val notifyCount = AtomicInteger(0)
        val spyReplayGainDao = object : ReplayGainDao {
            override suspend fun getReplayGain(trackId: String): ReplayGainEntity? = null
            override suspend fun getAllReplayGains(): List<ReplayGainEntity> = emptyList()
            override suspend fun upsert(entity: ReplayGainEntity) { replayGainWrites.incrementAndGet() }
            override suspend fun upsertAll(entities: List<ReplayGainEntity>) { replayGainWrites.incrementAndGet() }
        }
        val spyListener = object : LocalCatalogListener {
            override fun isEnabled(): Boolean = true
            override suspend fun onCatalogRead(observation: LocalCatalogObservation) { notifyCount.incrementAndGet() }
        }
        val repo = LocalMediaRepository(
            context = null,
            replayGainDao = spyReplayGainDao,
            importedTrackDao = db.trackDao(),
            catalogListener = spyListener,
            musicLibraryRepository = musicRepo,
        )
        val snap = repo.readDiagnosticSnapshot()
        assertEquals(DiagnosticCoverage.EMPTY, snap.coverage)
        val ro = repo.fetchTracksReadOnly()
        assertTrue(ro is MediaResult.Success)
        assertEquals(0, replayGainWrites.get())
        assertEquals(0, notifyCount.get())
        assertTrue(db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").isEmpty())
    }

    @Test
    fun `L03_T1_cold_diagnostic_does_not_poison_operational_cache_so_normal_fetch_reconciles_and_notifies`() = runBlocking {
        val t1 = Track(id = "local_1", title = "One", artist = "Artist", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val notifyCount = AtomicInteger(0)
        val queryCount = AtomicInteger(0)
        val listener = object : LocalCatalogListener {
            override fun isEnabled(): Boolean = true
            override suspend fun onCatalogRead(observation: LocalCatalogObservation) { notifyCount.incrementAndGet() }
        }
        val repo = object : LocalMediaRepository(
            context = null,
            catalogListener = listener,
            musicLibraryRepository = musicRepo,
        ) {
            override suspend fun queryTracksResult(): MediaResult<List<Track>> {
                queryCount.incrementAndGet()
                return MediaResult.Success(listOf(t1), MediaCoverage.FULL)
            }
        }
        // Cold diagnostic read first
        val diag = repo.readDiagnosticSnapshot()
        assertEquals(DiagnosticCoverage.EMPTY, diag.coverage)
        assertEquals(0, notifyCount.get())
        assertEquals(0, queryCount.get())

        // Normal fetch right after (within 30s TTL) MUST still execute query, reconcile, and notify once.
        val firstNormal = repo.fetchTracksResult(reconcileAndNotify = true)
        assertTrue(firstNormal is MediaResult.Success)
        assertEquals(1, queryCount.get())
        assertEquals(1, notifyCount.get())
        assertEquals(
            listOf("local_1"),
            musicRepo.getLocationsForTrack("local_1").map { it.trackId },
        )

        // Second normal fetch within TTL hits warm operational cache.
        val warm = repo.fetchTracksResult(reconcileAndNotify = true)
        assertTrue(warm is MediaResult.Success)
        assertEquals(1, queryCount.get())
        assertEquals(1, notifyCount.get())
    }

    @Test
    fun `L03_T3_aba_root_switch_during_reconcile_barrier_blocks_stale_pruning_and_notification`() = runBlocking {
        val rootPrefs = MusicRootPreferences(ctx)
        assertTrue(rootPrefs.saveRoot(MusicRoot.Default))
        val rootB = MusicRoot(treeUri = "content://com.android.externalstorage.documents/tree/primary%3AB", sourceId = "saf_b", displayName = "B")
        val oldTrack = Track(id = "local_old", title = "Old", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/old")
        val newTrack = Track(id = "local_new", title = "New", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/new")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(oldTrack, newTrack), origin = "LOCAL").isSuccess)

        val reconcileEntered = CompletableDeferred<Unit>()
        val releaseReconcile = CompletableDeferred<Unit>()
        val guardedMusicRepo = object : MusicLibraryRepository by musicRepo {
            override suspend fun reconcileLocalLibraryTracks(
                tracks: List<Track>,
                libraryId: String,
                origin: String,
                isFullSnapshot: Boolean,
                expectedOrigin: String?,
                stillAuthorized: (() -> Boolean)?,
            ): Result<Int> {
                reconcileEntered.complete(Unit)
                releaseReconcile.await()
                return musicRepo.reconcileLocalLibraryTracks(tracks, libraryId, origin, isFullSnapshot, expectedOrigin, stillAuthorized)
            }
        }
        val notifications = AtomicInteger(0)
        val repo = object : LocalMediaRepository(
            context = null,
            rootPreferences = rootPrefs,
            catalogListener = object : LocalCatalogListener {
                override fun isEnabled(): Boolean = true
                override suspend fun onCatalogRead(observation: LocalCatalogObservation) { notifications.incrementAndGet() }
            },
            musicLibraryRepository = guardedMusicRepo,
        ) {
            override suspend fun queryTracksResult(): MediaResult<List<Track>> =
                MediaResult.Success(listOf(oldTrack), MediaCoverage.FULL)
        }

        val scanJob = async { repo.fetchTracksResult(reconcileAndNotify = true) }
        reconcileEntered.await()
        // ABA root switch: A (epoch N) -> B (epoch N+1) -> A (epoch N+2) while reconcile is paused at barrier!
        assertTrue(rootPrefs.saveRoot(rootB))
        assertTrue(rootPrefs.saveRoot(MusicRoot.Default))
        releaseReconcile.complete(Unit)
        scanJob.await()

        // Stale scan from epoch N MUST NOT prune local_new or emit a late notification!
        assertEquals(0, notifications.get())
        assertEquals(
            setOf("local_old", "local_new"),
            db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet(),
        )
    }

    @Test
    fun `L03_T4_failed_reconcile_marks_retry_so_next_normal_fetch_retries_within_ttl`() = runBlocking {
        val t1 = Track(id = "local_1", title = "One", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val attempts = AtomicInteger(0)
        val flakyRepo = object : MusicLibraryRepository by musicRepo {
            override suspend fun reconcileLocalLibraryTracks(
                tracks: List<Track>,
                libraryId: String,
                origin: String,
                isFullSnapshot: Boolean,
                expectedOrigin: String?,
                stillAuthorized: (() -> Boolean)?,
            ): Result<Int> {
                return if (attempts.incrementAndGet() == 1) {
                    Result.failure(IllegalStateException("transient"))
                } else {
                    musicRepo.reconcileLocalLibraryTracks(tracks, libraryId, origin, isFullSnapshot, expectedOrigin, stillAuthorized)
                }
            }
        }
        val repo = object : LocalMediaRepository(context = null, musicLibraryRepository = flakyRepo) {
            override suspend fun queryTracksResult(): MediaResult<List<Track>> =
                MediaResult.Success(listOf(t1), MediaCoverage.FULL)
        }
        repo.fetchTracksResult(reconcileAndNotify = true)
        assertTrue(repo.reconciliationWarning.value?.contains("IllegalStateException") == true)
        repo.fetchTracksResult(reconcileAndNotify = true)
        assertEquals(2, attempts.get())
        assertNull(repo.reconciliationWarning.value)
    }

    @Test
    fun `L03_T5_saf_partial_or_blank_snapshot_never_prunes_local_memberships_in_room`() = runBlocking {
        val l1 = Track(id = "local_1", title = "One", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/1")
        val s1 = Track(id = "saf_1", title = "Saf", artist = "B", source = TrackSource.LOCAL, sourceId = "saf_root", filepath = "content://saf/1")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(l1), origin = "LOCAL").isSuccess)
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(s1), origin = "SAF").isSuccess)

        // Blank filepath / mismatched origin refused
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(l1.copy(filepath = "")), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = "LOCAL").isFailure)
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(s1), origin = "SAF", isFullSnapshot = true, expectedOrigin = "LOCAL").isFailure)
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(l1), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = null).isFailure)

        assertEquals(
            listOf("local_1"),
            db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL"),
        )
        assertEquals(
            listOf("saf_1"),
            db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "SAF"),
        )
    }

    @Test
    fun `L01_T1_and_L02_T1_real_mediastore_cursor_captures_staging_and_exact_duplicate_with_zero_writes`() = runBlocking {
        val app = ctx as Application
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_EXTERNAL_STORAGE,
        )
        val cols = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION,
            MediaStore.Audio.Media.IS_PODCAST,
            MediaStore.Audio.Media.IS_AUDIOBOOK,
            MediaStore.Audio.Media.IS_RECORDING,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.BUCKET_DISPLAY_NAME,
        )
        val cursor = MatrixCursor(cols).apply {
            addRow(arrayOf(1L, "Real Song", "Artist", "Album", 10L, 180_000L, 1, 2024, 5_000_000L, "audio/mpeg", "real.mp3", 100L, 0, 0, 0, 0, 0, 0, "Music/Pop/", "Pop"))
            addRow(arrayOf(1L, "Real Song", "Artist", "Album", 10L, 180_000L, 1, 2024, 5_000_000L, "audio/mpeg", "real.mp3", 100L, 0, 0, 0, 0, 0, 0, "Music/Pop/", "Pop"))
            addRow(arrayOf(99L, "Fixture", "Test", "Suite", 11L, 10_000L, 1, 2026, 20_000L, "audio/wav", "fix.wav", 101L, 0, 0, 0, 0, 0, 0, "Music/mpxhost/", "mpxhost"))
        }
        val primaryUri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val provider = object : android.content.ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: android.net.Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): android.database.Cursor = cursor
            override fun getType(uri: android.net.Uri): String? = null
            override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
            override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(primaryUri.authority, provider)

        val replayGainWrites = AtomicInteger(0)
        val notifyCount = AtomicInteger(0)
        val spyReplayGainDao = object : ReplayGainDao {
            override suspend fun getReplayGain(trackId: String): ReplayGainEntity? = null
            override suspend fun getAllReplayGains(): List<ReplayGainEntity> = emptyList()
            override suspend fun upsert(entity: ReplayGainEntity) { replayGainWrites.incrementAndGet() }
            override suspend fun upsertAll(entities: List<ReplayGainEntity>) { replayGainWrites.incrementAndGet() }
        }
        val repo = LocalMediaRepository(
            context = ctx,
            replayGainDao = spyReplayGainDao,
            importedTrackDao = db.trackDao(),
            libraryExclusionDao = db.libraryExclusionDao(),
            catalogListener = object : LocalCatalogListener {
                override fun isEnabled(): Boolean = true
                override suspend fun onCatalogRead(observation: LocalCatalogObservation) { notifyCount.incrementAndGet() }
            },
            musicLibraryRepository = musicRepo,
        )

        val snap = repo.readDiagnosticSnapshot()
        assertEquals(DiagnosticOrigin.MEDIASTORE_PRIMARY, snap.origin)
        assertEquals(DiagnosticCoverage.COMPLETE, snap.coverage)
        assertEquals(3, snap.rawRows.size)
        assertEquals(1, snap.visibleTrackCount)
        assertEquals(1, snap.stagingArtifactCount)
        assertTrue(snap.rawRows.any { it.trackId == "local_99" && it.discardReason == DiagnosticDiscardReason.TEST_STAGING_PATH && !it.visibleInCatalog })
        assertTrue(snap.rawRows.any { it.discardReason == DiagnosticDiscardReason.DUPLICATE_ALIAS && !it.visibleInCatalog })

        val ghost = GhostTrackProvenanceDiagnostics.diagnoseRawRows(snap.rawRows)
        assertEquals(1, ghost.stagingArtifactCount)
        assertEquals(1, ghost.exactDuplicateCount)
        assertEquals(0, replayGainWrites.get())
        assertEquals(0, notifyCount.get())
        assertTrue(db.trackDao().getTagEvidenceForSource(TagEvidencePolicy.MEDIASTORE_OWNER).isEmpty())
        assertNull(repo.playbackCatalogSnapshot())
    }

    @Test
    fun `R22_02_mediastore_cursor_closes_on_cancellation_and_missing_exclusion_dao_fails_closed`() = runBlocking {
        val app = ctx as Application
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_EXTERNAL_STORAGE,
        )
        // Null libraryExclusionDao MUST return ERROR (includesHiddenRows=false), never COMPLETE.
        val repoNoExclusion = LocalMediaRepository(context = ctx, libraryExclusionDao = null, importedTrackDao = db.trackDao())
        val deniedSnap = repoNoExclusion.readDiagnosticSnapshot()
        assertEquals(DiagnosticCoverage.ERROR, deniedSnap.coverage)
        assertFalse(deniedSnap.includesHiddenRows)
        assertFalse(deniedSnap.stagingVerifiable)

        // Real exclusion DAO present, cancel coroutine during cursor iteration -> cursor MUST close!
        val cols = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION,
            MediaStore.Audio.Media.IS_PODCAST,
            MediaStore.Audio.Media.IS_AUDIOBOOK,
            MediaStore.Audio.Media.IS_RECORDING,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.BUCKET_DISPLAY_NAME,
        )
        var cursorClosed = false
        val jobRef = java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Job?>()
        val spyCursor = object : android.database.CursorWrapper(
            MatrixCursor(cols).apply {
                addRow(arrayOf(1L, "A", "Art", "Alb", 1L, 1000L, 1, 2024, 100L, "audio/mpeg", "a.mp3", 1L, 0, 0, 0, 0, 0, 0, "Music/", "Music"))
                addRow(arrayOf(2L, "B", "Art", "Alb", 1L, 1000L, 2, 2024, 100L, "audio/mpeg", "b.mp3", 2L, 0, 0, 0, 0, 0, 0, "Music/", "Music"))
            },
        ) {
            override fun moveToNext(): Boolean {
                val moved = super.moveToNext()
                if (moved) {
                    jobRef.get()?.cancel()
                }
                return moved
            }

            override fun close() {
                cursorClosed = true
                super.close()
            }
        }
        val primaryUri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val provider = object : android.content.ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: android.net.Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): android.database.Cursor = spyCursor
            override fun getType(uri: android.net.Uri): String? = null
            override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
            override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(primaryUri.authority, provider)

        val repo = LocalMediaRepository(context = ctx, libraryExclusionDao = db.libraryExclusionDao(), importedTrackDao = db.trackDao())
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).async {
            repo.readDiagnosticSnapshot()
        }
        jobRef.set(job)
        var cancelled = false
        try {
            job.await()
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertTrue("MediaStore cursor must be closed on CancellationException", cursorClosed)
    }

    @Test
    fun `R22_02_saf_custom_root_exclusion_dao_failure_returns_error_and_staging_unverifiable`() = runBlocking {
        val prefs = MusicRootPreferences(ctx)
        val treeUri = android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ASafMusic")
        val sourceId = customRootSourceId(treeUri)
        assertTrue(prefs.setCustomRoot(treeUri, "SafMusic", sourceId))
        ctx.contentResolver.takePersistableUriPermission(
            treeUri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )

        db.trackDao().insertAll(
            listOf(
                org.michimusic.data.cache.CachedTrack(
                    id = "safroot_1",
                    title = "Hidden Track",
                    artist = "Art",
                    album = "Alb",
                    duration = 10_000L,
                    filepath = "content://saf/1",
                    sourceId = sourceId,
                ),
            ),
        )
        val failingExclusionDao = io.mockk.mockk<org.michimusic.data.cache.LibraryExclusionDao>()
        io.mockk.coEvery { failingExclusionDao.forSource(any()) } throws IllegalStateException("room failure")
        val repoErr = LocalMediaRepository(
            context = ctx,
            importedTrackDao = db.trackDao(),
            rootPreferences = prefs,
            libraryExclusionDao = failingExclusionDao,
        )
        val errSnap = repoErr.readDiagnosticSnapshot()
        assertEquals(DiagnosticOrigin.SAF_INDEX_CACHE, errSnap.origin)
        assertEquals(DiagnosticCoverage.ERROR, errSnap.coverage)
        assertFalse(errSnap.includesHiddenRows)
        assertFalse(errSnap.stagingVerifiable)
        assertEquals(0, errSnap.visibleTrackCount)

        // Healthy exclusion DAO -> SAF snapshot stays INDEX_ONLY_UNVERIFIED with stagingVerifiable=false.
        val repoOk = LocalMediaRepository(
            context = ctx,
            importedTrackDao = db.trackDao(),
            rootPreferences = prefs,
            libraryExclusionDao = db.libraryExclusionDao(),
        )
        val okSnap = repoOk.readDiagnosticSnapshot()
        assertEquals(DiagnosticOrigin.SAF_INDEX_CACHE, okSnap.origin)
        assertEquals(DiagnosticCoverage.PARTIAL, okSnap.coverage)
        assertTrue(okSnap.includesHiddenRows)
        assertFalse(okSnap.stagingVerifiable)
        assertEquals(0, okSnap.observedLiveRowCount)
        assertEquals(1, okSnap.indexOnlyUnverifiedRowCount)
    }

    @Test
    fun `R22_AUD_11_in_transaction_stillAuthorized_rolls_back_on_A_to_B_and_A_to_B_to_A`() = runBlocking {
        val prefs = MusicRootPreferences(ctx)
        assertTrue(prefs.saveRoot(MusicRoot.Default))
        val rootB = MusicRoot(
            treeUri = "content://com.android.externalstorage.documents/tree/primary%3AB",
            sourceId = "safroot_b",
            displayName = "B",
        )
        val oldT = Track(id = "local_old", title = "Old", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/old")
        val liveT = Track(id = "local_live", title = "Live", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/live")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(oldT, liveT), origin = "LOCAL").isSuccess)

        val stampA1 = prefs.currentRootStamp()
        val checks = AtomicInteger(0)
        // First 2 checks pass (entry + gate + txn start); flip root A->B->A right before prune diff!
        val result = musicRepo.reconcileLocalLibraryTracks(
            tracks = listOf(oldT),
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            origin = "LOCAL",
            isFullSnapshot = true,
            expectedOrigin = "LOCAL",
            stillAuthorized = {
                val n = checks.incrementAndGet()
                if (n == 4) {
                    prefs.saveRoot(rootB)
                    prefs.saveRoot(MusicRoot.Default)
                }
                prefs.currentRootStamp() == stampA1
            },
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
        assertEquals(
            setOf("local_old", "local_live"),
            db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet(),
        )
    }

    @Test
    fun `R22_AUD_11_two_coroutine_barrier_inside_transaction_rolls_back_A_to_B_and_A_to_B_to_A`() = runBlocking {
        val prefs = MusicRootPreferences(ctx)
        val rootB = MusicRoot(
            treeUri = "content://com.android.externalstorage.documents/tree/primary%3AB",
            sourceId = "safroot_b",
            displayName = "B",
        )
        val oldT = Track(id = "local_old", title = "Old", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/old")
        val liveT = Track(id = "local_live", title = "Live", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/live")
        assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(oldT, liveT), origin = "LOCAL").isSuccess)

        suspend fun runBarrierCase(label: String, flipRoot: () -> Unit) {
            assertTrue(prefs.saveRoot(MusicRoot.Default))
            val stampA1 = prefs.currentRootStamp()
            val enteredTxn = java.util.concurrent.CountDownLatch(1)
            val releaseTxn = java.util.concurrent.CountDownLatch(1)
            val checks = AtomicInteger(0)
            val realMembershipDao = db.libraryMembershipDao()
            // Fire the barrier on the 4th stillAuthorized() invocation, which is `before_prune_diff`
            // strictly INSIDE Room's real SQLite @Transaction (1=entry, 2=commitGate, 3=txn_start, 4=before_prune_diff).
            val reconcileJob = async(kotlinx.coroutines.Dispatchers.Default) {
                musicRepo.reconcileLocalLibraryTracks(
                    tracks = listOf(oldT),
                    libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                    origin = "LOCAL",
                    isFullSnapshot = true,
                    expectedOrigin = "LOCAL",
                    stillAuthorized = {
                        val n = checks.incrementAndGet()
                        if (n == 4) {
                            enteredTxn.countDown()
                            assertTrue("$label barrier timed out", releaseTxn.await(5, java.util.concurrent.TimeUnit.SECONDS))
                        }
                        prefs.currentRootStamp() == stampA1
                    },
                )
            }
            assertTrue(
                "$label never entered inside @Transaction",
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    enteredTxn.await(5, java.util.concurrent.TimeUnit.SECONDS)
                },
            )
            flipRoot()
            releaseTxn.countDown()
            val outcome = kotlinx.coroutines.withTimeout(10_000L) { reconcileJob.await() }
            assertTrue("$label must fail with revocation", outcome.isFailure)
            assertTrue("$label must throw ReconciliationAuthorizationRevokedException", outcome.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertEquals(
                "$label must preserve all memberships",
                setOf("local_old", "local_live"),
                realMembershipDao.getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet(),
            )
        }

        // Case 1: A -> B inside active @Transaction right before prune diff
        runBarrierCase("A->B") { prefs.saveRoot(rootB) }
        // Case 2: A -> B -> A inside active @Transaction (monotonic epoch must reject stale stamp!)
        runBarrierCase("A->B->A") {
            prefs.saveRoot(rootB)
            prefs.saveRoot(MusicRoot.Default)
        }
    }

    @Test
    fun `R22_AUD_11_MusicRootCommitGate_serializes_concurrent_saveRoot_and_pruning_without_deadlock`() = runBlocking {
        kotlinx.coroutines.withTimeout(10_000L) {
            val prefs = MusicRootPreferences(ctx)
            assertTrue(prefs.saveRoot(MusicRoot.Default))
            val stampA1 = prefs.currentRootStamp()
            val oldT = Track(id = "local_old", title = "Old", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/old")
            val liveT = Track(id = "local_live", title = "Live", artist = "A", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/live")
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(oldT, liveT), origin = "LOCAL").isSuccess)

            val rootEntered = CompletableDeferred<Unit>()
            val releaseRoot = CompletableDeferred<Unit>()
            val rootB = MusicRoot(
                treeUri = "content://com.android.externalstorage.documents/tree/primary%3AB",
                sourceId = "safroot_b",
                displayName = "B",
            )
            val rootSwitchJob = async(kotlinx.coroutines.Dispatchers.Default) {
                MusicRootCommitGate.withCommitLock {
                    rootEntered.complete(Unit)
                    releaseRoot.await()
                    prefs.saveRoot(rootB)
                }
            }
            rootEntered.await()
            val reconcileJob = async(kotlinx.coroutines.Dispatchers.Default) {
                musicRepo.reconcileLocalLibraryTracks(
                    tracks = listOf(oldT),
                    libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                    origin = "LOCAL",
                    isFullSnapshot = true,
                    expectedOrigin = "LOCAL",
                    stillAuthorized = { prefs.currentRootStamp() == stampA1 },
                )
            }
            releaseRoot.complete(Unit)
            rootSwitchJob.await()
            val outcome = reconcileJob.await()
            assertTrue(outcome.isFailure)
            assertTrue(outcome.exceptionOrNull() is ReconciliationAuthorizationRevokedException)
            assertEquals(
                setOf("local_old", "local_live"),
                db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet(),
            )
        }
    }
}
