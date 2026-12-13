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
internal fun ui9ResumePreparedExecution(player: Player, prepared: UI9PreparedHandoff,
                                        admitPlay: (PlayCommandOrigin) -> LocalPlayAdmission =
                                            { LocalPlayAdmission.Allowed },
                                        origin: PlayCommandOrigin,
                                        current: () -> Boolean): UI9ResumeOutcome {
    if (!current() || player.playerError != null || player.playWhenReady ||
        player.mediaItemCount != prepared.entries.size || player.currentMediaItemIndex != prepared.index ||
        player.currentPosition != prepared.positionMs || player.playbackState == Player.STATE_IDLE ||
        player.playbackState == Player.STATE_ENDED) return UI9ResumeOutcome.NotResumed
    if (prepared.entries.indices.any { i ->
            val item = player.getMediaItemAt(i)
            !ui9EntryMatches(prepared.entries[i], item) || savedTrackIdentity(item) != ui9TrackIdentity(prepared.entries[i].track) ||
                !ui9CatalogRevisionMatches(prepared.entries[i].track, item)
        }) return UI9ResumeOutcome.NotResumed
    val active = player.currentMediaItem ?: return UI9ResumeOutcome.NotResumed
    if (!ui9EntryMatches(prepared.entries[prepared.index], active) ||
        savedTrackIdentity(active) != ui9TrackIdentity(prepared.entries[prepared.index].track) ||
        !ui9CatalogRevisionMatches(prepared.entries[prepared.index].track, active) || !current()) {
        return UI9ResumeOutcome.NotResumed
    }
    fun exact(): Boolean = current() && player.playerError == null &&
        player.mediaItemCount == prepared.entries.size && player.currentMediaItemIndex == prepared.index &&
        prepared.entries.indices.all { i -> ui9EntryMatches(prepared.entries[i], player.getMediaItemAt(i)) } &&
        player.currentMediaItem?.let { ui9EntryMatches(prepared.entries[prepared.index], it) } == true
    val admission = admitPlay(origin)
    when (admission) {
        LocalPlayAdmission.Allowed -> Unit
        LocalPlayAdmission.PlaybackHandled,
        is LocalPlayAdmission.RecoveryPending ->
            return if (exact()) UI9ResumeOutcome.Resumed(admission, playDispatched = false)
            else UI9ResumeOutcome.NotResumed
        LocalPlayAdmission.Rejected, LocalPlayAdmission.Revoked -> return UI9ResumeOutcome.NotResumed
    }
    // Admission can run a recovery transaction or revoke the exact generation.
    if (!exact() || player.playWhenReady) return UI9ResumeOutcome.NotResumed
    player.play()
    return if (exact()) UI9ResumeOutcome.Resumed(admission, playDispatched = true)
    else UI9ResumeOutcome.NotResumed
}

/** Boolean compatibility view: true when the queue is installed and the Play was
 * either issued here or already owned by another authority. */
@OptIn(UnstableApi::class)
internal fun ui9ResumePreparedQueue(player: Player, prepared: UI9PreparedHandoff,
                                    admitPlay: (PlayCommandOrigin) -> LocalPlayAdmission =
                                        { LocalPlayAdmission.Allowed },
                                    origin: PlayCommandOrigin,
                                    current: () -> Boolean): Boolean =
    when (val outcome = ui9ResumePreparedExecution(player, prepared, admitPlay, origin, current)) {
        is UI9ResumeOutcome.Resumed -> outcome.playDispatched ||
            outcome.admission == LocalPlayAdmission.PlaybackHandled ||
            outcome.admission is LocalPlayAdmission.RecoveryPending
        UI9ResumeOutcome.NotResumed -> false
    }
