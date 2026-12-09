package org.michimusic.mobile.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.R
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.aeroResolveMaterial
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian

/** Distinct interaction hierarchy instead of indistinguishable Material buttons. */
enum class AeroActionKind { Primary, Secondary, Quiet }

/** Pure policy: can be unit tested without an Android renderer. */
fun aeroActionMinimumHeightDp(fontScale: Float): Int = when {
    fontScale >= 1.7f -> 64
    fontScale >= 1.25f -> 56
    else -> 52
}

@Composable
fun AeroActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    kind: AeroActionKind = AeroActionKind.Secondary,
    enabled: Boolean = true,
    testTag: String? = null,
    accessibilityLabel: String? = null,
    gestureIdentity: Any? = null,
    /** Modal actions already own a lease; do not require a second pointer admission. */
    directAction: Boolean = false,
) {
    val visual = LocalVisualPreferences.current
    val contrast = visual.highContrast
    val identity = gestureIdentity ?: listOf(label, accessibilityLabel, testTag, icon, kind)
    val actionEnabled = enabled && LocalUI9DeckAdmission.current?.invoke() != false
    val guard = rememberUI9RowGuard(identity, actionEnabled)
    val source = remember(identity) { MutableInteractionSource() }
    val phase = rememberUI9PressPhase(source, actionEnabled)
    val isPressed = phase.pressed
    val scale by animateFloatAsState(
        targetValue = org.michimusic.mobile.ui.motion.aeroPressScale(
            enabled = enabled,
            pressed = isPressed,
            reducedMotion = visual.reducedMotion,
        ),
        animationSpec = if (visual.reducedMotion || phase.immediate) snap() else tween(org.michimusic.mobile.ui.theme.MichiMotion.feedbackDurationMs),
        label = "aero_button_pressed_scale",
    )
    val shape = RoundedCornerShape(16.dp)
    val base = when {
        !enabled -> listOf(Color(0xFF353941), Color(0xFF292D34))
        contrast && kind == AeroActionKind.Primary -> listOf(Color(0xFFFFB1BC), Color(0xFFFF8EA0))
        contrast -> listOf(Color(0xFF303640), Color(0xFF20252D))
        kind == AeroActionKind.Primary -> listOf(Color(0xFFFF788B), PrimaryPinkContainer)
        kind == AeroActionKind.Secondary -> listOf(Color(0xFF343D48), Color(0xFF242B35))
        else -> listOf(Color(0xFF292F38), Color(0xFF1B222B))
    }
    val line = when {
        !enabled -> Color.White.copy(alpha = 0.09f)
        contrast -> Color.White.copy(alpha = 0.72f)
        kind == AeroActionKind.Primary -> Color(0xFFFFB2BD).copy(alpha = 0.58f)
        kind == AeroActionKind.Quiet -> Color.White.copy(alpha = 0.13f)
        else -> Color.White.copy(alpha = 0.19f)
    }
    val ink = if (enabled && kind == AeroActionKind.Primary) SurfaceObsidian else
        if (enabled) PureWhite else Color(0xFFACB2BD)
    // Same renderer and lighting recipe as AeroSurface, never an independent skin.
    val finish = if (!enabled || contrast) AeroFinish.Plain else when (kind) {
        AeroActionKind.Primary -> AeroFinish.Satin
        AeroActionKind.Secondary -> AeroFinish.Anodized
        AeroActionKind.Quiet -> AeroFinish.Satin
    }
    // Saturated coral is painted, not a metallic grain. The neutral finishes
    // receive the fixed monochrome tile; no pixel work is done on press frames.
    val material = aeroResolveMaterial(
        role = AeroSurfaceRole.Raised,
        requestedFinish = finish,
        profile = visual.appearanceProfile,
        highContrast = contrast,
        microtexturesEnabled = visual.microtexturesEnabled,
        interactionActive = enabled && isPressed,
    )
    val resolvedFinish = material.finish
    val finishSpec = material.spec.let {
        if (kind == AeroActionKind.Primary) it.copy(grainAlpha = 0f) else it
    }
    val grain = if (finishSpec.grainAlpha > 0f) ImageBitmap.imageResource(R.drawable.aero_graphite_grain) else null
    Box(
        modifier = modifier
            .heightIn(min = aeroActionMinimumHeightDp(androidx.compose.ui.platform.LocalConfiguration.current.fontScale).dp)
            .widthIn(min = 48.dp)
            .ui9PressDrawing { scale }
            .then(if (!contrast && kind == AeroActionKind.Primary && enabled)
                Modifier.shadow(7.dp, shape, ambientColor = PrimaryPinkContainer.copy(alpha = 0.13f))
                else Modifier)
            .clip(shape)
            .background(Brush.verticalGradient(base))
            .aeroFinishDrawing(resolvedFinish, finishSpec, grain, shape)
            .border(if (contrast) 1.3.dp else 0.8.dp, line, shape)
            .then(if (directAction) Modifier else guard.modifier)
            .clickable(
                enabled = if (directAction) enabled && LocalUI9DeckAdmission.current?.invoke() != false else guard.enabled,
                interactionSource = source,
                indication = ripple(color = if (kind == AeroActionKind.Primary) SurfaceObsidian else PureWhite),
                role = Role.Button,
                onClick = { if (directAction) onClick() else guard.dispatch(onClick) },
            )
            .semantics { contentDescription = accessibilityLabel ?: label }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            // 10dp, not 14dp: in a three-action row every dp of inner padding
            // competed with the longest label and forced it to ellipsize.
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(19.dp))
                Spacer(Modifier.size(5.dp))
            }
            // An action label is one text unit. With maxLines = 2 a single word
            // ("Mezclar") broke mid-word into "Mezcl"/"ar" as soon as the row
            // squeezed it. Auto-size keeps the whole word by shrinking at most
            // 2.sp instead of splitting it or ellipsizing it away.
            BasicText(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 12.sp,
                    maxFontSize = 14.sp,
                    stepSize = 0.5.sp,
                ),
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 18.sp,
                ),
            )
        }
    }
}
