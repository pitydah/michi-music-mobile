package org.michimusic.player

import androidx.media3.common.MediaItem
import androidx.media3.common.Player

/** Session-owned authority. All state is ordered by the same monitor as local queue commits.
 * Publishing a future is not installation. The actual session player must consume its receipt.
 */
internal class UI9ExternalQueueAuthority(
    private val epoch: UI9QueueRequestEpoch,
    /** External replacements and seeks are transport interruptions; the service
     * injects its controller-owned manual-stall invalidation here. */
    private val onInterruption: () -> Unit = {},
) {
    private data class Permit(val generation: Long, val receipt: UI9QueueCommitReceipt,
                              val vector: List<UI9CommitIdentity>, val index: Int, val position: Long)
    private var replacement: Permit? = null
    private data class EditPermit(val generation: Long, val receipt: UI9QueueCommitReceipt,
                                  val before: List<UI9CommitIdentity>, val added: List<UI9CommitIdentity>)
    private val edits = LinkedHashMap<List<UI9CommitIdentity>, EditPermit>()

    private fun vector(player: Player): List<UI9CommitIdentity>? = if (player.mediaItemCount == 0) emptyList()
        else ui9CommitIdentities((0 until player.mediaItemCount).map { player.getMediaItemAt(it) })

    fun captureEdit(player: Player): List<UI9CommitIdentity>? = synchronized(epoch) { vector(player) }

    fun stageEdit(generation: Long, receipt: UI9QueueCommitReceipt, before: List<UI9CommitIdentity>?): Boolean =
        synchronized(epoch) {
            val added = ui9CommitIdentities(receipt.items) ?: return@synchronized false
            if (before == null || !epoch.isCurrent(generation) || !epoch.canResume() || !receipt.isCurrent()) return@synchronized false
            // Receipt validation may re-enter this authority. Iterate a snapshot
            // and remove only the same permit, never a newly installed owner.
            val expired = edits.values.toList().filter { it.generation != generation || !it.receipt.isCurrent() }
            if (!epoch.isCurrent(generation) || !epoch.canResume()) return@synchronized false
            expired.forEach { if (edits[it.added] === it) edits.remove(it.added) }
            if (!epoch.isCurrent(generation) || !epoch.canResume() ||
                edits.size >= 32 || edits.containsKey(added)) return@synchronized false
            edits[added] = EditPermit(generation, receipt, before, added)
            true
        }

    /** An edit resolved against an earlier queue cannot act on a new index. */
    fun edit(player: Player, items: List<MediaItem>, from: Int, to: Int): Boolean = synchronized(epoch) {
        val added = ui9CommitIdentities(items) ?: return@synchronized false
        val permit = edits.remove(added) ?: return@synchronized false
        if (!epoch.isCurrent(permit.generation) || !epoch.canResume() || !permit.receipt.isCurrent() ||
            from !in 0..permit.before.size || to !in from..permit.before.size || vector(player) != permit.before ||
            !epoch.isCurrent(permit.generation) || !epoch.canResume()) return@synchronized false
        val expected = permit.before.take(from) + permit.added + permit.before.drop(to)
        if (expected.map { it.occurrence }.toSet().size != expected.size) return@synchronized false
        val active = player.currentMediaItemIndex
        val committed = epoch.advance()
        edits.clear()
        // Replacing or removing the active item is a transport interruption;
        // an inert insertion before it is not. Proportional invalidation keeps
        // a valid reproduction alive across harmless queue edits.
        if (from < to && active in from until to) onInterruption()
        if (from == to) player.addMediaItems(from, permit.receipt.items)
        else player.replaceMediaItems(from, to, permit.receipt.items)
        epoch.isCurrent(committed) && vector(player) == expected
    }

    /** Cancel unpublished and staged work without reopening a rejected selection. */
    fun cancelPending() = synchronized(epoch) {
        if (replacement != null || edits.isNotEmpty() || !epoch.canResume()) {
            UI9LocalDiagnostics.record(UI9DiagnosticEvent.EXTERNAL_CANCELLED)
        }
        replacement = null
        edits.clear()
        epoch.advance()
    }

    fun begin(): Long = synchronized(epoch) {
        UI9LocalDiagnostics.record(UI9DiagnosticEvent.EXTERNAL_REQUESTED)
        replacement = null
        edits.clear()
        epoch.beginReplacement()
    }

    fun stage(generation: Long, receipt: UI9QueueCommitReceipt, index: Int, position: Long): Boolean =
        synchronized(epoch) {
            val vector = ui9CommitIdentities(receipt.items) ?: return@synchronized false
            if (!epoch.isCurrent(generation) || !receipt.isCurrent() || index !in vector.indices || (position < 0L && position != androidx.media3.common.C.TIME_UNSET)) return@synchronized false
            if (!epoch.isCurrent(generation) || epoch.canResume() || replacement != null) return@synchronized false
            replacement = Permit(generation, receipt, vector, index, position)
            true
        }

    /** Single-use permit. Late callbacks never install an older selection. */
    fun install(player: Player, items: List<MediaItem>, index: Int, position: Long): Boolean = synchronized(epoch) {
        val permit = replacement ?: return@synchronized false
        if (!epoch.isCurrent(permit.generation) || !permit.receipt.isCurrent() || !epoch.isCurrent(permit.generation)) {
            if (replacement === permit) replacement = null
            return@synchronized false
        }
        if (replacement !== permit) return@synchronized false
        if (permit.index != index || permit.position != position || ui9CommitIdentities(items) != permit.vector) {
            return@synchronized false // a mismatching stale result must not consume the newer permit
        }
        replacement = null
        fun current() = ui9CommitStageAllowed({ true }, { epoch.isCurrent(permit.generation) }, permit.receipt::isCurrent)
        if (!current()) return@synchronized false
        // Preserve play intent only after a verified replacement. Never let an old playWhenReady
        // implicitly start a newly installed but not-yet-verified item.
        onInterruption()
        val wasPlaying = player.playWhenReady
        player.pause()
        if (!current()) return@synchronized false
        // Install canonical items from the catalog, not arbitrary client-supplied metadata.
        player.setMediaItems(permit.receipt.items, index, position)
        if (!current() || player.mediaItemCount != permit.vector.size || player.currentMediaItemIndex != index) return@synchronized false
        val observed = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        if (ui9CommitIdentities(observed) != permit.vector ||
            player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } != permit.vector[index]) return@synchronized false
        fun verified() = ui9CommitStageAllowed({ true }, { epoch.isCurrent(permit.generation) }, permit.receipt::isCurrent) &&
            player.playerError == null && player.currentMediaItemIndex == index && vector(player) == permit.vector &&
            player.currentMediaItem?.let { ui9CommitIdentities(listOf(it))?.singleOrNull() } == permit.vector[index]
        // Keep ordinary resume closed until the complete post-dispatch readback.
        if (!verified()) return@synchronized false
        if (wasPlaying) player.play()
        epoch.confirmReplacement(permit.generation, ::verified)
    }

    /** A distinct external transport control retires old permits and output resume.
     * A rejected control cannot act on the earlier queue during resolution. */
    private fun admitControl(verify: () -> Boolean): Boolean = synchronized(epoch) {
        if (epoch.admitControl(verify) == null) return@synchronized false
        replacement = null
        edits.clear()
        true
    }

    fun admitExplicitPlay(player: Player): Boolean = admitControl { mayPlay(player) }

    /**
     * External move. Only a move that removes, shifts or replaces the active
     * occurrence invalidates the current recovery context; an inert move after
     * the active item preserves it.
     */
    fun admitMove(player: Player, fromIndex: Int, toIndex: Int, newIndex: Int): Boolean {
        val count = player.mediaItemCount
        if (fromIndex !in 0..count || toIndex !in fromIndex..count || newIndex < 0 ||
            newIndex > count - (toIndex - fromIndex)) return false
        val active = player.currentMediaItemIndex
        if (!admitControl { mayPlay(player) }) return false
        val moved = toIndex - fromIndex
        val activeMoved = moved > 0 && active in fromIndex until toIndex
        val shiftsActive = activeMoved ||
            (fromIndex > active && newIndex <= active) ||
            (toIndex <= active && newIndex + moved > active)
        if (shiftsActive) onInterruption()
        return true
    }

    /**
     * External removal. Removing the active occurrence is an interruption;
     * removing an inert range after it is not.
     */
    fun admitRemove(player: Player, fromIndex: Int, toIndex: Int): Boolean {
        val count = player.mediaItemCount
        if (fromIndex !in 0..count || toIndex !in fromIndex..count) return false
        val active = player.currentMediaItemIndex
        if (!admitControl { mayPlay(player) }) return false
        if (fromIndex < toIndex && active in fromIndex until toIndex) onInterruption()
        return true
    }

    /** A verified external transport intention retires the previous recovery context. */
    fun noteTransportInterruption() = onInterruption()

    fun admitSeek(player: Player, index: Int, position: Long): Boolean {
        val admitted = admitControl {
            index in 0 until player.mediaItemCount &&
                (position >= 0L || position == androidx.media3.common.C.TIME_UNSET) && mayPlay(player)
        }
        if (admitted) onInterruption()
        return admitted
    }

    // Repeat/shuffle are queue-wide modes, including an empty queue. They are
    // not authorization to resume a blocked or rejected replacement.
    fun admitMode(): Boolean = admitControl { true }

    fun mayPrepare(player: Player): Boolean = synchronized(epoch) {
        val generation = epoch.current()
        epoch.canResume() && (player.mediaItemCount == 0 || mayPlay(player)) &&
            epoch.isCurrent(generation) && epoch.canResume()
    }

    fun mayPlay(player: Player): Boolean = synchronized(epoch) {
        if (!epoch.canResume()) return@synchronized false
        val generation = epoch.current()
        val index = player.currentMediaItemIndex
        if (index !in 0 until player.mediaItemCount) return@synchronized false
        val active = player.currentMediaItem ?: return@synchronized false
        val identity = ui9CommitIdentities(listOf(active))?.singleOrNull() ?: return@synchronized false
        vector(player)?.getOrNull(index) == identity && epoch.isCurrent(generation) && epoch.canResume()
    }
}
