package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary

/** Native click/focus nodes for keyboard and Switch Access, outside the swiping surface. */
@Composable
internal fun UI9DeckNavigationControls(
    identity: Any, position: Int, count: Int, label: String, previousLabel: String,
    nextLabel: String, enabled: Boolean, tag: String, onPrevious: () -> Unit, onNext: () -> Unit,
    previousEnabled: Boolean = enabled, nextEnabled: Boolean = enabled,
) {
    BoxWithConstraints(Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag(tag)) {
        val geometry = ui9DeckNavigationGeometry(maxWidth.value)
        val counter: @Composable (Modifier) -> Unit = { modifier ->
            Text("$position / $count", style = MichiTypography.metadata, color = TextSecondary,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = modifier.testTag("${tag}_position").semantics {
                    contentDescription = "$label $position de $count"
                    liveRegion = LiveRegionMode.Polite
                })
        }
        val previous: @Composable () -> Unit = {
            UI9DeckNavigationAction(listOf(identity, -1), previousLabel, "‹", enabled && previousEnabled, "${tag}_previous", onPrevious)
        }
        val next: @Composable () -> Unit = {
            UI9DeckNavigationAction(listOf(identity, 1), nextLabel, "›", enabled && nextEnabled, "${tag}_next", onNext)
        }
        if (geometry.stacked) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                previous(); Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { counter(Modifier) }; next()
            }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                previous(); counter(Modifier.weight(1f)); next()
            }
        }
    }
}

@Composable
private fun UI9DeckNavigationAction(identity: Any, label: String, glyph: String, enabled: Boolean,
                                    tag: String, action: () -> Unit) {
    Box(Modifier.size(48.dp).testTag(tag).ui9RowClickable(identity, enabled, Role.Button, action)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(glyph, fontSize = 26.sp, color = PureWhite.copy(alpha = if (enabled) 1f else .38f),
            modifier = Modifier.clearAndSetSemantics {})
    }
}
