package org.michimusic.mobile.library

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MusicRoot
import org.michimusic.data.repository.MusicRootCommitGate
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.data.repository.MusicRootType
import org.michimusic.data.repository.PendingSafReconcile
import org.michimusic.data.repository.RootScanSummary
import org.michimusic.data.repository.SafMediaRepository
import org.michimusic.data.repository.SafSourceAccessStatus
import org.michimusic.data.repository.SafSourceRemovalAuthority
import org.michimusic.data.repository.SafSourceRemovalReason
import org.michimusic.data.repository.TreeIndexResult
import org.michimusic.player.AudioController
import org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate

/** A prospective choice held by the Wizard until its completion transaction. */
sealed interface MusicRootSelection {
    data object DefaultMusic : MusicRootSelection
    data class CustomTree(val treeUri: Uri) : MusicRootSelection
}

enum class MusicRootError {
    PERMISSION_DENIED,
    READ_FAILED,
    SAVE_FAILED,
    NO_PERMISSION,
}

data class MusicRootChange(
    val success: Boolean,
    val root: MusicRoot,
    val previousRoot: MusicRoot? = null,
    val trackCount: Int = 0,
    val error: MusicRootError? = null,
    val message: String? = null,
    internal val newSourceId: String? = null,
    internal val previousSourceId: String? = null,
)

/**
 * One app-wide authority for the local music root. Wizard and Settings never
 * write SharedPreferences or Room directly: both prepare/index and then confirm
 * through this object, so the last confirmed root is the only active catalog.
 */
