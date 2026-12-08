package org.michimusic.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/** Must run synchronously on the player's application thread from onPlayerError. */
internal fun pauseOnCurrentPlaybackError(player: Player, error: PlaybackException): Boolean {
    // A late notification must not stop a replacement request or a recovered player.
    if (player.playerError !== error) return false
    player.pause()
    return true
}
