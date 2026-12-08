package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.mobile.ui.screens.AlbumDetailModal
import org.michimusic.mobile.ui.screens.AlbumDetailMenuSheetContent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9AdaptiveModalComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun albumContextMenuKeepsFinalActionReachableAtLargeFontAndShortViewport() {
        var calls = 0
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                UI9TouchScope {
                    Box(Modifier.size(320.dp,180.dp)) {
                        AlbumDetailMenuSheetContent(activeModal = AlbumDetailModal.MENU,
                            tracks = emptyList(), orderedTracks = emptyList(),
                            onModalChange = { if (it == null) calls++ }, onHideAlbum = {}, onEditAlbumMetadata = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("album_menu_quality").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cerrar").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1,calls) }
    }
}
