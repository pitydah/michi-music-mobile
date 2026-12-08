package org.michimusic.mobile.ui.screens

import org.michimusic.core.models.Track
import org.michimusic.data.repository.UI9PlaylistTrackEvidence

/** The album's playable vector at opening, not a live filtered list. */
internal class UI9AlbumAppendRequest(val albumKey: String, tracks: List<Track>, val scopeGeneration: Long = 0L) {
    val tracks = tracks.toList()
    private val evidence = this.tracks.map(UI9PlaylistTrackEvidence.Companion::capture)
    val valid = albumKey.isNotBlank() && evidence.isNotEmpty() && evidence.all { it.valid() } &&
        evidence.map { it.id }.distinct().size == evidence.size
    fun matches(albumKey: String, current: List<Track>): Boolean = valid && this.albumKey == albumKey &&
        current.size == evidence.size && current.map(UI9PlaylistTrackEvidence.Companion::capture) == evidence
}
