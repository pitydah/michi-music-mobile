package org.michimusic.mobile.ui.screens

import org.michimusic.core.models.Track

/** The row position is an occurrence in this snapshot, not a persistent playlist entry ID. */
internal fun playlistPlaybackIndex(tracks: List<Track>, rowIndex: Int, selected: Track): Int? {
    val actual = tracks.getOrNull(rowIndex) ?: return null
    return rowIndex.takeIf { sameSearchTrackIdentity(actual, selected) }
}
