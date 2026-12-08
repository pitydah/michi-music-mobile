package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.michimusic.core.models.QueueEntry

/** No asynchronous controller index dispatch: same service thread, same occurrence. */
@OptIn(UnstableApi::class)
internal fun ui9SeekEngineOccurrence(player: Player, epoch: UI9QueueRequestEpoch, entry: QueueEntry,
                                     index: Int, count: Int, position: Long, beforeDispatch: () -> Unit): Boolean = synchronized(epoch) {
    if (!epoch.canResume() || !ui9EngineOccurrenceMatches(player, entry, index, count) ||
        !ui9ValidSeek(player.duration, position) || !player.isCurrentMediaItemSeekable) return@synchronized false
    val generation = epoch.current()
    beforeDispatch()
    if (!epoch.isCurrent(generation) || !ui9EngineOccurrenceMatches(player, entry, index, count) ||
        !ui9ValidSeek(player.duration, position) || !player.isCurrentMediaItemSeekable) return@synchronized false
    player.seekTo(position)
    epoch.isCurrent(generation) && ui9EngineOccurrenceMatches(player, entry, index, count)
}

/** Relative controls derive their next value from the actual service player, never a UI mirror. */
@OptIn(UnstableApi::class)
internal fun ui9ApplyEngineMode(player: Player, epoch: UI9QueueRequestEpoch, entry: QueueEntry,
                                index: Int, count: Int, action: UI9LocalMode, requested: Int?,
                                fence: UI9LocalModeObservationFence = UI9LocalModeObservationFence()): UI9LocalControlResult = synchronized(epoch) {
    if (!epoch.canResume() || !ui9EngineOccurrenceMatches(player, entry, index, count))
        return@synchronized UI9LocalControlResult.REJECTED
    val generation = epoch.current()
    fun observed() = if (action == UI9LocalMode.SHUFFLE) (if (player.shuffleModeEnabled) 1 else 0) else player.repeatMode
    val target = fence.target(action, observed(), requested) ?: return@synchronized UI9LocalControlResult.REJECTED
    if (!epoch.isCurrent(generation) || !ui9EngineOccurrenceMatches(player, entry, index, count))
        return@synchronized UI9LocalControlResult.REJECTED
    fence.dispatched(action, target)
    try {
        if (action == UI9LocalMode.SHUFFLE) player.shuffleModeEnabled = target == 1 else player.repeatMode = target
    } catch (_: RuntimeException) {
        // A setter may throw after committing. Never claim definite rejection after dispatch.
        return@synchronized UI9LocalControlResult.ACCEPTED
    }
    val current = epoch.isCurrent(generation) && ui9EngineOccurrenceMatches(player, entry, index, count)
    val value = if (current) observed() else null
    fence.observed(action, target, value)
    ui9LocalControlResult(true, current, value, target)
}


/** Same-thread pause checks the occurrence and invalidates outstanding resolution
 * before dispatch. It never falls back to a controller index. */
@OptIn(UnstableApi::class)
internal fun ui9PauseEngineOccurrence(player: Player, epoch: UI9QueueRequestEpoch, entry: QueueEntry,
                                      index: Int, count: Int, current: () -> Boolean): UI9LocalControlResult = synchronized(epoch) {
    if (!current() || !epoch.canResume() || !ui9EngineOccurrenceMatches(player, entry, index, count))
        return@synchronized UI9LocalControlResult.REJECTED
    val generation = epoch.advance()
    if (!current() || !ui9EngineOccurrenceMatches(player, entry, index, count))
        return@synchronized UI9LocalControlResult.REJECTED
    try { player.pause() } catch (_: RuntimeException) { return@synchronized UI9LocalControlResult.ACCEPTED }
    val verified = current() && epoch.isCurrent(generation) && ui9EngineOccurrenceMatches(player, entry, index, count)
    ui9LocalControlResult(true, verified, if (verified && !player.playWhenReady) 0 else null, 0)
}

/** Resolve the relative destination from the real engine (shuffle/repeat aware).
 * Never dispatch a bare next/previous through a masked controller timeline. */
