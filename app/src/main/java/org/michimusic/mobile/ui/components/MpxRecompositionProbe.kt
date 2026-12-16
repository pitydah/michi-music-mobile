package org.michimusic.mobile.ui.components

import androidx.compose.runtime.staticCompositionLocalOf

/** Inert test seam: production never installs a non-null probe. */
internal val LocalMpxRecompositionProbe = staticCompositionLocalOf<((String) -> Unit)?> { null }
