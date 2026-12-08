package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal fun UI9ScopedAlertDialog(onDismissRequest: () -> Unit,
    title: @Composable () -> Unit, text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit,
    containerColor: Color, titleContentColor: Color, textContentColor: Color) {
    val scope = rememberUI9WindowScope()
    CompositionLocalProvider(LocalUI9TouchScope provides scope) {
        AlertDialog(onDismissRequest = { if (scope.canDismiss) onDismissRequest() },
            title = title, text = text,
            confirmButton = {
                UI9NativeWindowBoundary(scope)
                Box(Modifier.ui9ObserveTouch(scope)) { confirmButton() }
            },
            dismissButton = { Box(Modifier.ui9ObserveTouch(scope)) { dismissButton() } },
            containerColor = containerColor, titleContentColor = titleContentColor,
            textContentColor = textContentColor)
    }
}
