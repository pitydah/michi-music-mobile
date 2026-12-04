package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.michimusic.player.wave2.Wave2CueBatchPolicy
import org.michimusic.player.wave2.Wave2CueQueueMutationPolicy
import org.michimusic.player.wave2.Wave2CueMediaSessionEpoch

@OptIn(UnstableApi::class)
class MichiMediaLibrarySessionCallback(
    private val libraryProvider: LibraryProvider,
    private val stateStore: PlaybackStateStore,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
) : MediaLibraryService.MediaLibrarySession.Callback {

    private val queueEpoch = Wave2CueMediaSessionEpoch()

    @Suppress("DEPRECATION")
    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo,
                                    intent: android.content.Intent): Boolean {
        if (android.os.Build.VERSION.SDK_INT !in 31..32 ||
            intent.action != android.content.Intent.ACTION_MEDIA_BUTTON) return false
        val guarded = session.player as? Wave2MediaSessionPlayGatePlayer ?: return false
        val event = try { intent.getParcelableExtra<android.view.KeyEvent>(android.content.Intent.EXTRA_KEY_EVENT) }
            catch (_: RuntimeException) { null } ?: return false
        return guarded.onLegacyMediaKey(session, controllerInfo, event)
    }

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult {
        return MediaSession.ConnectionResult.accept(
            MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS,
            MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS,
        )
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        scope.launch { libraryProvider.refresh() }
        val root = MediaItem.Builder()
            .setMediaId(LibraryProvider.ROOT)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Michi Music")
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()
        return Futures.immediateFuture(LibraryResult.ofItem(root, params))
    }

    override fun onGetItem(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val item = libraryProvider.getItem(mediaId)
        return if (item != null) {
            Futures.immediateFuture(LibraryResult.ofItem(item, null))
        } else {
            Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        }
    }

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val children = libraryProvider.getChildren(parentId)
        return if (children.isNotEmpty()) {
            Futures.immediateFuture(LibraryResult.ofItemList(children, params))
        } else {
            Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        }
    }

    override fun onPlaybackResumption(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        val resumeEpoch = queueEpoch.snapshot()
        scope.launch {
            try {
                if (!queueEpoch.mayAppend(resumeEpoch)) {
                    future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }
                val saved = stateStore.restore()
                if (saved.mediaIds.isEmpty() || saved.mediaIds.size > 10_000 ||
                    saved.startIndex !in saved.mediaIds.indices || saved.positionMs < 0L) {
                    future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }
                libraryProvider.ensureLoaded()
                val items = saved.mediaIds.map { rawId ->
                    val id = Wave2StartupRestoreFence.canonicalSongId(rawId)
                    val item = id?.let { libraryProvider.getItem(it) }
                    if (item == null) {
                        future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
                        return@launch
                    }
                    item
                }
                val resolved = libraryProvider.resolveForPlayback(items)
                if (!Wave2StartupRestoreFence.completePhysicalQueue(saved.mediaIds,
                        items.map { it.mediaId }, resolved.map { it.mediaId },
                        saved.startIndex, saved.positionMs)) {
                    future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }
                future.set(if (queueEpoch.mayAppend(resumeEpoch))
                    MediaSession.MediaItemsWithStartPosition(resolved, saved.startIndex, saved.positionMs)
                else MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
            } catch (_: Exception) {
                future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
            }
        }
        return future
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> {
        // Virtual CUE rows are only legal as a complete replacement through
        // onSetMediaItems(). Appending them would create a mixed physical/CUE
        // timeline with no single program owner or durable queue semantics.
        // MediaSession is the final authority: another controller must not
        // append physical songs to an already active virtual CUE album either.
        // This check runs in the session callback (player application thread),
        // not in the asynchronous IO coroutine below.
        val player = mediaSession.player
        val activeIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        if (!Wave2CueQueueMutationPolicy.mayAppend(
                activeIds, mediaItems.map { it.mediaId })) {
            return Futures.immediateFuture(emptyList())
        }
        val future = SettableFuture.create<List<MediaItem>>()
        val epoch = queueEpoch.snapshot()
        if (!queueEpoch.mayAppend(epoch)) return Futures.immediateFuture(emptyList())
        scope.launch {
            try {
                libraryProvider.ensureLoaded()
                val resolved = libraryProvider.resolveForPlayback(mediaItems)
                future.set(if (queueEpoch.mayAppend(epoch)) resolved else emptyList())
            } catch (_: Exception) {
                future.set(emptyList())
            }
        }
        return future
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        browser: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaItemsWithStartPosition> {
        val future = SettableFuture.create<MediaItemsWithStartPosition>()
        val ticket = queueEpoch.beginSet(
            Wave2CueBatchPolicy.containsReservedCue(mediaItems.map { it.mediaId }))
        scope.launch {
            try {
                libraryProvider.ensureLoaded()
                if (!queueEpoch.isCurrent(ticket)) {
                    future.set(MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }

                if (mediaItems.size == 1) {
                    val expanded = maybeExpandSingleItem(mediaItems.first(), startIndex, startPositionMs)
                    if (expanded != null) {
                        future.set(if (queueEpoch.isCurrent(ticket)) expanded else
                            MediaItemsWithStartPosition(emptyList(), 0, 0L))
                        return@launch
                    }
                }

                val ids = mediaItems.map { it.mediaId }
                if (!Wave2CueQueueMutationPolicy.mayReplace(ids) ||
                    (Wave2CueBatchPolicy.containsReservedCue(ids) &&
                        (startIndex !in ids.indices || startPositionMs != 0L))) {
                    future.set(MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }
                val resolved = libraryProvider.resolveForPlayback(mediaItems)
                val safeIndex = if (resolved.isNotEmpty()) startIndex.coerceIn(0, resolved.lastIndex) else 0
                future.set(if (queueEpoch.isCurrent(ticket))
                    MediaItemsWithStartPosition(resolved, safeIndex, startPositionMs)
                else MediaItemsWithStartPosition(emptyList(), 0, 0L))
            } catch (_: Exception) {
                future.set(MediaItemsWithStartPosition(emptyList(), 0, 0L))
            } finally {
                queueEpoch.finish(ticket)
            }
        }
        return future
    }

    private suspend fun maybeExpandSingleItem(
        mediaItem: MediaItem,
        startIndex: Int,
        startPositionMs: Long,
    ): MediaItemsWithStartPosition? {
        val item = libraryProvider.getItem(mediaItem.mediaId) ?: return null
        if (item.mediaMetadata.isBrowsable == true) {
            val children = libraryProvider.getChildren(mediaItem.mediaId)
            if (children.isNotEmpty()) {
                val resolved = libraryProvider.resolveForPlayback(children)
                return MediaItemsWithStartPosition(resolved, 0, startPositionMs)
            }
        }
        return null
    }
}
