package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.playback.UI9TransportTarget

/** Same ID in another queue occurrence, endpoint or file is a different menu. */
internal data class UI9NowPlayingMenuIdentity(val transport: UI9TransportTarget, val evidence: UI9RenderedTrackEvidence)
