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

@OptIn(UnstableApi::class)
class MichiMediaLibrarySessionCallback(
    private val libraryProvider: LibraryProvider,
    private val stateStore: PlaybackStateStore,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
) : MediaLibraryService.MediaLibrarySession.Callback {

    internal val queueRequestEpoch = UI9QueueRequestEpoch()
    internal val externalQueueAuthority = UI9ExternalQueueAuthority(queueRequestEpoch)

    private fun <T> publishQueueResult(epoch: Long, future: SettableFuture<T>, result: T,
                                       authority: () -> Boolean = { true }) {
        if (future.isCancelled) return
        if (!queueRequestEpoch.publishIfCurrent(epoch) {
                if (!future.isCancelled) {
                    if (authority() && queueRequestEpoch.isCurrent(epoch) && !future.isCancelled) future.set(result)
                    else if (!future.isDone) future.setException(IllegalStateException("Catalog authorization changed"))
                }
            }) {
            future.setException(IllegalStateException("Queue request superseded"))
        }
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
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = onPlaybackResumption(session, controller, true)

    override fun onPlaybackResumption(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        val epoch = if (isForPlayback) externalQueueAuthority.begin() else queueRequestEpoch.current()
        scope.launch {
            try {
                val saved = stateStore.restore()
                val resolved = libraryProvider.resolveSavedQueue(saved)
                if (resolved == null) {
                    publishQueueResult(epoch, future, MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }
                val receipt = libraryProvider.revalidateForCommit(resolved, saved.startIndex.takeIf { isForPlayback })
                    ?: throw IllegalStateException("Saved queue authorization changed")
                publishQueueResult(epoch, future,
                    MediaSession.MediaItemsWithStartPosition(
                        receipt.items,
                        saved.startIndex,
                        saved.positionMs,
                    ), { if (isForPlayback) externalQueueAuthority.stage(epoch, receipt, saved.startIndex, saved.positionMs)
                        else receipt.isCurrent() }
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw cancelled
            } catch (_: Exception) {
                publishQueueResult(epoch, future, MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
            }
        }
        return future
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> {
        val future = SettableFuture.create<List<MediaItem>>()
        val epoch = queueRequestEpoch.current()
        val before = externalQueueAuthority.captureEdit(mediaSession.player)
        scope.launch {
            try {
                libraryProvider.ensureLoaded()
                val resolved = libraryProvider.resolveForPlayback(mediaItems)
                if (mediaItems.isNotEmpty() && resolved.isEmpty()) {
                    future.setException(IllegalArgumentException("Requested items could not be verified"))
                } else if (resolved.isEmpty()) publishQueueResult(epoch, future, resolved)
                else {
                    val receipt = libraryProvider.revalidateForCommit(resolved)
                        ?: throw IllegalStateException("Append authorization changed")
                    publishQueueResult(epoch, future, receipt.items) {
                        externalQueueAuthority.stageEdit(epoch, receipt, before)
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw cancelled
            } catch (error: Exception) {
                if (mediaItems.isNotEmpty()) future.setException(error)
                else publishQueueResult(epoch, future, emptyList())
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
        val epoch = externalQueueAuthority.begin()
        val requestedSongIds = mediaItems.map { LibraryProvider.extractSongId(it.mediaId) }
        val explicitSongs = requestedSongIds.isNotEmpty() && requestedSongIds.all { it != null }
        scope.launch {
            try {
                libraryProvider.ensureLoaded()

                if (!explicitSongs && mediaItems.size == 1) {
                    val expanded = maybeExpandSingleItem(mediaItems.first(), startIndex, startPositionMs)
                    if (expanded != null) {
                        if (expanded.mediaItems.isEmpty()) {
                            future.setException(IllegalArgumentException("Collection could not be verified"))
                            return@launch
                        }
                        val receipt = libraryProvider.revalidateForCommit(expanded.mediaItems, expanded.startIndex)
                            ?: throw IllegalStateException("Collection authorization changed")
                        publishQueueResult(epoch, future, MediaItemsWithStartPosition(
                            receipt.items, expanded.startIndex, expanded.startPositionMs)) {
                            externalQueueAuthority.stage(epoch, receipt, expanded.startIndex, expanded.startPositionMs)
                        }
                        return@launch
                    }
                }

                val resolved = libraryProvider.resolveForPlayback(mediaItems)
                if (mediaItems.isNotEmpty() && resolved.isEmpty()) {
                    future.setException(IllegalArgumentException("Requested queue could not be verified"))
                    return@launch
                }
                // Flat song requests are atomic: no removal, expansion or reordering
                // may move the requested occurrence to another position.
                if (explicitSongs) {
                    val resolvedSongIds = resolved.map { LibraryProvider.extractSongId(it.mediaId) }
                    if (requestedSongIds != resolvedSongIds ||
                        (startIndex != androidx.media3.common.C.INDEX_UNSET && startIndex !in resolved.indices)) {
                        future.setException(IllegalArgumentException("Song queue resolution changed selection"))
                        return@launch
                    }
                }
                val safeIndex = if (resolved.isNotEmpty()) startIndex.coerceIn(0, resolved.lastIndex) else 0
                if (resolved.isEmpty()) {
                    publishQueueResult(epoch, future, MediaItemsWithStartPosition(resolved, safeIndex, startPositionMs))
                } else {
                    val receipt = libraryProvider.revalidateForCommit(resolved, safeIndex)
                        ?: throw IllegalStateException("Queue authorization changed")
                    publishQueueResult(epoch, future, MediaItemsWithStartPosition(receipt.items, safeIndex, startPositionMs)) {
                        externalQueueAuthority.stage(epoch, receipt, safeIndex, startPositionMs)
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw cancelled
            } catch (error: Exception) {
                if (mediaItems.isNotEmpty()) future.setException(error)
                else publishQueueResult(epoch, future, MediaItemsWithStartPosition(emptyList(), startIndex, startPositionMs))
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
