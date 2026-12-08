package org.michimusic.mobile.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.player.UI9DiagnosticEvent
import org.michimusic.player.UI9LocalDiagnostics
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class UI9PlaybackDiagnosticsCardTest {
    @get:Rule val compose = createComposeRule()
    @After fun reset() { UI9LocalDiagnostics.setEnabled(false) }
    @Test fun explicitOptInAndDisableClearCapture() {
        UI9LocalDiagnostics.setEnabled(false)
        compose.setContent { AeroTheme { UI9PlaybackDiagnosticsCard() } }
        compose.onNodeWithText("Activar captura local").assertExists()
        compose.onNodeWithTag("ui9_diagnostics_toggle").performClick()
        compose.runOnIdle { UI9LocalDiagnostics.record(UI9DiagnosticEvent.SELECTION_REJECTED) }
        compose.onNodeWithText("1. Selección rechazada").assertExists()
        compose.onNodeWithTag("ui9_diagnostics_clear").performClick()
        compose.onNodeWithText("Sin eventos todavía").assertExists()
        compose.onNodeWithTag("ui9_diagnostics_toggle").performClick()
        compose.runOnIdle { assertTrue(UI9LocalDiagnostics.state.value.entries.isEmpty()) }
        compose.onNodeWithText("Activar captura local").assertExists()
    }
}
