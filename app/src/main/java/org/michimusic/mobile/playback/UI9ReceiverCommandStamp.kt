package org.michimusic.mobile.playback

/** Immutable authority for one receiver command; never use the client's fallback token. */
internal data class UI9ReceiverCommandStamp(val epoch: Long, val endpointId: String, val token: String?) {
    fun matches(current: UI9ReceiverCommandStamp, remoteActive: Boolean): Boolean =
        remoteActive && !token.isNullOrBlank() && this == current
}
