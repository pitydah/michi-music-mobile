package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Same native transport actions and gesture identities, just measured slots. */
@Composable
internal fun UI9RemoteTransportSlots(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val layout = ui9RemoteTransportLayout(maxWidth.value)
        val inner = Modifier.widthIn(max = layout.widthDp.dp).fillMaxWidth()
            .padding(horizontal = layout.paddingDp.dp).testTag("ui9_remote_transport_slots")
        if (layout.stacked) {
            Column(inner, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
        } else {
            Row(inner, horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) { content() }
        }
    }
}
