package org.michimusic.player.metrology

/**
 * Strictly injective composite track key using length-prefix encoding so any characters
 * (including `:` and `\u0000`) in `sourceId` or `trackId` can never collide.
 */
object SignalTruthTrackKey {
    @JvmStatic
    fun encode(sourceId: String, trackId: String): String =
        "${sourceId.length}:$sourceId${trackId.length}:$trackId"
}
