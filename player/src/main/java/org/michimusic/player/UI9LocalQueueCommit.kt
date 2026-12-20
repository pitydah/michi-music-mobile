package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track

internal fun ui9SelectionEntries(tracks: List<Track>): List<QueueEntry> = tracks.mapIndexed { index, track ->
    QueueEntry(entryId = java.util.UUID.randomUUID().toString(), canonicalTrackId = track.id, track = track, position = index)
}

@OptIn(UnstableApi::class)
internal fun ui9SelectionItems(entries: List<QueueEntry>): List<MediaItem> = entries.map { entry ->
    MediaItem.Builder().setMediaId(LibraryProvider.buildSongId(entry.track.id))
        .setUri(ui9CanonicalUri(entry.track.filepath))
        .setRequestMetadata(ui9RequestMetadata(entry.track.filepath, entry.entryId))
        .setMediaMetadata(PlaybackMediaMetadata.build(entry.track, queueEntryId = entry.entryId)).build()
}

/** Verify against the service's resolved files, not the MediaController's masked timeline. */
@OptIn(UnstableApi::class)
internal fun ui9InstallQueueExecution(
    player: Player, entries: List<QueueEntry>, resolved: List<MediaItem>,
    index: Int, positionMs: Long, autoPlay: Boolean,
    preflightMutation: () -> Boolean = { true },
    admitPlay: () -> LocalPlayAdmission = { LocalPlayAdmission.Allowed },
    current: () -> Boolean,
): UI9QueueInstallExecution {
    fun exact(): Boolean = current() && player.playerError == null &&
        player.currentMediaItemIndex == index && player.mediaItemCount == entries.size &&
        ui9EngineVector(player) == ui9CommitIdentities(resolved) &&
        player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } ==
        ui9CommitIdentities(resolved)?.getOrNull(index)

    if (!current() || index !in entries.indices || positionMs < 0 || resolved.size != entries.size ||
        entries.map { it.entryId }.toSet().size != entries.size ||
        entries.indices.any { i -> !ui9EntryMatches(entries[i], resolved[i]) ||
            savedTrackIdentity(resolved[i]) != ui9TrackIdentity(entries[i].track) ||
            !ui9CatalogRevisionMatches(entries[i].track, resolved[i]) }) return UI9QueueInstallExecution.NotInstalled
    val expectedVector = ui9CommitIdentities(resolved) ?: return UI9QueueInstallExecution.NotInstalled
    // All checks above are non-mutating. Route/owner/intent authority is checked
    // before the engine queue is replaced, and again before preparation mutates it.
    if (!preflightMutation()) return UI9QueueInstallExecution.NotInstalled
    if (!current()) return UI9QueueInstallExecution.NotInstalled
    player.pause()
    // Pause is observable. Route/USB/HAL authority may be revoked between the
    // preflight and the queue replacement, so ask again before mutating items.
    if (!preflightMutation() || !current()) return UI9QueueInstallExecution.NotInstalled
    player.setMediaItems(resolved, index, positionMs)
    if (!current() || player.mediaItemCount != entries.size || player.currentMediaItemIndex != index ||
        ui9EngineVector(player) != expectedVector ||
        player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } != expectedVector[index]) {
        return UI9QueueInstallExecution.NotInstalled
    }
    if (!current() || !preflightMutation()) return UI9QueueInstallExecution.NotInstalled
    player.prepare()
    if (player.playerError != null || !current() || player.currentMediaItemIndex != index ||
        player.mediaItemCount != entries.size || ui9EngineVector(player) != expectedVector ||
        player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } != expectedVector[index]) {
        return UI9QueueInstallExecution.NotInstalled
    }
    if (!current()) {
        return UI9QueueInstallExecution.Installed(
            LocalPlayAdmission.Rejected, playIssued = false, prepared = !autoPlay, queueCurrent = false)
    }
    if (autoPlay) {
        // Mega Wave route/USB/manual-stall authority is a separate admission from
        // UI9 queue identity. A prepared queue must not become audible by bypassing it.
        val admission = admitPlay()
        when (admission) {
            LocalPlayAdmission.Allowed -> Unit
            // The queue is installed even when another authority owns the Play or
            // the acoustic lease was denied. Report the execution, never success.
            LocalPlayAdmission.PlaybackHandled,
            is LocalPlayAdmission.RecoveryPending,
            LocalPlayAdmission.Rejected,
            LocalPlayAdmission.Revoked -> return UI9QueueInstallExecution.Installed(
                admission, playIssued = false, prepared = false, queueCurrent = exact())
        }
        // Admission may have executed a recovery, invalidated the generation or
        // mutated the queue. Revalidate the exact installation immediately before
        // the one Play this caller is allowed to issue.
        if (!exact()) return UI9QueueInstallExecution.Installed(
            admission, playIssued = false, prepared = false, queueCurrent = false)
        player.play()
        return UI9QueueInstallExecution.Installed(
            admission, playIssued = true, prepared = false, queueCurrent = exact())
    }
    return UI9QueueInstallExecution.Installed(
        LocalPlayAdmission.Allowed, playIssued = false, prepared = true, queueCurrent = exact())
}

