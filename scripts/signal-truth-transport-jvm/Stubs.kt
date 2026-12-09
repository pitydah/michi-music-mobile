package org.michimusic.link.dto
/** Offline constructor shape for the transport sender only, NOT real Android. */
data class ReceiverSessionEffectiveDto(
    val transport: String = "rtp_udp", val codec: String = "pcm_s16le",
    val sampleRate: Int = 48000, val bitDepth: Int = 16,
    val channels: Int = 2, val packetMs: Int = 10, val bufferMs: Int = 120,
    val payloadType: Int = 97, val ssrc: Long = 1001L,
    val streamPort: Int = 5004, val volume: Int = 70,
)