@OptIn(UnstableApi::class)
internal fun ui9SkipEngineRelative(player: Player, epoch: UI9QueueRequestEpoch,
    entries: List<QueueEntry>, activeIndex: Int, next: Boolean,
    current: () -> Boolean, beforeDispatch: () -> Unit): UI9RelativeControlReceipt = synchronized(epoch) {
    val rejected = UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
    val uncertain = UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
    val active = entries.getOrNull(activeIndex) ?: return@synchronized rejected
    if (!current() || !epoch.canResume() || player.playerError != null ||
        !ui9EngineOccurrenceMatches(player, active, activeIndex, entries.size)) return@synchronized rejected
    val vector = ui9ExpectedEngineVector(player, entries) ?: return@synchronized rejected
    fun destination() = if (next) player.nextMediaItemIndex else player.previousMediaItemIndex
    val target = destination()
    if (target !in vector.indices) return@synchronized rejected
    val generation = epoch.advance()
    try { beforeDispatch() } catch (_: RuntimeException) { return@synchronized rejected }
    if (!current() || !epoch.isCurrent(generation) || !epoch.canResume() || player.playerError != null ||
        !ui9EngineOccurrenceMatches(player, active, activeIndex, entries.size) ||
        ui9EngineVector(player) != vector || destination() != target) return@synchronized rejected
    try { player.seekToDefaultPosition(target) } catch (_: RuntimeException) { return@synchronized uncertain }
    // A reentrant action or deferred seek may have changed the engine after dispatch.
    val verified = current() && epoch.isCurrent(generation) && epoch.canResume() && player.playerError == null &&
        ui9EngineVector(player) == vector && ui9EngineOccurrenceMatches(player, entries[target], target, entries.size)
    // Repeat-all with one occurrence can restart that same entry. An unchanged
    // index is not evidence that the default-position seek actually completed.
    if (verified && target != activeIndex) UI9RelativeControlReceipt(UI9LocalControlResult.CONFIRMED, entries[target].entryId) else uncertain
}
/** A verified positional command distinguishes a pre-dispatch rejection from uncertainty. */
@OptIn(UnstableApi::class)
internal fun ui9SeekEngineVerified(player: Player, epoch: UI9QueueRequestEpoch, entries: List<QueueEntry>,
    index: Int, position: Long, current: () -> Boolean, beforeDispatch: () -> Unit): UI9LocalControlResult = synchronized(epoch) {
    val rejected = UI9LocalControlResult.REJECTED
    val active = entries.getOrNull(index) ?: return@synchronized rejected
    val vector = ui9ExpectedEngineVector(player, entries) ?: return@synchronized rejected
    fun valid() = current() && epoch.canResume() && player.playerError == null &&
        ui9EngineOccurrenceMatches(player, active, index, entries.size) && ui9EngineVector(player) == vector &&
        ui9ValidSeek(player.duration, position) && player.isCurrentMediaItemSeekable
    if (!valid()) return@synchronized rejected
    val generation = epoch.advance()
    try { beforeDispatch() } catch (_: RuntimeException) { return@synchronized rejected }
    if (!epoch.isCurrent(generation) || !valid()) return@synchronized rejected
    val before = player.currentPosition
    try { player.seekTo(position) } catch (_: RuntimeException) { return@synchronized UI9LocalControlResult.ACCEPTED }
    val verified = epoch.isCurrent(generation) && valid()
    ui9PositionReceipt(true, verified, before, if (verified) player.currentPosition else null, position)
}

@OptIn(UnstableApi::class)
internal fun ui9JumpEngineVerified(player: Player, epoch: UI9QueueRequestEpoch, entries: List<QueueEntry>,
    index: Int, target: Int, current: () -> Boolean, beforeDispatch: () -> Unit): UI9RelativeControlReceipt = synchronized(epoch) {
    val rejected = UI9RelativeControlReceipt(UI9LocalControlResult.REJECTED)
    val uncertain = UI9RelativeControlReceipt(UI9LocalControlResult.ACCEPTED)
    val active = entries.getOrNull(index) ?: return@synchronized rejected
    val selected = entries.getOrNull(target) ?: return@synchronized rejected
    val vector = ui9ExpectedEngineVector(player, entries) ?: return@synchronized rejected
    fun valid() = current() && epoch.canResume() && player.playerError == null && ui9EngineVector(player) == vector
    if (!valid() || !ui9EngineOccurrenceMatches(player, active, index, entries.size)) return@synchronized rejected
    val generation = epoch.advance()
    try { beforeDispatch() } catch (_: RuntimeException) { return@synchronized rejected }
    if (!epoch.isCurrent(generation) || !valid() || !ui9EngineOccurrenceMatches(player, active, index, entries.size)) return@synchronized rejected
    try { player.seekTo(target, 0L) } catch (_: RuntimeException) { return@synchronized uncertain }
    val verified = epoch.isCurrent(generation) && valid() && ui9EngineOccurrenceMatches(player, selected, target, entries.size)
    val result = ui9JumpReceipt(true, verified, index, if (verified) player.currentMediaItemIndex else null, target)
    UI9RelativeControlReceipt(result, selected.entryId.takeIf { result == UI9LocalControlResult.CONFIRMED })
}
