package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.michimusic.core.models.QueueEntry

/** Read from the actual player, never the controller's masked timeline.
 * The selected row and active MediaItem must agree on occurrence and full file identity.
 * A decoder error is not automatically retried or skipped here.
 */
@OptIn(UnstableApi::class)
internal fun ui9EngineOccurrenceMatches(player: Player, entry: QueueEntry, index: Int, count: Int): Boolean {
    if (count <= 0 || index !in 0 until count || player.mediaItemCount != count ||
        player.currentMediaItemIndex != index) return false
    val active = player.currentMediaItem ?: return false
    val indexed = player.getMediaItemAt(index)
    val expected = ui9TrackIdentity(entry.track) ?: return false
    return listOf(active, indexed).all { ui9EntryMatches(entry, it) && savedTrackIdentity(it) == expected }
}

@OptIn(UnstableApi::class)
internal fun ui9ResumeObservedQueue(player: Player, entry: QueueEntry, index: Int, count: Int,
                                    admitPlay: () -> LocalPlayAdmission =
                                        { LocalPlayAdmission.Allowed },
                                    current: () -> Boolean): Boolean {
    if (!current() || !ui9EngineOccurrenceMatches(player, entry, index, count) || !current()) return false
    when (admitPlay()) {
        LocalPlayAdmission.Allowed -> Unit
        LocalPlayAdmission.PlaybackHandled,
        is LocalPlayAdmission.RecoveryPending -> return current() && player.playerError == null &&
            ui9EngineOccurrenceMatches(player, entry, index, count)
        LocalPlayAdmission.Rejected, LocalPlayAdmission.Revoked -> return false
    }
    // The admission may have executed recovery or changed the active occurrence.
    if (!current() || player.playerError != null || player.playWhenReady ||
        !ui9EngineOccurrenceMatches(player, entry, index, count) || !current()) return false
    player.play()
    return current() && player.playerError == null && ui9EngineOccurrenceMatches(player, entry, index, count)
    // Dispatch on service thread, not proof of audible playback.
}