/**
 * Boolean compatibility view of [ui9InstallQueueExecution].
 *
 * `true` historically meant "installed and allowed to continue", never "audible".
 * Rejected/revoked acoustic admission still reports false here; callers that need
 * to distinguish an installed-but-denied queue must consume the execution result.
 */
@OptIn(UnstableApi::class)
internal fun ui9InstallVerifiedQueue(
    player: Player, entries: List<QueueEntry>, resolved: List<MediaItem>,
    index: Int, positionMs: Long, autoPlay: Boolean,
    preflightMutation: () -> Boolean = { true },
    admitPlay: () -> LocalPlayAdmission = { LocalPlayAdmission.Allowed },
    current: () -> Boolean,
): Boolean {
    val execution = ui9InstallQueueExecution(
        player, entries, resolved, index, positionMs, autoPlay, preflightMutation, admitPlay, current)
    if (execution !is UI9QueueInstallExecution.Installed || !execution.queueCurrent) return false
    return when (execution.admission) {
        LocalPlayAdmission.Rejected, LocalPlayAdmission.Revoked -> false
        else -> true
    }
}

/** Capture the actual committed vector; later observations must agree in full. */
internal fun ui9CaptureSelectionPlaybackProof(player: Player, vector: List<UI9CommitIdentity>, index: Int,
    current: () -> Boolean): (() -> Boolean)? {
    if (!current() || index !in vector.indices || ui9EngineVector(player) != vector) return null
    val expected = vector.toList()
    val active = expected[index]
    fun exact() = player.currentMediaItemIndex == index && ui9EngineVector(player) == expected &&
        player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } == active
    if (!exact() || !current()) return null
    var retired = false
    return {
        if (retired) false else try {
            if (!current() || player.playerError != null || !exact() || !current()) {
                retired = true
                false
            } else ui9PlaybackObserved(player.isPlaying, player.playbackState == Player.STATE_READY, player.playerError != null)
        } catch (_: Exception) {
            retired = true
            false
        }
    }
}

