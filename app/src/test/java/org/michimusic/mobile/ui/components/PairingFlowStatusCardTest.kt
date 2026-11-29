package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.sync.PairingFlowPhase
import org.michimusic.mobile.sync.PairingFlowState
import org.michimusic.mobile.sync.PairingNextAction
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MIM07/M5: the pairing surface must name the next action, not imply a PIN. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class PairingFlowStatusCardTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aLegacyQrWaitShowsAnActionableMessageAndCancellation() {
        var cancelled = 0
        compose.setContent {
            MichiTheme {
                PairingFlowStatusCard(
                    flow = PairingFlowState(
                        phase = PairingFlowPhase.WAITING_FOR_LEGACY_QR,
                        serverName = "ZimaOS Micro",
                        action = PairingNextAction.LEGACY_ADMIN_QR,
                        message = "Escaneá el QR legacy generado por el administrador.",
                    ),
                    onCancel = { cancelled++ },
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithTag("pairing_flow_status").assertIsDisplayed()
        compose.onNodeWithText(
            "ZimaOS Micro · QR legacy requerido",
            substring = true,
        ).assertIsDisplayed()
        compose.onNodeWithText(
            "Escaneá el QR legacy generado por el administrador.",
            substring = true,
        ).assertIsDisplayed()
        compose.onNodeWithTag("pairing_flow_cancel").performClick()
        assertEquals(1, cancelled)
    }

    @Test
    fun aRejectedPairingIsDismissedWithoutTouchingTheSession() {
        var dismissed = 0
        compose.setContent {
            MichiTheme {
                PairingFlowStatusCard(
                    flow = PairingFlowState(
                        phase = PairingFlowPhase.REJECTED,
                        serverName = "ZimaOS Micro",
                        message = "El código fue rechazado por el servidor.",
                    ),
                    onCancel = {},
                    onDismiss = { dismissed++ },
                )
            }
        }

        compose.onNodeWithText("Vinculación rechazada", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("pairing_flow_dismiss").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun anIdleFlowRendersNothing() {
        compose.setContent {
            MichiTheme {
                PairingFlowStatusCard(
                    flow = PairingFlowState(),
                    onCancel = {},
                    onDismiss = {},
                )
            }
        }

        compose.onAllNodesWithTag("pairing_flow_status").assertCountEquals(0)
    }
}
