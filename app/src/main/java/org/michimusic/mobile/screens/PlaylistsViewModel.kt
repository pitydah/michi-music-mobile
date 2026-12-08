package org.michimusic.mobile.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MoveDirection
import org.michimusic.data.repository.PlaylistRepository

data class PlaylistItem(
    val id: String,
    val name: String,
    val trackCount: Int,
    val tracks: List<Track> = emptyList(),
    val trackIds: List<String> = emptyList(),
    // Up to four distinct cover ids taken from the list's own tracks. The list
    // row paints them as a mosaic instead of a name-derived gradient, which
    // read as a missing image for every playlist.
    val coverIds: List<String> = emptyList(),
)

sealed interface PlaylistDetailUiState {
    data object Loading : PlaylistDetailUiState
    data class Found(val playlist: PlaylistItem) : PlaylistDetailUiState
    data object NotFound : PlaylistDetailUiState
    data class Error(val message: String) : PlaylistDetailUiState
}

sealed interface PlayPlaylistResult {
    data class Success(val trackCount: Int) : PlayPlaylistResult
    data class PendingConfirmation(val trackCount: Int) : PlayPlaylistResult
    data class Cancelled(val reason: String) : PlayPlaylistResult
    data object Empty : PlayPlaylistResult
    data object NotFound : PlayPlaylistResult
    data class Error(val message: String) : PlayPlaylistResult
}

sealed interface CreatePlaylistResult {
    data class Success(val playlist: PlaylistItem) : CreatePlaylistResult
    data object BlankName : CreatePlaylistResult
    data object AlreadyInProgress : CreatePlaylistResult
    data class Error(val message: String) : CreatePlaylistResult
}

