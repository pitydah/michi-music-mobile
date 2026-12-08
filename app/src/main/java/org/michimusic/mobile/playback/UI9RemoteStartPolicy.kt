package org.michimusic.mobile.playback

import org.michimusic.link.dto.UI9QueueRevision

internal enum class UI9RemoteStartPlan { OBSERVED, JUMP, EXPLICIT_TRACK, REJECT }

/** Micro Server queue/jump preserves pause, while play(track_id) starts the
 * first occurrence of that ID. A duplicate cannot be started by this endpoint. */
internal fun ui9RemoteStartPlan(revision: UI9QueueRevision?, index: Int, state: String,
    selectedObserved: Boolean): UI9RemoteStartPlan {
    if (revision?.valid() != true || index !in revision.trackIds.indices) return UI9RemoteStartPlan.REJECT
    return when (state) {
        "playing" -> if (selectedObserved) UI9RemoteStartPlan.OBSERVED else UI9RemoteStartPlan.JUMP
        "paused", "stopped" -> if (selectedObserved && revision.trackIds.count { it == revision.trackIds[index] } == 1)
            UI9RemoteStartPlan.EXPLICIT_TRACK else UI9RemoteStartPlan.REJECT
        else -> UI9RemoteStartPlan.REJECT
    }
}
