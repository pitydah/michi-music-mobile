package org.michimusic.mobile.ui.components.premium

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.michimusic.mobile.ui.motion.AeroAnimatedGlyph
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite

/**
 * MichiIconAction provides an accessible, standardized Apple Music icon-only action target.
 *
 * Guarantees:
 * - Pure icon-only rendering: NO circular backgrounds, disks, rings, bubbles or outer borders.
 * - Minimum touch target >= 48dp (WCAG 2.5.5 / Android Accessibility).
 * - Discrete scale and opacity feedback instead of noisy circular ripple discs (K46D-13).
 * - Full support for enabled, disabled, loading, selected, and pressed states.
 * - Respects TalkBack semantics, high-contrast, and reduced-motion preferences.
 */
fun validateIconActionDescription(contentDescription: String) {
    require(contentDescription.isNotBlank()) {
        "MichiIconAction requires an explicit, meaningful contentDescription for TalkBack accessibility (K46D-15)."
    }
}

@Composable
fun MichiIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    isLoading: Boolean = false,
    tint: Color = PureWhite,
    selectedTint: Color = PrimaryPinkContainer,
    iconSize: Dp = 24.dp,
    minTargetSize: Dp = MichiSpacing.minTouchTarget,
    testTag: String? = null,
    enableHaptic: Boolean = false,
    gestureIdentity: Any? = null,
    metadataFocusKey: org.michimusic.mobile.navigation.UI9MetadataFocusKey? = null,
    /** MPX-01 opt-in: swap Play/Pause immediately without outgoing Crossfade layer. */
    directGlyph: Boolean = false,
) {
    validateIconActionDescription(contentDescription)

    val pressIdentity = listOf(icon, contentDescription, testTag, selected, gestureIdentity)
    val interactionSource = remember(pressIdentity) { MutableInteractionSource() }
    val visualPrefs = LocalVisualPreferences.current
    val haptic = LocalHapticFeedback.current
    val actionEnabled = enabled && org.michimusic.mobile.ui.components.LocalUI9DeckAdmission.current?.invoke() != false
    val guard = org.michimusic.mobile.ui.components.rememberUI9RowGuard(
        pressIdentity, actionEnabled && !isLoading,
    )
    val focusAnchor = org.michimusic.mobile.navigation.rememberUI9MetadataFocusAnchor(metadataFocusKey, guard.enabled)
    val phase = org.michimusic.mobile.ui.components.rememberUI9PressPhase(interactionSource, actionEnabled && !isLoading)
    val press = org.michimusic.mobile.ui.components.ui9IconPressVisual(
        phase.pressed, actionEnabled, isLoading, phase.immediate && !phase.pressed,
        visualPrefs.reducedMotion, visualPrefs.highContrast,
    )

    val effectiveTint = when {
        !enabled -> tint.copy(alpha = 0.38f)
        selected -> selectedTint
        visualPrefs.highContrast -> PureWhite
        else -> tint
    }

    // Discrete tactile response without disruptive circular disc ripples (Apple Music style)
    val animatedScale by animateFloatAsState(
        targetValue = press.scale,
        animationSpec = if (press.immediate) snap() else tween(durationMillis = 120),
        label = "michi_icon_scale",
    )
    val animatedAlpha by animateFloatAsState(
        targetValue = press.alpha,
        animationSpec = if (press.immediate) snap() else tween(durationMillis = 120),
        label = "michi_icon_alpha",
    )

    Box(
        modifier = modifier
            .size(minTargetSize.coerceAtLeast(MichiSpacing.minTouchTarget))
            .then(guard.modifier)
            .then(focusAnchor.modifier)
            .clickable(
                enabled = guard.enabled,
                onClick = { guard.dispatch {
                    // Gesture admission only; this is not confirmation of remote/audio execution.
                    if (enableHaptic && visualPrefs.hapticsEnabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    focusAnchor.capture()
                    onClick()
                } },
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null, // Discrete tactile opacity/scale replaces intrusive circular discs
            )
            .semantics {
                this.contentDescription = if (isLoading) "$contentDescription, cargando" else contentDescription
                if (selected) {
                    this.selected = true
                }
            }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = animatedScale
                    scaleY = animatedScale
                    alpha = animatedAlpha
                },
            contentAlignment = Alignment.Center,
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(iconSize),
                    color = effectiveTint,
                    strokeWidth = 2.dp,
                )
            } else if (directGlyph) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = effectiveTint,
                    modifier = Modifier.size(iconSize),
                )
            } else {
                AeroAnimatedGlyph(
                    icon = icon,
                    tint = effectiveTint,
                    size = iconSize,
                    reducedMotion = visualPrefs.reducedMotion,
                    label = "michi_icon_glyph",
                )
            }
        }
    }
}
