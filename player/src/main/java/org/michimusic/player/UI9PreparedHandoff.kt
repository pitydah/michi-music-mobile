package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.michimusic.core.models.QueueEntry

internal data class UI9PreparedHandoff(val generation: Long, val entries: List<QueueEntry>, val index: Int, val positionMs: Long) {
    val token: String get() = entries[index].entryId
}

/** Called on the service application thread, only under the original generation. */
@OptIn(UnstableApi::class)
internal fun ui9ResumePreparedQueue(player: Player, prepared: UI9PreparedHandoff,
                                    admitPlay: (PlayCommandOrigin) -> LocalPlayAdmission =
                                        { LocalPlayAdmission.Allowed },
                                    origin: PlayCommandOrigin,
                                    current: () -> Boolean): Boolean {
    if (!current() || player.playerError != null || player.playWhenReady ||
        player.mediaItemCount != prepared.entries.size || player.currentMediaItemIndex != prepared.index ||
        player.currentPosition != prepared.positionMs || player.playbackState == Player.STATE_IDLE ||
        player.playbackState == Player.STATE_ENDED) return false
    if (prepared.entries.indices.any { i ->
            val item = player.getMediaItemAt(i)
            !ui9EntryMatches(prepared.entries[i], item) || savedTrackIdentity(item) != ui9TrackIdentity(prepared.entries[i].track) ||
                !ui9CatalogRevisionMatches(prepared.entries[i].track, item)
        }) return false
    val active = player.currentMediaItem ?: return false
    if (!ui9EntryMatches(prepared.entries[prepared.index], active) ||
        savedTrackIdentity(active) != ui9TrackIdentity(prepared.entries[prepared.index].track) ||
        !ui9CatalogRevisionMatches(prepared.entries[prepared.index].track, active) || !current()) return false
    when (admitPlay(origin)) {
        LocalPlayAdmission.Allowed -> Unit
        LocalPlayAdmission.PlaybackHandled,
        is LocalPlayAdmission.RecoveryPending -> return current() && player.playerError == null &&
            player.mediaItemCount == prepared.entries.size && player.currentMediaItemIndex == prepared.index &&
            prepared.entries.indices.all { i -> ui9EntryMatches(prepared.entries[i], player.getMediaItemAt(i)) } &&
            player.currentMediaItem?.let { ui9EntryMatches(prepared.entries[prepared.index], it) } == true
        LocalPlayAdmission.Rejected, LocalPlayAdmission.Revoked -> return false
    }
    // Admission can run a recovery transaction or revoke the exact generation.
    if (!current() || player.playerError != null || player.playWhenReady ||
        player.mediaItemCount != prepared.entries.size || player.currentMediaItemIndex != prepared.index ||
        player.currentPosition != prepared.positionMs || prepared.entries.indices.any { i ->
            !ui9EntryMatches(prepared.entries[i], player.getMediaItemAt(i))
        } || player.currentMediaItem?.let { ui9EntryMatches(prepared.entries[prepared.index], it) } != true) {
        return false
    }
    player.play()
    return current() && player.playerError == null && player.currentMediaItemIndex == prepared.index &&
        player.mediaItemCount == prepared.entries.size && prepared.entries.indices.all { i ->
            ui9EntryMatches(prepared.entries[i], player.getMediaItemAt(i))
        } && player.currentMediaItem?.let { ui9EntryMatches(prepared.entries[prepared.index], it) } == true
}
