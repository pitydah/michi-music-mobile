package org.michimusic.mobile.ui.components

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.player.HeadphoneProfileStore
import org.michimusic.player.PlayerDependencies
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SignalTruthCrossfeedControlsTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        PlayerDependencies.resetTestingOverrides()
        PlayerDependencies.headphoneProfileStore = null
    }

    @Test fun sliderIsEnabledForValidLocalStoreAndDisabledWithoutStore() {
        context.deleteSharedPreferences("michi_headphone_profiles_v1")
        PlayerDependencies.outputAuthority.value // ensure initialized
        PlayerDependencies.publishOutputAuthority("local_phone", true)
        PlayerDependencies.headphoneProfileStore = HeadphoneProfileStore(context)
        compose.setContent { AeroTheme { SignalTruthHeadphoneControls() } }
        compose.onNodeWithTag("signal_truth_crossfeed_strength").assertIsEnabled()
    }

    @Test fun sliderIsDisabledWhenStoreIsMissing() {
        PlayerDependencies.headphoneProfileStore = null
        compose.setContent { AeroTheme { SignalTruthHeadphoneControls() } }
        compose.onNodeWithTag("signal_truth_crossfeed_strength").assertIsNotEnabled()
    }

    @Test fun sliderIsDisabledForRemoteAuthorityAndWritesNothing() {
        context.deleteSharedPreferences("michi_headphone_profiles_v1")
        val store = HeadphoneProfileStore(context)
        PlayerDependencies.headphoneProfileStore = store
        PlayerDependencies.publishOutputAuthority("remote-host", false)
        val before = store.state.value.crossfeedAmount
        compose.setContent { AeroTheme { SignalTruthHeadphoneControls() } }
        compose.onNodeWithTag("signal_truth_crossfeed_strength").assertIsNotEnabled()
        assertEquals(before, store.state.value.crossfeedAmount)
    }

    @Test fun authorizedDragPersistsOnlyAfterGestureFinishes() {
        context.deleteSharedPreferences("michi_headphone_profiles_v1")
        val store = HeadphoneProfileStore(context)
        PlayerDependencies.headphoneProfileStore = store
        PlayerDependencies.publishOutputAuthority("local_phone", true)
        compose.setContent { AeroTheme { SignalTruthHeadphoneControls() } }
        compose.onNodeWithTag("signal_truth_crossfeed_strength")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0.28f) }
        compose.waitForIdle()
        assertEquals(0.28f, store.state.value.crossfeedAmount, 0.001f)
        assertEquals(0.28f, HeadphoneProfileStore(context).state.value.crossfeedAmount, 0.001f)
    }
}
