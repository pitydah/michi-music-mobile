package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Keep music utilities within the same reach band as the transport. Each native
 * 48dp target remains independent. FlowRow wraps on constrained windows rather
 * than compressing or overlaying sibling hitboxes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UI9ReachActions(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("ui9_reach_actions"),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}
