package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

/** The stopped target must be an app-owned local URI. Reuses the same
 * bounded open/close and cancellation contract as ALAC preflight. */
@OptIn(UnstableApi::class)
internal object Wave2RawLocalInspection {
    suspend fun inspect(context: android.content.Context, uri: android.net.Uri,
        kind: String, window: Wave2CueExactPcmWindow): Wave2RawCueGeometry? =
        Wave2AlacLocalInspection.inspectLocal(context,uri) { open, checkpoint ->
            Wave2RawCuePreflight.inspect(kind,window,open,checkpoint)
        }
}
