package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Same independent native actions in every adaptive profile. The opening target
 * is never squeezed by transport siblings; Play/Pause and Next stay contiguous
 * 48 dp slots, centered vertically in the main row for horizontal profiles.
 */
@Composable
internal fun UI9MiniPlayerSlots(
    layout: UI9MiniPlayerLayout,
    opening: @Composable (Modifier) -> Unit,
    transport: @Composable () -> Unit,
) {
    if (layout.horizontalTransport) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = layout.rowPaddingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            opening(Modifier.weight(1f).heightIn(min = 48.dp))
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { transport() }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = layout.rowPaddingDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            opening(Modifier.fillMaxWidth().heightIn(min = 48.dp))
            Spacer(Modifier.height(4.dp))
            if (layout.verticalTransport) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { transport() }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { transport() }
            }
        }
    }
}