@OptIn(UnstableApi::class)
internal class UI9LocalQueueCommit(
    private val player: Player,
    private val provider: LibraryProvider,
    private val epoch: UI9QueueRequestEpoch,
    private val preflightMutation: (PlayCommandOrigin) -> Boolean,
    private val admitPlay: (PlayCommandOrigin) -> LocalPlayAdmission,
    private val rejectionReasonProvider: () -> LocalPlayRejectionReason? = { null },
    /** Direct UI9 transport commands bypass the MediaSession gate hooks, so the
     * service invalidates its controller-owned one-shot recovery context here. */
    private val onInterruption: () -> Unit,
) {
    fun lastRejectionReason(): LocalPlayRejectionReason? = rejectionReasonProvider()
    private val observedOccurrences = UI9OccurrenceLedger<UI9CommitIdentity>()
    private val observationFence = UI9PlaybackObservationFence<UI9CommitIdentity>()

    // Called by the actual service listener, including natural transitions.
    fun observeTransition(item: MediaItem?, restart: Boolean) {
        observationFence.observe(item?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() }, restart)
    }
    private val modeFence = UI9LocalModeObservationFence()
    private var prepared: UI9PreparedHandoff? = null
    private var preparedReceipt: UI9QueueCommitReceipt? = null

    // Main-thread stamp for pre-resolution IO performed outside the service.
    fun selectionGeneration(): Long = epoch.current()

    fun reserveSelection(): Long? = synchronized(epoch) {
        if (android.os.Looper.myLooper() != player.applicationLooper) return@synchronized null
        prepared = null
        preparedReceipt = null
        epoch.reserveLocalReplacement()
    }

    fun presentation(candidates: List<QueueEntry>): UI9EnginePresentation? =
        if (android.os.Looper.myLooper() == player.applicationLooper)
            ui9EnginePresentation(player, candidates, observedOccurrences) else null

    private fun selectionPlaybackProof(vector: List<UI9CommitIdentity>, index: Int, generation: Long,
        catalogCurrent: () -> Boolean): (() -> Boolean)? {
        val selected = vector.getOrNull(index) ?: return null
        val actual = player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() }
        if (actual != selected) return null
        val stamp = observationFence.observe(actual)
        return ui9CaptureSelectionPlaybackProof(player, vector, index) {
            android.os.Looper.myLooper() == player.applicationLooper && epoch.isCurrent(generation) &&
                epoch.canResume() && observationFence.current(stamp, selected) && catalogCurrent() &&
                observationFence.current(stamp, selected) && epoch.isCurrent(generation)
        }
    }

    fun position(entry: QueueEntry, index: Int, count: Int): Long? =
        if (android.os.Looper.myLooper() == player.applicationLooper && ui9EngineOccurrenceMatches(player, entry, index, count))
            player.currentPosition.coerceAtLeast(0L) else null

    fun playWhenReady(entry: QueueEntry, index: Int, count: Int): Boolean? =
        if (android.os.Looper.myLooper() == player.applicationLooper && epoch.canResume() &&
            ui9EngineOccurrenceMatches(player, entry, index, count)) player.playWhenReady else null

    fun seekWithin(entry: QueueEntry, index: Int, count: Int, position: Long, beforeDispatch: () -> Unit): Boolean {
        if (android.os.Looper.myLooper() != player.applicationLooper) return false
        return ui9SeekEngineOccurrence(player, epoch, entry, index, count, position) {
            onInterruption()
            beforeDispatch()
        }
    }

    fun seekVerified(entries: List<QueueEntry>, index: Int, position: Long, current: () -> Boolean,
        beforeDispatch: () -> Unit): UI9LocalControlResult {
        if (android.os.Looper.myLooper() != player.applicationLooper) return UI9LocalControlResult.REJECTED
        return ui9SeekEngineVerified(player, epoch, entries, index, position, current) {
            onInterruption()
            beforeDispatch()
        }
    }

    fun jumpVerified(entries: List<QueueEntry>, index: Int, target: Int, current: () -> Boolean,
        beforeDispatch: () -> Unit): UI9RelativeControlReceipt {
        if (android.os.Looper.myLooper() != player.applicationLooper) return UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        return ui9JumpEngineVerified(player, epoch, entries, index, target, current) {
            onInterruption()
            beforeDispatch()
        }
    }

    fun applyMode(entry: QueueEntry, index: Int, count: Int, action: UI9LocalMode, requested: Int?): UI9LocalControlResult =
        if (android.os.Looper.myLooper() != player.applicationLooper) UI9LocalControlResult.REJECTED
        else ui9ApplyEngineMode(player, epoch, entry, index, count, action, requested, modeFence)

    fun pauseCurrent(entry: QueueEntry, index: Int, count: Int, current: () -> Boolean): UI9LocalControlResult {
        if (android.os.Looper.myLooper() != player.applicationLooper || prepared?.generation == epoch.current()) {
            return UI9LocalControlResult.REJECTED
        }
        onInterruption()
        return ui9PauseEngineOccurrence(player, epoch, entry, index, count, current)
    }

    fun skipRelative(entries: List<QueueEntry>, index: Int, next: Boolean, current: () -> Boolean,
        beforeDispatch: () -> Unit): UI9RelativeControlReceipt {
        if (android.os.Looper.myLooper() != player.applicationLooper) return UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        return ui9SkipEngineRelative(player, epoch, entries, index, next, current) {
            onInterruption()
            beforeDispatch()
        }
    }

    fun mutate(entries: List<QueueEntry>, mutation: UI9QueueMutation, beforeDispatch: () -> Unit): Boolean {
        if (android.os.Looper.myLooper() != player.applicationLooper) return false
        return ui9MutateEngine(player, epoch, entries, mutation) {
            onInterruption()
            beforeDispatch()
        }
    }

    private fun editProof(generation: Long, expected: List<UI9CommitIdentity>? = null): () -> Boolean = {
        android.os.Looper.myLooper() == player.applicationLooper && epoch.isCurrent(generation) &&
            (expected == null || (ui9EngineVector(player) == expected &&
                (expected.isNotEmpty() || player.currentMediaItem == null))) && epoch.isCurrent(generation)
    }

    fun mutateReceipt(entries: List<QueueEntry>, mutation: UI9QueueMutation): UI9QueueEditReceipt {
        val admission = epoch.current()
        if (android.os.Looper.myLooper() != player.applicationLooper) return UI9QueueEditReceipt(UI9LocalControlResult.REJECTED) { false }
        val before = ui9ExpectedEngineVector(player, entries)
        val expected = before?.let { ui9MutationResult(it, mutation) }
        var generation: Long? = null
        val exact = try {
            expected != null && epoch.isCurrent(admission) && ui9MutateEngine(player, epoch, entries, mutation) {
                onInterruption()
                generation = epoch.current()
            }
        } catch (_: RuntimeException) { false }
        val result = ui9QueueEditResult(generation != null, exact, expected != before)
        return UI9QueueEditReceipt(result, exact, editProof(generation ?: admission,
            expected.takeIf { exact }))
    }

    fun clearReceipt(): UI9QueueEditReceipt = synchronized(epoch) {
        if (android.os.Looper.myLooper() != player.applicationLooper)
            return@synchronized UI9QueueEditReceipt(UI9LocalControlResult.REJECTED) { false }
        onInterruption()
        val changed = player.mediaItemCount > 0
        prepared = null
        preparedReceipt = null
        val generation = epoch.beginReplacement()
        val exact = try {
            player.pause()
            if (!epoch.isCurrent(generation)) false else {
                player.stop()
                if (!epoch.isCurrent(generation)) false else {
                    player.clearMediaItems()
                    player.mediaItemCount == 0 && player.currentMediaItem == null && epoch.completeReplacement(generation)
                }
            }
        } catch (_: RuntimeException) { false }
        val result = ui9QueueEditResult(true, exact, changed)
        UI9QueueEditReceipt(result, exact, editProof(generation, emptyList<UI9CommitIdentity>().takeIf { exact }))
    }

    fun cancelAndClear(): Boolean = synchronized(epoch) {
        if (android.os.Looper.myLooper() != player.applicationLooper) return@synchronized false
        onInterruption()
        prepared = null
        preparedReceipt = null
        val generation = epoch.beginReplacement()
        player.pause()
        if (!epoch.isCurrent(generation)) return@synchronized false
        player.stop()
        if (!epoch.isCurrent(generation)) return@synchronized false
        player.clearMediaItems()
        player.mediaItemCount == 0 && player.currentMediaItem == null && epoch.completeReplacement(generation)
    }

    fun cancelAndPause(): Boolean = synchronized(epoch) {
        if (android.os.Looper.myLooper() != player.applicationLooper) return@synchronized false
        onInterruption()
        prepared = null
        preparedReceipt = null
        val generation = epoch.advance()
        player.pause()
        epoch.isCurrent(generation) && !player.playWhenReady
    }

    suspend fun insert(entries: List<QueueEntry>, active: Int, entry: QueueEntry, next: Boolean,
                       onDispatch: (Long) -> Unit = {}, onProof: (() -> Boolean) -> Unit = {},
                       current: () -> Boolean): Boolean {
        if (!current() || !epoch.canResume()) return false
        val before = ui9ExpectedEngineVector(player, entries) ?: return false
        val index = ui9InsertIndex(entries.size, active, next) ?: return false
        if (next && entries.isNotEmpty() && player.currentMediaItemIndex != active) return false
        val generation = epoch.current()
        val receipt = withContext(Dispatchers.IO) {
            provider.ensureLoaded()
            val resolved = provider.resolveForPlayback(ui9SelectionItems(listOf(entry)))
            provider.revalidateForCommit(resolved, 0)
        } ?: return false
        currentCoroutineContext().ensureActive()
        return synchronized(epoch) {
            val item = receipt.items.singleOrNull() ?: return@synchronized false
            val added = ui9CommitIdentities(listOf(item))?.singleOrNull() ?: return@synchronized false
            if (!current() || !epoch.isCurrent(generation) || !epoch.canResume() || !receipt.isCurrent() ||
                !ui9EntryMatches(entry, item) || added.identity != ui9TrackIdentity(entry.track) ||
                !ui9CatalogRevisionMatches(entry.track, item) ||
                ui9EngineVector(player) != before || before.any { it.occurrence == added.occurrence } ||
                (next && entries.isNotEmpty() && player.currentMediaItemIndex != active)) return@synchronized false
            onInterruption()
            val committed = epoch.advance()
            val expected = before.take(index) + added + before.drop(index)
            onDispatch(committed)
            player.addMediaItems(index, receipt.items)
            val exact = epoch.isCurrent(committed) && ui9EngineVector(player) == expected
            if (exact) onProof { receipt.isCurrent() && editProof(committed, expected)() }
            exact
        }
    }

    fun resumePreparedOutcome(token: String,
        origin: PlayCommandOrigin,
        current: () -> Boolean,
    ): UI9ResumeOutcome {
        val candidate = prepared ?: return UI9ResumeOutcome.NotResumed
        if (candidate.token != token) return UI9ResumeOutcome.NotResumed
        prepared = null // single use, including rejection
        val receipt = preparedReceipt
        preparedReceipt = null
        if (receipt?.isCurrent() != true) return UI9ResumeOutcome.NotResumed
        val expected = ui9CommitIdentities(receipt.items) ?: return UI9ResumeOutcome.NotResumed
        if (ui9EngineVector(player) != expected) return UI9ResumeOutcome.NotResumed
        var outcome: UI9ResumeOutcome = UI9ResumeOutcome.NotResumed
        epoch.publishIfCurrent(candidate.generation) {
            outcome = ui9ResumePreparedExecution(player, candidate,
                admitPlay = admitPlay,
                origin = origin,
                current = {
                    ui9CommitStageAllowed(current, { epoch.isCurrent(candidate.generation) }, receipt::isCurrent) &&
                        ui9EngineVector(player) == expected
                })
        }
        if (outcome !is UI9ResumeOutcome.Resumed ||
            !epoch.confirmReplacement(candidate.generation) {
                ui9CommitStageAllowed(current, { epoch.isCurrent(candidate.generation) }, receipt::isCurrent) &&
                    ui9EngineVector(player) == expected && player.playerError == null
            }) return UI9ResumeOutcome.NotResumed
        return outcome
    }

    fun resumePrepared(token: String,
        origin: PlayCommandOrigin,
        current: () -> Boolean,
    ): Boolean = when (val outcome = resumePreparedOutcome(token, origin, current)) {
        is UI9ResumeOutcome.Resumed -> outcome.playDispatched ||
            outcome.admission == LocalPlayAdmission.PlaybackHandled ||
            outcome.admission is LocalPlayAdmission.RecoveryPending
        UI9ResumeOutcome.NotResumed -> false
    }

    fun resumeCurrent(entry: QueueEntry, index: Int, count: Int,
        origin: PlayCommandOrigin,
        current: () -> Boolean): Boolean {
        if (!epoch.canResume() || prepared?.generation == epoch.current() || !current()) return false
        if (android.os.Looper.myLooper() != player.applicationLooper) return false
        val generation = epoch.current()
        var resumed = false
        val stillCurrent = epoch.publishIfCurrent(generation) {
            resumed = ui9ResumeObservedQueue(player, entry, index, count,
                admitPlay = { admitPlay(origin) },
                current = {
                    epoch.canResume() && current() && epoch.isCurrent(generation)
                })
        }
        // A successful explicit resume is itself a newer transport intention.
        // Revoke old output/selection receipts only after verifying the dispatch;
        // the caller may itself be using an older stamp as a single-use guard.
        if (!stillCurrent || !resumed) return false
        return synchronized(epoch) {
            if (!epoch.isCurrent(generation)) false else { epoch.advance(); true }
        }
    }

    suspend fun submitOutcome(entries: List<QueueEntry>, index: Int, positionMs: Long, autoPlay: Boolean,
                              generation: Long, origin: PlayCommandOrigin,
                              onProof: ((() -> Boolean) -> Unit)? = null,
                              current: () -> Boolean): UI9InstallOutcome {
        if (android.os.Looper.myLooper() != player.applicationLooper || !current() || index !in entries.indices ||
            positionMs < 0 || !epoch.consumeLocalReplacement(generation)) return UI9InstallOutcome.NotInstalled
        // A new explicit selection is an interruption: a manual-stall ticket
        // belongs to the previous transport intention, not to this queue.
        onInterruption()
        val requests = ui9SelectionItems(entries)
        val receipt = withContext(Dispatchers.IO) {
            provider.ensureLoaded()
            val resolved = provider.resolveForPlayback(requests)
            if (!epoch.isCurrent(generation)) return@withContext null
            provider.revalidateForCommit(resolved, index)
        } ?: return UI9InstallOutcome.NotInstalled
        currentCoroutineContext().ensureActive()
        var execution: UI9QueueInstallExecution = UI9QueueInstallExecution.NotInstalled
        var confirmed = false
        epoch.publishIfCurrent(generation) {
            val observed = ui9InstallQueueExecution(player, entries, receipt.items, index, positionMs, autoPlay,
                preflightMutation = { preflightMutation(origin) },
                admitPlay = { admitPlay(origin) },
                current = {
                    ui9CommitStageAllowed(current, { epoch.isCurrent(generation) }, receipt::isCurrent)
                })
            execution = observed
            if (observed !is UI9QueueInstallExecution.Installed || !observed.queueCurrent) return@publishIfCurrent
            confirmed = if (autoPlay) {
                epoch.confirmReplacement(generation) {
                    ui9CommitStageAllowed(current, { epoch.isCurrent(generation) }, receipt::isCurrent) &&
                        ui9EngineVector(player) == ui9CommitIdentities(receipt.items) && player.playerError == null
                }
            } else {
                val installed = ui9CommitStageAllowed(current, { epoch.isCurrent(generation) }, receipt::isCurrent)
                if (installed) {
                    prepared = UI9PreparedHandoff(generation, entries.toList(), index, positionMs)
                    preparedReceipt = receipt
                }
                installed
            }
        }
        val playIssued = (execution as? UI9QueueInstallExecution.Installed)?.playIssued == true
        if (confirmed && current() && epoch.isCurrent(generation) && autoPlay && onProof != null && playIssued) {
            val vector = ui9CommitIdentities(receipt.items)
            // Observation is optional and cannot turn an installed queue into a failed command.
            if (vector != null) try {
                selectionPlaybackProof(vector, index, generation, receipt::isCurrent)?.let(onProof)
            } catch (_: Exception) { /* No effect without a valid proof. */ }
        }
        return if (confirmed && current() && epoch.isCurrent(generation)) {
            val installed = execution as UI9QueueInstallExecution.Installed
            UI9InstallOutcome.Installed(installed.admission, autoPlay, !autoPlay, installed.playIssued)
        } else UI9InstallOutcome.NotInstalled
    }

    suspend fun submit(entries: List<QueueEntry>, index: Int, positionMs: Long, autoPlay: Boolean,
                       generation: Long, origin: PlayCommandOrigin,
                       onProof: ((() -> Boolean) -> Unit)? = null,
                       current: () -> Boolean): Boolean =
        when (val outcome = submitOutcome(entries, index, positionMs, autoPlay, generation, origin, onProof, current)) {
            is UI9InstallOutcome.Installed -> outcome.installed &&
                outcome.admission != LocalPlayAdmission.Rejected &&
                outcome.admission != LocalPlayAdmission.Revoked
            UI9InstallOutcome.NotInstalled -> false
        }
}

