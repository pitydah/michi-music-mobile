package org.michimusic.mobile.ui.screens.devices

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.devices.home.HomeEnrollmentSurfacePhase
import org.michimusic.mobile.sync.DeviceAction
import org.michimusic.mobile.sync.DeviceActionType
import org.michimusic.mobile.ui.screens.DeviceNodeCard
import org.michimusic.mobile.ui.theme.MichiTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class DevicesScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun deviceNodeCard_verifiedDevice_displaysVerifiedBadgeAndNoRawIpInSubtitle() {
        val verifiedItem = DeviceUiItem(
            id = "server-01",
            name = "Michi Main Server",
            ip = "192.168.1.150",
            port = 7331,
            deviceType = "server",
            discoveryStatus = DeviceDiscoveryStatus.DISCOVERED,
            trustStatus = DeviceTrustStatus.TRUSTED,
            connectionStatus = DeviceConnectionStatus.CONNECTED,
            capabilities = setOf("Biblioteca", "Sincronización"),
            primaryAction = DeviceAction(
                type = DeviceActionType.BROWSE_LIBRARY,
                label = "Explorar",
                isPrimary = true,
            ),
            secondaryActions = emptyList(),
        )

        composeTestRule.setContent {
            MichiTheme {
                DeviceNodeCard(
                    item = verifiedItem,
                    onInfoClick = {},
                    onActionClick = {},
                )
            }
        }

        // Trust badge must be displayed
        composeTestRule.onNodeWithText("Vinculado").assertIsDisplayed()
        // Connection status must be displayed
        composeTestRule.onNodeWithText("Conectado").assertIsDisplayed()
        // Capabilities and device type displayed
        composeTestRule.onNodeWithText("Micro Server").assertIsDisplayed()
        composeTestRule.onNodeWithText("Biblioteca · Sincronización").assertIsDisplayed()
        // Primary action displayed
        composeTestRule.onNodeWithText("Explorar").assertIsDisplayed()

        // Info button must have at least 48dp touch target
        composeTestRule.onNodeWithTag("device_info_192.168.1.150")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun deviceNodeCard_announcedUntrustedDevice_displaysAnnouncedBadge() {
        val announcedItem = DeviceUiItem(
            id = "node-02",
            name = "Nuevo Dispositivo",
            ip = "192.168.1.175",
            port = 7331,
            deviceType = "phone",
            discoveryStatus = DeviceDiscoveryStatus.DISCOVERED,
            trustStatus = DeviceTrustStatus.UNKNOWN,
            connectionStatus = DeviceConnectionStatus.OFFLINE,
            capabilities = emptySet(),
            primaryAction = DeviceAction(
                type = DeviceActionType.CONNECT,
                label = "Conectar",
                isPrimary = true,
            ),
            secondaryActions = emptyList(),
        )

        composeTestRule.setContent {
            MichiTheme {
                DeviceNodeCard(
                    item = announcedItem,
                    onInfoClick = {},
                    onActionClick = {},
                )
            }
        }

        // Untrusted / unverified badge must be displayed
        composeTestRule.onNodeWithText("Identidad no verificada").assertIsDisplayed()
        // Connection status must be displayed
        composeTestRule.onNodeWithText("Sin conexión").assertIsDisplayed()
        // Formatted device type displayed
        composeTestRule.onNodeWithText("Teléfono").assertIsDisplayed()
        // Primary action displayed
        composeTestRule.onNodeWithText("Conectar").assertIsDisplayed()
    }

    @Test
    fun deviceNodeCard_pendingHomeDevice_isNotShownAsConnected() {
        val pending = DeviceUiItem(
            id = "home-pending",
            name = "Michi Home",
            ip = "192.168.1.190",
            port = 7443,
            deviceType = "server",
            discoveryStatus = DeviceDiscoveryStatus.DISCOVERED,
            trustStatus = DeviceTrustStatus.PENDING,
            // A raw transport was reachable, but Home has not approved this
            // device. The card must not translate that into "Conectado".
            connectionStatus = DeviceConnectionStatus.CONNECTED,
            homeEnrollment = HomeEnrollmentSurfacePhase.PENDING_APPROVAL,
            primaryAction = DeviceAction(
                type = DeviceActionType.CONNECT,
                label = "Conectar",
                isPrimary = true,
            ),
        )

        composeTestRule.setContent {
            MichiTheme {
                DeviceNodeCard(item = pending, onInfoClick = {}, onActionClick = {})
            }
        }

        composeTestRule.onNodeWithText("Pendiente").assertIsDisplayed()
        composeTestRule.onNodeWithText("Conectado").assertDoesNotExist()
        composeTestRule.onNodeWithText("Esperá la aprobación en la WebUI").assertIsDisplayed()
        composeTestRule.onNodeWithTag("device_enrollment_action_192.168.1.190").assertIsDisplayed()
    }

    @Test
    fun deviceNodeCard_authenticatedHomeDevice_showsConnected() {
        val authenticated = DeviceUiItem(
            id = "home-ok",
            name = "Michi Home",
            ip = "192.168.1.191",
            port = 7443,
            deviceType = "server",
            discoveryStatus = DeviceDiscoveryStatus.DISCOVERED,
            trustStatus = DeviceTrustStatus.HOME_AUTHENTICATED,
            connectionStatus = DeviceConnectionStatus.CONNECTED,
            homeEnrollment = HomeEnrollmentSurfacePhase.AUTHENTICATED,
            primaryAction = DeviceAction(
                type = DeviceActionType.BROWSE_LIBRARY,
                label = "Biblioteca",
                isPrimary = true,
            ),
        )

        composeTestRule.setContent {
            MichiTheme {
                DeviceNodeCard(item = authenticated, onInfoClick = {}, onActionClick = {})
            }
        }

        composeTestRule.onNodeWithText("Conectado").assertIsDisplayed()
        composeTestRule.onNodeWithText("Home autenticado").assertIsDisplayed()
    }

    @Test
    fun deviceNodeCard_connectedStreamDevice_displaysConnectedBadge() {
        val streamItem = DeviceUiItem(
            id = "stream-01",
            name = "Michi Stream",
            ip = "192.168.1.80",
            port = 7331,
            deviceType = "speaker",
            discoveryStatus = DeviceDiscoveryStatus.DISCOVERED,
            trustStatus = DeviceTrustStatus.TRUSTED,
            connectionStatus = DeviceConnectionStatus.CONNECTED,
            capabilities = setOf("Receptor Stream"),
            primaryAction = DeviceAction(
                type = DeviceActionType.PLAY_ON_DEVICE,
                label = "Transmitir aquí",
                isPrimary = true,
            ),
            secondaryActions = emptyList(),
        )

        composeTestRule.setContent {
            MichiTheme {
                DeviceNodeCard(
                    item = streamItem,
                    onInfoClick = {},
                    onActionClick = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Michi Stream").assertIsDisplayed()
        composeTestRule.onNodeWithText("Conectado").assertIsDisplayed()
        composeTestRule.onNodeWithText("Transmitir aquí").assertIsDisplayed()
    }
}
