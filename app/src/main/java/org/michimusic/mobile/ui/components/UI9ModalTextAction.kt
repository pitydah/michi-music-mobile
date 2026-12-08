package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun UI9ModalTextAction(identity: Any, onClick: () -> Unit,
                                modifier: Modifier = Modifier, enabled: Boolean = true,
                                content: @Composable RowScope.() -> Unit) {
    val guard = rememberUI9RowGuard(identity, enabled)
    TextButton(onClick = { guard.dispatch(onClick) }, enabled = guard.enabled,
        modifier = modifier.heightIn(min = 48.dp).then(guard.modifier), content = content)
}
