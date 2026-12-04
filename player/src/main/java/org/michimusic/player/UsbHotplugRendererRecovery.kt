package org.michimusic.player

/**
 * USB-unplug recovery transaction for a *single, already-authorized user Play*.
 *
 * The caller must first verify that its device is a real currently observed
 * built-in speaker, and that the playback owner is local. This policy is NOT
 * callable on a system route event, from a background retry or from Media3's
 * reported USER_REQUEST reason (which also includes application calls).
 *
 * The requested route is NOT proof of an audible route; AudioTrack observation
 * and Signal Truth remain the only authorities for observed output.
 *
 * Important: prepare() alone cannot rebuild a failed READY renderer. stop()
 * discards the stale output and prepare() creates a fresh renderer. The explicit
 * position snapshot makes the reset safe for a long playlist or a repeated ID.
 */
internal object UsbHotplugRendererRecovery {
    /** Both stall and USB recovery may start armed. Never prepare an armed renderer. */
    fun reinitializePaused(
        mediaItemCount: Int,
        mediaItemIndex: Int,
        positionMs: Long,
        pausePlayback: () -> Unit,
        isPlayRequested: () -> Boolean,
        requestSpeaker: () -> Unit = {},
        resetRenderer: () -> Unit,
        restorePosition: (Int, Long) -> Unit,
        prepare: () -> Unit,
        stillAuthorized: () -> Boolean,
    ): Boolean {
        if (mediaItemCount <= 0 || mediaItemIndex !in 0 until mediaItemCount || !stillAuthorized()) return false
        pausePlayback()
        return reinitialize(mediaItemCount, mediaItemIndex, positionMs,
            requestSpeaker = requestSpeaker, resetRenderer = resetRenderer, restorePosition = restorePosition,
            prepare = prepare, stillAuthorized = { stillAuthorized() && !isPlayRequested() })
    }

    fun reinitialize(
        mediaItemCount: Int,
        mediaItemIndex: Int,
        positionMs: Long,
        requestSpeaker: () -> Unit,
        resetRenderer: () -> Unit,
        restorePosition: (Int, Long) -> Unit,
        prepare: () -> Unit,
        /** Must remain true throughout reentrant Media3 and USB callbacks. */
        stillAuthorized: () -> Boolean = { true },
    ): Boolean {
        // Reject a stale/empty playlist or superseded gesture BEFORE any IO.
        if (mediaItemCount <= 0 || mediaItemIndex !in 0 until mediaItemCount ||
            !stillAuthorized()) return false
        requestSpeaker()
        if (!stillAuthorized()) return false
        resetRenderer()
        // A disconnect, new queue or remote handoff during stop() cancels this
        // transaction; the caller restores the safety latch and remains paused.
        if (!stillAuthorized()) return false
        // Media3's position can be TIME_UNSET during error teardown. Do not seek
        // into a different item or rely on mediaId (it is not a queue identity).
        restorePosition(mediaItemIndex, positionMs.coerceAtLeast(0L))
        if (!stillAuthorized()) return false
        prepare()
        return stillAuthorized()
    }
}
