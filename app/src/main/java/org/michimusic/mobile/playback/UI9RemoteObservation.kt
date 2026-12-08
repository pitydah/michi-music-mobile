package org.michimusic.mobile.playback

import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.dto.QueueTrackDto

internal data class UI9RemoteTrackObservation(
    val id: String, val title: String, val artist: String, val album: String,
    val coverId: String, val duration: Long,
)

internal data class UI9RemoteObservation(
    val active: UI9RemoteTrackObservation?, val queue: List<QueueTrackDto>, val index: Int,
    val playing: Boolean, val position: Long, val duration: Long,
)

/** A title is presentation, not an identifier. Contradictory aliases are not evidence. */
internal fun ui9RemoteStateId(state: PlaybackStateDto): String? {
    val ids = listOf(state.trackId.orEmpty(), state.currentTrack?.trackId.orEmpty(),
        state.currentTrack?.id.orEmpty()).filter { it.isNotBlank() }.distinct()
    return ids.singleOrNull()
}

/** Canonical R1.5 index may be supplied instead of the legacy alias. A conflict
 * is not a valid index (including a contradictory non-negative legacy alias). */
internal fun ui9StateQueueIndex(state: PlaybackStateDto): Int? {
    val canonical = state.ui9CurrentIndex
    val legacy = state.queueIndex
    if (canonical != null && legacy != -1 && canonical != legacy) return null
    return (canonical ?: legacy).takeIf { it >= -1 }
}

internal fun ui9RemoteQueueCompatible(state: PlaybackStateDto, queue: QueueDto): Boolean {
    if (queue.tracks.any { it.trackId.isBlank() } ||
        (state.queueSize > 0 && state.queueSize != queue.tracks.size)) return false
    val revision = queue.ui9Revision
    if (revision == null) {
        // A state that advertises versioned evidence cannot borrow a legacy vector.
        if (state.ui9QueueVersion != null || state.ui9ServerBootId != null || state.ui9CurrentItemId != null) return false
        return state.queueId.isBlank() || queue.queueId.isBlank() || state.queueId == queue.queueId
    }
    val index = ui9StateQueueIndex(state) ?: return false
    if (!revision.valid() || revision.trackIds != queue.tracks.map { it.trackId } ||
        revision.queueId != queue.queueId || state.queueId != revision.queueId ||
        state.ui9QueueVersion != revision.version || state.ui9ServerBootId != revision.bootId ||
        index != queue.currentIndex) return false
    if (index == -1) return state.ui9CurrentItemId == null && queue.ui9CurrentItemId == null && ui9RemoteStateId(state) == null
    return index in revision.itemIds.indices && state.ui9CurrentItemId == revision.itemIds[index] &&
        queue.ui9CurrentItemId == revision.itemIds[index] && ui9RemoteStateId(state) == revision.trackIds[index]
}

/** An index alone cannot link playback telemetry with a separately fetched queue. */
internal fun ui9RemoteObservedIndex(state: PlaybackStateDto, queue: QueueDto?): Int {
    if (queue == null || !ui9RemoteQueueCompatible(state, queue)) return -1
    val id = ui9RemoteStateId(state) ?: return -1
    val index = ui9StateQueueIndex(state) ?: return -1
    if (index !in queue.tracks.indices || queue.tracks[index].trackId != id) return -1
    if (queue.currentIndex >= 0 && queue.currentIndex != index) return -1
    // Legacy hosts without a queue index cannot distinguish repeated occurrences.
    if (queue.currentIndex < 0 && queue.tracks.count { it.trackId == id } != 1) return -1
    return index
}

/** Status and queue are independent reads, not an atomic server transaction.
 * Present status identity independently; enrich from the queue only on agreement.
 * Never carry a previous title, cover, position, or queue into an incomplete read.
 */
internal fun ui9RemoteObservation(state: PlaybackStateDto, queue: QueueDto?): UI9RemoteObservation {
    val compatible = queue?.takeIf { ui9RemoteQueueCompatible(state, it) }
    val index = ui9RemoteObservedIndex(state, compatible)
    val row = compatible?.tracks?.getOrNull(index)
    val id = ui9RemoteStateId(state)
    val nested = state.currentTrack?.takeIf { it.effectiveId == id && id != null }
    val flat = id != null && state.trackId == id
    fun field(top: String, inner: String?, fallback: String?): String =
        (if (flat) top.takeIf { it.isNotBlank() } else null)
            ?: inner?.takeIf { it.isNotBlank() } ?: fallback.orEmpty()
    val duration = if (id == null) 0L else state.effectiveDuration.takeIf { it > 0L }
        ?: nested?.duration?.takeIf { it > 0L } ?: row?.duration?.coerceAtLeast(0L) ?: 0L
    val active = id?.let {
        UI9RemoteTrackObservation(it, field(state.title, nested?.title, row?.title),
            field(state.artist, nested?.artist, row?.artist), field(state.album, nested?.album, row?.album),
            field(state.coverId, nested?.coverId, row?.coverId), duration)
    }
    val position = if (active == null) 0L else state.effectivePosition.coerceAtLeast(0L)
        .let { if (duration > 0L) it.coerceAtMost(duration) else it }
    return UI9RemoteObservation(active, compatible?.tracks?.toList().orEmpty(), index,
        active != null && state.effectiveState == "playing", position, duration)
}
