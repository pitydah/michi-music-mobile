package org.michimusic.data.repository

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.michimusic.data.cache.CachedTrack
import org.michimusic.data.cache.EmbeddedTagEvidence
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.cache.toTrack

/** Explicit reason a SAF source may be removed from Room memberships (R22-AUD-12). */
enum class SafSourceRemovalReason {
    EXPLICIT_ROOT_REPLACED,
    STAGED_ROLLBACK,
    LEGACY_SOURCE_MIGRATED,
}

/** Explicit access classification so disconnected/inaccessible sources are NEVER pruned. */
enum class SafSourceAccessStatus {
    REMOVED_AUTHORIZED,
    DISCONNECTED,
    TEMPORARILY_INACCESSIBLE,
}

/**
 * Verified provenance attestation for cleaning up `library_tracks` rows belonging to an
 * explicitly removed SAF source (R22-AUD-12). Disconnected or temporarily inaccessible
 * sources fail [allowsMembershipCleanup] unconditionally.
 */
data class SafSourceRemovalAuthority(
    val sourceId: String,
    val reason: SafSourceRemovalReason,
    val ownerLibraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
    val accessStatus: SafSourceAccessStatus = SafSourceAccessStatus.DISCONNECTED,
    val expectedActiveSourceId: String? = null,
    val expectedActiveRootStamp: MusicRootStamp? = null,
) {
    fun allowsMembershipCleanup(): Boolean {
        val validSafPrefix = sourceId == CUSTOM_ROOT_SOURCE_ID ||
            sourceId.startsWith("safroot_") ||
            sourceId.startsWith("saf_")
        val expectedFromStamp = expectedActiveSourceId?.takeIf { it.isNotBlank() } ?: "device_music_root"
        val stampValid = expectedActiveRootStamp == null ||
            (expectedActiveRootStamp.sourceId != sourceId && expectedActiveRootStamp.sourceId == expectedFromStamp)
        return accessStatus == SafSourceAccessStatus.REMOVED_AUTHORIZED &&
            ownerLibraryId.isNotBlank() &&
            sourceId.isNotBlank() &&
            validSafPrefix &&
            sourceId != expectedActiveSourceId &&
            stampValid
    }
}

/** Snapshot of indexed SAF rows captured before clearing `trackDao` for safe cleanup. */
data class SafIndexedSourceSnapshot(
    val trackIds: List<String>,
    val urisByTrackId: Map<String, String>,
)

/** Explicit outcome so a revoked grant is never reported as an empty library. */
sealed interface TreeIndexResult {
    data class Success(
        val treeUri: Uri,
        val sourceId: String,
        val displayName: String,
        val trackCount: Int,
    ) : TreeIndexResult

    data object PermissionDenied : TreeIndexResult
    data class Failed(val message: String) : TreeIndexResult
}

/** Creation of one user-requested subfolder only; never delete or rename media implicitly. */
sealed interface MusicFolderCreationResult {
    data class Created(val name: String) : MusicFolderCreationResult
    data object InvalidName : MusicFolderCreationResult
    data object PermissionDenied : MusicFolderCreationResult
    data object ProviderReadOnly : MusicFolderCreationResult
    data object AlreadyExists : MusicFolderCreationResult
    data class Failed(val message: String) : MusicFolderCreationResult
}

