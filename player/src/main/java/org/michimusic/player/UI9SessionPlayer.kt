package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Only the MediaSession-facing player is wrapped. The same ExoPlayer remains the engine. */
@OptIn(UnstableApi::class)
internal class UI9SessionPlayer(
    private val engine: Wave2MediaSessionPlayGatePlayer,
    private val authority: UI9ExternalQueueAuthority,
) : ForwardingSimpleBasePlayer(engine), Wave2SessionPlayerBinding {
    override val boundGate: Wave2MediaSessionPlayGatePlayer get() = engine

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        if (mediaItems.isEmpty()) {
            // An empty asynchronous resolver result cannot erase a newer queue. Explicit clear
            // remains available via the standard removeMediaItems command.
            UI9LocalDiagnostics.record(UI9DiagnosticEvent.EXTERNAL_REJECTED)
            return Futures.immediateFailedFuture<Any>(IllegalStateException("Unverified empty replacement"))
        }
        val installed = authority.install(engine, mediaItems, startIndex, startPositionMs)
        UI9LocalDiagnostics.record(if (installed) UI9DiagnosticEvent.EXTERNAL_INSTALLED else UI9DiagnosticEvent.EXTERNAL_REJECTED)
        return if (installed) Futures.immediateVoidFuture()
        else Futures.immediateFailedFuture<Any>(IllegalStateException("Queue replacement is obsolete or unverified"))
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> =
        if (mediaItems.isEmpty() || authority.edit(engine, mediaItems, index, index)) Futures.immediateVoidFuture()
        else Futures.immediateFailedFuture<Any>(IllegalStateException("Queue edit is obsolete or unverified"))

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>): ListenableFuture<*> =
        if (mediaItems.isNotEmpty() && authority.edit(engine, mediaItems, fromIndex, toIndex)) Futures.immediateVoidFuture()
        else Futures.immediateFailedFuture<Any>(IllegalStateException("Queue range replacement is unverified"))

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        // Media3 uses INDEX_UNSET for an implied no-op (e.g. end of queue).
        if (mediaItemIndex == androidx.media3.common.C.INDEX_UNSET) return Futures.immediateVoidFuture()
        if (!authority.admitSeek(engine, mediaItemIndex, positionMs))
            return Futures.immediateFailedFuture<Any>(IllegalStateException("Seek selection is obsolete or unverified"))
        return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> =
        if (authority.admitMode()) super.handleSetRepeatMode(repeatMode)
        else Futures.immediateFailedFuture<Any>(IllegalStateException("Replacement is pending or rejected"))

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> =
        if (authority.admitMode()) super.handleSetShuffleModeEnabled(shuffleModeEnabled)
        else Futures.immediateFailedFuture<Any>(IllegalStateException("Replacement is pending or rejected"))

    override fun handlePrepare(): ListenableFuture<*> =
        if (authority.mayPrepare(engine)) super.handlePrepare()
        else Futures.immediateFailedFuture<Any>(IllegalStateException("Preparation selection is unverified"))

    override fun handleStop(): ListenableFuture<*> {
        authority.cancelPending()
        return super.handleStop()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        if (!authority.admitMove(engine, fromIndex, toIndex, newIndex))
            return Futures.immediateFailedFuture<Any>(IllegalStateException("Queue move is unverified"))
        return super.handleMoveMediaItems(fromIndex, toIndex, newIndex)
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        // An explicit full clear may always retire a pending replacement. A
        // partial removal must not edit the earlier queue while it is blocked.
        if (fromIndex == 0 && toIndex == engine.mediaItemCount) {
            authority.cancelPending()
            if (engine.mediaItemCount > 0) authority.noteTransportInterruption()
        } else if (!authority.admitRemove(engine, fromIndex, toIndex)) {
            return Futures.immediateFailedFuture<Any>(IllegalStateException("Queue removal is unverified"))
        }
        return super.handleRemoveMediaItems(fromIndex, toIndex)
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (!playWhenReady) authority.cancelPending()
        if (playWhenReady) {
            if (!authority.admitExplicitPlay(engine)) {
                UI9LocalDiagnostics.record(UI9DiagnosticEvent.EXTERNAL_REJECTED)
                return Futures.immediateFailedFuture<Any>(IllegalStateException("Playback selection is not verified"))
            }
            authority.noteTransportInterruption()
        }
        return super.handleSetPlayWhenReady(playWhenReady)
    }
}
