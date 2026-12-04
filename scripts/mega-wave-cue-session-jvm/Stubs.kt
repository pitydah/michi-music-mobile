package org.michimusic.core.models

enum class TrackSource { LOCAL, SYNCED, STREAMING }

data class Track(
    val id: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val duration: Long = 0L,
    val trackNumber: Int = 0,
    val contentHash: String = "content-hash",
    val replayGainTrack: Float = -5f,
    val replayGainAlbum: Float = -3f,
    val observedArtistMbids: List<String> = emptyList(),
    val observedAlbumArtistMbids: List<String> = emptyList(),
    val observedRecordingMbids: List<String> = emptyList(),
    val observedReleaseMbids: List<String> = emptyList(),
    val observedTagsParsed: Boolean = true,
    val filepath: String = "",
    val source: TrackSource = TrackSource.LOCAL,
    val sourceId: String = "",
)

data class QueueEntry(val entryId: String, val canonicalTrackId: String, val track: Track, val position: Int)
