package org.michimusic.mobile.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.player.HeadphoneProfileStore
import org.michimusic.player.UI9PeqField
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi", application = android.app.Application::class)
class UI9PeqSliderComposeTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun fresh(): HeadphoneProfileStore {
        context.getSharedPreferences("michi_headphone_profiles_v1", Context.MODE_PRIVATE).edit().clear().commit()
        return HeadphoneProfileStore(context)
    }

    @Test fun semanticActionsMergeFieldsAndPersistWithoutReplacingOtherValues() {
        val store = fresh()
        compose.setContent {
            val profile by store.state.collectAsState()
            val lease = remember(profile.editRevision) { store.beginBandEdit(profile.editRevision, 0) }
            DisposableEffect(lease) { onDispose { lease.close() } }
            AeroTheme {
                Column {
                    UI9PeqBandSlider(lease, UI9PeqField.GAIN, profile.bands[0].gainDb,
                        Modifier.testTag("gain"), -12f..12f)
                    UI9PeqBandSlider(lease, UI9PeqField.Q, profile.bands[0].q,
                        Modifier.testTag("q"), 0.3f..8f)
                }
            }
        }
        compose.onNodeWithTag("gain").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        compose.onNodeWithTag("q").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        compose.runOnIdle {
            val band = HeadphoneProfileStore(context).state.value.bands[0]
            assertEquals(4f, band.gainDb, 0.001f)
            assertEquals(2f, band.q, 0.001f)
        }
    }

    @Test fun cancelledDragAndDisposalKeepLastLiveValue() {
        val store = fresh()
        var visible by mutableStateOf(true)
        compose.setContent {
            val profile by store.state.collectAsState()
            AeroTheme {
                if (visible) {
                    val lease = remember(profile.editRevision) { store.beginBandEdit(profile.editRevision, 0) }
                    DisposableEffect(lease) { onDispose { lease.close() } }
                    UI9PeqBandSlider(lease, UI9PeqField.GAIN, profile.bands[0].gainDb,
                        Modifier.testTag("gain"), -12f..12f)
                }
            }
        }
        compose.onNodeWithTag("gain").performTouchInput {
            down(center)
            moveTo(Offset(width * 0.85f, center.y), delayMillis = 100)
            cancel()
        }
        var live = 0f
        compose.runOnIdle {
            live = store.state.value.bands[0].gainDb
            assertTrue(live > 0f)
            assertEquals(live, HeadphoneProfileStore(context).state.value.bands[0].gainDb, 0.001f)
            visible = false
        }
        compose.waitForIdle()
        assertEquals(live, HeadphoneProfileStore(context).state.value.bands[0].gainDb, 0.001f)
    }
}
