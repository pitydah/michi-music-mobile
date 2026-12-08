package org.michimusic.player

import androidx.media3.common.Player
import org.michimusic.core.models.QueueEntry

internal fun ui9EngineVector(player: Player): List<UI9CommitIdentity>? =
    if (player.mediaItemCount == 0) emptyList()
    else ui9CommitIdentities((0 until player.mediaItemCount).map { player.getMediaItemAt(it) })

internal fun ui9ExpectedEngineVector(player: Player, entries: List<QueueEntry>): List<UI9CommitIdentity>? {
    if (player.mediaItemCount != entries.size || (entries.isEmpty() && player.currentMediaItem != null)) return null
    val vector = ui9EngineVector(player) ?: return null
    if (entries.indices.any { i -> !ui9EntryMatches(entries[i], player.getMediaItemAt(i)) ||
            vector[i].identity != ui9TrackIdentity(entries[i].track) }) return null
    return vector
}

/** The engine owns both validation and mutation; no second asynchronous index-only IPC. */
internal fun ui9MutateEngine(player: Player, epoch: UI9QueueRequestEpoch, entries: List<QueueEntry>,
                             mutation: UI9QueueMutation, beforeDispatch: () -> Unit): Boolean = synchronized(epoch) {
    if (!epoch.canResume()) return@synchronized false
    val before = ui9ExpectedEngineVector(player, entries) ?: return@synchronized false
    val after = ui9MutationResult(before, mutation) ?: return@synchronized false
    val generation = epoch.advance() // ABA invalidation of in-flight edits
    beforeDispatch()
    if (!epoch.isCurrent(generation) || ui9EngineVector(player) != before) return@synchronized false
    when (mutation) {
        is UI9QueueMutation.Move -> player.moveMediaItem(mutation.from, mutation.to)
        is UI9QueueMutation.Remove -> player.removeMediaItem(mutation.index)
        is UI9QueueMutation.Jump -> player.seekTo(mutation.index, 0L)
    }
    epoch.isCurrent(generation) && ui9EngineVector(player) == after &&
        (mutation !is UI9QueueMutation.Jump || (player.currentMediaItemIndex == mutation.index &&
            player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } == after[mutation.index]))
}
