package org.michimusic.mobile.ui.components

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalVisibilityBatchResult
import org.michimusic.data.repository.LocalVisibilitySelection
import org.michimusic.mobile.ui.theme.AeroTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9CollectionHideComposeTest {
    @get:Rule val compose = createComposeRule()
    private fun request() = UI9CollectionHideRequest(listOf(LocalVisibilitySelection.capture(
        Track(id = "a", title = "Track", filepath = "content://media/a"))), "local", 1L)

    @Test fun expiredResultNeverNavigatesAndKeepsRealSlotUntilWorkReturns() {
        val original = request()
        val current = mutableStateOf<UI9CollectionHideRequest?>(original)
        val running = mutableStateOf(false)
        val result = CompletableDeferred<LocalVisibilityBatchResult>()
        var calls = 0; var navigations = 0
        compose.setContent { AeroTheme { UI9TouchScope {
            val scope = rememberCoroutineScope()
            current.value?.let { owner ->
                UI9OwnedLibraryHideConfirmationSheet(owner, "álbum", scope,
                    isCurrentOwner = { current.value === owner }, running = { running.value },
                    onRunningChanged = { running.value = it }, hide = { calls++; result.await() },
                    onDismiss = { if (current.value === owner) current.value = null },
                    onSuccess = { navigations++; current.value = null })
            }
        } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("library_hide_collection_commit").performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(100L)
        compose.runOnIdle { assertTrue(running.value); assertEquals(1,calls) }
        compose.mainClock.advanceTimeBy(UI9_MODAL_OUTCOME_TIMEOUT_MS + 100L)
        compose.onNodeWithTag("library_hide_collection_error").assertIsDisplayed()
        compose.onNodeWithTag("library_hide_collection_commit").assertIsNotEnabled()
        compose.onNodeWithText("Cancelar").performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(100L)
        compose.runOnIdle { assertNull(current.value); assertTrue(running.value); result.complete(LocalVisibilityBatchResult.Hidden(1)) }
        compose.mainClock.advanceTimeBy(100L)
        compose.runOnIdle { assertFalse(running.value); assertEquals(0,navigations); assertEquals(1,calls) }
    }

    @Test fun requestCopiesSelectionAndUsesReferentialOpeningIdentity() {
        val first = request(); val mutable = first.selection.toMutableList()
        val second = UI9CollectionHideRequest(mutable, first.source, first.revision)
        mutable.clear()
        assertEquals(first.selection, second.selection)
        assertFalse(first === second)
    }
}
