package org.michimusic.core.models
// Host-only model containing exactly the source fields consumed by ReplayGain.
data class Track(val replayGainTrack: Float = Float.NaN, val replayGainAlbum: Float = Float.NaN)