class SafMediaRepository(
    private val context: Context,
    private val trackDao: TrackDao,
    private val localMediaRepository: LocalMediaRepository? = null,
    private val catalogListener: LocalCatalogListener? = null,
    private val musicLibraryRepository: MusicLibraryRepository? = null,
) {
    private val warningLock = Any()
    private val _reconciliationWarning = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val reconciliationWarning: kotlinx.coroutines.flow.StateFlow<String?> = _reconciliationWarning
    private var reconcileErrorWarning: String? = null
    private var pendingCleanupWarning: String? = null

    private fun setReconcileErrorWarning(warning: String?) = synchronized(warningLock) {
        reconcileErrorWarning = warning
        _reconciliationWarning.value = listOfNotNull(reconcileErrorWarning, pendingCleanupWarning)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { null }
    }

    private fun setPendingCleanupWarning(warning: String?) = synchronized(warningLock) {
        pendingCleanupWarning = warning
        _reconciliationWarning.value = listOfNotNull(reconcileErrorWarning, pendingCleanupWarning)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { null }
    }

    fun takePersistablePermission(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        true
    } catch (_: SecurityException) {
        false
    }

    fun hasPermission(uri: Uri): Boolean = context.contentResolver.persistedUriPermissions
        .any { it.uri == uri && it.isReadPermission }

    /** Read permission is independent of explicit optional write capability. */
    fun hasWritePermission(uri: Uri): Boolean = context.contentResolver.persistedUriPermissions
        .any { it.uri == uri && it.isReadPermission && it.isWritePermission }

    /** Only called after a separate user action selecting this exact active tree. */
    fun takePersistableWritePermission(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        hasWritePermission(uri)
    } catch (_: SecurityException) {
        false
    }

    /** Validates a directory before a root is persisted. It does not index or persist a grant. */
    fun prepareSelection(treeUri: Uri): String? = readableDisplayNameOrNull(treeUri)

    /**
     * Recursively enumerates a SAF tree and replaces only its own source rows.
     * Rows are written only after the full traversal succeeds, and the Room
     * delete+insert is transactional. A failure or cancellation therefore leaves
     * the previously confirmed catalog untouched.
     */
    suspend fun indexTree(
        treeUri: Uri,
        onProgress: (Int) -> Unit = {},
        commitFullSnapshot: Boolean = false,
        reconcileActiveCatalog: Boolean = false,
        stillAuthorized: (() -> Boolean)? = null,
    ): TreeIndexResult = withContext(Dispatchers.IO) {
        if (!hasPermission(treeUri) && !takePersistablePermission(treeUri)) {
            return@withContext TreeIndexResult.PermissionDenied
        }
        val sourceId = customRootSourceId(treeUri)
        val displayName = readableDisplayNameOrNull(treeUri) ?: MusicRoot.CUSTOM_FALLBACK_NAME
        val rootDocumentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)?.takeIf { it.isNotBlank() }
                ?: return@withContext TreeIndexResult.Failed("La carpeta elegida no es válida.")
        } catch (_: IllegalArgumentException) {
            return@withContext TreeIndexResult.Failed("La carpeta elegida no es válida.")
        }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val pendingDirs = ArrayDeque<String>()
        pendingDirs.add(rootDocumentId)
        val seenDocuments = HashSet<String>()
        val indexed = mutableListOf<CachedTrack>()
        val evidence = mutableListOf<EmbeddedTagEvidence>()
        // Only structured tags from the existing SAF read, never extra file access.
        // Cap transient memory for very large user-approved trees.
        val observedMbids = mutableListOf<LocalStructuredTagEvidence>()
        // A successful reread with no identifiers revokes stale AUTO IDs.
        // Separate quota preserves coverage of positive MBID files in large trees.
        val emptyTagSnapshots = mutableListOf<LocalStructuredTagEvidence>()
        var queryFailed = false

        while (pendingDirs.isNotEmpty()) {
            ensureActive()
            val directoryId = pendingDirs.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryId)
            val cursor = try {
                context.contentResolver.query(childrenUri, projection, null, null, null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                return@withContext TreeIndexResult.PermissionDenied
            } catch (_: Exception) {
                queryFailed = true
                null
            }
            if (cursor == null) {
                queryFailed = true
                continue
            }
            cursor.use { c ->
                val extras = c.extras
                if (extras != null && (
                        extras.containsKey(DocumentsContract.EXTRA_ERROR) ||
                            extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)
                        )
                ) {
                    queryFailed = true
                    return@use
                }
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modifiedCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idCol < 0 || nameCol < 0 || mimeCol < 0) {
                    queryFailed = true
                    return@use
                }
                while (c.moveToNext()) {
                    ensureActive()
                    val documentId = c.getString(idCol)?.takeIf { it.isNotBlank() }
                    val childName = c.getString(nameCol).orEmpty()
                    val mime = c.getString(mimeCol).orEmpty()
                    if (documentId == null) {
                        queryFailed = true
                        return@use
                    }
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (seenDocuments.add(documentId)) pendingDirs.add(documentId)
                        continue
                    }
                    if (!isSupportedAudioDocument(mime, childName)) continue
                    if (!seenDocuments.add(documentId)) continue
                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                    val metadata = retrieverMetadata(documentUri)
                    val trackId = treeTrackId(treeUri, documentId)
                    val fileSize = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
                    val modified = if (modifiedCol >= 0 && !c.isNull(modifiedCol)) c.getLong(modifiedCol) else 0L
                    evidence.add(TagEvidencePolicy.record(
                        sourceId, trackId, fileSize, modified, metadata.embedded,
                    ))
                    val parsed = metadata.embedded
                    if (catalogListener?.isEnabled() == true && parsed != null) {
                        val observation = LocalStructuredTagEvidence(
                            trackId, parsed.musicBrainzArtistIds, parsed.musicBrainzAlbumArtistIds,
                            parsed.musicBrainzRecordingIds, parsed.musicBrainzReleaseIds,
                        )
                        if (observation.artistMbids.isNotEmpty() || observation.albumArtistMbids.isNotEmpty() ||
                            observation.recordingMbids.isNotEmpty() || observation.releaseMbids.isNotEmpty()) {
                            if (observedMbids.size < 8192) observedMbids += observation
                        } else if (emptyTagSnapshots.size < 1024) {
                            emptyTagSnapshots += observation
                        }
                    }
                    val title = metadata.title.ifBlank {
                        childName.substringBeforeLast('.').ifBlank { childName }
                    }
                    indexed.add(
                        CachedTrack(
                            id = trackId,
                            title = title,
                            artist = metadata.artist,
                            album = metadata.album,
                            albumArtist = metadata.albumArtist,
                            genre = metadata.genre,
                            trackNumber = metadata.embedded?.trackNumber ?: 0,
                            year = metadata.embedded?.date?.let(TagEvidencePolicy::exactYear) ?: 0,
                            duration = metadata.duration,
                            size = fileSize,
                            format = sourceFileExtension(childName)
                                .ifBlank { mime.substringAfterLast('/') },
                            filepath = documentUri.toString(),
                            // `downloaded` means an app-managed sync copy. A SAF
                            // document is indexed directly from an authorized
                            // tree, not downloaded by Michi Sync.
                            downloaded = false,
                            sourceId = sourceId,
                        ),
                    )
                    if (indexed.size % 25 == 0) onProgress(indexed.size)
                }
            }
        }

        if (queryFailed) {
            return@withContext TreeIndexResult.Failed(
                "El proveedor no permitió leer toda la carpeta. La biblioteca no cambió.",
            )
        }
        val written = try {
            trackDao.replaceForSourceWithEvidence(sourceId, indexed, evidence)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!written) {
            return@withContext TreeIndexResult.Failed(
                "No se pudo guardar el índice de la carpeta. La biblioteca no cambió.",
            )
        }
        // F01 / R23-AUD-01: Register SAF-indexed local tracks into Room canonical ownership tables
        // ONLY when reconciling the confirmed active catalog (never during staged root switches,
        // wizard preparation, or rollback), and bind writes to MusicRootCommitGate + stillAuthorized.
        if (reconcileActiveCatalog && musicLibraryRepository != null && indexed.isNotEmpty()) {
            val guard = stillAuthorized
            if (guard == null) {
                setReconcileErrorWarning("Reconciliación SAF omitida (sin autorización)")
            } else {
                try {
                    musicLibraryRepository.reconcileLocalLibraryTracks(
                        tracks = indexed.map { it.toTrack() },
                        libraryId = org.michimusic.data.cache.MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
                        origin = "SAF",
                        isFullSnapshot = commitFullSnapshot,
                        expectedOrigin = if (commitFullSnapshot) "SAF" else null,
                        stillAuthorized = guard,
                    ).onSuccess {
                        setReconcileErrorWarning(null)
                    }.onFailure { error ->
                        if (error !is ReconciliationAuthorizationRevokedException) {
                            val reason = error.javaClass.simpleName
                            setReconcileErrorWarning("Reconciliación SAF incompleta ($reason)")
                            android.util.Log.w("SafMediaRepository", "SAF library reconciliation failed: $reason")
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (revoked: ReconciliationAuthorizationRevokedException) {
                    android.util.Log.d("SafMediaRepository", "SAF reconciliation aborted: ${revoked.message}")
                }
                catch (error: Exception) {
                    val reason = error.javaClass.simpleName
                    setReconcileErrorWarning("Reconciliación SAF incompleta ($reason)")
                    android.util.Log.w("SafMediaRepository", "SAF library reconciliation failed: $reason")
                }
            }
        }
        // Index has COMMITTED. Optional artist observations never participate in its
        // transaction and cannot convert a successful SAF index into a false failure.
        if (observedMbids.isNotEmpty() || emptyTagSnapshots.isNotEmpty()) {
            try { catalogListener?.onStructuredTagsIndexed(sourceId, observedMbids + emptyTagSnapshots) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* foreground index remains successful */ }
        }
        localMediaRepository?.invalidateCache()
        onProgress(indexed.size)
        TreeIndexResult.Success(treeUri, sourceId, displayName, indexed.size)
    }

    /**
     * Only creates ONE child inside the already-selected root. A provider's
     * FLAG_DIR_SUPPORTS_CREATE is required, in addition to a retained READ+WRITE
     * grant. Unknown or revoked capabilities fail closed. Never handles raw paths.
     * No background rescan: an empty folder cannot create music by itself.
     */
    suspend fun createRootSubfolder(
        treeUri: Uri,
        rawName: String,
    ): MusicFolderCreationResult = withContext(Dispatchers.IO) {
        val name = normalizedMusicFolderName(rawName)
            ?: return@withContext MusicFolderCreationResult.InvalidName
        if (!hasPermission(treeUri) || !hasWritePermission(treeUri)) {
            return@withContext MusicFolderCreationResult.PermissionDenied
        }
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: IllegalArgumentException) {
            return@withContext MusicFolderCreationResult.Failed("La carpeta guardada no es válida.")
        }
        val resolver = context.contentResolver
        val rootDocument = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        try {
            val writableDirectory = resolver.query(
                rootDocument,
                arrayOf(
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_FLAGS,
                ), null, null, null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use false
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val flagsIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                mimeIndex >= 0 && flagsIndex >= 0 && !cursor.isNull(flagsIndex) &&
                    cursor.getString(mimeIndex) == DocumentsContract.Document.MIME_TYPE_DIR &&
                    (cursor.getInt(flagsIndex) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
            } ?: false
            if (!writableDirectory) return@withContext MusicFolderCreationResult.ProviderReadOnly

            // Duplicate-name prevention is local to this directory. The SAF provider
            // retains ultimate authority and might reject or rename a concurrent create.
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            val names = resolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            ) ?: return@withContext MusicFolderCreationResult.Failed(
                "No se pudo comprobar el contenido de la carpeta. No se creó nada.",
            )
            val exists = names.use { cursor ->
                val col = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (col < 0) return@use true // Do not create if collision cannot be ruled out.
                var found = false
                while (cursor.moveToNext()) {
                    ensureActive()
                    if (cursor.getString(col)?.equals(name, ignoreCase = true) == true) {
                        found = true
                        break
                    }
                }
                found
            }
            if (exists) return@withContext MusicFolderCreationResult.AlreadyExists

            ensureActive()
            val created = DocumentsContract.createDocument(
                resolver, rootDocument, DocumentsContract.Document.MIME_TYPE_DIR, name,
            ) ?: return@withContext MusicFolderCreationResult.Failed(
                "El proveedor no pudo crear la carpeta.",
            )
            // Some providers normalize or suffix a name. Report its actual label.
            val actual = runCatching {
                resolver.query(
                    created,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null, null, null,
                )?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: name
            MusicFolderCreationResult.Created(actual)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            MusicFolderCreationResult.PermissionDenied
        } catch (_: Exception) {
            MusicFolderCreationResult.Failed("El proveedor no permitió crear la carpeta.")
        }
    }

    /** Removes an inactive/staged source after a confirmed replacement or rollback. */
    suspend fun clearSource(sourceId: String) = withContext(Dispatchers.IO) {
        val validSafPrefix = sourceId == CUSTOM_ROOT_SOURCE_ID ||
            sourceId.startsWith("safroot_") ||
            sourceId.startsWith("saf_")
        if (!validSafPrefix) return@withContext
        MusicRootCommitGate.withCommitLock {
            trackDao.clearSourceWithEvidence(sourceId)
        }
        localMediaRepository?.invalidateCache()
    }

    /** Captures indexed track IDs and URIs strictly read-only before clearing a SAF source (R22-AUD-12). */
    suspend fun readIndexedSourceSnapshot(sourceId: String): SafIndexedSourceSnapshot = withContext(Dispatchers.IO) {
        val rows = trackDao.getTracksForSource(sourceId).first()
        val ids = ArrayList<String>(rows.size)
        val uris = LinkedHashMap<String, String>(rows.size)
        for (row in rows) {
            val cleanId = row.id.trim()
            if (cleanId.isNotEmpty()) {
                ids.add(cleanId)
                if (row.filepath.isNotBlank()) {
                    uris[cleanId] = row.filepath.trim()
                }
            }
        }
        SafIndexedSourceSnapshot(ids.distinct(), uris)
    }

    /**
     * Reconciles `library_tracks` (origin='SAF' ONLY) and matching SAF `track_locations`
     * after an explicitly authorized removal. Refuses cleanup when [authority] marks the
     * source disconnected or temporarily inaccessible, or when [stillAuthorized] returns false.
     */
    suspend fun reconcileRemovedSourceMemberships(
        authority: SafSourceRemovalAuthority,
        snapshot: SafIndexedSourceSnapshot,
        stillAuthorized: () -> Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!authority.allowsMembershipCleanup()) {
            return@withContext Result.failure(
                ReconciliationAuthorizationRevokedException(
                    "SAF source cleanup denied for status=${authority.accessStatus.name}",
                ),
            )
        }
        if (!stillAuthorized()) {
            return@withContext Result.failure(
                ReconciliationAuthorizationRevokedException("SAF source removal authority revoked"),
            )
        }
        val activeSource = authority.expectedActiveSourceId?.takeIf { it.isNotBlank() }
        val activeIds = if (activeSource != null && activeSource != authority.sourceId) {
            readIndexedSourceSnapshot(activeSource).trackIds.toSet()
        } else {
            emptySet()
        }
        val repo = musicLibraryRepository ?: return@withContext Result.success(0)
        repo.removeSafSourceMemberships(
            libraryId = authority.ownerLibraryId,
            sourceId = authority.sourceId,
            candidateTrackIds = snapshot.trackIds,
            candidateUrisByTrackId = snapshot.urisByTrackId,
            activeSourceTrackIds = activeIds,
            stillAuthorized = stillAuthorized,
        )
    }

    /**
     * Reconciles already-indexed SAF tracks into canonical Room ownership tables ONLY after the
     * root is confirmed active (R23-AUD-01 / R24-AUD-02). Bound to [MusicRootCommitGate] and
     * [stillAuthorized].
     *
     * An empty index ONLY triggers stale SAF pruning when [isFullSnapshot] AND
     * [verifiedEmptySnapshot] are both true (a complete, authorized traversal succeeded with 0
     * audio files) and any supplied [treeUriForPermissionCheck] still holds a persisted read grant.
     */
    suspend fun reconcileIndexedSource(
        sourceId: String,
        libraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        isFullSnapshot: Boolean = false,
        verifiedEmptySnapshot: Boolean = false,
        treeUriForPermissionCheck: Uri? = null,
        stillAuthorized: () -> Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        val validSafPrefix = sourceId == CUSTOM_ROOT_SOURCE_ID ||
            sourceId.startsWith("safroot_") ||
            sourceId.startsWith("saf_")
        if (!validSafPrefix) return@withContext Result.success(0)
        if (!stillAuthorized()) {
            return@withContext Result.failure(
                ReconciliationAuthorizationRevokedException("SAF root no longer authorized before reconcile"),
            )
        }
        val repo = musicLibraryRepository ?: return@withContext Result.success(0)
        try {
            val rows = trackDao.getTracksForSourceNow(sourceId)
            if (rows.isEmpty()) {
                if (!(isFullSnapshot && verifiedEmptySnapshot)) {
                    return@withContext Result.success(0)
                }
                val validUri = treeUriForPermissionCheck != null &&
                    (sourceId == CUSTOM_ROOT_SOURCE_ID || customRootSourceId(treeUriForPermissionCheck) == sourceId) &&
                    hasPermission(treeUriForPermissionCheck)
                if (!validUri) {
                    val denied = SecurityException("SAF permission or tree URI invalid before empty prune")
                    if (stillAuthorized()) {
                        setReconcileErrorWarning("Reconciliación SAF incompleta (PermissionDenied)")
                    }
                    return@withContext Result.failure(denied)
                }
            }
            val fullPrune = isFullSnapshot && (rows.isNotEmpty() || verifiedEmptySnapshot)
            val outcome = repo.reconcileLocalLibraryTracks(
                tracks = rows.map { it.toTrack() },
                libraryId = libraryId,
                origin = "SAF",
                isFullSnapshot = fullPrune,
                expectedOrigin = if (fullPrune) "SAF" else null,
                stillAuthorized = stillAuthorized,
            )
            outcome.onSuccess {
                if (stillAuthorized()) {
                    setReconcileErrorWarning(null)
                }
            }.onFailure { error ->
                if (stillAuthorized() && error !is ReconciliationAuthorizationRevokedException) {
                    val reason = error.javaClass.simpleName
                    setReconcileErrorWarning("Reconciliación SAF incompleta ($reason)")
                    android.util.Log.w("SafMediaRepository", "SAF library reconciliation failed: $reason")
                }
            }
            outcome
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val reason = error.javaClass.simpleName
            if (stillAuthorized() && error !is ReconciliationAuthorizationRevokedException) {
                setReconcileErrorWarning("Reconciliación SAF incompleta ($reason)")
                android.util.Log.w("SafMediaRepository", "SAF library reconciliation failed: $reason")
            }
            Result.failure(error)
        }
    }

    /** Surfaces pending/deferred SAF cleanup failures on a dedicated warning channel. */
    fun reportPendingCleanupWarning(warning: String?) {
        setPendingCleanupWarning(warning)
    }

    /**
     * Removes an inactive/staged source AND cleans up verified `origin = 'SAF'` memberships
     * plus unreferenced SAF `track_locations` inside ONE Room `@Transaction` under
     * [MusicRootCommitGate] (R23-AUD-01).
     */
    suspend fun clearSourceWithAuthority(
        authority: SafSourceRemovalAuthority,
        stillAuthorized: () -> Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!authority.allowsMembershipCleanup()) {
            return@withContext Result.failure(
                ReconciliationAuthorizationRevokedException(
                    "SAF source removal denied for status=${authority.accessStatus.name}",
                ),
            )
        }
        if (!stillAuthorized()) {
            return@withContext Result.failure(
                ReconciliationAuthorizationRevokedException("SAF source removal authority revoked"),
            )
        }
        val outcome = MusicRootCommitGate.withCommitLock {
            if (!stillAuthorized()) {
                return@withCommitLock Result.failure<Int>(
                    ReconciliationAuthorizationRevokedException("SAF source removal authority revoked at commit"),
                )
            }
            val repo = musicLibraryRepository
            if (repo == null) {
                try {
                    trackDao.clearSourceWithEvidenceAuthorized(authority.sourceId, stillAuthorized)
                    Result.success(0)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            } else {
                repo.removeSafSourceAndClearIndexLocked(
                    trackDao = trackDao,
                    libraryId = authority.ownerLibraryId,
                    sourceId = authority.sourceId,
                    expectedActiveSourceId = authority.expectedActiveSourceId,
                    stillAuthorized = stillAuthorized,
                )
            }
        }
        if (outcome.isSuccess) {
            localMediaRepository?.invalidateCache()
        }
        outcome
    }

    fun treeDisplayName(treeUri: Uri): String =
        readableDisplayNameOrNull(treeUri) ?: MusicRoot.CUSTOM_FALLBACK_NAME

    private fun readableDisplayNameOrNull(treeUri: Uri): String? {
        val documentUri = try {
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
        } catch (_: IllegalArgumentException) {
            return null
        }
        return try {
            context.contentResolver.query(
                documentUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }?.let(::normalizeTreeDisplayName) ?: MusicRoot.CUSTOM_FALLBACK_NAME
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            MusicRoot.CUSTOM_FALLBACK_NAME
        }
    }

    private data class TreeMetadata(
        val title: String = "",
        val artist: String = "Unknown Artist",
        val album: String = "Unknown Album",
        val albumArtist: String = "",
        val genre: String = "",
        val embedded: EmbeddedTagFields? = null,
        val duration: Long = 0L,
    )

    private fun retrieverMetadata(uri: Uri): TreeMetadata {
        // One bounded read per indexed SAF file, never a second pass for genre.
        val embedded = try {
            UriEmbeddedTags.read(context, uri)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            TreeMetadata(
                title = MetadataFieldMerge.choose(embedded?.title,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)),
                artist = MetadataFieldMerge.choose(embedded?.artist,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST), "Unknown Artist"),
                album = MetadataFieldMerge.choose(embedded?.album,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM), "Unknown Album"),
                albumArtist = MetadataFieldMerge.choose(embedded?.albumArtist,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)),
                genre = GenreMetadataMerge.choose(embedded?.genre, null,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)),
                embedded = embedded,
                duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Embedded tags remain useful when the platform retriever rejects a codec.
            TreeMetadata(
                title = embedded?.title.orEmpty(),
                artist = MetadataFieldMerge.choose(embedded?.artist, null, "Unknown Artist"),
                album = MetadataFieldMerge.choose(embedded?.album, null, "Unknown Album"),
                albumArtist = embedded?.albumArtist.orEmpty(),
                genre = embedded?.genre.orEmpty(),
                embedded = embedded,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }
}
