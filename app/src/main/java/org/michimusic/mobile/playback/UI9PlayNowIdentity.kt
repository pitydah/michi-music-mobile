package org.michimusic.mobile.playback

import org.michimusic.core.models.Track

internal sealed interface UI9PlayNowDecision {
    data class Existing(val index: Int) : UI9PlayNowDecision
    data object NewQueue : UI9PlayNowDecision
    data object Rejected : UI9PlayNowDecision
}

/** Preserve the queue on ambiguity. A missing exact file uses the existing single-track path. */
internal fun ui9PlayNowDecision(queue: List<Track>, selected: Track): UI9PlayNowDecision {
    if (selected.id.isBlank() || selected.filepath.isBlank()) return UI9PlayNowDecision.Rejected
    var match: Int? = null
    queue.forEachIndexed { index, track ->
        if (track.id == selected.id && track.source == selected.source &&
            track.sourceId == selected.sourceId && track.filepath == selected.filepath) {
            if (match != null || ui9ActionFileEvidence(track) != ui9ActionFileEvidence(selected))
                return UI9PlayNowDecision.Rejected
            match = index
        }
    }
    return match?.let { UI9PlayNowDecision.Existing(it) } ?: UI9PlayNowDecision.NewQueue
}

/** The producer owns its catalog. Queue rows may omit size/hash; the revision
 * binds track ID to occurrence. A blank URI in a server row is not a new local file. */
internal fun ui9RemotePlayNowDecision(queue: List<Track>, selected: Track,
    revision: org.michimusic.link.dto.UI9QueueRevision?, endpoint: String, hostUri: String): UI9PlayNowDecision {
    if (revision?.valid() != true || revision.trackIds != queue.map { it.id } ||
        !ui9HostOwnsTrack(ui9ActionIdentity(selected), endpoint, hostUri)) return UI9PlayNowDecision.Rejected
    val matching = queue.indices.filter { queue[it].id == selected.id }
    if (matching.isEmpty()) return UI9PlayNowDecision.NewQueue
    val index = matching.singleOrNull() ?: return UI9PlayNowDecision.Rejected
    val row = queue[index]
    if (!ui9HostOwnsTrack(ui9ActionIdentity(row), endpoint, hostUri)) return UI9PlayNowDecision.Rejected
    return UI9PlayNowDecision.Existing(index)
}
