package org.michimusic.core.models
// Host-only shape; production uses the real core model.
data class PcmFormat(val sampleRate: Int, val channels: Int, val bitDepth: Int, val codec: String)
