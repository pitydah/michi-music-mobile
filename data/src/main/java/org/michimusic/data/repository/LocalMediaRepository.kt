package org.michimusic.data.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.michimusic.core.models.Album
import org.michimusic.core.models.Artist
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.core.metadata.MetadataCommittedLibraryChange
import org.michimusic.core.metadata.MetadataReadAccessPolicy
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.EmbeddedTagEvidence
import org.michimusic.data.cache.RecoveredSafGenre
import org.michimusic.data.cache.LibraryExclusionDao
import org.michimusic.data.cache.LibraryExclusionEntity
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.ReplayGainDao
import org.michimusic.data.cache.ReplayGainEntity
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.cache.toTrack
import org.michimusic.data.local.MediaQueryDispatcher
import org.michimusic.data.local.ReplayGainReader

open class LocalMediaRepository(
    private val context: Context? = null,
    private val replayGainDao: ReplayGainDao? = null,
    private val importedTrackDao: TrackDao? = null,
    private val rootPreferences: MusicRootPreferences? = null,
    private val libraryExclusionDao: LibraryExclusionDao? = null,
    private val catalogListener: LocalCatalogListener? = null,
    private val musicLibraryRepository: MusicLibraryRepository? = null,
) {

    private data class PendingTrack(val track: Track)

    companion object {
        private const val MAX_EMBEDDED_GENRE_READS_PER_QUERY = 32
        private const val CACHE_TTL_MS = 30_000L

        /** Android 13+ split audio permission; Android 12 still uses the storage grant. */
        private fun hasAudioPermission(context: Context): Boolean {
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        }
    }

    /** Position of the next batch across repeated foreground library refreshes. */
    private var nextGenreScanRow = 0
    @Volatile private var cachedTracks: List<Track>? = null
    // Cached coverage must not promote a partial SAF-only catalog into FULL.
    private var cachedCoverage = MediaCoverage.FULL
    private var cacheTime = 0L
    @Volatile private var cacheRootStamp: MusicRootStamp? = null
    private val cacheMutex = Mutex()
    private val reconcileMutex = Mutex()
    private val scanGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var pendingReconcileRetry = false
    private val _reconciliationWarning = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val reconciliationWarning: kotlinx.coroutines.flow.StateFlow<String?> = _reconciliationWarning

    private data class LocalFetchOutcome(
        val resolved: MediaResult<List<Track>>,
        val notification: LocalCatalogObservation?,
        val scannedRoot: MusicRoot?,
        val rawFullSnapshot: List<Track>?,
        val scannedStamp: MusicRootStamp?,
        val scannedGeneration: Long = 0L,
    )

    data class LocalAlbum(
        val album: Album,
        val tracks: List<Track>,
    )

    sealed interface MetadataCachePatch {
        data class Applied(
            val changedTrack: Track,
            val tracks: List<Track>,
            val albums: List<LocalAlbum>,
        ) : MetadataCachePatch
        /** The durable revision is already published; the in-memory cache is not stale. */
        data class Ignored(val reason: String) : MetadataCachePatch
        data object CacheUnavailable : MetadataCachePatch
        data class Refused(val reason: String) : MetadataCachePatch
    }

    open suspend fun loadArtists(): List<Pair<Artist, List<LocalAlbum>>> =
        artistsFromAlbums(loadAlbums())

    /**
     * Legacy list API kept for callers and test doubles that override [loadTracks]; the
     * typed path used by the UI is [fetchAlbumsResult], which never loses the failure.
     */
    open suspend fun loadAlbums(): List<LocalAlbum> = groupAlbums(loadTracks())

    /**
     * Typed variant: a denied permission or a failed MediaStore query must reach the UI
     * as such, never as an empty album list.
     */
    open suspend fun fetchAlbumsResult(): MediaResult<List<LocalAlbum>> =
        when (val tracks = fetchTracksResult()) {
            is MediaResult.Success -> MediaResult.Success(groupAlbums(tracks.data), tracks.coverage)
            is MediaResult.PermissionDenied -> MediaResult.PermissionDenied
            is MediaResult.QueryFailed -> tracks
        }

    internal fun groupAlbums(tracks: List<Track>): List<LocalAlbum> =
        groupAlbumsFromTracks(tracks)

    open suspend fun fetchTracksResult(): MediaResult<List<Track>> =
        fetchTracksResult(reconcileAndNotify = true)

    /**
     * Strictly read-only pre-filter diagnostic snapshot (OMEGA R2.2 LIB-01 / LIB-02).
     * Never writes Room, tag evidence, ReplayGain, `nextGenreScanRow`, operational cache
     * (`cachedTracks`/`cacheRootStamp`/`cachedCoverage`/`cacheTime`), reconciliation warnings,
     * or catalog callbacks. Never invokes `SafMediaRepository.indexTree`.
     */
    open suspend fun readDiagnosticSnapshot(): LibraryDiagnosticSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val stamp = playbackRootStamp()
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        val ownerLibraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
        val sourceId = if (root.isDefault) DEFAULT_LOCAL_CATALOG_SOURCE else root.sourceId.orEmpty()
        val ctx = context ?: return@withContext LibraryDiagnosticSnapshot(
            origin = if (root.isDefault) DiagnosticOrigin.MEDIASTORE_PRIMARY else DiagnosticOrigin.SAF_INDEX_CACHE,
            ownerLibraryId = ownerLibraryId,
            sourceId = sourceId,
            rootStamp = stamp,
            isDefaultRoot = root.isDefault,
            coverage = DiagnosticCoverage.EMPTY,
            includesHiddenRows = false,
            capturedAtMs = now,
            rawRows = emptyList(),
            visibleTrackCount = 0,
            stagingVerifiable = false,
            observedCursorRowCount = 0,
        )
        if (!root.isDefault) {
            return@withContext readDiagnosticSnapshotFromCustomRoot(ctx, root, stamp, ownerLibraryId, now)
        }
        if (!hasAudioPermission(ctx)) {
            return@withContext LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = true,
                coverage = DiagnosticCoverage.PERMISSION_DENIED,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        }
        readDiagnosticSnapshotFromDefaultRoot(ctx, root, stamp, ownerLibraryId, sourceId, now)
    }

    private suspend fun readDiagnosticSnapshotFromDefaultRoot(
        ctx: Context,
        root: MusicRoot,
        stamp: MusicRootStamp,
        ownerLibraryId: String,
        sourceId: String,
        now: Long,
    ): LibraryDiagnosticSnapshot {
        // R22-02: Fetch exclusions BEFORE opening the MediaStore cursor so a coroutine
        // cancellation never leaks an open cursor. A missing or failing exclusion DAO
        // fails closed (ERROR, includesHiddenRows=false) rather than exposing hidden tracks.
        val visibilitySource = libraryVisibilitySource(root)
        val exclusionDao = libraryExclusionDao ?: return LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
            ownerLibraryId = ownerLibraryId,
            sourceId = sourceId,
            rootStamp = stamp,
            isDefaultRoot = true,
            coverage = DiagnosticCoverage.ERROR,
            includesHiddenRows = false,
            capturedAtMs = now,
            rawRows = emptyList(),
            visibleTrackCount = 0,
            errorSimpleName = "ExclusionDaoUnavailable",
            stagingVerifiable = false,
            observedCursorRowCount = 0,
        )
        val excluded = try {
            exclusionDao.forSource(visibilitySource).associateBy { it.trackId }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (err: Exception) {
            return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = true,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = err.javaClass.simpleName,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        }

        val primaryAudio = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val baseColumns = arrayOf(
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
        val queryResult = MediaQueryDispatcher(
            ctx.contentResolver,
            primaryAudio,
        )
            .withColumns(*baseColumns)
            .setSelection(mediaStoreMusicRootSelection(MediaStore.Audio.Media.RELATIVE_PATH))
            .addArgs(*MUSIC_ROOT_QUERY_ARGS)
            .setSortOrder(MediaStore.Audio.Media.TITLE + " ASC")
            .dispatchWithResult()

        val cursor = when (queryResult) {
            is MediaResult.Success -> queryResult.data ?: return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = true,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = "NullCursor",
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
            is MediaResult.PermissionDenied -> return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = true,
                coverage = DiagnosticCoverage.PERMISSION_DENIED,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
            is MediaResult.QueryFailed -> return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = true,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = queryResult.cause.javaClass.simpleName,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        }

        val rawRows = ArrayList<DiagnosticRawRow>()
        val seenCanonicalAliases = HashSet<String>()
        var visibleCount = 0
        var partialDueToMissingId = false
        var rowIndex = 0
        try {
            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val trackCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                val yearCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val displayNameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val ringtoneCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_RINGTONE)
                val alarmCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_ALARM)
                val notificationCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_NOTIFICATION)
                val podcastCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_PODCAST)
                val audiobookCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_AUDIOBOOK)
                val recordingCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_RECORDING)
                val relativePathCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
                val bucketCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.BUCKET_DISPLAY_NAME)

                while (c.moveToNext()) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val currentRowIndex = rowIndex++
                    val id = c.getString(idCol)
                    val isUnsignedNumericId = !id.isNullOrEmpty() && id.all { it in '0'..'9' }
                    val numericId = if (isUnsignedNumericId) id?.toLongOrNull() else null
                    if (numericId == null) {
                        partialDueToMissingId = true
                        continue
                    }
                    val relativePath = c.getString(relativePathCol)
                    val bucketDisplayName = c.getString(bucketCol)
                    val isRecording = c.getInt(recordingCol) == 1
                    val title = c.getString(titleCol)
                    val artist = c.getString(artistCol)
                    val album = c.getString(albumCol)
                    val duration = c.getLong(durCol).coerceAtLeast(0L)
                    val albumId = c.getString(albumIdCol) ?: ""
                    val trackId = "local_$id"
                    val contentUri = android.content.ContentUris.withAppendedId(
                        primaryAudio,
                        numericId,
                    ).toString()
                    val track = Track(
                        id = trackId,
                        title = title?.takeIf { it.isNotBlank() } ?: "Unknown",
                        artist = artist?.takeIf { it.isNotBlank() } ?: "Unknown",
                        album = album?.takeIf { it.isNotBlank() } ?: "Unknown",
                        albumId = albumId,
                        duration = duration,
                        filepath = contentUri,
                        trackNumber = c.getInt(trackCol).coerceAtLeast(0),
                        year = c.getInt(yearCol).coerceAtLeast(0),
                        size = c.getLong(sizeCol).coerceAtLeast(0L),
                        format = (c.getString(mimeCol) ?: "").substringAfterLast("/"),
                        coverId = albumId,
                        dateAdded = if (dateCol >= 0) c.getLong(dateCol) else 0L,
                        source = TrackSource.LOCAL,
                        sourceMimeType = c.getString(mimeCol).orEmpty(),
                        sourceFileExtension = sourceFileExtension(c.getString(displayNameCol)),
                    )

                    val discardReason = when {
                        !isRealTrack(
                            isRingtone = c.getInt(ringtoneCol) == 1,
                            isAlarm = c.getInt(alarmCol) == 1,
                            isNotification = c.getInt(notificationCol) == 1,
                            isPodcast = c.getInt(podcastCol) == 1,
                            isAudiobook = c.getInt(audiobookCol) == 1,
                        ) -> DiagnosticDiscardReason.NON_REAL_TRACK_TYPE
                        !isInsideMusicRoot(relativePath) -> DiagnosticDiscardReason.OUTSIDE_MUSIC_ROOT
                        isNonMusicAudio(isRecording, relativePath, bucketDisplayName) ->
                            DiagnosticDiscardReason.NON_MUSIC_AUDIO
                        isExcludedTestStagingPath(relativePath, bucketDisplayName) ->
                            DiagnosticDiscardReason.TEST_STAGING_PATH
                        isLikelyNonMusicGenericAudio(title, artist, album, relativePath, bucketDisplayName, duration) ->
                            DiagnosticDiscardReason.LIKELY_NON_MUSIC_GENERIC
                        !seenCanonicalAliases.add(canonicalTrackAliasKey(track)) ->
                            DiagnosticDiscardReason.DUPLICATE_ALIAS
                        isLibraryTrackHidden(excluded[trackId], visibilitySource, track) ->
                            DiagnosticDiscardReason.USER_EXCLUDED
                        else -> DiagnosticDiscardReason.NONE
                    }
                    val visible = discardReason == DiagnosticDiscardReason.NONE
                    if (visible) visibleCount++

                    rawRows += DiagnosticRawRow(
                        rowIndex = currentRowIndex,
                        origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                        ownerLibraryId = ownerLibraryId,
                        sourceId = sourceId,
                        trackId = trackId,
                        uri = contentUri,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationMs = duration,
                        relativePath = relativePath,
                        bucketDisplayName = bucketDisplayName,
                        discardReason = discardReason,
                        visibleInCatalog = visible,
                        accessState = DiagnosticAccessState.OBSERVED,
                        track = track,
                    )
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (err: Exception) {
            return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = true,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = err.javaClass.simpleName,
                stagingVerifiable = false,
                observedCursorRowCount = rowIndex,
            )
        }

        val rootChanged = stamp != playbackRootStamp()
        val coverage = when {
            rootChanged || partialDueToMissingId -> DiagnosticCoverage.PARTIAL
            rawRows.isEmpty() -> DiagnosticCoverage.EMPTY
            else -> DiagnosticCoverage.COMPLETE
        }
        val hasPathEvidence = rawRows.isEmpty() ||
            rawRows.all { it.relativePath != null || it.bucketDisplayName != null }
        val snapshot = LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
            ownerLibraryId = ownerLibraryId,
            sourceId = sourceId,
            rootStamp = stamp,
            isDefaultRoot = true,
            coverage = coverage,
            includesHiddenRows = true,
            capturedAtMs = now,
            rawRows = java.util.Collections.unmodifiableList(rawRows.toList()),
            visibleTrackCount = visibleCount,
            reconciliationWarning = if (rootChanged) "La biblioteca cambió durante la lectura diagnóstica" else null,
            stagingVerifiable = hasPathEvidence && !partialDueToMissingId && coverage in setOf(
                DiagnosticCoverage.COMPLETE,
                DiagnosticCoverage.PARTIAL,
                DiagnosticCoverage.EMPTY,
            ),
            observedCursorRowCount = rowIndex,
        )
        if (coverage == DiagnosticCoverage.COMPLETE && rawRows.isNotEmpty()) {
            snapshot.attachLiveMediaStoreProvenance(
                DiagnosticProvenanceProof(
                    evidenceDigest = LibraryReferenceReconciler.computeSnapshotEvidenceDigest(snapshot),
                    capturedAtMs = now,
                ),
            )
        }
        return snapshot
    }

    private suspend fun readDiagnosticSnapshotFromCustomRoot(
        ctx: Context,
        root: MusicRoot,
        stamp: MusicRootStamp,
        ownerLibraryId: String,
        now: Long,
    ): LibraryDiagnosticSnapshot {
        val treeUri = root.treeUri?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
            ?: return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                ownerLibraryId = ownerLibraryId,
                sourceId = root.sourceId.orEmpty(),
                rootStamp = stamp,
                isDefaultRoot = false,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = "InvalidTreeUri",
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        val sourceId = root.sourceId ?: customRootSourceId(treeUri)
        val hasGrant = ctx.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission
        }
        if (!hasGrant) {
            return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = false,
                coverage = DiagnosticCoverage.PERMISSION_DENIED,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        }
        val dao = importedTrackDao ?: return LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.SAF_INDEX_CACHE,
            ownerLibraryId = ownerLibraryId,
            sourceId = sourceId,
            rootStamp = stamp,
            isDefaultRoot = false,
            coverage = DiagnosticCoverage.UNKNOWN,
            includesHiddenRows = false,
            capturedAtMs = now,
            rawRows = emptyList(),
            visibleTrackCount = 0,
            stagingVerifiable = false,
            observedCursorRowCount = 0,
        )
        // R22-02: Parity with MediaStore — missing or failing exclusion DAO fails closed
        // (DiagnosticCoverage.ERROR, includesHiddenRows=false) so hidden songs are never
        // counted as visible.
        val visibilitySource = libraryVisibilitySource(root)
        val exclusionDao = libraryExclusionDao ?: return LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.SAF_INDEX_CACHE,
            ownerLibraryId = ownerLibraryId,
            sourceId = sourceId,
            rootStamp = stamp,
            isDefaultRoot = false,
            coverage = DiagnosticCoverage.ERROR,
            includesHiddenRows = false,
            capturedAtMs = now,
            rawRows = emptyList(),
            visibleTrackCount = 0,
            errorSimpleName = "ExclusionDaoUnavailable",
            stagingVerifiable = false,
            observedCursorRowCount = 0,
        )
        val excluded = try {
            exclusionDao.forSource(visibilitySource).associateBy { it.trackId }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (err: Exception) {
            return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = false,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = err.javaClass.simpleName,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        }
        val rows = try {
            dao.getTracksForSource(sourceId).first()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (err: Exception) {
            return LibraryDiagnosticSnapshot(
                origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                rootStamp = stamp,
                isDefaultRoot = false,
                coverage = DiagnosticCoverage.ERROR,
                includesHiddenRows = false,
                capturedAtMs = now,
                rawRows = emptyList(),
                visibleTrackCount = 0,
                errorSimpleName = err.javaClass.simpleName,
                stagingVerifiable = false,
                observedCursorRowCount = 0,
            )
        }
        val seenCanonicalAliases = HashSet<String>()
        var visibleCount = 0
        val rawRows = ArrayList<DiagnosticRawRow>(rows.size)
        for ((idx, row) in rows.withIndex()) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val track = row.toTrack()
            val discardReason = when {
                isLikelyNonMusicGenericAudio(track.title, track.artist, track.album, null, null, track.duration) ->
                    DiagnosticDiscardReason.LIKELY_NON_MUSIC_GENERIC
                !seenCanonicalAliases.add(canonicalTrackAliasKey(track)) ->
                    DiagnosticDiscardReason.DUPLICATE_ALIAS
                isLibraryTrackHidden(excluded[track.id], visibilitySource, track) ->
                    DiagnosticDiscardReason.USER_EXCLUDED
                else -> DiagnosticDiscardReason.NONE
            }
            val visible = discardReason == DiagnosticDiscardReason.NONE
            if (visible) visibleCount++
            rawRows += DiagnosticRawRow(
                rowIndex = idx,
                origin = DiagnosticOrigin.SAF_INDEX_CACHE,
                ownerLibraryId = ownerLibraryId,
                sourceId = sourceId,
                trackId = track.id,
                uri = track.filepath,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.duration,
                relativePath = null,
                bucketDisplayName = null,
                discardReason = discardReason,
                visibleInCatalog = visible,
                // SAF rows come from Room index cache; live document existence is never asserted.
                accessState = DiagnosticAccessState.INDEX_ONLY_UNVERIFIED,
                track = track,
            )
        }
        // Index cache never proves complete live filesystem coverage or staging paths.
        val rootChanged = stamp != playbackRootStamp()
        val coverage = when {
            rootChanged -> DiagnosticCoverage.PARTIAL
            rawRows.isEmpty() -> DiagnosticCoverage.EMPTY
            else -> DiagnosticCoverage.PARTIAL
        }
        return LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.SAF_INDEX_CACHE,
            ownerLibraryId = ownerLibraryId,
            sourceId = sourceId,
            rootStamp = stamp,
            isDefaultRoot = false,
            coverage = coverage,
            includesHiddenRows = true,
            capturedAtMs = now,
            rawRows = java.util.Collections.unmodifiableList(rawRows.toList()),
            visibleTrackCount = visibleCount,
            reconciliationWarning = if (rootChanged) {
                "La biblioteca cambió durante la lectura diagnóstica"
            } else null,
            stagingVerifiable = false,
            observedCursorRowCount = 0,
        )
    }

    /** Side-effect-free read for diagnostics; delegates strictly to [readDiagnosticSnapshot]. */
    open suspend fun fetchTracksReadOnly(): MediaResult<List<Track>> {
        val snapshot = readDiagnosticSnapshot()
        return when (snapshot.coverage) {
            DiagnosticCoverage.PERMISSION_DENIED -> MediaResult.PermissionDenied
            DiagnosticCoverage.ERROR -> MediaResult.QueryFailed(
                IllegalStateException(snapshot.errorSimpleName ?: "DiagnosticReadFailed"),
            )
            DiagnosticCoverage.COMPLETE -> MediaResult.Success(
                snapshot.rawRows.filter { it.visibleInCatalog }.map { it.track },
                MediaCoverage.FULL,
            )
            DiagnosticCoverage.EMPTY -> MediaResult.Success(
                emptyList(),
                if (snapshot.isDefaultRoot) MediaCoverage.FULL else MediaCoverage.SAF_ONLY_QUERY_FAILED,
            )
            DiagnosticCoverage.PARTIAL, DiagnosticCoverage.UNKNOWN -> MediaResult.Success(
                snapshot.rawRows.filter { it.visibleInCatalog }.map { it.track },
                MediaCoverage.SAF_ONLY_QUERY_FAILED,
            )
        }
    }

    suspend fun fetchTracksResult(reconcileAndNotify: Boolean): MediaResult<List<Track>> {
        // Construct only one notification from an actual fresh query; callback is invoked
        // AFTER cacheMutex releases, never during MediaStore/SAF traversal or composition.
        val (resolved, notification, scannedRoot, rawFullSnapshot, scannedStamp, scannedGeneration) = cacheMutex.withLock {
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val stamp = playbackRootStamp()
                val cached = cachedTracks
                if (cached != null && cacheRootStamp == stamp && now - cacheTime < CACHE_TTL_MS &&
                    !(reconcileAndNotify && pendingReconcileRetry)
                ) {
                    return@withContext LocalFetchOutcome(MediaResult.Success(cached, cachedCoverage), null, null, null, null, 0L)
                }
                val generation = scanGeneration.incrementAndGet()
                val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
                val query = queryTracksResult()
                if (query is MediaResult.Success) {
                    val source = libraryVisibilitySource(root)
                    val excluded = libraryExclusionDao?.forSource(source)
                        ?.associateBy { it.trackId }.orEmpty()
                    val deduped = deduplicateCatalogAliases(query.data)
                    val visible = deduped.filterNot { track ->
                        isLibraryTrackHidden(excluded[track.id], source, track)
                    }
                    if (stamp != playbackRootStamp() || generation != scanGeneration.get()) {
                        return@withContext LocalFetchOutcome(
                            MediaResult.QueryFailed(IllegalStateException("La biblioteca cambió durante la lectura")),
                            null,
                            null,
                            null,
                            null,
                            0L,
                        )
                    }
                    cachedTracks = visible
                    cacheRootStamp = stamp
                    cachedCoverage = query.coverage
                    cacheTime = now
                    val isCurrentFullRoot = query.coverage == MediaCoverage.FULL &&
                        root == (rootPreferences?.currentRoot() ?: MusicRoot.Default)
                    if (reconcileAndNotify && isCurrentFullRoot && musicLibraryRepository != null) {
                        pendingReconcileRetry = true
                    }
                    val event = if (isCurrentFullRoot && catalogListener?.isEnabled() == true) {
                        val rows = LocalCatalogProjection.fromTracks(deduped)
                        LocalCatalogObservation(
                            if (root.isDefault) DEFAULT_LOCAL_CATALOG_SOURCE else root.sourceId.orEmpty(),
                            rows,
                        )
                    } else null
                    LocalFetchOutcome(
                        resolved = MediaResult.Success(visible, query.coverage),
                        notification = event,
                        scannedRoot = if (isCurrentFullRoot) root else null,
                        rawFullSnapshot = if (isCurrentFullRoot) deduped else null,
                        scannedStamp = if (isCurrentFullRoot) stamp else null,
                        scannedGeneration = if (isCurrentFullRoot) generation else 0L,
                    )
                } else {
                    cachedTracks = null
                    cacheRootStamp = null
                    LocalFetchOutcome(query, null, null, null, null, 0L)
                }
            }
        }
        val activeRoot = rootPreferences?.currentRoot() ?: MusicRoot.Default
        val activeSourceId = if (activeRoot.isDefault) DEFAULT_LOCAL_CATALOG_SOURCE else activeRoot.sourceId.orEmpty()
        fun isStillAuthorized(): Boolean {
            if (scannedRoot == null || scannedStamp == null || scannedGeneration <= 0L) return false
            val currentRoot = rootPreferences?.currentRoot() ?: MusicRoot.Default
            return scanGeneration.get() == scannedGeneration &&
                playbackRootStamp() == scannedStamp &&
                currentRoot == scannedRoot
        }
        // F01 / LIB-03: Serialize reconciliation outside cacheMutex and revalidate generation +
        // root stamp (including ABA A->B->A) immediately before commit and before publishing
        // warnings or notifications.
        if (reconcileAndNotify &&
            musicLibraryRepository != null &&
            resolved is MediaResult.Success &&
            resolved.coverage == MediaCoverage.FULL &&
            rawFullSnapshot != null &&
            isStillAuthorized()
        ) {
            reconcileMutex.withLock {
                if (!isStillAuthorized()) return@withLock
                val currentSourceId = if (scannedRoot!!.isDefault) {
                    DEFAULT_LOCAL_CATALOG_SOURCE
                } else {
                    scannedRoot.sourceId.orEmpty()
                }
                val isDefaultLocal = scannedRoot.isDefault &&
                    (rootPreferences?.currentRoot() ?: MusicRoot.Default).isDefault
                val isSafOrigin = !isDefaultLocal ||
                    currentSourceId == "saf_root" ||
                    currentSourceId.startsWith("safroot_") ||
                    currentSourceId.startsWith("saf_")
                val origin = if (isSafOrigin) "SAF" else "LOCAL"
                val safeFullSnapshot = isDefaultLocal && !isSafOrigin && rawFullSnapshot.isNotEmpty()
                try {
                    musicLibraryRepository.reconcileLocalLibraryTracks(
                        tracks = rawFullSnapshot,
                        libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                        origin = origin,
                        isFullSnapshot = safeFullSnapshot,
                        expectedOrigin = if (safeFullSnapshot) "LOCAL" else null,
                        stillAuthorized = ::isStillAuthorized,
                    ).onSuccess {
                        if (isStillAuthorized()) {
                            pendingReconcileRetry = false
                            _reconciliationWarning.value = null
                        }
                    }.onFailure { error ->
                        if (isStillAuthorized() && error !is ReconciliationAuthorizationRevokedException) {
                            pendingReconcileRetry = true
                            val reason = error.javaClass.simpleName
                            _reconciliationWarning.value = "Reconciliación local incompleta ($reason)"
                            android.util.Log.w("LocalMediaRepository", "Local library reconciliation failed: $reason")
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (revoked: ReconciliationAuthorizationRevokedException) {
                    // Authority changed before commit: abort cleanly without marking retry loop.
                    android.util.Log.d("LocalMediaRepository", "Local reconciliation aborted: ${revoked.message}")
                } catch (error: Exception) {
                    if (isStillAuthorized()) {
                        pendingReconcileRetry = true
                        val reason = error.javaClass.simpleName
                        _reconciliationWarning.value = "Reconciliación local incompleta ($reason)"
                        android.util.Log.w("LocalMediaRepository", "Local library reconciliation failed: $reason")
                    }
                }
            }
        }
        if (reconcileAndNotify &&
            notification != null &&
            activeSourceId == notification.sourceId &&
            isStillAuthorized()
        ) {
            try { catalogListener?.onCatalogRead(notification) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* library load succeeds even when optional scheduling fails */ }
        }
        return resolved
    }

    open suspend fun loadTracks(): List<Track> {
        return when (val result = fetchTracksResult()) {
            is MediaResult.Success -> result.data
            is MediaResult.PermissionDenied -> emptyList()
            is MediaResult.QueryFailed -> emptyList()
        }
    }

    private fun playbackRootStamp(): MusicRootStamp =
        rootPreferences?.currentRootStamp() ?: MusicRootStamp("device_music_root", 0L)

    /** Read existing catalog evidence only. Never trigger a provider scan on a play tap. */
    suspend fun playbackCatalogSnapshot(): List<Track>? = cacheMutex.withLock {
        val stamp = playbackRootStamp()
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        if (cacheRootStamp != stamp || playbackRootStamp() != stamp) return@withLock null
        val ctx = context ?: return@withLock null
        val readable = if (root.isDefault) hasAudioPermission(ctx) else {
            val tree = root.treeUri?.let(android.net.Uri::parse) ?: return@withLock null
            ctx.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
        }
        if (!readable || playbackRootStamp() != stamp) null else cachedTracks
    }

    /** No scan, DAO call or provider query on the player thread. A changed root or
     * published cache reference revokes the earlier read. Permission was checked on IO.
     */
    fun playbackCatalogReferenceCurrent(expected: List<Track>): Boolean {
        val stamp = playbackRootStamp()
        return cacheRootStamp == stamp && cachedTracks === expected &&
            playbackRootStamp() == stamp && cachedTracks === expected
    }

    open suspend fun invalidateCache() {
        cacheMutex.withLock {
            scanGeneration.incrementAndGet()
            pendingReconcileRetry = false
            cachedTracks = null
            cacheRootStamp = null
            cachedCoverage = MediaCoverage.FULL
        }
    }

    /**
     * Durable revision for one already committed row. Search uses it to ignore
     * a replayed or stale notification without rescanning the provider.
     */
    suspend fun metadataRevisionFor(sourceId: String, trackId: String): Long? =
        importedTrackDao?.getTrackBySource(sourceId, trackId)?.metadataRevision

    /**
     * Patches one already-loaded local row after an exact metadata commit.
     * It never queries MediaStore and never upgrades incomplete cache coverage.
     */
    open suspend fun applyMetadataCommittedChange(
        change: MetadataCommittedLibraryChange,
    ): MetadataCachePatch = cacheMutex.withLock {
        // The marker and the durable revision are the publication authority. A
        // repository without an index cannot prove either one, so it must not
        // patch the cache from a notification alone.
        val dao = importedTrackDao
            ?: return@withLock MetadataCachePatch.Refused("DURABLE_EVIDENCE_UNAVAILABLE")
        val marker = try {
            dao.getAppliedMetadataTransaction(change.transactionId)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withLock MetadataCachePatch.Refused("DURABLE_EVIDENCE_UNAVAILABLE")
        }
        val durableRevision = try {
            dao.getTrackBySource(change.sourceId, change.trackId)?.metadataRevision
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withLock MetadataCachePatch.Refused("DURABLE_EVIDENCE_UNAVAILABLE")
        }
        when (val decision = MetadataLibraryPublicationGate.evaluate(
            change, marker, durableRevision,
        )) {
            is MetadataLibraryPublicationGate.Decision.Ignore ->
                return@withLock MetadataCachePatch.Ignored(decision.reason)
            is MetadataLibraryPublicationGate.Decision.Refuse ->
                return@withLock MetadataCachePatch.Refused(decision.reason)
            MetadataLibraryPublicationGate.Decision.Apply -> Unit
        }
        val current = cachedTracks
            ?: return@withLock MetadataCachePatch.Ignored("CACHE_NOT_LOADED")
        val indices = current.indices.filter { index ->
            val track = current[index]
            val sourceMatches = track.sourceId == change.sourceId ||
                (track.sourceId.isBlank() &&
                    change.sourceId == MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID)
            sourceMatches && track.id == change.trackId && track.filepath == change.uri
        }
        if (indices.size != 1) {
            return@withLock MetadataCachePatch.Refused("TARGET_NOT_UNIQUE")
        }
        val index = indices.single()
        val projected = when (val result =
            MetadataCommittedTrackProjection.apply(current[index], change)
        ) {
            is MetadataCommittedTrackProjection.Result.Applied -> result.track
            is MetadataCommittedTrackProjection.Result.Refused ->
                return@withLock MetadataCachePatch.Refused(result.reason)
        }
        val updated = current.toMutableList().also { it[index] = projected }.toList()
        cachedTracks = updated
        MetadataCachePatch.Applied(projected, updated, groupAlbums(updated))
    }
    /**
     * Manual, cancelable recovery. Every 32-track page is a committed Room
     * transaction + synchronized cache receipt. A new explicit invocation
     * resumes from genres still missing; no worker or durable cursor is needed.
     * Previously confirmed pages remain valid if the user stops mid-run.
     */
    suspend fun recoverAllMissingGenres(
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): MediaResult<List<Track>> {
        val current = fetchTracksResult()
        if (current !is MediaResult.Success) return current
        val ctx = context ?: return current
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        val owner = if (root.isDefault) TagEvidencePolicy.MEDIASTORE_OWNER
            else root.sourceId ?: libraryVisibilitySource(root)
        val original = current.data
        val pending = original.map {
            GenreMetadataMerge.choose(null, it.genre, null).isBlank()
        }.toMutableList()
        val total = pending.count { it }
        if (total == 0) return current
        return withContext(Dispatchers.IO) {
            var snapshot = original
            var completed = 0
            var next = 0
            onProgress(0, total)
            while (completed < total) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val batch = GenreBackfill.nextBatch(pending, next, 32, total - completed)
                if (batch.indices.isEmpty()) break
                // Never allocate a whole-source evidence map for one manual page.
                val indexedEvidence: Map<String, EmbeddedTagEvidence> = if (root.isDefault) emptyMap()
                    else try {
                        val dao = importedTrackDao ?: throw IllegalStateException("Sin índice SAF")
                        dao.getTagEvidenceForTracks(owner, batch.indices.map { snapshot[it].id })
                            .associateBy { it.trackId }
                    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (failure: Exception) {
                        return@withContext MediaResult.QueryFailed(
                            IllegalStateException("Falló la lectura del índice SAF", failure))
                    }
                val proposals = HashMap<Int, Track>()
                val freshEvidence = ArrayList<EmbeddedTagEvidence>()
                val safUpdates = ArrayList<RecoveredSafGenre>()
                for (i in batch.indices) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val song = snapshot[i]
                    val uri = android.net.Uri.parse(song.filepath)
                    val sizeKey = if (root.isDefault) MediaStore.Audio.Media.SIZE
                        else android.provider.DocumentsContract.Document.COLUMN_SIZE
                    val modifiedKey = if (root.isDefault) MediaStore.Audio.Media.DATE_MODIFIED
                        else android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    fun stamp(): RecoveryDocumentStamp? = try {
                        ctx.contentResolver.query(uri, arrayOf(sizeKey, modifiedKey), null, null, null)
                            ?.use { cursor ->
                                if (!cursor.moveToFirst() || cursor.isNull(0) || cursor.isNull(1)) null
                                else RecoveryDocumentStamp(cursor.getLong(0), cursor.getLong(1))
                            }
                    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (_: Exception) { null }
                    val before = stamp()
                    val fields = if (before != null) UriEmbeddedTags.read(ctx, uri) else null
                    val after = if (fields != null) stamp() else null
                    val trusted = RecoveryFingerprintPolicy.isCurrent(
                        owner, song.id, song.size, before, after,
                        indexedEvidence[song.id], root.isDefault,
                    )
                    val values = TagGenreBounds.safeValues(fields)
                    val genre = if (trusted && !values.isNullOrEmpty())
                        GenreMetadataMerge.choose(values.joinToString("; "), null, null) else ""
                    if (genre.isNotBlank() && fields != null) {
                        proposals[i] = song.copy(genre = genre, genreValues = values.orEmpty())
                        if (!root.isDefault) {
                            safUpdates.add(RecoveredSafGenre(
                                owner, song.id, song.filepath, song.size, genre, before!!.modifiedAt))
                        }
                        freshEvidence.add(TagEvidencePolicy.record(
                            owner, song.id, song.size, before!!.modifiedAt, fields))
                    }
                }
                // Atomic unit of progress is ONE page: never advertise it as done
                // until its source-owned Room transaction and cache receipt agree.
                val pageResult = cacheMutex.withLock {
                    if (cachedTracks !== snapshot ||
                        (rootPreferences?.currentRoot() ?: MusicRoot.Default) != root) {
                        return@withLock MediaResult.QueryFailed(
                            IllegalStateException("La biblioteca cambió durante la recuperación"))
                    }
                    try {
                        val applied = importedTrackDao?.persistRecoveredGenres(freshEvidence, safUpdates)
                            ?: if (root.isDefault) emptySet() else throw IllegalStateException(
                                "No está disponible el índice SAF para confirmar la página")
                        val confirmed = RecoveryPageCommitPolicy.apply(
                            snapshot, proposals, applied, owner, root.isDefault)
                        cachedTracks = confirmed
                        cacheTime = System.currentTimeMillis()
                        MediaResult.Success(confirmed, current.coverage)
                    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (error: Exception) { MediaResult.QueryFailed(error) }
                }
                if (pageResult !is MediaResult.Success) return@withContext pageResult
                snapshot = pageResult.data
                for (i in batch.indices) pending[i] = false
                completed += batch.indices.size
                next = batch.nextCursor
                onProgress(completed, total)
                kotlinx.coroutines.yield()
            }
            MediaResult.Success(snapshot, current.coverage)
        }
    }

    /**
     * Explicit, READ-ONLY comparison of existing provider/cache genre with embedded tags.
     * A tap verifies up to 128 tracks; subsequent taps advance by [startOffset].
     * No genre mutations, automatic classification, background workers or full-file hashes.
     * The existing fetchTracksResult may still perform its normal foreground cache refresh.
     */
    suspend fun verifyExistingGenres(
        startOffset: Int = 0,
        expectedSnapshotToken: String? = null,
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): MediaResult<ExistingGenreVerificationReport> {
        val current = fetchTracksResult()
        if (current !is MediaResult.Success) return when (current) {
            MediaResult.PermissionDenied -> MediaResult.PermissionDenied
            is MediaResult.QueryFailed -> current
            else -> MediaResult.QueryFailed(IllegalStateException("Biblioteca no disponible"))
        }
        val ctx = context ?: return MediaResult.QueryFailed(
            IllegalStateException("Biblioteca local no disponible"))
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        val owner = if (root.isDefault) TagEvidencePolicy.MEDIASTORE_OWNER
            else root.sourceId ?: libraryVisibilitySource(root)
        return withContext(Dispatchers.IO) {
            // Even the O(library-size) in-memory eligibility filter stays off Main.
            val eligible = current.data.filter { song ->
                song.filepath.isNotBlank() &&
                    GenreMetadataMerge.choose(null, song.genre, null).isNotBlank()
            }
            val snapshotToken = ExistingGenreVerificationPolicy.snapshotToken(owner, eligible)
            // Offset alone is unsafe. Refuse negative, out-of-range or stale cursors.
            val start = ExistingGenreVerificationPolicy.continuationStart(
                startOffset, eligible.size, snapshotToken, expectedSnapshotToken)
                ?: return@withContext MediaResult.QueryFailed(
                    IllegalStateException("El cursor o catálogo cambió; reinicia la verificación"))
            val page = eligible.subList(start,
                minOf(start + ExistingGenreVerificationPolicy.PAGE_SIZE, eligible.size))
            val indexed = if (root.isDefault) emptyMap() else try {
                val dao = importedTrackDao ?: throw IllegalStateException("Sin índice SAF")
                dao.getTagEvidenceForTracks(owner, page.map { it.id })
                    .associateBy { it.trackId }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) {
                return@withContext MediaResult.QueryFailed(failure)
            }
            var matching = 0
            var differing = 0
            var noGenre = 0
            var unreadable = 0
            var permissionDenied = 0
            var unverifiable = 0
            val differences = ArrayList<ExistingGenreDifference>()
            onProgress(0, page.size)
            for ((position, song) in page.withIndex()) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if ((rootPreferences?.currentRoot() ?: MusicRoot.Default) != root)
                    return@withContext MediaResult.QueryFailed(
                        IllegalStateException("La biblioteca cambió durante la verificación"))
                val uri = android.net.Uri.parse(song.filepath)
                val sizeColumn = if (root.isDefault) MediaStore.Audio.Media.SIZE
                    else android.provider.DocumentsContract.Document.COLUMN_SIZE
                val modifiedColumn = if (root.isDefault) MediaStore.Audio.Media.DATE_MODIFIED
                    else android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
                fun stamp(): RecoveryDocumentStamp? = try {
                    ctx.contentResolver.query(uri, arrayOf(sizeColumn, modifiedColumn), null, null, null)
                        ?.use { cursor ->
                            if (!cursor.moveToFirst() || cursor.isNull(0) || cursor.isNull(1)) null
                            else RecoveryDocumentStamp(cursor.getLong(0), cursor.getLong(1))
                        }
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (_: Exception) { null }
                val before = stamp()
                val outcome = if (before == null) EmbeddedTagReadResult.Unverifiable
                    else UriEmbeddedTags.readDetailed(ctx, uri)
                val fields = EmbeddedTagReadPolicy.fieldsOrNull(outcome)
                val after = if (fields != null) stamp() else null
                val trusted = RecoveryFingerprintPolicy.isCurrent(
                    owner, song.id, song.size, before, after, indexed[song.id], root.isDefault)
                when {
                    outcome == EmbeddedTagReadResult.PermissionDenied -> {
                        unreadable++
                        permissionDenied++
                    }
                    outcome == EmbeddedTagReadResult.ReadFailed -> unreadable++
                    outcome == EmbeddedTagReadResult.Unverifiable -> unverifiable++
                    !trusted -> unverifiable++
                    outcome is EmbeddedTagReadResult.NoGenreTag -> noGenre++
                    outcome is EmbeddedTagReadResult.Parsed ->
                        when (ExistingGenreVerificationPolicy.compare(song.genre, fields)) {
                            ExistingGenreComparison.MATCH -> matching++
                            ExistingGenreComparison.DIFFERENT -> {
                                differing++
                                if (differences.size < ExistingGenreVerificationPolicy.MAX_VISIBLE_DIFFERENCES) {
                                    differences.add(ExistingGenreDifference(
                                        song.id, song.title, song.genre, outcome.fields.genre.orEmpty()))
                                }
                            }
                            ExistingGenreComparison.NO_EMBEDDED_GENRE -> noGenre++
                            ExistingGenreComparison.READ_FAILED -> unreadable++
                        }
                }
                if ((position + 1) % 8 == 0 || position + 1 == page.size)
                    onProgress(position + 1, page.size)
                if ((position + 1) % 16 == 0) kotlinx.coroutines.yield()
            }
            if ((rootPreferences?.currentRoot() ?: MusicRoot.Default) != root ||
                !cacheMutex.withLock { cachedTracks === current.data }) {
                return@withContext MediaResult.QueryFailed(
                    IllegalStateException("La biblioteca cambió durante la verificación"))
            }
            MediaResult.Success(ExistingGenreVerificationReport(
                examined = page.size,
                candidates = eligible.size,
                nextOffset = (start + page.size).takeIf { it < eligible.size },
                snapshotToken = snapshotToken,
                matching = matching,
                differing = differing,
                withoutEmbeddedGenre = noGenre,
                unreadable = unreadable,
                permissionDenied = permissionDenied,
                unverifiable = unverifiable,
                differences = differences,
            ), current.coverage)
        }
    }

    /** Explicit catalog command: no file system API is called by either mutation. */
    suspend fun hideFromCurrentLibrary(
        trackId: String,
        expectedUri: String,
        expectedFingerprint: String? = null,
    ): LocalVisibilityResult {
        val dao = libraryExclusionDao
            ?: return LocalVisibilityResult.Rejected("El registro de exclusiones no está disponible.")
        if (trackId.isBlank() || expectedUri.isBlank()) {
            return LocalVisibilityResult.Rejected("Identidad inválida.")
        }
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        invalidateCache()
        val tracks = fetchTracksResult()
        val visible = (tracks as? MediaResult.Success)?.data
            ?: return LocalVisibilityResult.Rejected(
                "La biblioteca no está disponible. Comprueba los permisos.",
            )
        val track = visible.singleOrNull { it.id == trackId }
            ?.takeIf { it.filepath == expectedUri && it.source.name == "LOCAL" }
            ?: return LocalVisibilityResult.Rejected("La canción cambió de origen o ya está oculta.")
        if (expectedFingerprint != null &&
            expectedFingerprint != libraryVisibilityFingerprint(track)
        ) return LocalVisibilityResult.Rejected("El archivo cambió desde que abriste el menú.")
        if ((rootPreferences?.currentRoot() ?: MusicRoot.Default) != root) {
            return LocalVisibilityResult.Rejected("La biblioteca cambió durante la operación.")
        }
        val row = LibraryExclusionEntity(
            sourceId = libraryVisibilitySource(root),
            trackId = track.id,
            guardFingerprint = libraryVisibilityFingerprint(track),
            title = track.title,
            artist = track.artist,
            album = track.album,
        )
        return try {
            if (dao.hide(row) == -1L) {
                LocalVisibilityResult.Rejected("La canción ya estaba oculta.")
            } else {
                invalidateCache()
                LocalVisibilityResult.Hidden
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            LocalVisibilityResult.Rejected("No se pudo guardar la exclusión.")
        }
    }

    fun currentVisibilitySource(): String =
        libraryVisibilitySource(rootPreferences?.currentRoot() ?: MusicRoot.Default)

    /** Copy metadata before migrating a SAF source id; originals never change. */
    suspend fun copyVisibilityToMigratedSource(oldSource: String, newSource: String) {
        if (oldSource.isNotBlank() && oldSource != newSource) {
            libraryExclusionDao?.copyLegacySource(oldSource, newSource)
        }
    }

    /**
     * Atomically hides the exact tracks of one selected album/artist snapshot.
     * Every identity and fingerprint must still match the active source; otherwise
     * no exclusion is written. Neither audio files nor playlist entries are changed.
     */
    suspend fun hideSelectionFromCurrentLibrary(
        selection: List<LocalVisibilitySelection>,
        expectedSource: String,
    ): LocalVisibilityBatchResult {
        val dao = libraryExclusionDao
            ?: return LocalVisibilityBatchResult.Rejected(
                "El registro de exclusiones no está disponible.",
            )
        if (selection.isEmpty() || selection.size > 5_000 ||
            selection.any { it.trackId.isBlank() || it.uri.isBlank() || it.fingerprint.isBlank() } ||
            selection.map { it.trackId }.distinct().size != selection.size
        ) return LocalVisibilityBatchResult.Rejected(
            "La selección contiene identidades inválidas o duplicadas.",
        )
        val currentSource = currentVisibilitySource()
        if (currentSource != expectedSource) {
            return LocalVisibilityBatchResult.Rejected(
                "La biblioteca cambió. No se ocultó ninguna canción.",
            )
        }
        invalidateCache()
        val result = fetchTracksResult()
        val visible = (result as? MediaResult.Success)?.data
            ?: return LocalVisibilityBatchResult.Rejected(
                "No se pudo leer la biblioteca; no se ocultó ninguna canción.",
            )
        val verified = ui9VerifiedVisibilitySelection(selection, visible)
        if (verified == null) {
            return LocalVisibilityBatchResult.Rejected(
                "El contenido de la selección cambió. Actualiza la vista e inténtalo de nuevo.",
            )
        }
        if (currentVisibilitySource() != expectedSource) {
            return LocalVisibilityBatchResult.Rejected(
                "La biblioteca cambió durante la comprobación.",
            )
        }
        val rows = verified.map { track ->
            LibraryExclusionEntity(
                sourceId = currentSource,
                trackId = track.id,
                guardFingerprint = libraryVisibilityFingerprint(track),
                title = track.title,
                artist = track.artist,
                album = track.album,
            )
        }
        return try {
            val inserted = dao.hideBatch(rows)
            invalidateCache()
            LocalVisibilityBatchResult.Hidden(inserted.size)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            LocalVisibilityBatchResult.Rejected(
                "No fue posible guardar toda la selección. No se modificaron archivos.",
            )
        }
    }

    suspend fun hiddenInCurrentLibrary(): List<LibraryExclusionEntity> =
        libraryExclusionDao?.forSource(
            libraryVisibilitySource(rootPreferences?.currentRoot() ?: MusicRoot.Default),
        ).orEmpty()

    suspend fun hiddenIdsInCurrentLibrary(): Set<String> =
        hiddenInCurrentLibrary().mapTo(HashSet()) { it.trackId }

    /**
     * Search also reads the synced cache. A cached row from the active local source
     * must obey the same source/fingerprint exclusion as the live MediaStore/SAF list.
     */
    suspend fun filterHiddenSynced(cached: List<CachedTrack>): List<CachedTrack> {
        val source = currentVisibilitySource()
        val hidden = hiddenInCurrentLibrary().associateBy { it.trackId }
        if (hidden.isEmpty()) return cached
        return cached.filterNot { row ->
            row.sourceId == source &&
                isLibraryTrackHidden(hidden[row.id], source, row.toTrack())
        }
    }

    suspend fun restoreInCurrentLibrary(
        trackId: String,
        expectedSource: String,
    ): LocalVisibilityResult {
        val dao = libraryExclusionDao
            ?: return LocalVisibilityResult.Rejected(
                "El registro de exclusiones no está disponible.",
            )
        if (trackId.isBlank()) return LocalVisibilityResult.Rejected("Identidad inválida.")
        val source = libraryVisibilitySource(rootPreferences?.currentRoot() ?: MusicRoot.Default)
        if (source != expectedSource) {
            return LocalVisibilityResult.Rejected(
                "La biblioteca cambió. No se restauró otra fuente.",
            )
        }
        return try {
            if (dao.restore(source, trackId) == 0) {
                LocalVisibilityResult.Rejected("La exclusión ya no existe.")
            } else {
                invalidateCache()
                LocalVisibilityResult.Restored
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            LocalVisibilityResult.Rejected("No se pudo restaurar la canción.")
        }
    }

    // Returns MediaResult typed status. Callers must not cache non-Success.
    internal open suspend fun queryTracksResult(): MediaResult<List<Track>> {
        val ctx = context ?: return MediaResult.Success(emptyList())
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        if (!root.isDefault) return customRootTracks()
        // Some MediaStore providers return zero rows instead of throwing when the audio
        // permission is missing. Checking the grant first makes "denied" a fact instead of
        // guessing from an empty cursor.
        if (!hasAudioPermission(ctx)) return MediaResult.PermissionDenied
        val primaryAudio = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val baseColumns = arrayOf(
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
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION,
            MediaStore.Audio.Media.IS_PODCAST,
            MediaStore.Audio.Media.IS_AUDIOBOOK,
            MediaStore.Audio.Media.IS_RECORDING,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.BUCKET_DISPLAY_NAME,
        )
        val requestsGenre = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val preferredColumns = if (requestsGenre) {
            baseColumns + MediaStore.Audio.Media.GENRE
        } else {
            baseColumns
        }
        fun dispatch(columns: Array<String>) = MediaQueryDispatcher(
            ctx.contentResolver,
            primaryAudio,
        )
            .withColumns(*columns)
            .setSelection(mediaStoreMusicRootSelection(MediaStore.Audio.Media.RELATIVE_PATH))
            .addArgs(*MUSIC_ROOT_QUERY_ARGS)
            .setSortOrder(MediaStore.Audio.Media.TITLE + " ASC")
            .dispatchWithResult()

        var queryResult = dispatch(preferredColumns)
        var genreProjected = requestsGenre
        if (shouldRetryGenreProjection(requestsGenre, queryResult)) {
            // Some providers reject GENRE even on API 30+. Retry without it
            // instead of presenting an empty library as a permission failure.
            queryResult = dispatch(baseColumns)
            genreProjected = false
        }

        val cursor = when (queryResult) {
            is MediaResult.Success -> queryResult.data ?: return MediaResult.Success(emptyList())
            is MediaResult.PermissionDenied -> return MediaResult.PermissionDenied
            is MediaResult.QueryFailed -> return queryResult
        }

        val pendingTracks = mutableListOf<PendingTrack>()
        var needsGenreMembershipRecovery = !genreProjected
        var genreReadBudget = MAX_EMBEDDED_GENRE_READS_PER_QUERY
        val durableOwner = durableLibrarySource(root)
        val providerKind = providerCapability(durableOwner, primaryAudio)
        val providerObservations =
            ArrayList<MetadataLibraryDurableOverlay.ProviderObservation>()
        val scanFromRow = nextGenreScanRow
        var nextRow = scanFromRow
        val savedEvidence = try {
            importedTrackDao?.getTagEvidenceForSource(TagEvidencePolicy.MEDIASTORE_OWNER)
                ?.associateBy { it.trackId }.orEmpty()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) { emptyMap<String, EmbeddedTagEvidence>() }
        val evidenceUpdates = ArrayList<EmbeddedTagEvidence>()
        // Album-level credit lives in the albums table, not in each song row.
        // It is the stable grouping key for compilations with guest artists.
        val albumArtistById = mutableMapOf<String, String>()
        runCatching {
            ctx.contentResolver.query(
                MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Albums._ID, MediaStore.Audio.Albums.ARTIST),
                null,
                null,
                null,
            )?.use { albums ->
                val idCol = albums.getColumnIndexOrThrow(MediaStore.Audio.Albums._ID)
                val artistCol = albums.getColumnIndexOrThrow(MediaStore.Audio.Albums.ARTIST)
                while (albums.moveToNext()) {
                    val id = albums.getString(idCol) ?: continue
                    val artist = albums.getString(artistCol).orEmpty()
                    if (artist.isNotBlank()) albumArtistById[id] = artist
                }
            }
        }

        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val trackCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val yearCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val displayNameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val modifiedCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val ringtoneCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_RINGTONE)
            val alarmCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_ALARM)
            val notificationCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_NOTIFICATION)
            val podcastCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_PODCAST)
            val audiobookCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_AUDIOBOOK)
            val recordingCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.IS_RECORDING)
            val relativePathCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
            val bucketCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.BUCKET_DISPLAY_NAME)
            val genreCol = if (genreProjected) {
                c.getColumnIndex(MediaStore.Audio.Media.GENRE)
            } else {
                -1
            }
            if (genreCol < 0) needsGenreMembershipRecovery = true

            while (c.moveToNext()) {
                val id = c.getString(idCol) ?: continue
                if (!isRealTrack(
                        isRingtone = c.getInt(ringtoneCol) == 1,
                        isAlarm = c.getInt(alarmCol) == 1,
                        isNotification = c.getInt(notificationCol) == 1,
                        isPodcast = c.getInt(podcastCol) == 1,
                        isAudiobook = c.getInt(audiobookCol) == 1,
                    )
                ) {
                    continue
                }
                val isRecording = c.getInt(recordingCol) == 1
                val relativePath = c.getString(relativePathCol)
                val bucketDisplayName = c.getString(bucketCol)
                if (!isInsideMusicRoot(relativePath)) continue
                if (isNonMusicAudio(isRecording, relativePath, bucketDisplayName)) {
                    continue
                }
                if (isExcludedTestStagingPath(relativePath, bucketDisplayName)) {
                    continue
                }
                val title = c.getString(titleCol)
                val artist = c.getString(artistCol)
                val album = c.getString(albumCol)
                val duration = c.getLong(durCol)
                if (isLikelyNonMusicGenericAudio(title, artist, album, relativePath, bucketDisplayName, duration)) {
                    continue
                }
                val trackId = "local_$id"
                // Build content URI; works on Android Q+ where direct file path may be inaccessible.
                val contentUri = android.content.ContentUris.withAppendedId(
                    primaryAudio,
                    id.toLong()
                ).toString()
                val albumId = c.getString(albumIdCol) ?: ""
                val providerGenre = if (genreCol >= 0) c.getString(genreCol).orEmpty() else ""
                // A fast foreground pass reads at most 32 missing-genre files.
                // The cursor advances on each refresh, avoiding starvation after 1,024 entries.
                val fileSize = c.getLong(sizeCol).coerceAtLeast(0L)
                val modified = c.getLong(modifiedCol).coerceAtLeast(0L)
                providerObservations.add(
                    MetadataLibraryDurableOverlay.ProviderObservation(
                        sourceId = durableOwner,
                        trackId = trackId,
                        uri = contentUri,
                        sizeBytes = fileSize,
                        modifiedAt = modified,
                        capability = providerKind,
                    ),
                )
                val needsProbe = TagEvidencePolicy.needsProbe(providerGenre, title, artist, album)
                // Reuse an already-verified embedded tag even when MediaStore now
                // reports all four basic fields. This adds no file I/O and stops a
                // provider-only value from masking prior TCON evidence.
                val cachedEvidence = savedEvidence[trackId]?.takeIf {
                    it.matchesMediaStore(fileSize, modified)
                }
                var freshlyReadTags: EmbeddedTagFields? = null
                val embedded = if (cachedEvidence != null) cachedEvidence
                else if (!needsProbe) null
                else if (genreReadBudget > 0 && (c.position >= scanFromRow || c.count <= scanFromRow)) {
                    genreReadBudget--
                    nextRow = c.position + 1
                    val fields = UriEmbeddedTags.read(ctx, android.net.Uri.parse(contentUri))
                    freshlyReadTags = fields // no second file read; bounded by the existing genre budget
                    val evidence = TagEvidencePolicy.record(
                        TagEvidencePolicy.MEDIASTORE_OWNER, trackId, fileSize, modified, fields)
                    if (modified > 0) evidenceUpdates.add(evidence)
                    evidence
                } else null
                val genre = GenreMetadataMerge.choose(embedded?.genre, providerGenre, null)
                pendingTracks.add(
                    PendingTrack(
                        track = Track(
                            id = trackId,
                            title = MetadataFieldMerge.choose(embedded?.title, title, "Unknown"),
                            artist = MetadataFieldMerge.choose(embedded?.artist, artist, "Unknown"),
                            album = MetadataFieldMerge.choose(embedded?.album, album, "Unknown"),
                            albumId = albumId,
                            albumArtist = MetadataFieldMerge.choose(embedded?.albumArtist,
                                albumArtistById[albumId]),
                            duration = duration.coerceAtLeast(0),
                            filepath = contentUri,
                            trackNumber = embedded?.trackNumber?.takeIf { it > 0 }
                                ?: c.getInt(trackCol).coerceAtLeast(0),
                            year = embedded?.date?.let(TagEvidencePolicy::exactYear)
                                ?: c.getInt(yearCol).coerceAtLeast(0),
                            size = c.getLong(sizeCol).coerceAtLeast(0),
                            format = (c.getString(mimeCol) ?: "").substringAfterLast("/"),
                            coverId = c.getString(albumIdCol) ?: "",
                            dateAdded = if (dateCol >= 0) c.getLong(dateCol) else 0L,
                            genre = genre,
                            // Original independent tags (not guessed from a semicolon).
                            // This transient field is never sent over Michi Link.
                            genreValues = if (embedded?.genre == genre &&
                                embedded.genreValues.isNotBlank()) {
                                TrustedGenreEncoding.decode(embedded.genre, embedded.genreValues)
                            } else emptyList(),
                            source = TrackSource.LOCAL,
                            sourceMimeType = c.getString(mimeCol).orEmpty(),
                            sourceFileExtension = sourceFileExtension(c.getString(displayNameCol)),
                            trackNumberFromMediaStore = embedded?.trackNumber?.takeIf { it > 0 } == null,
                            observedArtistMbids = freshlyReadTags?.musicBrainzArtistIds.orEmpty(),
                            observedAlbumArtistMbids = freshlyReadTags?.musicBrainzAlbumArtistIds.orEmpty(),
                            observedRecordingMbids = freshlyReadTags?.musicBrainzRecordingIds.orEmpty(),
                            observedReleaseMbids = freshlyReadTags?.musicBrainzReleaseIds.orEmpty(),
                            observedTagsParsed = freshlyReadTags != null,
                        ),
                    ),
                )
            }
        }

        // Committed only after the MediaStore query succeeds: never cache a partial scan.
        if (evidenceUpdates.isNotEmpty()) {
            try { importedTrackDao?.putTagEvidence(evidenceUpdates) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { /* Catalog remains readable; retry when Room recovers. */ }
        }
        nextGenreScanRow = if (genreReadBudget == 0) nextRow else 0
        // OEM compatibility: query existing genre-membership tables only if the
        // preferred GENRE column was refused/omitted. This executes once during
        // the normal authorized IO load, never once per file or Compose frame.
        val recovered = if (needsGenreMembershipRecovery && pendingTracks.isNotEmpty()) {
            recoverMediaStoreGenreMemberships(
                resolver = ctx.contentResolver,
                volume = MediaStore.VOLUME_EXTERNAL_PRIMARY,
                permittedAudioIds = pendingTracks.mapNotNull {
                    it.track.id.removePrefix("local_").toLongOrNull()
                }.toSet(),
            )
        } else emptyMap()
        val completed = if (recovered.isEmpty()) pendingTracks.map { it.track } else {
            pendingTracks.map { pending ->
                val track = pending.track
                val mediaId = track.id.removePrefix("local_").toLongOrNull()
                if (mediaId == null) track else track.copy(
                    genre = preserveMediaStoreGenre(track.genre, recovered[mediaId]),
                )
            }
        }
        // MediaStore may lag the exact bytes this app just committed. The
        // overlay only replays an exact Metadata Editor publication whose
        // revision, owner, track, URI and candidate still bind this row. A
        // missing or contradictory provider stamp is never substituted.
        val durable = try {
            importedTrackDao?.getTracksForSource(durableOwner)
                ?.first().orEmpty()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
        val publications = if (durable.isEmpty()) emptyList() else try {
            importedTrackDao?.getAppliedMetadataTransactionsForSource(durableOwner).orEmpty()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
        val evidence = if (durable.isEmpty()) emptyList() else try {
            importedTrackDao?.getTagEvidenceForSource(durableOwner).orEmpty()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
        return MediaResult.Success(applyReplayGain(
            MetadataLibraryDurableOverlay.apply(
                completed,
                durable,
                publications,
                evidence,
                providerObservations,
            ),
        ))
    }

    private fun providerCapability(
        sourceId: String,
        uri: android.net.Uri,
    ): MetadataLibraryDurableOverlay.ProviderCapability =
        when (MetadataReadAccessPolicy.classify(sourceId, uri.scheme, uri.authority)) {
            MetadataReadAccessPolicy.Kind.MEDIASTORE ->
                MetadataLibraryDurableOverlay.ProviderCapability.MEDIASTORE
            MetadataReadAccessPolicy.Kind.SAF_LOCAL ->
                MetadataLibraryDurableOverlay.ProviderCapability.SAF_LOCAL
            MetadataReadAccessPolicy.Kind.REJECT ->
                MetadataLibraryDurableOverlay.ProviderCapability.UNSUPPORTED
        }

    private suspend fun customRootTracks(): MediaResult<List<Track>> {
        val ctx = context ?: return MediaResult.Success(emptyList())
        val root = rootPreferences?.currentRoot() ?: MusicRoot.Default
        val treeUri = root.treeUri?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
            ?: return MediaResult.QueryFailed(IllegalStateException("La carpeta musical no es válida"))
        val hasGrant = ctx.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission
        }
        if (!hasGrant) {
            return MediaResult.QueryFailed(
                IllegalStateException(
                    "El permiso de la carpeta se revocó. Vuelve a elegirla en Ajustes → Biblioteca.",
                ),
            )
        }
        val sourceId = root.sourceId ?: customRootSourceId(treeUri)
        val dao = importedTrackDao ?: return MediaResult.Success(emptyList())
        val rows = try {
            dao.getTracksForSource(sourceId).first()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return MediaResult.QueryFailed(IllegalStateException("No se pudo leer la carpeta elegida"))
        }
        // SAF reopen reads the committed rows directly. Keep their complete
        // ordered genre list when the same source-owned sidecar still matches;
        // a missing/old sidecar leaves only the honest scalar value.
        val evidence = try {
            dao.getTagEvidenceForSource(sourceId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val tracks = MetadataLibraryDurableOverlay.attachDurableGenres(
            rows.map { it.toTrack() },
            rows,
            evidence,
        )
            .filter { track ->
                !isLikelyNonMusicGenericAudio(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    relativePath = null,
                    bucketDisplayName = null,
                    durationMs = track.duration,
                )
            }
        return MediaResult.Success(applyReplayGain(tracks))
    }

    private suspend fun applyReplayGain(source: List<Track>): List<Track> {
        val rgBatch = replayGainDao?.getAllReplayGains() ?: emptyList()
        val rgMap = rgBatch.associateBy { it.trackId }
        val rgUpdates = mutableListOf<ReplayGainEntity>()
        val processed = source.map { track ->
            val cached = rgMap[track.id]
            if (cached != null) {
                track.copy(replayGainTrack = cached.trackGain, replayGainAlbum = cached.albumGain)
            } else {
                val parsed = ReplayGainReader.read(context, track.filepath)
                // NaN is the project-wide sentinel for "no ReplayGain data"; never cache it
                // because SQLite binds a NaN REAL as SQL NULL and the columns are NOT NULL.
                if (isReplayGainPersistable(parsed)) {
                    rgUpdates.add(ReplayGainEntity(track.id, parsed.trackGain, parsed.albumGain))
                }
                track.copy(replayGainTrack = parsed.trackGain, replayGainAlbum = parsed.albumGain)
            }
        }
        if (rgUpdates.isNotEmpty()) replayGainDao?.upsertAll(rgUpdates)
        return processed
    }

    open suspend fun loadPlaylists(): List<Pair<Playlist, List<Track>>> {
        val ctx = context ?: return emptyList()
        val allTracks = loadTracks()
        val trackById = allTracks.associateBy { it.id }

        val cursor = MediaQueryDispatcher(
            ctx.contentResolver,
            MediaStore.Audio.Playlists.EXTERNAL_CONTENT_URI,
        )
            .withColumns(
                MediaStore.Audio.Playlists._ID,
                MediaStore.Audio.Playlists.NAME,
            )
            .dispatch()

        if (cursor == null) return emptyList()

        val playlists = mutableListOf<Pair<Playlist, List<Track>>>()
        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Playlists._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Playlists.NAME)

            while (c.moveToNext()) {
                val playlistId = c.getString(idCol) ?: continue
                val playlistName = c.getString(nameCol) ?: continue

                val trackCursor = MediaQueryDispatcher(
                    ctx.contentResolver,
                    MediaStore.Audio.Playlists.Members.getContentUri("external", playlistId.toLong()),
                )
                    .withColumns(MediaStore.Audio.Playlists.Members.AUDIO_ID)
                    .dispatch()

                val tracks = mutableListOf<Track>()
                trackCursor?.use { tc ->
                    val audioIdCol = tc.getColumnIndexOrThrow(MediaStore.Audio.Playlists.Members.AUDIO_ID)
                    while (tc.moveToNext()) {
                        val audioId = "local_${tc.getString(audioIdCol) ?: continue}"
                        trackById[audioId]?.let { tracks.add(it) }
                    }
                }

                playlists.add(
                    Playlist(id = playlistId, name = playlistName) to tracks,
                )
            }
        }
        return playlists
    }
}

internal fun sourceFileExtension(displayName: String?): String {
    val name = displayName?.trim().orEmpty()
    val extension = name.substringAfterLast('.', missingDelimiterValue = "")
    return extension.lowercase(java.util.Locale.ROOT)
        .takeIf { it.isNotBlank() && it.length <= 12 && it.all(Char::isLetterOrDigit) }
        .orEmpty()
}

// A row is a real, playable track unless MediaStore explicitly categorizes it as one of
// these system/utility audio types. Deliberately does not consider IS_MUSIC: that column is
// unreliable for legitimate songs MediaStore never tagged as music. internal so it can be
// unit tested directly, without Robolectric/MediaStore.
internal fun isRealTrack(
    isRingtone: Boolean,
    isAlarm: Boolean,
    isNotification: Boolean,
    isPodcast: Boolean,
    isAudiobook: Boolean,
): Boolean = !isRingtone && !isAlarm && !isNotification && !isPodcast && !isAudiobook

// Case-insensitive folder-name fragments that reliably identify chat apps, video editors,
// and voice/call recorders - not song libraries. Deliberately narrow: ordinary folders like
// "Music", "Download", or a custom user folder must never match any of these.
private val NON_MUSIC_FOLDER_PATTERNS = listOf(
    "whatsapp",
    "whatsapp audio",
    "whatsapp voice notes",
    "inshot",
    "voice recorder",
    "recorder",
    "recordings",
    "call recordings",
    "sound recorder",
)

// True when the row's IS_RECORDING flag or its folder location (RELATIVE_PATH/
// BUCKET_DISPLAY_NAME) marks it as non-song audio, as opposed to a real song with poor or
// missing tags - metadata quality (artist/album/title) is deliberately not a signal here,
// since legitimate untagged songs in Download/Music must not be excluded by it.
// internal so it can be unit tested directly, without Robolectric/MediaStore.
internal fun isNonMusicAudio(
    isRecording: Boolean,
    relativePath: String?,
    bucketDisplayName: String?,
): Boolean {
    if (isRecording) return true
    val haystack = "${relativePath.orEmpty()} ${bucketDisplayName.orEmpty()}".lowercase()
    return NON_MUSIC_FOLDER_PATTERNS.any { haystack.contains(it) }
}

// MediaStore's own sentinel for a missing tag ("<unknown>"), plus this repository's fallback
// ("Unknown", used once the cursor value is mapped onto Track) - both count as "no metadata".
private val UNKNOWN_METADATA_VALUES = setOf("<unknown>", "unknown")

private fun isUnknownMetadata(value: String?): Boolean {
    val normalized = value?.trim()?.lowercase().orEmpty()
    return normalized.isEmpty() || normalized in UNKNOWN_METADATA_VALUES
}

private val UUID_PATTERN =
    Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
private val LONG_HEX_PATTERN = Regex("^[0-9a-fA-F]{16,}$")
private val LONG_OPAQUE_TOKEN_PATTERN = Regex("^[A-Za-z0-9_-]{20,}$")

// A title that looks machine-generated (a hash, a UUID, or a long opaque token) rather than
// something a person or a tagger would have written. Deliberately narrow: ordinary titles,
// even short or oddly-worded ones, must never match - only long, essentially-random-looking
// strings do. internal so it can be unit tested directly.
internal fun looksLikeGeneratedIdentifier(title: String?): Boolean {
    val trimmed = title?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    if (UUID_PATTERN.matches(trimmed)) return true
    if (LONG_HEX_PATTERN.matches(trimmed)) return true
    return LONG_OPAQUE_TOKEN_PATTERN.matches(trimmed) &&
        trimmed.any { it.isDigit() } &&
        trimmed.any { it.isLetter() }
}

private val MUSIC_FOLDER_PATTERNS = listOf("music")
private val DOWNLOAD_FOLDER_PATTERNS = listOf("download")
private val SUSPICIOUS_GENERIC_FOLDER_PATTERNS = listOf(
    "cache",
    "temp",
    "tmp",
    "android/data",
    "android/media",
    ".thumbnails",
    "thumbnails",
)

// MediaStore fills ALBUM with the literal folder name "Download" for untagged files placed
// there, so that value must be treated as "no album" for the Download-specific check below -
// but only there, since a real album legitimately named "Download" elsewhere must not be
// affected.
private fun isUnknownOrDownloadAlbum(album: String?): Boolean =
    isUnknownMetadata(album) || album?.trim()?.equals("download", ignoreCase = true) == true

// A conservative duration ceiling for the Download-folder generic-audio exception: short
// enough to comfortably cover clips/notifications/voice snippets, well below any real song.
// Duration alone never excludes a track - it only narrows an already-suspicious combination
// of title/artist/album signals (see isLikelyNonMusicGenericAudio).
private const val SUSPICIOUS_DOWNLOAD_AUDIO_MAX_DURATION_MS = 60_000L

// Excludes a row only when several strong signals agree at once. The general case requires
// unknown artist AND album, a title that looks machine-generated, and a folder that is neither
// a recognized music location (Music) nor an unrecognized "normal" custom folder, but one that
// looks like app cache/temp/private media storage. Any single signal alone - unknown tags, an
// odd title, or an unusual folder - is deliberately not enough: real songs commonly have
// exactly one of these without being non-music audio, and an unrecognized custom folder is
// treated as safe, not suspicious.
//
// Download gets narrower, additional handling: it stays protected for normal music (an odd
// title or missing tags alone is not enough there either), but a title that looks
// machine-generated (hash/UUID/token) combined with unknown artist, an unknown-or-"Download"
// album, AND a short duration (< SUSPICIOUS_DOWNLOAD_AUDIO_MAX_DURATION_MS) is excluded - this
// is the exact signature MediaStore leaves on short non-music clips saved into Download (e.g.
// WhatsApp/browser audio blobs) that never got real tags. A hash-titled but long file, or one
// with any real artist/album tag, is left alone. internal so it can be unit tested directly,
// without Robolectric/MediaStore.
internal fun isLikelyNonMusicGenericAudio(
    title: String?,
    artist: String?,
    album: String?,
    relativePath: String?,
    bucketDisplayName: String?,
    durationMs: Long,
): Boolean {
    if (!looksLikeGeneratedIdentifier(title)) return false
    val haystack = "${relativePath.orEmpty()} ${bucketDisplayName.orEmpty()}".lowercase()
    val isMusicFolder = MUSIC_FOLDER_PATTERNS.any { haystack.contains(it) }
    if (isMusicFolder) return false

    val isDownloadFolder = DOWNLOAD_FOLDER_PATTERNS.any { haystack.contains(it) }
    if (isDownloadFolder) {
        return isUnknownMetadata(artist) &&
            isUnknownOrDownloadAlbum(album) &&
            durationMs < SUSPICIOUS_DOWNLOAD_AUDIO_MAX_DURATION_MS
    }

    if (!isUnknownMetadata(artist) || !isUnknownMetadata(album)) return false
    return SUSPICIOUS_GENERIC_FOLDER_PATTERNS.any { haystack.contains(it) }
}

// ReplayGainEntity.trackGain/albumGain are non-nullable REAL columns. SQLite binds a NaN
// REAL as SQL NULL (it has no NaN storage class), so caching a reading with either value
// still NaN - meaning no tag was found for it - would violate their NOT NULL constraint.
// internal so it can be unit tested directly, without Room/Robolectric.
internal fun isReplayGainPersistable(data: ReplayGainReader.ReplayGainData): Boolean =
    data.trackGain.isFinite() && data.albumGain.isFinite()

/**
 * Canonical catalog alias key based strictly on owner + source + exact URI/path.
 * Virtual CUE segments (`cue-v1-...`) preserve their distinct track ID so multiple
 * segments backed by the same physical file never collapse. Never collapses distinct
 * files, remixes, live versions, lossless vs lossy editions, or playlist occurrences
 * by title, artist, album, duration, or MBID.
 */
internal fun canonicalTrackAliasKey(track: Track): String {
    val path = track.filepath.trim()
    val isVirtualCue = track.id.startsWith("cue-v1-")
    val identity = when {
        isVirtualCue -> "${track.id}|$path"
        path.isNotEmpty() -> path
        else -> track.id
    }
    return "${track.source.name}|${track.sourceId}|$identity"
}

/** Removes only exact duplicate alias rows pointing at the same source/owner/URI. */
internal fun deduplicateCatalogAliases(tracks: List<Track>): List<Track> {
    if (tracks.size <= 1) return tracks
    val seen = HashSet<String>(tracks.size)
    return tracks.filter { seen.add(canonicalTrackAliasKey(it)) }
}
