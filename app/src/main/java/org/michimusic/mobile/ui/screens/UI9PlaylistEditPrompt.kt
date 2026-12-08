package org.michimusic.mobile.ui.screens

import org.michimusic.core.models.Track
import org.michimusic.data.repository.UI9PlaylistEditSnapshot
import org.michimusic.mobile.screens.PlaylistItem

internal enum class UI9PlaylistEditKind { RENAME, DELETE, REMOVE }

internal class UI9PlaylistEditPrompt(item: PlaylistItem, val kind: UI9PlaylistEditKind, track: Track? = null) {
    val expected = UI9PlaylistEditSnapshot(item.id, item.name, item.trackCount, item.trackIds)
    private val evidence = track?.let(::ui9RenderedTrackEvidence)
    val trackId = track?.id
    val trackEvidence = track?.let(org.michimusic.data.repository.UI9PlaylistTrackEvidence.Companion::capture)
    val trackTitle = track?.title.orEmpty()
    fun matches(item: PlaylistItem?): Boolean = item != null &&
        expected.matches(item.id, item.name, item.trackCount, item.trackIds) &&
        (kind != UI9PlaylistEditKind.REMOVE || (evidence != null && trackEvidence?.valid() == true &&
            item.tracks.count { it.id == trackId } == 1 &&
            item.tracks.count { ui9RenderedTrackEvidence(it) == evidence } == 1 &&
            item.trackIds.count { it == trackId } == 1))
}