/** Same-process endpoint, scoped to a live service. No queue, worker or retry persists here. */
internal object UI9LocalQueueTransport {
    private var owner: Any? = null
    private var endpoint: UI9LocalQueueCommit? = null
    private var recoveryOwner: Any? = null
    private var recoveryAwait: ((Long) -> kotlinx.coroutines.Deferred<SensitiveRecoveryTerminal>?)? = null

    // attach/detach/submit all run on Main; service manifest has no separate process.
    fun attach(owner: Any, endpoint: UI9LocalQueueCommit) {
        this.owner = owner
        this.endpoint = endpoint
    }
    fun detach(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        endpoint = null
        if (recoveryOwner === owner) {
            recoveryOwner = null
            recoveryAwait = null
        }
    }

    /** Service-owned bridge to the controller's terminal recovery registry.
     * Only the transport's current service owner may publish or keep this bridge;
     * a replaced service cannot hijack a live recovery source on a late call. */
    fun attachRecoverySource(owner: Any,
        await: (Long) -> kotlinx.coroutines.Deferred<SensitiveRecoveryTerminal>?) {
        if (this.owner !== owner) return
        recoveryOwner = owner
        recoveryAwait = await
    }

    fun lastRejectionReason(): LocalPlayRejectionReason? = endpoint?.lastRejectionReason()

