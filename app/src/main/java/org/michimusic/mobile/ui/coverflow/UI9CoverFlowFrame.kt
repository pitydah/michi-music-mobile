package org.michimusic.mobile.ui.coverflow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import org.michimusic.mobile.ui.theme.AeroCoverFlowFrameSpec
import org.michimusic.mobile.ui.theme.AeroCoverFlowReflection
import org.michimusic.mobile.ui.theme.aeroCoverFlowFrame

/** Stable frame tier, not the per-pixel transform, is the only composition dependency. */
@Composable
internal fun rememberUI9CoverFlowFrame(offset: () -> Float, mode: AeroCoverFlowReflection,
                                      reducedMotion: Boolean, highContrast: Boolean): State<AeroCoverFlowFrameSpec> =
    remember(offset, mode, reducedMotion, highContrast) {
        derivedStateOf(structuralEqualityPolicy()) {
            aeroCoverFlowFrame(mode, coverFlowGeometry(offset(), reducedMotion).raised,
                reducedMotion, highContrast)
        }
    }
