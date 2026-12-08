package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Same independent native actions in both layouts. The opening slot is never
 * squeezed by transport siblings when there is insufficient measured width. */
@Composable
internal fun UI9MiniPlayerSlots(
    layout: UI9MiniPlayerLayout,
    opening: @Composable (Modifier) -> Unit,
    transport: @Composable () -> Unit,
) {
    val padded = Modifier.fillMaxWidth().padding(horizontal = layout.rowPaddingDp.dp, vertical = 8.dp)
    if (layout.stackedTransport) {
        Column(padded, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            opening(Modifier.fillMaxWidth())
            if (layout.verticalTransport) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { transport() }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) { transport() }
            }
        }
    } else {
        Row(padded, verticalAlignment = Alignment.CenterVertically) {
            opening(Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            transport()
        }
    }
}
