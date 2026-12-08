package org.michimusic.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun UI9PageNavigationButton(label: String, glyph: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).testTag(tag).ui9RowClickable(listOf(tag, label), enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(glyph, fontSize = 26.sp, color = org.michimusic.mobile.ui.theme.PureWhite.copy(alpha = if (enabled) 1f else 0.32f),
            modifier = Modifier.clearAndSetSemantics {})
    }
}