class PlaylistsViewModel(
    private val repo: PlaylistRepository,
    private val localMediaRepository: LocalMediaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rootAuthority: org.michimusic.mobile.library.MusicRootAuthority? = null,
) : ViewModel() {

    private val _playlists = MutableStateFlow<List<PlaylistItem>>(emptyList())
    val playlists: StateFlow<List<PlaylistItem>> = _playlists.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isCreatingPlaylist = MutableStateFlow(false)
    val isCreatingPlaylist: StateFlow<Boolean> = _isCreatingPlaylist.asStateFlow()

    private val _createPlaylistError = MutableStateFlow<String?>(null)
    val createPlaylistError: StateFlow<String?> = _createPlaylistError.asStateFlow()

    private val _selectedPlaylistState =
        MutableStateFlow<PlaylistDetailUiState>(PlaylistDetailUiState.Loading)
    val selectedPlaylistState: StateFlow<PlaylistDetailUiState> = _selectedPlaylistState.asStateFlow()
    // The latest requested detail owns the UI, including asynchronous mutation refreshes.
    private val detailEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    private val requestedDetailId = java.util.concurrent.atomic.AtomicReference<String?>(null)

    // Tracks available on this device to be picked from AddTracksDialog. Loaded on demand
    // when the dialog opens, not filtered here - the screen filters out tracks already
    // present in the playlist so this stays reusable regardless of which playlist is open.
    private val _availableTracks = MutableStateFlow<List<Track>>(emptyList())
    val availableTracks: StateFlow<List<Track>> = _availableTracks.asStateFlow()

    private val _isLoadingAvailableTracks = MutableStateFlow(false)
    val isLoadingAvailableTracks: StateFlow<Boolean> = _isLoadingAvailableTracks.asStateFlow()

    private val _isAddingTracks = MutableStateFlow(false)
    val isAddingTracks: StateFlow<Boolean> = _isAddingTracks.asStateFlow()

    private val _addTracksError = MutableStateFlow<String?>(null)
    val addTracksError: StateFlow<String?> = _addTracksError.asStateFlow()

    private val _isRemovingTrack = MutableStateFlow(false)
    val isRemovingTrack: StateFlow<Boolean> = _isRemovingTrack.asStateFlow()

    private val _isDeletingPlaylist = MutableStateFlow(false)
    val isDeletingPlaylist: StateFlow<Boolean> = _isDeletingPlaylist.asStateFlow()

    private val _isRenamingPlaylist = MutableStateFlow(false)
    val isRenamingPlaylist: StateFlow<Boolean> = _isRenamingPlaylist.asStateFlow()

    private val _isReorderingTrack = MutableStateFlow(false)
    val isReorderingTrack: StateFlow<Boolean> = _isReorderingTrack.asStateFlow()

    init {
        if (rootAuthority != null) {
            viewModelScope.launch {
                rootAuthority.revision.drop(1).collect {
                    requestedDetailId.get()?.let { id -> loadPlaylistDetail(id) }
                }
            }
        }
        viewModelScope.launch(ioDispatcher) {
            _isLoading.value = true
            repo.observePlaylists().collect { cachedList ->
                _playlists.value = cachedList.map { playlistItem(it) }
                _isLoading.value = false
            }
        }
    }

    // Resolves the covers for one list on the caller's IO dispatcher. A single
    // failing playlist must not blank the whole collection, so it degrades to the
    // placeholder for that row only.
    private suspend fun playlistItem(playlist: Playlist): PlaylistItem {
        val covers = try {
            repo.getTracksForPlaylist(playlist)
                .asSequence()
                .map { it.coverId.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(4)
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
        return PlaylistItem(
            id = playlist.id,
            name = playlist.name,
            trackCount = playlist.trackCount,
            trackIds = playlist.trackIds.toList(),
            coverIds = covers,
        )
    }

    // Retained for compatibility; can be removed later
    fun loadPlaylists() {
        viewModelScope.launch(ioDispatcher) {
            _isLoading.value = true
            try {
                val items = repo.getAllPlaylists()
                _playlists.value = items.map { playlistItem(it) }
            } catch (_: Exception) {
                _playlists.value = emptyList()
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun createPlaylist(name: String, onResult: (CreatePlaylistResult) -> Unit = {}) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            onResult(CreatePlaylistResult.BlankName)
            return
        }
        val admitted = ui9LaunchPlaylistMutation(viewModelScope, _isCreatingPlaylist, ioDispatcher,
            publish = onResult, onUncertain = { onResult(CreatePlaylistResult.Error("Creación interrumpida")) }) {
            _createPlaylistError.value = null
            _isLoading.value = true
            try {
                val created = repo.createPlaylist(trimmed)
                val item = PlaylistItem(id = created.id, name = created.name, trackCount = created.trackCount)
                CreatePlaylistResult.Success(item)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val msg = e.message ?: "Error al crear la playlist"
                _createPlaylistError.value = msg
                CreatePlaylistResult.Error(msg)
            } finally {
                _isLoading.value = false
            }
        }
        if (!admitted) onResult(CreatePlaylistResult.AlreadyInProgress)
    }

    // Loads a single playlist by id directly from the repository, independent of
    // whether the reactive `playlists` list has finished loading yet.
    fun loadPlaylistDetail(id: String) {
        // Increment synchronously, before coroutine dispatch, to reject stale completions.
        requestedDetailId.set(id)
        val epoch = detailEpoch.incrementAndGet()
        _selectedPlaylistState.value = PlaylistDetailUiState.Loading
        viewModelScope.launch(ioDispatcher) {
            refreshPlaylistDetail(id, epoch)
        }
    }
    private var playlistPlaybackJob: kotlinx.coroutines.Job? = null
    private var playlistPlaybackRevision = 0L

    /** Main-thread lifecycle hook: a late read must not play after leaving the catalog. */
    fun cancelPlaylistPlayback() {
        playlistPlaybackRevision++
        playlistPlaybackJob?.cancel()
        playlistPlaybackJob = null
    }

    /** Success is queue acceptance/installation, not evidence that audio was heard. */
    fun playPlaylist(
        id: String,
        audioController: org.michimusic.player.AudioController? = null,
        sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager? = null,
        expectedTrackIds: List<String>? = null,
        onPlaybackReceipt: ((org.michimusic.player.UI9SelectionPlaybackReceipt) -> Unit)? = null,
        onResult: (PlayPlaylistResult) -> Unit = {}
    ) {
        cancelPlaylistPlayback()
        val revision = playlistPlaybackRevision
        val expected = expectedTrackIds?.toList()
        // Admit the intention on Main before any repository IO, using the shared controller.
        playlistPlaybackJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            var failure: PlayPlaylistResult? = null
            var count = 0
            val caller = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            fun current() = caller?.isActive != false && playlistPlaybackRevision == revision
            suspend fun load(): List<Track> = kotlinx.coroutines.withContext(ioDispatcher) {
                val playlist = repo.getById(id)
                if (playlist == null) {
                    failure = PlayPlaylistResult.NotFound
                    return@withContext emptyList()
                }
                val ids = playlist.trackIds.toList()
                if (ids.isEmpty() && playlist.trackCount == 0 && (expected == null || expected.isEmpty())) {
                    failure = PlayPlaylistResult.Empty
                    return@withContext emptyList()
                }
                val tracks = repo.getTracksForPlaylist(playlist).toList()
                val latest = repo.getById(id)
                if (latest == null || !ui9PlaylistSnapshotMatches(id, expected, playlist.id,
                        playlist.sourceId, ids, tracks.map { it.id }, latest.id, latest.sourceId, latest.trackIds)) {
                    failure = PlayPlaylistResult.Error("La playlist cambió o contiene canciones no disponibles; no se reprodujo una lista parcial.")
                    return@withContext emptyList()
                }
                count = tracks.size
                tracks
            }
            try {
                val result = if (sessionManager != null) {
                    when (val outcome = sessionManager.requestDeferredPlaylistPlayback(::load)) {
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Confirmed,
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Accepted -> PlayPlaylistResult.Success(count)
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.PendingConfirmation -> PlayPlaylistResult.PendingConfirmation(count)
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Cancelled -> PlayPlaylistResult.Cancelled(outcome.reason)
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Rejected -> failure ?: PlayPlaylistResult.Error(outcome.reason)
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Failed -> PlayPlaylistResult.Error(outcome.error)
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Disconnected -> PlayPlaylistResult.Error(outcome.reason)
                        is org.michimusic.mobile.playback.QueuePlaybackOutcome.Obsolete -> PlayPlaylistResult.Cancelled(outcome.reason)
                    }
                } else if ((if (onPlaybackReceipt == null) audioController?.requestDeferredPlaylistQueue(::load, ::current)
                    else audioController?.requestDeferredPlaylistQueueWithFeedback(::load,
                        { playlistPlaybackRevision == revision }, onPlaybackReceipt)) == true) {
                    PlayPlaylistResult.Success(count)
                } else failure ?: PlayPlaylistResult.Error("No se pudo verificar la playlist seleccionada")
                if (current()) onResult(result)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (current()) onResult(PlayPlaylistResult.Error(e.message ?: "Error al reproducir playlist"))
            }
        }
    }

    // Loads the device's local track library for the "add tracks" picker. Reuses
    // LocalMediaRepository, the same source AlbumsScreen/AlbumsViewModel already use,
    // instead of querying MediaStore a second time.
    fun loadAvailableTracks() {
        // Clear the previous picker before scheduling IO, not after a stale row can be tapped.
        if (!_isLoadingAvailableTracks.compareAndSet(false, true)) return
        _availableTracks.value = emptyList()
        viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                _availableTracks.value = kotlinx.coroutines.withContext(ioDispatcher) { localMediaRepository.loadTracks() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _availableTracks.value = emptyList()
            } finally {
                _isLoadingAvailableTracks.value = false
            }
        }
    }

    // Adds tracks to a playlist (preserving the caller's selection order, deduped by the
    // Repository) and refreshes the detail state so the new tracks appear immediately.
    // onComplete reports success/failure so the caller (the AddTracksDialog host) can
    // decide when it's safe to dismiss - not just when the operation reaches "idle".
    fun addTracksToPlaylist(playlistId: String, trackIds: List<String>, onComplete: (success: Boolean) -> Unit = {}) {
        if (trackIds.isEmpty()) {
            onComplete(false)
            return
        }
        val snapshot = trackIds.toList()
        val admitted = ui9LaunchPlaylistMutation(viewModelScope, _isAddingTracks, ioDispatcher, publish = onComplete) {
            _addTracksError.value = null
            var success = false
            try {
                when (val result = repo.addTracksToPlaylist(playlistId, snapshot)) {
                    is PlaylistRepository.PlaylistAddResult.Success -> {
                        refreshPlaylistDetail(playlistId)
                        success = true
                    }
                    is PlaylistRepository.PlaylistAddResult.PlaylistNotFound -> {
                        _addTracksError.value = "La playlist especificada no existe"
                    }
                    is PlaylistRepository.PlaylistAddResult.EmptyTracks -> {
                        _addTracksError.value = "No se seleccionaron canciones válidas"
                    }
                    is PlaylistRepository.PlaylistAddResult.Error -> {
                        _addTracksError.value = result.message
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _addTracksError.value = e.message ?: "No se pudieron añadir las canciones"
            }
            success
        }
        if (!admitted) onComplete(false)
    }

    fun addAlbumToPlaylist(playlistId: String, albumTracks: List<Track>, onComplete: (success: Boolean) -> Unit = {}) {
        if (albumTracks.isEmpty()) {
            onComplete(false)
            return
        }
        val snapshot = albumTracks.toList()
        val admitted = ui9LaunchPlaylistMutation(viewModelScope, _isAddingTracks, ioDispatcher, publish = onComplete) {
            _addTracksError.value = null
            var success = false
            try {
                when (val result = repo.addAlbumToPlaylist(playlistId, snapshot)) {
                    is PlaylistRepository.PlaylistAddResult.Success -> {
                        refreshPlaylistDetail(playlistId)
                        success = true
                    }
                    is PlaylistRepository.PlaylistAddResult.PlaylistNotFound -> {
                        _addTracksError.value = "La playlist especificada no existe"
                    }
                    is PlaylistRepository.PlaylistAddResult.EmptyTracks -> {
                        _addTracksError.value = "El álbum no contiene canciones válidas"
                    }
                    is PlaylistRepository.PlaylistAddResult.Error -> {
                        _addTracksError.value = result.message
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _addTracksError.value = e.message ?: "No se pudo añadir el álbum"
            }
            success
        }
        if (!admitted) onComplete(false)
    }

    fun clearAddTracksError() {
        _addTracksError.value = null
    }

    // Removes a single track from a playlist and refreshes the detail state so the row
    // disappears and the count drops immediately. Reuses the same error/snackbar flow as
    // addTracksToPlaylist rather than introducing a parallel one. Guarded by isRemovingTrack
    // so a double-tap on the confirm button can't fire two overlapping removals.
    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        ui9LaunchPlaylistMutation(viewModelScope, _isRemovingTrack, ioDispatcher) {
            _addTracksError.value = null
            try {
                repo.removeTrackFromPlaylist(playlistId, trackId)
                refreshPlaylistDetail(playlistId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _addTracksError.value = e.message ?: "No se pudo quitar la canción"
            }
        }
    }

    // Deletes the playlist itself only - never its tracks or their underlying media files.
    // Guarded by isDeletingPlaylist so a double-tap on the confirm button can't fire two
    // overlapping deletions. onComplete reports success/failure so the caller (PlaylistDetailScreen)
    // knows when it's safe to navigate back - never before the delete has actually finished.
    fun deletePlaylist(playlistId: String, onComplete: (success: Boolean) -> Unit = {}) {
        ui9LaunchPlaylistMutation(viewModelScope, _isDeletingPlaylist, ioDispatcher, publish = onComplete) {
            _addTracksError.value = null
            var success = false
            try {
                repo.deletePlaylist(playlistId)
                success = true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _addTracksError.value = e.message ?: "No se pudo eliminar la playlist"
            }
            success
        }
    }

    // Moves a track one step up/down within the playlist's currently resolvable/visible
    // order (see PlaylistRepository.moveTrack for the exact policy on unresolvable ids).
    // Guarded by isReorderingTrack against overlapping taps - up/down are rapid-fire UI
    // actions more likely to be double-tapped than the confirmation-gated operations above.
    fun moveTrack(playlistId: String, trackId: String, direction: MoveDirection) {
        ui9LaunchPlaylistMutation(viewModelScope, _isReorderingTrack, ioDispatcher) {
            _addTracksError.value = null
            try {
                repo.moveTrack(playlistId, trackId, direction)
                refreshPlaylistDetail(playlistId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _addTracksError.value = e.message ?: "No se pudo reordenar la canción"
            }
        }
    }

    fun moveTrackToPosition(
        playlistId: String,
        trackId: String,
        from: Int,
        to: Int,
        expectedVisibleIds: List<String>,
        onResult: (org.michimusic.data.repository.PlaylistReorderResult?) -> Unit = {},
    ) {
        val expected = expectedVisibleIds.toList()
        val admitted = ui9LaunchPlaylistMutation(viewModelScope, _isReorderingTrack, ioDispatcher, publish = onResult) {
            _addTracksError.value = null
            try {
                val result = repo.moveTrackToPosition(playlistId, trackId, from, to, expected)
                when (result) {
                    org.michimusic.data.repository.PlaylistReorderResult.Applied -> refreshPlaylistDetail(playlistId)
                    org.michimusic.data.repository.PlaylistReorderResult.Unchanged -> Unit
                    org.michimusic.data.repository.PlaylistReorderResult.Conflict ->
                        _addTracksError.value = "La playlist cambió; vuelve a intentar mover la canción."
                }
                result
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _addTracksError.value = "No se pudo verificar el orden guardado; vuelve a abrir la playlist."
                null
            }
        }
        if (!admitted) onResult(org.michimusic.data.repository.PlaylistReorderResult.Conflict)
    }

    // Renames a playlist, reusing the same non-blank/trim rule createPlaylist already applies
    // (no new validation invented here). Guarded by isRenamingPlaylist against a double-tap,
    // and refreshes the detail state on success so PlaylistDetail shows the new name without
    // requiring a separate reactive Flow for the single selected playlist.
    /** New confirmation API; keep legacy methods for callers outside the audited UI. */
    internal fun confirmPlaylistEdit(expected: org.michimusic.data.repository.UI9PlaylistEditSnapshot,
                                    edit: org.michimusic.data.repository.UI9PlaylistEdit,
                                    onResult: (org.michimusic.data.repository.UI9PlaylistEditResult) -> Unit) {
        val busy = when (edit) {
            org.michimusic.data.repository.UI9PlaylistEdit.Delete -> _isDeletingPlaylist
            is org.michimusic.data.repository.UI9PlaylistEdit.Rename -> _isRenamingPlaylist
            is org.michimusic.data.repository.UI9PlaylistEdit.Remove -> _isRemovingTrack
            is org.michimusic.data.repository.UI9PlaylistEdit.Append -> _isAddingTracks
        }
        val admitted = ui9LaunchPlaylistMutation(viewModelScope, busy, ioDispatcher, publish = onResult,
            onUncertain = { onResult(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED) }) {
            try {
                val result = repo.editConfirmed(expected, edit)
                if (result == org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED &&
                    edit != org.michimusic.data.repository.UI9PlaylistEdit.Delete) {
                    refreshPlaylistDetail(expected.id)
                }
                result
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                org.michimusic.data.repository.UI9PlaylistEditResult.FAILED
            }
        }
        if (!admitted) onResult(org.michimusic.data.repository.UI9PlaylistEditResult.CONFLICT)
    }

    fun renamePlaylist(playlistId: String, newName: String, onComplete: (success: Boolean) -> Unit = {}) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            onComplete(false)
            return
        }
        val admitted = ui9LaunchPlaylistMutation(viewModelScope, _isRenamingPlaylist, ioDispatcher, publish = onComplete) {
            _addTracksError.value = null
            var success = false
            try {
                repo.renamePlaylist(playlistId, trimmed)
                refreshPlaylistDetail(playlistId)
                success = true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _addTracksError.value = e.message ?: "No se pudo renombrar la playlist"
            }
            success
        }
        if (!admitted) onComplete(false)
    }

    private suspend fun refreshPlaylistDetail(
        id: String,
        epoch: Long = detailEpoch.get(),
    ) {
        if (epoch != detailEpoch.get() ||
            requestedDetailId.get()?.let { it != id } == true) return
        _selectedPlaylistState.value = PlaylistDetailUiState.Loading
        val nextState = try {
            val playlist = repo.getById(id)
            if (playlist != null) {
                val tracks = repo.getTracksForPlaylist(playlist)
                PlaylistDetailUiState.Found(
                    PlaylistItem(
                        id = playlist.id,
                        name = playlist.name,
                        trackCount = playlist.trackCount,
                        tracks = tracks,
                        trackIds = playlist.trackIds,
                    ),
                )
            } else {
                PlaylistDetailUiState.NotFound
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaylistDetailUiState.Error(e.message ?: "No se pudo cargar la playlist")
        }
        if (epoch == detailEpoch.get() &&
            requestedDetailId.get()?.let { it != id } != true) _selectedPlaylistState.value = nextState
    }
}
