package org.michimusic.core.models
class Track(val id: String, val title: String, val format: String = "audio/flac",
    val sourceId: String = "saf-a", val sampleRate: Int = 48000, val bitrate: Int = 128000,
    val channels: Int = 2)
class PcmFormat(val sampleRate: Int, val channels: Int, val bitDepth: Int, val codec: String)
