package org.michimusic.mobile.playback

/** Same endpoint/client can have several successive SSE subscriptions. */
internal class UI9RemoteSyncBinding {
    private var owner: Any? = null
    @Synchronized fun begin(): Any = Any().also { owner = it }
    @Synchronized fun retire() { owner = null }
    @Synchronized fun current(candidate: Any): Boolean = owner === candidate
}
