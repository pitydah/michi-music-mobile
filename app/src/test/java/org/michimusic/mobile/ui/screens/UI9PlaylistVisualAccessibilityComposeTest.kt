package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaylistVisualAccessibilityComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowLargeTextFieldsWrapAndAxisSemanticsStayIndependent() {
        val enabled = mutableStateOf(true)
        val width = mutableStateOf(240.dp)
        val x = mutableStateOf(.5f)
        val y = mutableStateOf(.5f)
        val zoom = mutableStateOf(1f)
        val token = Any()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                AeroTheme {
                    Box(Modifier.width(width.value).verticalScroll(rememberScrollState())) {
                        PlaylistVisualFieldEditor(label = "Portada", tagPrefix = "ui9_cover", imageModel = null,
                            hasImage = true, isRemoving = false, adjusting = true, enabled = enabled.value,
                            gestureRevision = token, focalX = x.value, focalY = y.value, scale = zoom.value,
                            onAdjustingChange = {}, onPick = {}, onRemove = {}, onUndoRemove = {},
                            onFocalDelta = { _, _ -> }, onFocalXChange = { x.value = it },
                            onFocalYChange = { y.value = it }, onScaleChange = { zoom.value = it }, onReset = {})
                    }
                }
            }
        }
        for (w in listOf(240.dp, 320.dp)) {
            compose.runOnIdle { width.value = w }
            for (tag in listOf("pick", "adjust", "remove")) {
                compose.onNodeWithTag("ui9_cover_$tag").performScrollTo().assertHeightIsAtLeast(48.dp)
            }
        }
        compose.onNodeWithTag("ui9_cover_scale").assertContentDescriptionEquals("Portada: Zoom")
        compose.onNodeWithTag("ui9_cover_focal_x").assertContentDescriptionEquals("Portada: Encuadre horizontal")
            .performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        compose.onNodeWithTag("ui9_cover_focal_y").assertContentDescriptionEquals("Portada: Encuadre vertical")
        compose.runOnIdle { assertEquals(.75f, x.value, .01f); assertEquals(.5f, y.value, .01f); assertEquals(1f, zoom.value, .01f); enabled.value = false }
        compose.onNodeWithTag("ui9_cover_focal_x").assertIsNotEnabled()
    }
}
