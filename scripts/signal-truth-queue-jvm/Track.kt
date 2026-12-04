package org.michimusic.core.models
enum class TrackSource { LOCAL, SAF, STREAMING }
data class Track(
    val id: String, val title: String, val artist: String = "", val album: String = "",
    val albumArtist: String = "", val trackNumber: Int = 0, val year: Int = 0,
    val duration: Long = 0L, val coverId: String = "", val source: TrackSource = TrackSource.LOCAL,
    val sourceId: String = "", val filepath: String = "",
)
