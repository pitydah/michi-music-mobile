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

    // R23-AUD-01 / R2.4: Durable pending SAF source cleanups persisted in MusicRootPreferences so
    // cancelled/failed cleanups and Wizard staged switches survive process death and retry cleanly.
    private val pendingSafCleanups = LinkedHashMap<String, SafSourceRemovalReason>().apply {
        val loaded = preferences.pendingSafCleanups()
        @Suppress("SENSELESS_COMPARISON")
        if (loaded != null) putAll(loaded)
    }
    private val _pendingSafCleanupSources = MutableStateFlow(pendingSafCleanups.keys.toSet())
    val pendingSafCleanupSources: StateFlow<Set<String>> = _pendingSafCleanupSources.asStateFlow()

    init {
        if (pendingSafCleanups.isNotEmpty()) {
            safRepository.reportPendingCleanupWarning("Limpieza SAF pendiente (${pendingSafCleanups.size})")
        }
    }

    private fun persistPendingCleanupsLocked() {
        _pendingSafCleanupSources.value = pendingSafCleanups.keys.toSet()
        preferences.savePendingSafCleanups(pendingSafCleanups)
        if (pendingSafCleanups.isEmpty()) {
            safRepository.reportPendingCleanupWarning(null)
        }
    }

    private fun enqueuePendingSafCleanupLocked(
        sourceId: String,
        reason: SafSourceRemovalReason,
        detail: String? = null,
    ) {
        if (_currentRoot.value.sourceId == sourceId) return
        pendingSafCleanups[sourceId] = reason
        _pendingSafCleanupSources.value = pendingSafCleanups.keys.toSet()
        preferences.savePendingSafCleanups(pendingSafCleanups)
        if (detail != null) {
            safRepository.reportPendingCleanupWarning("Limpieza SAF pendiente ($detail)")
        }
    }

    private fun clearPendingSafCleanupLocked(sourceId: String) {
        if (pendingSafCleanups.remove(sourceId) != null) {
            persistPendingCleanupsLocked()
        }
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

        // D17 / R22-AUD-11: manual/automatic Room commits, root saves, and destructive
        // membership pruning share strict lock order:
        // changeMutex -> ArtistArtworkWriteGate -> MusicRootCommitGate.
        if (changed && !ArtistArtworkWriteGate.guarding {
                MusicRootCommitGate.withCommitLock { preferences.saveRoot(root) }
            }
        ) {
            if (selection is MusicRootSelection.CustomTree && root.sourceId != previousSource) {
                root.sourceId?.let { stagedId ->
                    enqueuePendingSafCleanupLocked(stagedId, SafSourceRemovalReason.STAGED_ROLLBACK)
                    clearRemovedSafSource(stagedId, SafSourceRemovalReason.STAGED_ROLLBACK)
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
            root.sourceId?.let { activeId -> clearPendingSafCleanupLocked(activeId) }
            // Persist previous SAF source cleanup right after saveRoot commits so cancellation
            // or process death (including staged Wizard switches) can never drop cleanup.
            if (!previous.isDefault && previousSource != null && previousSource != root.sourceId) {
                enqueuePendingSafCleanupLocked(previousSource, SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED)
            }
        }
        if (!root.isDefault) {
            val summary = RootScanSummary(System.currentTimeMillis(), count, sourceId = root.sourceId)
            preferences.recordScan(count, sourceId = root.sourceId)
            _lastScan.value = summary
        }

        if (clearPlayback && (changed || !root.isDefault)) {
            activateLocked(previous)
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
            activateLocked(change.previousRoot)
        }
    }

    /** Restores the prior root if the Wizard's completion transaction fails. */
    suspend fun rollback(change: MusicRootChange): Boolean = changeMutex.withLock {
        val previous = change.previousRoot ?: return@withLock true
        if (!ArtistArtworkWriteGate.guarding {
                MusicRootCommitGate.withCommitLock { preferences.saveRoot(previous) }
            }
        ) return@withLock false
        _currentRoot.value = previous
        publishReviewStamp() // The existing persisted epoch advanced on rollback.
        previous.sourceId?.let { clearPendingSafCleanupLocked(it) }
        val newSource = change.newSourceId
        val failedSources = HashSet<String>()
        if (newSource != null && newSource != change.previousSourceId) {
            enqueuePendingSafCleanupLocked(newSource, SafSourceRemovalReason.STAGED_ROLLBACK)
            if (!clearRemovedSafSource(newSource, SafSourceRemovalReason.STAGED_ROLLBACK)) {
                failedSources += newSource
            }
        }
        drainPendingSafCleanupsLocked(excludeSources = failedSources)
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
                    if (!ArtistArtworkWriteGate.guarding {
                            MusicRootCommitGate.withCommitLock { preferences.saveRoot(migrated) }
                        }
                    ) {
                        enqueuePendingSafCleanupLocked(indexed.sourceId, SafSourceRemovalReason.STAGED_ROLLBACK)
                        clearRemovedSafSource(indexed.sourceId, SafSourceRemovalReason.STAGED_ROLLBACK)
                        return@withLock MusicRootChange(
                            success = false,
                            root = root,
                            error = MusicRootError.SAVE_FAILED,
                            message = "No se pudo actualizar el índice de la carpeta. La biblioteca anterior sigue intacta.",
                        )
                    }
                    _currentRoot.value = migrated
                    publishReviewStamp() // saveRoot() advanced the persisted epoch.
                    clearPendingSafCleanupLocked(indexed.sourceId)
                    root.sourceId?.takeIf { it != indexed.sourceId }?.let { oldSource ->
                        enqueuePendingSafCleanupLocked(oldSource, SafSourceRemovalReason.LEGACY_SOURCE_MIGRATED)
                    }
                    migrated
                }
                val confirmedStamp = preferences.currentRootStamp()
                var reconcileOk = true
                activeRoot.sourceId?.let { activeSourceId ->
                    val recOutcome = safRepository.reconcileIndexedSource(
                        sourceId = activeSourceId,
                        isFullSnapshot = indexed.trackCount > 0,
                        stillAuthorized = {
                            val live = preferences.currentRootAndStamp()
                            live.second == confirmedStamp &&
                                !live.first.isDefault &&
                                live.first.sourceId == activeSourceId
                        },
                    )
                    @Suppress("SENSELESS_COMPARISON")
                    if (recOutcome != null && recOutcome.isFailure) {
                        reconcileOk = false
                    }
                }
                localMediaRepository.invalidateCache()
                // Re-indexing the same root keeps deterministic SAF identities and file
                // locations valid, so the active queue and position remain authoritative.
                // Only a legacy source migration changes those identities enough to require
                // dropping the local queue.
                if (sourceChanged) audioController.clearQueue()
                preferences.recordScan(indexed.trackCount, sourceId = activeRoot.sourceId)
                _lastScan.value = RootScanSummary(
                    System.currentTimeMillis(),
                    indexed.trackCount,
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
                MusicRootChange(success = true, root = activeRoot, trackCount = indexed.trackCount)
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

    /** Explicitly retries any SAF source cleanups deferred by error or cancellation (R23-AUD-01 / R2.4). */
    suspend fun retryPendingSafCleanups(): Int = changeMutex.withLock {
        drainPendingSafCleanupsLocked()
    }

    private suspend fun drainPendingSafCleanupsLocked(excludeSources: Set<String> = emptySet()): Int {
        if (pendingSafCleanups.isEmpty()) return 0
        var cleared = 0
        val snapshot = pendingSafCleanups.entries.map { it.key to it.value }
        for ((pendingSource, reason) in snapshot) {
            if (pendingSource in excludeSources) continue
            if (_currentRoot.value.sourceId == pendingSource) {
                pendingSafCleanups.remove(pendingSource)
                continue
            }
            if (clearRemovedSafSource(pendingSource, reason)) {
                cleared++
            }
        }
        persistPendingCleanupsLocked()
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
                true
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

    private suspend fun activateLocked(previous: MusicRoot) {
        val activeRoot = _currentRoot.value
        val previousSource = previous.sourceId
        // Persist pending cleanup before any cancellable call so cancellation cannot drop it.
        if (!previous.isDefault && previousSource != null && previousSource != activeRoot.sourceId) {
            enqueuePendingSafCleanupLocked(previousSource, SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED)
        }
        audioController.clearQueue()
        val confirmedStamp = preferences.currentRootStamp()
        var reconcileOk = true
        if (!activeRoot.isDefault) {
            activeRoot.sourceId?.let { activeSourceId ->
                val recOutcome = safRepository.reconcileIndexedSource(
                    sourceId = activeSourceId,
                    isFullSnapshot = true,
                    stillAuthorized = {
                        val live = preferences.currentRootAndStamp()
                        live.second == confirmedStamp &&
                            !live.first.isDefault &&
                            live.first.sourceId == activeSourceId
                    },
                )
                @Suppress("SENSELESS_COMPARISON")
                if (recOutcome != null && recOutcome.isFailure) {
                    reconcileOk = false
                }
            }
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