class MusicRootAuthority(
    private val preferences: MusicRootPreferences,
    private val safRepository: SafMediaRepository,
    private val localMediaRepository: LocalMediaRepository,
    private val audioController: AudioController,
) {
    private val changeMutex = Mutex()
    private val _currentRoot = MutableStateFlow(preferences.currentRoot())
    val currentRoot: StateFlow<MusicRoot> = _currentRoot.asStateFlow()

    // D16: observe the *existing persistent* root stamp. Do not mint a second epoch:
    // MusicRootPreferences.currentRootStamp() already covers successful A -> B -> A
    // root commits and wizard rollbacks. revision separately covers rescans.
    private val _reviewStamp = MutableStateFlow(preferences.currentRootStamp())
    val reviewStamp: StateFlow<org.michimusic.data.repository.MusicRootStamp> = _reviewStamp.asStateFlow()

    fun currentReviewStamp(): org.michimusic.data.repository.MusicRootStamp =
        preferences.currentRootStamp()

    private fun publishReviewStamp() {
        _reviewStamp.value = preferences.currentRootStamp()
    }

    /** Emits only after a confirmed change; Library/Search observers reload from it. */
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _lastScan = MutableStateFlow(preferences.lastScan())
    val lastScan: StateFlow<RootScanSummary?> = _lastScan.asStateFlow()

    // R23-AUD-01 / R24-AUD-01: Durable pending SAF cleanups AND pending active-root reconciliation
    // marker persisted atomically with root commits in MusicRootPreferences so crashes, cancellations,
    // or write failures never silently drop recovery obligations.
    private val pendingSafCleanups = LinkedHashMap<String, SafSourceRemovalReason>().apply {
        val loaded = preferences.pendingSafCleanups()
        @Suppress("SENSELESS_COMPARISON")
        if (loaded != null) {
            val activeSource = _currentRoot.value.sourceId
            loaded.forEach { (src, reason) ->
                if (src != activeSource) put(src, reason)
            }
        }
    }
    private val _pendingSafCleanupSources = MutableStateFlow(pendingSafCleanups.keys.toSet())
    val pendingSafCleanupSources: StateFlow<Set<String>> = _pendingSafCleanupSources.asStateFlow()

    private val _pendingSafReconcileState = MutableStateFlow(
        preferences.pendingSafReconcileState()
            ?.takeIf { !_currentRoot.value.isDefault && it.sourceId == _currentRoot.value.sourceId },
    )
    private val _pendingSafReconcileSource = MutableStateFlow(_pendingSafReconcileState.value?.sourceId)
    val pendingSafReconcileSource: StateFlow<String?> = _pendingSafReconcileSource.asStateFlow()
    private var cleanupPersistFailed: Boolean = false
    private var reconcilePersistFailed: Boolean = false

    init {
        refreshPendingWarning()
    }

    private fun refreshPendingWarning(detail: String? = null) {
        when {
            cleanupPersistFailed || reconcilePersistFailed ->
                safRepository.reportPendingCleanupWarning("Limpieza SAF pendiente (PersistFailed)")
            detail != null -> safRepository.reportPendingCleanupWarning("Limpieza SAF pendiente ($detail)")
            pendingSafCleanups.isNotEmpty() ->
                safRepository.reportPendingCleanupWarning("Limpieza SAF pendiente (${pendingSafCleanups.size})")
            _pendingSafReconcileState.value != null ->
                safRepository.reportPendingCleanupWarning("Reconciliación SAF pendiente")
            else -> safRepository.reportPendingCleanupWarning(null)
        }
    }

    private fun persistPendingCleanupsLocked(): Boolean {
        val ok = preferences.savePendingSafCleanups(pendingSafCleanups)
        if (!ok) {
            cleanupPersistFailed = true
            android.util.Log.w("MusicRootAuthority", "Failed to persist pending SAF cleanups")
            refreshPendingWarning("PersistFailed")
        } else {
            cleanupPersistFailed = false
            _pendingSafCleanupSources.value = pendingSafCleanups.keys.toSet()
            refreshPendingWarning()
        }
        return ok
    }

    private fun enqueuePendingSafCleanupLocked(
        sourceId: String,
        reason: SafSourceRemovalReason,
        detail: String? = null,
    ): Boolean {
        if (_currentRoot.value.sourceId == sourceId) return true
        pendingSafCleanups[sourceId] = reason
        _pendingSafCleanupSources.value = pendingSafCleanups.keys.toSet()
        val ok = preferences.savePendingSafCleanups(pendingSafCleanups)
        if (!ok) {
            cleanupPersistFailed = true
            android.util.Log.w("MusicRootAuthority", "Failed to persist pending SAF cleanup for $sourceId")
            refreshPendingWarning("PersistFailed")
        } else {
            cleanupPersistFailed = false
            refreshPendingWarning(detail)
        }
        return ok
    }

    private fun clearPendingSafCleanupLocked(sourceId: String): Boolean {
        if (sourceId !in pendingSafCleanups) return true
        val prevReason = pendingSafCleanups.remove(sourceId)
        val ok = preferences.savePendingSafCleanups(pendingSafCleanups)
        if (!ok && prevReason != null) {
            pendingSafCleanups[sourceId] = prevReason
            cleanupPersistFailed = true
            android.util.Log.w("MusicRootAuthority", "Failed to persist clearing pending SAF cleanup for $sourceId")
            refreshPendingWarning("PersistFailed")
        } else {
            cleanupPersistFailed = false
            _pendingSafCleanupSources.value = pendingSafCleanups.keys.toSet()
            refreshPendingWarning()
        }
        return ok
    }

    private fun setPendingSafReconcileStateLocked(state: PendingSafReconcile?): Boolean {
        val clean = state?.takeIf {
            it.sourceId.isNotBlank() && !_currentRoot.value.isDefault && it.sourceId == _currentRoot.value.sourceId
        }
        if (clean != null) {
            _pendingSafReconcileState.value = clean
            _pendingSafReconcileSource.value = clean.sourceId
        }
        val ok = preferences.savePendingSafReconcileState(clean)
        if (ok) {
            reconcilePersistFailed = false
            _pendingSafReconcileState.value = clean
            _pendingSafReconcileSource.value = clean?.sourceId
            refreshPendingWarning()
        } else {
            reconcilePersistFailed = true
            android.util.Log.w("MusicRootAuthority", "Failed to persist pending SAF reconcile state")
            refreshPendingWarning("PersistFailed")
        }
        return ok
    }

    private fun syncInMemorySafStateAfterAtomicCommit(
        newRoot: MusicRoot,
        enqueuedCleanup: Pair<String, SafSourceRemovalReason>?,
        clearedCleanupSourceId: String?,
        pendingReconcileState: PendingSafReconcile?,
    ) {
        clearedCleanupSourceId?.let { pendingSafCleanups.remove(it) }
        newRoot.sourceId?.let { pendingSafCleanups.remove(it) }
        if (enqueuedCleanup != null &&
            enqueuedCleanup.first.isNotBlank() &&
            enqueuedCleanup.first != newRoot.sourceId
        ) {
            pendingSafCleanups[enqueuedCleanup.first] = enqueuedCleanup.second
        }
        cleanupPersistFailed = false
        reconcilePersistFailed = false
        _pendingSafCleanupSources.value = pendingSafCleanups.keys.toSet()
        val cleanRec = pendingReconcileState
            ?.takeIf { it.sourceId.isNotBlank() && !newRoot.isDefault && it.sourceId == newRoot.sourceId }
        _pendingSafReconcileState.value = cleanRec
        _pendingSafReconcileSource.value = cleanRec?.sourceId
        refreshPendingWarning()
    }

    /** Validates the native tree grant and returns its user-visible name. */
    suspend fun previewCustomRoot(treeUri: Uri): String? = safRepository.prepareSelection(treeUri)

    /** This property never grants access; it reflects an already-retained opt-in. */
    fun canWriteCurrentRoot(): Boolean {
        val root = _currentRoot.value
        if (root.isDefault) return false
        val uri = root.treeUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return false
        return safRepository.hasPermission(uri) && safRepository.hasWritePermission(uri)
    }

    /** Explicit second picker action. Never grant WRITE to a different folder. */
    suspend fun enableWriteForSelectedRoot(selectedTree: Uri): Boolean = changeMutex.withLock {
        val root = preferences.currentRoot()
        if (root.isDefault || root.treeUri != selectedTree.toString() ||
            !safRepository.hasPermission(selectedTree)
        ) return@withLock false
        safRepository.takePersistableWritePermission(selectedTree)
    }

    /** No implicit folder creation when choosing a library or scanning music. */
    suspend fun createSubfolder(
        name: String,
        expectedRootTreeUri: String,
    ): org.michimusic.data.repository.MusicFolderCreationResult = changeMutex.withLock {
        val current = preferences.currentRoot()
        if (current.isDefault) {
            return@withLock org.michimusic.data.repository.MusicFolderCreationResult.PermissionDenied
        }
        if (current.treeUri != expectedRootTreeUri) {
            return@withLock org.michimusic.data.repository.MusicFolderCreationResult.Failed(
                "La carpeta musical cambió. Vuelve a confirmar la ubicación.",
            )
        }
        val tree = current.treeUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: return@withLock org.michimusic.data.repository.MusicFolderCreationResult.Failed(
                "La carpeta musical ya no está disponible.",
            )
        safRepository.createRootSubfolder(tree, name)
    }

    /** Single authority for local catalog visibility; no deletion of original audio. */
    suspend fun hideLocalTrack(
        trackId: String,
        expectedUri: String,
        expectedFingerprint: String? = null,
    ): org.michimusic.data.repository.LocalVisibilityResult = changeMutex.withLock {
        val result = localMediaRepository.hideFromCurrentLibrary(
            trackId,
            expectedUri,
            expectedFingerprint,
        )
        if (result == org.michimusic.data.repository.LocalVisibilityResult.Hidden) {
            _revision.value += 1
        }
        result
    }

    suspend fun restoreHiddenTrack(
        trackId: String,
        expectedSource: String,
    ): org.michimusic.data.repository.LocalVisibilityResult = changeMutex.withLock {
        val result = localMediaRepository.restoreInCurrentLibrary(trackId, expectedSource)
        if (result == org.michimusic.data.repository.LocalVisibilityResult.Restored) {
            _revision.value += 1
        }
        result
    }

    fun currentLocalVisibilitySource(): String = localMediaRepository.currentVisibilitySource()

    /** Shares the same mutex as SAF root changes and single-track removals. */
    suspend fun hideLocalSelection(
        selection: List<org.michimusic.data.repository.LocalVisibilitySelection>,
        expectedSource: String,
    ): org.michimusic.data.repository.LocalVisibilityBatchResult = hideLocalSelection(
        selection, expectedSource, _revision.value,
    )

    /**
     * Optimistic visibility fence: a stale screen cannot hide rows from a newer
     * library revision. The revision is compared under the root-change mutex.
     */
    suspend fun hideLocalSelection(
        selection: List<org.michimusic.data.repository.LocalVisibilitySelection>,
        expectedSource: String,
        expectedRevision: Long,
    ): org.michimusic.data.repository.LocalVisibilityBatchResult = changeMutex.withLock {
        if (_revision.value != expectedRevision) {
            return@withLock org.michimusic.data.repository.LocalVisibilityBatchResult.Rejected(
                "La biblioteca local cambió; vuelve a intentar la acción.",
            )
        }
        val result = localMediaRepository.hideSelectionFromCurrentLibrary(selection, expectedSource)
        if (result is org.michimusic.data.repository.LocalVisibilityBatchResult.Hidden) {
            _revision.value += 1
        }
        result
    }

    suspend fun hiddenTracks(): List<org.michimusic.data.cache.LibraryExclusionEntity> =
        changeMutex.withLock { localMediaRepository.hiddenInCurrentLibrary() }

    fun permissionRevoked(): Boolean {
        val root = _currentRoot.value
        val uri = root.treeUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return false
        return !root.isDefault && !safRepository.hasPermission(uri)
    }

    /**
     * Indexes a custom tree before touching the active root, then commits the
     * preference. [clearPlayback] is false for the Wizard, which activates the
     * change only after onboarding completion succeeds.
     */
    suspend fun apply(
        selection: MusicRootSelection,
        clearPlayback: Boolean = true,
        onProgress: (Int) -> Unit = {},
    ): MusicRootChange = changeMutex.withLock {
        val previous = preferences.currentRoot()
        val previousSource = previous.sourceId
        val candidate = when (selection) {
            MusicRootSelection.DefaultMusic -> MusicRoot.Default to 0
            is MusicRootSelection.CustomTree -> {
                // R23-AUD-01: Stage index WITHOUT mutating active canonical memberships until saveRoot commits.
                when (val indexed = safRepository.indexTree(selection.treeUri, onProgress, reconcileActiveCatalog = false)) {
                    is TreeIndexResult.Success -> MusicRoot(
                        type = MusicRootType.CUSTOM_TREE,
                        treeUri = indexed.treeUri.toString(),
                        displayName = indexed.displayName,
                        sourceId = indexed.sourceId,
                    ) to indexed.trackCount
                    TreeIndexResult.PermissionDenied -> return@withLock MusicRootChange(
                        success = false,
                        root = previous,
                        error = MusicRootError.PERMISSION_DENIED,
                        message = "El permiso de la carpeta no está disponible.",
                    )
                    is TreeIndexResult.Failed -> return@withLock MusicRootChange(
                        success = false,
                        root = previous,
                        error = MusicRootError.READ_FAILED,
                        message = indexed.message,
                    )
                }
            }
        }
        val root = candidate.first
        val count = candidate.second
        val changed = root != previous

        // D17 / R22-AUD-11 / R24-AUD-01: Persist root, epoch, pending previous-source cleanup, AND
        // pending active-root reconciliation marker in ONE atomic SharedPreferences commit.
        val enqueueCleanup = if (changed && !previous.isDefault && previousSource != null && previousSource != root.sourceId) {
            previousSource to SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED
        } else {
            null
        }
        val pendingReconcile = if (changed && !root.isDefault) {
            root.sourceId?.let { PendingSafReconcile(it, count == 0) }
        } else {
            null
        }
        if (changed && !ArtistArtworkWriteGate.guarding {
                MusicRootCommitGate.withCommitLock {
                    preferences.saveRootWithSafState(
                        root = root,
                        enqueuePendingCleanup = enqueueCleanup,
                        clearPendingCleanupSourceId = root.sourceId,
                        pendingReconcileSourceId = pendingReconcile?.sourceId,
                        pendingReconcileVerifiedEmpty = pendingReconcile?.verifiedEmpty ?: false,
                    )
                }
            }
        ) {
            if (selection is MusicRootSelection.CustomTree && root.sourceId != previousSource) {
                root.sourceId?.let { stagedId ->
                    val enqueued = enqueuePendingSafCleanupLocked(stagedId, SafSourceRemovalReason.STAGED_ROLLBACK)
                    if (enqueued) {
                        clearRemovedSafSource(stagedId, SafSourceRemovalReason.STAGED_ROLLBACK)
                    }
                }
            }
            return@withLock MusicRootChange(
                success = false,
                root = previous,
                error = MusicRootError.SAVE_FAILED,
                message = "No se pudo guardar la carpeta de música.",
            )
        }

        _currentRoot.value = root
        if (changed) {
            publishReviewStamp()
            syncInMemorySafStateAfterAtomicCommit(
                newRoot = root,
                enqueuedCleanup = enqueueCleanup,
                clearedCleanupSourceId = root.sourceId,
                pendingReconcileState = pendingReconcile,
            )
        } else if (!root.isDefault && root.sourceId != null) {
            setPendingSafReconcileStateLocked(PendingSafReconcile(root.sourceId!!, count == 0))
        }
        if (!root.isDefault) {
            val summary = RootScanSummary(System.currentTimeMillis(), count, sourceId = root.sourceId)
            preferences.recordScan(count, sourceId = root.sourceId)
            _lastScan.value = summary
        }

        if (clearPlayback && (changed || !root.isDefault)) {
            activateLocked(previous, verifiedEmptyActiveScan = (!root.isDefault && count == 0))
        }

        MusicRootChange(
            success = true,
            root = root,
            previousRoot = if (changed) previous else null,
            trackCount = count,
            newSourceId = root.sourceId,
            previousSourceId = previousSource,
        )
    }

    /** Called by the Wizard after its onboarding completion transaction succeeds. */
    suspend fun activate(change: MusicRootChange) {
        if (!change.success || change.previousRoot == null) return
        changeMutex.withLock {
            if (_currentRoot.value != change.root) return@withLock
            activateLocked(
                previous = change.previousRoot,
                verifiedEmptyActiveScan = (!change.root.isDefault && change.trackCount == 0),
            )
        }
    }

    /** Restores the prior root if the Wizard's completion transaction fails. */
    suspend fun rollback(change: MusicRootChange): Boolean = changeMutex.withLock {
        val previous = change.previousRoot ?: return@withLock true
        val newSource = change.newSourceId
        val enqueueCleanup = if (newSource != null && newSource != change.previousSourceId) {
            newSource to SafSourceRemovalReason.STAGED_ROLLBACK
        } else {
            null
        }
        val pendingReconcile = if (!previous.isDefault) {
            previous.sourceId?.let { PendingSafReconcile(it, false) }
        } else {
            null
        }
        if (!ArtistArtworkWriteGate.guarding {
                MusicRootCommitGate.withCommitLock {
                    preferences.saveRootWithSafState(
                        root = previous,
                        enqueuePendingCleanup = enqueueCleanup,
                        clearPendingCleanupSourceId = previous.sourceId,
                        pendingReconcileSourceId = pendingReconcile?.sourceId,
                        pendingReconcileVerifiedEmpty = false,
                    )
                }
            }
        ) return@withLock false
        _currentRoot.value = previous
        publishReviewStamp() // The existing persisted epoch advanced on rollback.
        syncInMemorySafStateAfterAtomicCommit(
            newRoot = previous,
            enqueuedCleanup = enqueueCleanup,
            clearedCleanupSourceId = previous.sourceId,
            pendingReconcileState = pendingReconcile,
        )
        var reconcileOk = true
        if (!previous.isDefault && previous.sourceId != null) {
            reconcileOk = reconcileConfirmedActiveRootLocked(
                activeRoot = previous,
                verifiedEmptySnapshot = false,
            )
        }
        val failedSources = HashSet<String>()
        if (reconcileOk && newSource != null && newSource != change.previousSourceId) {
            if (!clearRemovedSafSource(newSource, SafSourceRemovalReason.STAGED_ROLLBACK)) {
                failedSources += newSource
            }
        }
        if (reconcileOk) {
            drainPendingSafCleanupsLocked(excludeSources = failedSources)
        }
        true
    }

    suspend fun restoreDefault(clearPlayback: Boolean = true): MusicRootChange =
        apply(MusicRootSelection.DefaultMusic, clearPlayback)

    suspend fun rescan(
        onProgress: (Int) -> Unit = {},
    ): MusicRootChange = changeMutex.withLock {
        val root = preferences.currentRoot()
        if (root.isDefault) {
            localMediaRepository.invalidateCache()
            _revision.value += 1
            return@withLock MusicRootChange(success = true, root = root)
        }
        val treeUri = root.treeUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: return@withLock MusicRootChange(
                success = false,
                root = root,
                error = MusicRootError.READ_FAILED,
                message = "La carpeta guardada no es válida.",
            )
        when (val indexed = safRepository.indexTree(treeUri, onProgress, reconcileActiveCatalog = false)) {
            is TreeIndexResult.Success -> {
                val sourceChanged = indexed.sourceId != root.sourceId
                val activeRoot = if (!sourceChanged) {
                    root.sourceId?.let { sameId ->
                        setPendingSafReconcileStateLocked(PendingSafReconcile(sameId, indexed.trackCount == 0))
                    }
                    root
                } else {
                    val migrated = root.copy(sourceId = indexed.sourceId)
                    // Keep excluded songs excluded when upgrading a legacy SAF source.
                    // Only copy metadata; leave old rows for safe rollback/onboarding recovery.
                    try {
                        root.sourceId?.let { oldSource ->
                            localMediaRepository.copyVisibilityToMigratedSource(
                                oldSource,
                                indexed.sourceId,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        return@withLock MusicRootChange(
                            success = false,
                            root = root,
                            error = MusicRootError.SAVE_FAILED,
                            message = "No se pudo preservar la lista de canciones ocultas.",
                        )
                    }
                    val enqueueCleanup = root.sourceId?.takeIf { it != indexed.sourceId }?.let { oldSource ->
                        oldSource to SafSourceRemovalReason.LEGACY_SOURCE_MIGRATED
                    }
                    val migratedReconcile = PendingSafReconcile(indexed.sourceId, indexed.trackCount == 0)
                    if (!ArtistArtworkWriteGate.guarding {
                            MusicRootCommitGate.withCommitLock {
                                preferences.saveRootWithSafState(
                                    root = migrated,
                                    enqueuePendingCleanup = enqueueCleanup,
                                    clearPendingCleanupSourceId = indexed.sourceId,
                                    pendingReconcileSourceId = migratedReconcile.sourceId,
                                    pendingReconcileVerifiedEmpty = migratedReconcile.verifiedEmpty,
                                )
                            }
                        }
                    ) {
                        val enqueued = enqueuePendingSafCleanupLocked(indexed.sourceId, SafSourceRemovalReason.STAGED_ROLLBACK)
                        if (enqueued) {
                            clearRemovedSafSource(indexed.sourceId, SafSourceRemovalReason.STAGED_ROLLBACK)
                        }
                        return@withLock MusicRootChange(
                            success = false,
                            root = root,
                            error = MusicRootError.SAVE_FAILED,
                            message = "No se pudo actualizar el índice de la carpeta. La biblioteca anterior sigue intacta.",
                        )
                    }
                    _currentRoot.value = migrated
                    publishReviewStamp() // saveRootWithSafState() advanced the persisted epoch.
                    syncInMemorySafStateAfterAtomicCommit(
                        newRoot = migrated,
                        enqueuedCleanup = enqueueCleanup,
                        clearedCleanupSourceId = indexed.sourceId,
                        pendingReconcileState = migratedReconcile,
                    )
                    migrated
                }
                val reconcileOk = reconcileConfirmedActiveRootLocked(
                    activeRoot = activeRoot,
                    verifiedEmptySnapshot = (indexed.trackCount == 0),
                    treeUriOverride = treeUri,
                )
                localMediaRepository.invalidateCache()
                if (sourceChanged) audioController.clearQueue()
                val scanError = if (reconcileOk) null else "Reconciliación SAF pendiente"
                preferences.recordScan(indexed.trackCount, error = scanError, sourceId = activeRoot.sourceId)
                _lastScan.value = RootScanSummary(
                    System.currentTimeMillis(),
                    indexed.trackCount,
                    error = scanError,
                    sourceId = activeRoot.sourceId,
                )
                _revision.value += 1
                val failedSources = HashSet<String>()
                if (sourceChanged && reconcileOk) {
                    root.sourceId?.takeIf { it != indexed.sourceId }?.let { oldSource ->
                        if (!clearRemovedSafSource(oldSource, SafSourceRemovalReason.LEGACY_SOURCE_MIGRATED)) {
                            failedSources += oldSource
                        }
                    }
                }
                if (reconcileOk) {
                    drainPendingSafCleanupsLocked(excludeSources = failedSources)
                }
                MusicRootChange(
                    success = reconcileOk,
                    root = activeRoot,
                    trackCount = indexed.trackCount,
                    error = if (reconcileOk) null else MusicRootError.SAVE_FAILED,
                    message = scanError,
                )
            }
            TreeIndexResult.PermissionDenied -> MusicRootChange(
                success = false,
                root = root,
                error = MusicRootError.PERMISSION_DENIED,
                message = "El permiso de esta carpeta se revocó. Vuelve a elegirla.",
            )
            is TreeIndexResult.Failed -> MusicRootChange(
                success = false,
                root = root,
                error = MusicRootError.READ_FAILED,
                message = indexed.message,
            )
        }
    }

    /**
     * Startup/explicit recovery (R24-AUD-01): first ensures any pending reconciliation of the
     * active SAF root has succeeded, and ONLY THEN drains pending cleanups of replaced SAF roots.
     */
    suspend fun recoverPendingSafOperations(): Int = changeMutex.withLock {
        val activeRoot = _currentRoot.value
        val pendingRec = _pendingSafReconcileState.value ?: preferences.pendingSafReconcileState()
        if (pendingRec != null) {
            if (!activeRoot.isDefault && activeRoot.sourceId == pendingRec.sourceId) {
                val ok = reconcileConfirmedActiveRootLocked(
                    activeRoot = activeRoot,
                    verifiedEmptySnapshot = pendingRec.verifiedEmpty,
                )
                if (!ok) return@withLock 0
            } else {
                if (!setPendingSafReconcileStateLocked(null)) return@withLock 0
            }
        }
        drainPendingSafCleanupsLocked()
    }

    /** Explicitly retries any SAF source cleanups deferred by error or cancellation (R23-AUD-01 / R24-AUD-01). */
    suspend fun retryPendingSafCleanups(): Int = recoverPendingSafOperations()

    private suspend fun reconcileConfirmedActiveRootLocked(
        activeRoot: MusicRoot,
        verifiedEmptySnapshot: Boolean,
        treeUriOverride: Uri? = null,
    ): Boolean {
        val activeSourceId = activeRoot.sourceId ?: return true
        val confirmedStamp = preferences.currentRootStamp()
        val treeUri = treeUriOverride ?: activeRoot.treeUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val recOutcome = safRepository.reconcileIndexedSource(
            sourceId = activeSourceId,
            isFullSnapshot = true,
            verifiedEmptySnapshot = verifiedEmptySnapshot,
            treeUriForPermissionCheck = treeUri,
            stillAuthorized = {
                val live = preferences.currentRootAndStamp()
                live.second == confirmedStamp &&
                    !live.first.isDefault &&
                    live.first.sourceId == activeSourceId
            },
        )
        @Suppress("SENSELESS_COMPARISON")
        return when {
            recOutcome == null -> {
                setPendingSafReconcileStateLocked(PendingSafReconcile(activeSourceId, verifiedEmptySnapshot))
                false
            }
            recOutcome.isSuccess -> {
                if (_pendingSafReconcileState.value?.sourceId == activeSourceId) {
                    setPendingSafReconcileStateLocked(null)
                } else {
                    true
                }
            }
            else -> {
                val err = recOutcome.exceptionOrNull()
                if (err !is org.michimusic.data.repository.ReconciliationAuthorizationRevokedException) {
                    setPendingSafReconcileStateLocked(PendingSafReconcile(activeSourceId, verifiedEmptySnapshot))
                }
                false
            }
        }
    }

    private suspend fun drainPendingSafCleanupsLocked(excludeSources: Set<String> = emptySet()): Int {
        if (pendingSafCleanups.isEmpty()) return 0
        var cleared = 0
        var removedActive = false
        val snapshot = pendingSafCleanups.entries.map { it.key to it.value }
        for ((pendingSource, reason) in snapshot) {
            if (pendingSource in excludeSources) continue
            if (_currentRoot.value.sourceId == pendingSource) {
                pendingSafCleanups.remove(pendingSource)
                removedActive = true
                continue
            }
            if (clearRemovedSafSource(pendingSource, reason)) {
                cleared++
            }
        }
        if (removedActive) {
            persistPendingCleanupsLocked()
        }
        return cleared
    }

    private fun recordPendingSafCleanup(sourceId: String, reason: SafSourceRemovalReason, detail: String) {
        enqueuePendingSafCleanupLocked(sourceId, reason, detail)
    }

    private suspend fun clearRemovedSafSource(
        sourceId: String,
        reason: SafSourceRemovalReason,
    ): Boolean {
        val snap = preferences.currentRootAndStamp()
        @Suppress("SENSELESS_COMPARISON")
        val expectedActiveRoot = if (snap != null && snap.first != null) snap.first else _currentRoot.value
        @Suppress("SENSELESS_COMPARISON")
        val expectedActiveStamp = if (snap != null && snap.second != null) snap.second else preferences.currentRootStamp()
        val expectedActiveSource = expectedActiveRoot.takeUnless { it.isDefault }?.sourceId
        val authority = SafSourceRemovalAuthority(
            sourceId = sourceId,
            reason = reason,
            accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
            expectedActiveSourceId = expectedActiveSource,
            expectedActiveRootStamp = expectedActiveStamp,
        )
        if (!authority.allowsMembershipCleanup()) return false
        return try {
            val outcome = safRepository.clearSourceWithAuthority(
                authority = authority,
                stillAuthorized = {
                    val live = preferences.currentRootAndStamp()
                    live.second == expectedActiveStamp &&
                        (live.first.isDefault || live.first.sourceId != sourceId)
                },
            )
            // Guard against relaxed mock return values in unit tests without treating null as success.
            @Suppress("SENSELESS_COMPARISON")
            if (outcome == null) {
                false
            } else if (outcome.isFailure) {
                val err = outcome.exceptionOrNull()
                if (err is org.michimusic.data.repository.ReconciliationAuthorizationRevokedException) {
                    android.util.Log.d(
                        "MusicRootAuthority",
                        "SAF source cleanup revoked by newer root change: ${err.message}",
                    )
                } else {
                    val code = err?.javaClass?.simpleName ?: "CleanupFailed"
                    recordPendingSafCleanup(sourceId, reason, code)
                    android.util.Log.w(
                        "MusicRootAuthority",
                        "Deferred SAF source clear because cleanup failed: $code",
                    )
                }
                false
            } else {
                clearPendingSafCleanupLocked(sourceId)
            }
        } catch (cancelled: CancellationException) {
            recordPendingSafCleanup(sourceId, reason, "Cancelled")
            throw cancelled
        } catch (err: Exception) {
            val code = err.javaClass.simpleName
            recordPendingSafCleanup(sourceId, reason, code)
            android.util.Log.w(
                "MusicRootAuthority",
                "Deferred SAF source clear after unexpected error: $code",
            )
            false
        }
    }

    private suspend fun activateLocked(
        previous: MusicRoot,
        verifiedEmptyActiveScan: Boolean = false,
    ) {
        val activeRoot = _currentRoot.value
        val previousSource = previous.sourceId
        // Defensive fallback if caller arrived outside saveRootWithSafState.
        if (!previous.isDefault && previousSource != null && previousSource != activeRoot.sourceId &&
            previousSource !in pendingSafCleanups
        ) {
            enqueuePendingSafCleanupLocked(previousSource, SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED)
        }
        audioController.clearQueue()
        val reconcileOk = if (!activeRoot.isDefault) {
            reconcileConfirmedActiveRootLocked(
                activeRoot = activeRoot,
                verifiedEmptySnapshot = verifiedEmptyActiveScan,
            )
        } else {
            true
        }
        localMediaRepository.invalidateCache()
        _revision.value += 1
        val failedSources = HashSet<String>()
        if (reconcileOk && !previous.isDefault && previousSource != null && previousSource != activeRoot.sourceId) {
            if (!clearRemovedSafSource(previousSource, SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED)) {
                failedSources += previousSource
            }
        }
        if (reconcileOk) {
            drainPendingSafCleanupsLocked(excludeSources = failedSources)
        }
    }
}
