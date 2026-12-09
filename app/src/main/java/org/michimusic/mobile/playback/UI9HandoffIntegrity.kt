package org.michimusic.mobile.playback

import org.michimusic.core.models.Track
import org.michimusic.link.dto.TrackResponseDto
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueDto

/** Evidence only; no file scan, metadata heuristic, or persistent state. */
internal fun ui9HasHandoffDigest(hash: String): Boolean = hash.length == 64 &&
    hash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

internal fun ui9WireTrackId(id: String): Boolean = id.isNotBlank() && id == id.trim() &&
    !id.startsWith('/') && "://" !in id && !id.startsWith("content:", true) &&
    !id.startsWith("file:", true) && id.none { it.isISOControl() }

internal fun ui9HandoffCatalogId(track: Track, target: String, hostUri: String,
                                  candidates: List<TrackResponseDto>): String? {
    if (ui9HostOwnsTrack(ui9ActionIdentity(track), target, hostUri)) return track.id
    if (!ui9HasHandoffDigest(track.contentHash)) return null
    val match = candidates.singleOrNull { candidate ->
        ui9HasHandoffDigest(candidate.contentHash) && candidate.contentHash.equals(track.contentHash, true)
    } ?: return null
    val ids = listOf(match.id, match.trackId).filter { it.isNotBlank() }.distinct()
    val id = ids.singleOrNull()?.takeIf(::ui9WireTrackId) ?: return null
    if (track.size > 0L && match.size > 0L && track.size != match.size) return null
    // Conflicting duplicate IDs must not be hidden by choosing only the matching hash row.
    if (candidates.count { it.id == id || it.trackId == id } != 1) return null
    return id
}

private data class UI9HandoffFile(val identity: UI9ActionIdentity, val size: Long, val hash: String)
private fun Track.handoffFile() = UI9HandoffFile(ui9ActionIdentity(this), size, contentHash)

/** Snapshot from the canonical presentation, not an asynchronous session mirror.
 * Position is intentionally not pinned: the normal playback clock may advance. */
internal class UI9HandoffSource private constructor(
    private val endpoint: String, private val remote: Boolean, private val files: List<UI9HandoffFile>,
    val index: Int, private val occurrence: String?, private val playing: Boolean,
) {
    fun matches(live: ActivePlaybackPresentation): Boolean {
        val selected = live.currentTrack ?: live.queue.getOrNull(live.queueIndex)
        return live.transportAuthorityReady && !live.transportLoading &&
            live.endpoint.id == endpoint && live.isRemoteActive == remote && live.isPlaying == playing &&
            live.queueIndex == index && live.occurrenceId == occurrence && live.position >= 0L &&
            selected?.handoffFile() == files[index] && live.queue.map { it.handoffFile() } == files
    }

    companion object {
        fun capture(presentation: ActivePlaybackPresentation): UI9HandoffSource? {
            val index = presentation.queueIndex
            val files = presentation.queue.map { it.handoffFile() }
            val selected = presentation.currentTrack ?: presentation.queue.getOrNull(index)
            if (!presentation.transportAuthorityReady || presentation.transportLoading || index !in files.indices || presentation.position < 0L ||
                files.any { it.identity.id.isBlank() } || selected?.handoffFile() != files[index]) return null
            // Repeated entries need an actual occurrence token, not just an index.
            if (files.count { it == files[index] } > 1 &&
                presentation.occurrenceId.isNullOrBlank()) return null
            return UI9HandoffSource(presentation.endpoint.id, presentation.isRemoteActive, files,
                index, presentation.occurrenceId, presentation.isPlaying)
        }
    }
}

/** Unknown or contradictory status must not authorize replacing an empty-looking host. */
internal fun ui9HandoffTargetIdle(state: PlaybackStateDto, queue: QueueDto): Boolean =
    ui9RemoteQueueCompatible(state, queue) && queue.tracks.isEmpty() && !state.playing &&
        state.effectiveState in setOf("paused", "stopped") && state.queueSize == 0 &&
        state.trackId.orEmpty().isBlank() && state.currentTrack == null

/** Separate queue/state observations establish a matching vector and index, not atomic CAS. */
internal fun ui9HandoffReadbackMatches(ids: List<String>, index: Int,
                                        state: PlaybackStateDto, queue: QueueDto): Boolean =
    index in ids.indices && ids.all(::ui9WireTrackId) && queue.tracks.map { it.trackId } == ids &&
        ui9RemoteObservedIndex(state, queue) == index

internal fun ui9TransferAccepted(response: org.michimusic.link.dto.QueueTransferResponse?): Boolean =
    response?.let { it.accepted ?: it.success } == true
