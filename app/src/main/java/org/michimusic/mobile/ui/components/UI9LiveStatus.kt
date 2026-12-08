package org.michimusic.mobile.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

internal fun ui9LiveStatusModifier(): Modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