    fun awaitRecoveryTerminal(transactionId: Long):
        kotlinx.coroutines.Deferred<SensitiveRecoveryTerminal>? =
        recoveryAwait?.invoke(transactionId)
    fun mutate(entries: List<QueueEntry>, mutation: UI9QueueMutation, beforeDispatch: () -> Unit = {}): Boolean =
        endpoint?.mutate(entries, mutation, beforeDispatch) == true
    fun skipRelative(entries: List<QueueEntry>, index: Int, next: Boolean, current: () -> Boolean,
        beforeDispatch: () -> Unit): UI9RelativeControlReceipt {
        val target = endpoint ?: return UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        return target.skipRelative(entries, index, next, { endpoint === target && current() }, beforeDispatch)
    }
    fun mutateReceipt(entries: List<QueueEntry>, mutation: UI9QueueMutation): UI9QueueEditReceipt {
        val target = endpoint ?: return UI9QueueEditReceipt(UI9LocalControlResult.REJECTED) { endpoint == null }
        return target.mutateReceipt(entries, mutation).guarded { endpoint === target }
    }
    fun clearReceipt(): UI9QueueEditReceipt {
        val target = endpoint ?: return UI9QueueEditReceipt(UI9LocalControlResult.REJECTED) { endpoint == null }
        return target.clearReceipt().guarded { endpoint === target }
    }
    suspend fun insertReceipt(entries: List<QueueEntry>, active: Int, entry: QueueEntry, next: Boolean,
                              current: () -> Boolean): UI9QueueEditReceipt = withContext(Dispatchers.Main.immediate) {
        val target = endpoint ?: return@withContext UI9QueueEditReceipt(UI9LocalControlResult.REJECTED) { endpoint == null && current() }
        val admission = target.selectionGeneration()
        var dispatchGeneration: Long? = null
        var proof: (() -> Boolean)? = null
        val exact = try {
            target.insert(entries, active, entry, next, { dispatchGeneration = it }, { proof = it }) {
                endpoint === target && current()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        val result = ui9QueueEditResult(dispatchGeneration != null, exact && proof != null, true)
        UI9QueueEditReceipt(result) {
            endpoint === target && current() && target.selectionGeneration() == (dispatchGeneration ?: admission) &&
                (result != UI9LocalControlResult.CONFIRMED || proof?.invoke() == true) && current()
        }
    }
    fun cancelAndClear(): Boolean = endpoint?.cancelAndClear() == true
    fun cancelAndPause(): Boolean = endpoint?.cancelAndPause() == true
    suspend fun insert(entries: List<QueueEntry>, active: Int, entry: QueueEntry, next: Boolean,
                       current: () -> Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        val target = endpoint ?: return@withContext false
        target.insert(entries, active, entry, next) { endpoint === target && current() }
    }
    fun playWhenReady(entry: QueueEntry, index: Int, count: Int): Boolean? = endpoint?.playWhenReady(entry, index, count)
    fun pauseCurrent(entry: QueueEntry, index: Int, count: Int, current: () -> Boolean): UI9LocalControlResult {
        val target = endpoint ?: return UI9LocalControlResult.REJECTED
        return target.pauseCurrent(entry, index, count) { endpoint === target && current() }
    }
    fun seekWithin(entry: QueueEntry, index: Int, count: Int, position: Long, beforeDispatch: () -> Unit): Boolean =
        endpoint?.seekWithin(entry, index, count, position, beforeDispatch) == true
    fun seekVerified(entries: List<QueueEntry>, index: Int, position: Long, current: () -> Boolean,
        beforeDispatch: () -> Unit): UI9LocalControlResult {
        val target = endpoint ?: return UI9LocalControlResult.REJECTED
        return target.seekVerified(entries, index, position, { endpoint === target && current() }, beforeDispatch)
    }
    fun jumpVerified(entries: List<QueueEntry>, index: Int, destination: Int, current: () -> Boolean,
        beforeDispatch: () -> Unit): UI9RelativeControlReceipt {
        val target = endpoint ?: return UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
        return target.jumpVerified(entries, index, destination, { endpoint === target && current() }, beforeDispatch)
    }
    fun applyMode(entry: QueueEntry, index: Int, count: Int, action: UI9LocalMode, requested: Int?): UI9LocalControlResult =
        endpoint?.applyMode(entry, index, count, action, requested) ?: UI9LocalControlResult.REJECTED
    fun selectionStamp(): Pair<UI9LocalQueueCommit, Long>? = endpoint?.let { it to it.selectionGeneration() }
    fun reserveSelection(): Pair<UI9LocalQueueCommit, Long>? {
        val target = endpoint ?: return null
        val generation = target.reserveSelection() ?: return null
        return (target to generation).takeIf { endpoint === target }
    }
    fun presentation(candidates: List<QueueEntry>): UI9EnginePresentation? = endpoint?.presentation(candidates)
    fun position(entry: QueueEntry, index: Int, count: Int): Long? = endpoint?.position(entry, index, count)

    fun resumePreparedOutcome(token: String,
        origin: PlayCommandOrigin,
        current: () -> Boolean,
    ): UI9ResumeOutcome {
        val target = endpoint ?: return UI9ResumeOutcome.NotResumed
        return target.resumePreparedOutcome(token, origin) { endpoint === target && current() }
    }
    fun resumePrepared(token: String,
        origin: PlayCommandOrigin,
        current: () -> Boolean,
    ): Boolean {
        val target = endpoint ?: return false
        return target.resumePrepared(token, origin) { endpoint === target && current() }
    }
    fun resumeCurrent(entry: QueueEntry, index: Int, count: Int,
        origin: PlayCommandOrigin,
        current: () -> Boolean): Boolean {
        val target = endpoint ?: return false
        return target.resumeCurrent(entry, index, count, origin) { endpoint === target && current() }
    }
    suspend fun submitOutcome(entries: List<QueueEntry>, index: Int, positionMs: Long, autoPlay: Boolean,
                              reservation: Pair<UI9LocalQueueCommit, Long>, origin: PlayCommandOrigin,
                              onProof: ((() -> Boolean) -> Unit)? = null,
                              current: () -> Boolean): UI9InstallOutcome = withContext(Dispatchers.Main.immediate) {
        val target = endpoint ?: return@withContext UI9InstallOutcome.NotInstalled
        if (target !== reservation.first || target.selectionGeneration() != reservation.second) {
            return@withContext UI9InstallOutcome.NotInstalled
        }
        val guardedProof: ((() -> Boolean) -> Unit)? = onProof?.let { receive ->
            { proof -> receive { endpoint === target && proof() && endpoint === target } }
        }
        target.submitOutcome(entries, index, positionMs, autoPlay, reservation.second, origin, guardedProof) {
            endpoint === target && current()
        }
    }

    suspend fun submit(entries: List<QueueEntry>, index: Int, positionMs: Long, autoPlay: Boolean,
                       reservation: Pair<UI9LocalQueueCommit, Long>, origin: PlayCommandOrigin,
                       onProof: ((() -> Boolean) -> Unit)? = null,
                       current: () -> Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        when (val outcome = submitOutcome(entries, index, positionMs, autoPlay, reservation, origin,
            onProof, current)) {
            is UI9InstallOutcome.Installed -> outcome.installed &&
                outcome.admission != LocalPlayAdmission.Rejected &&
                outcome.admission != LocalPlayAdmission.Revoked
            UI9InstallOutcome.NotInstalled -> false
        }
    }
}
