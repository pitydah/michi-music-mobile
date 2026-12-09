package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.ui.theme.AeroTheme

/** The editor entry is offered only for provider-backed local rows, never as a placebo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi", application = android.app.Application::class)
class TrackActionMenuMetadataEntryTest {
    @get:Rule val compose = createComposeRule()

    private fun track(filepath: String, source: TrackSource = TrackSource.LOCAL) = Track(
        id = "track-1",
        title = "Tema de prueba",
        artist = "Artista",
        album = "Álbum",
        filepath = filepath,
        source = source,
    )

    @Test fun providerBackedLocalRowOffersBothReadAndEditEntryPoints() {
        compose.setContent {
            AeroTheme {
                TrackActionBottomSheet(track = track("content://media/external/audio/media/7"), onDismiss = {})
            }
        }
        compose.onNodeWithTag("track_action_sheet").assertExists()
        compose.onNodeWithText("Ver información del archivo").assertExists()
        compose.onNodeWithText("Editar metadatos").assertExists()
    }

    @Test fun rowsWithoutProviderIdentityNeverOfferTheEditor() {
        compose.setContent {
            AeroTheme {
                TrackActionBottomSheet(track = track("https://example.invalid/remote.flac", TrackSource.STREAMING), onDismiss = {})
            }
        }
        compose.onNodeWithTag("track_action_sheet").assertExists()
        compose.onNodeWithText("Editar metadatos").assertDoesNotExist()
        compose.onNodeWithText("Ver información del archivo").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-xhdpi")
    fun smallWindowAndLargeFontCanReachLastAction() {
        compose.setContent {
            AeroTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                    TrackActionBottomSheet(track = track("content://media/external/audio/media/7"),
                        onDismiss = {}, onViewSignalTruth = {})
                }
            }
        }
        compose.onNodeWithText("Ver información del archivo").performScrollTo().assertExists()
    }

    @Test fun retiredParentCannotDispatchOrDismissReplacement() {
        var ownerCurrent = true
        var actions = 0
        var dismissals = 0
        compose.setContent {
            AeroTheme {
                TrackActionBottomSheet(track = track("content://media/external/audio/media/7"),
                    isCurrentOwner = { ownerCurrent }, onDismiss = { dismissals++ },
                    onPlayNow = { actions++ })
            }
        }
        compose.runOnIdle { ownerCurrent = false }
        compose.onNodeWithText("Reproducir ahora").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(0, actions); assertEquals(0, dismissals) }
    }

    @Test fun terminalActionCannotDispatchAnotherActionWhileSheetRemainsComposed() {
        var actions = 0
        var dismissals = 0
        compose.setContent {
            AeroTheme {
                TrackActionBottomSheet(track = track("content://media/external/audio/media/7"),
                    onDismiss = { dismissals++ }, onPlayNow = { actions++ }, onAddToQueue = { actions++ })
            }
        }
        compose.onNodeWithText("Reproducir ahora").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Añadir a la cola").assertIsNotEnabled()
        assertEquals(1, actions)
        assertEquals(1, dismissals)
    }
}
