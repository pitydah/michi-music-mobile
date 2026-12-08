package org.michimusic.player

import androidx.media3.common.Player
import org.michimusic.core.models.QueueEntry

internal data class UI9EnginePresentation(
    val entries: List<QueueEntry>, val index: Int, val position: Long, val duration: Long,
    val playing: Boolean, val status: PlaybackStatus, val repeat: Int, val shuffle: Boolean,
)

/** A MediaController can mask timeline mutations. Present only the service player's own
 * occurrence vector and playback status; never infer the current item from an index alone.
 */
internal fun ui9EnginePresentation(player: Player, candidates: List<QueueEntry>,
    ledger: UI9OccurrenceLedger<UI9CommitIdentity>? = null): UI9EnginePresentation? {
    val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
    val entries = ui9ReconcileObservedEntries(items, candidates, ledger) ?: return null
    val index = if (entries.isEmpty()) -1 else player.currentMediaItemIndex
    val active = entries.getOrNull(index)
    if (entries.isNotEmpty() && (active == null || !ui9EngineOccurrenceMatches(player, active, index, entries.size))) return null
    if (entries.isEmpty() && player.currentMediaItem != null) return null
    val playing = active != null && ui9PlaybackObserved(player.isPlaying,
        player.playbackState == Player.STATE_READY, player.playerError != null)
    val status = player.playerError?.let { PlaybackErrorMapper.mapPlaybackError(it) } ?: when (player.playbackState) {
        Player.STATE_BUFFERING -> PlaybackStatus.Buffering
        Player.STATE_READY -> if (playing) PlaybackStatus.Playing else PlaybackStatus.Paused
        Player.STATE_ENDED -> PlaybackStatus.Ended
        else -> PlaybackStatus.Idle
    }
    return UI9EnginePresentation(entries, index, if (active != null) player.currentPosition.coerceAtLeast(0L) else 0L,
        if (active != null) player.duration.takeIf { it >= 0L } ?: active.track.duration.coerceAtLeast(0L) else 0L,
        playing, status, player.repeatMode, player.shuffleModeEnabled)
}
