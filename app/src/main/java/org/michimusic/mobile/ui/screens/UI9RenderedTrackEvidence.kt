package org.michimusic.mobile.ui.screens

import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.UI9ActionIdentity
import org.michimusic.mobile.playback.ui9ActionIdentity

internal data class UI9RenderedTrackEvidence(val identity: UI9ActionIdentity, val size: Long, val digest: String,
                                             val indexRevision: Long? = null)
internal fun ui9RenderedTrackEvidence(track: Track) = UI9RenderedTrackEvidence(
    ui9ActionIdentity(track), track.size, track.contentHash, track.playbackCatalogRevision,
)
