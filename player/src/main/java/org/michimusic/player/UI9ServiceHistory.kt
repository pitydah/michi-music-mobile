package org.michimusic.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.michimusic.data.cache.recordVerifiedPlayback
import org.michimusic.data.cache.toTrack

internal data class UI9HistoryEvidence(
    val token: String, val identity: PlaybackStateStore.SavedTrackIdentity, val catalogRevision: String,
    val indexRevision: Long = UI9_NO_INDEX_REVISION,
)

@OptIn(UnstableApi::class)
internal fun ui9HistoryEvidence(player: Player): UI9HistoryEvidence? {
    if (!ui9PlaybackObserved(player.isPlaying, player.playbackState == Player.STATE_READY, player.playerError != null)) return null
    val index = player.currentMediaItemIndex
    if (index !in 0 until player.mediaItemCount) return null
    val item = player.currentMediaItem ?: return null
    val identity = savedTrackIdentity(item) ?: return null
    if (ui9ObservedIdentity(item) != identity) return null
    val token = ui9Occurrence(item) ?: return null
    val revision = ui9ItemCatalogRevision(item) ?: return null
    val indexRevision = ui9ItemIndexRevision(item) ?: return null
    val actual = player.getMediaItemAt(index)
    if (ui9Occurrence(actual) != token || savedTrackIdentity(actual) != identity ||
        ui9ObservedIdentity(actual) != identity || ui9ItemCatalogRevision(actual) != revision ||
        ui9ItemIndexRevision(actual) != indexRevision) return null
    // A duplicated occurrence anywhere in the real timeline is ambiguous,
    // even when the two entries refer to the same file. Check only on playback
    // events, never on a position tick or a library scan.
    for (i in 0 until player.mediaItemCount) {
        if (i != index && ui9Occurrence(player.getMediaItemAt(i)) == token) return null
    }
    if (!ui9PlaybackObserved(player.isPlaying, player.playbackState == Player.STATE_READY, player.playerError != null) ||
        player.currentMediaItemIndex != index || player.currentMediaItem?.let {
            ui9Occurrence(it) == token && savedTrackIdentity(it) == identity && ui9ObservedIdentity(it) == identity &&
                ui9ItemCatalogRevision(it) == revision && ui9ItemIndexRevision(it) == indexRevision
        } != true) return null
    return UI9HistoryEvidence(token, identity, revision, indexRevision)
}

/** Preserve the old debounce, but compare file identity AND occurrence, on monotonic time. */
internal class UI9HistoryAdmission {
    private var last: UI9HistoryEvidence? = null
    private var at = 0L
    fun admit(evidence: UI9HistoryEvidence, elapsedMs: Long): Boolean {
        if (last == evidence && elapsedMs - at in 0L until 2_500L) return false
        last = evidence
        at = elapsedMs
        return true
    }
}

/** One writer in the actual service; no polling or controller-side history writes. */
@OptIn(UnstableApi::class)
internal class UI9ServiceHistory(private val scope: CoroutineScope) {
    private val admission = UI9HistoryAdmission()
    private val writes = Mutex()
    fun observe(player: Player) {
        val evidence = ui9HistoryEvidence(player) ?: return
        val database = PlayerDependencies.historyDatabase ?: return
        if (!admission.admit(evidence, SystemClock.elapsedRealtime())) return
        val playedAt = System.currentTimeMillis()
        scope.launch {
            try {
                writes.withLock {
                    withContext(Dispatchers.IO) {
                        database.recordVerifiedPlayback(evidence.identity.trackId, playedAt) { row ->
                            val track = row.toTrack()
                            ui9TrackIdentity(track) == evidence.identity &&
                                UI9CatalogRevision.process.token(track.size, track.contentHash) == evidence.catalogRevision &&
                                ui9SavedIndexRevisionMatches(evidence.indexRevision, track.playbackCatalogRevision)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                android.util.Log.w("MichiPlaybackService", "History write could not be completed")
            }
        }
    }
}
