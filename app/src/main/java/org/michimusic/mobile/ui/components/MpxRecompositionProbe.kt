package org.michimusic.mobile.ui.components

import androidx.compose.runtime.staticCompositionLocalOf

/** Inert test seam: production never installs a non-null probe. */
internal val LocalMpxRecompositionProbe = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Inert test seam for observing the exact stable model committed per composition. */
internal val LocalMpxStableModelProbe =
    staticCompositionLocalOf<((MiniPlayerStableModel?, MpxTemporalSample) -> Unit)?> { null }
