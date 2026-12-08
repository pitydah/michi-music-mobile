package org.michimusic.mobile.ui.screens

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.data.repository.UI9PlaylistEditResult
import org.michimusic.mobile.screens.PlaylistItem
import org.michimusic.mobile.ui.components.UI9TouchScope

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaylistEditDialogComposeTest {
    @get:Rule val compose = createComposeRule()
    private fun prompt() = UI9PlaylistEditPrompt(PlaylistItem("p", "mix", 1, trackIds = listOf("a")), UI9PlaylistEditKind.DELETE)
    @Test fun busyCannotDismissOrConfirmAgainAndConflictIsVisible() {
        var calls = 0; var dismissed = 0
        lateinit var complete: (UI9PlaylistEditResult) -> Unit
        val p = prompt()
        compose.setContent { UI9TouchScope {
            UI9PlaylistEditDialog(p, current = { true }, ownerCurrent = { true }, submit = { _, callback -> calls++; complete = callback },
                onDismiss = { dismissed++ }, onSuccess = {})
        } }
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").assertIsNotEnabled()
        compose.onNodeWithTag("delete_playlist_dialog_cancel_button").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, calls); assertEquals(0, dismissed); complete(UI9PlaylistEditResult.CONFLICT) }
        compose.onNodeWithTag("ui9_playlist_edit_error").assertIsDisplayed()
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").assertIsNotEnabled()
        compose.onNodeWithTag("delete_playlist_dialog_cancel_button").performClick()
        compose.runOnIdle { assertEquals(1, dismissed) }
    }
    @Test fun lateResultCannotCloseReplacement() {
        val active = mutableStateOf<UI9PlaylistEditPrompt?>(prompt())
        lateinit var complete: (UI9PlaylistEditResult) -> Unit
        var success = 0
        compose.setContent { UI9TouchScope {
            active.value?.let { owner -> UI9PlaylistEditDialog(owner, current = { active.value === owner }, ownerCurrent = { active.value === owner },
                submit = { _, callback -> complete = callback }, onDismiss = { active.value = null },
                onSuccess = { success++; active.value = null }) }
        } }
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.runOnIdle { active.value = prompt() }
        compose.waitForIdle()
        compose.runOnIdle { complete(UI9PlaylistEditResult.APPLIED); assertEquals(0, success); assertNotNull(active.value) }
    }
    @Test fun lostOwnerBeforeDisposalCannotPublishResult() {
        var owns = true; var success = 0; var dismissed = 0
        lateinit var complete: (UI9PlaylistEditResult) -> Unit
        val p = prompt()
        compose.setContent { UI9TouchScope {
            UI9PlaylistEditDialog(p, current = { true }, ownerCurrent = { owns },
                submit = { _, callback -> complete = callback },
                onDismiss = { dismissed++ }, onSuccess = { success++ })
        } }
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.runOnIdle { owns = false; complete(UI9PlaylistEditResult.APPLIED) }
        compose.runOnIdle { assertEquals(0, success); assertEquals(0, dismissed) }
    }
    @Test fun appliedResultMayChangeSnapshotButStillBelongsToCurrentOwner() {
        var snapshotMatches = true; var success = 0
        lateinit var complete: (UI9PlaylistEditResult) -> Unit
        val p = prompt()
        compose.setContent { UI9TouchScope {
            UI9PlaylistEditDialog(p, current = { snapshotMatches }, ownerCurrent = { true },
                submit = { _, callback -> complete = callback },
                onDismiss = {}, onSuccess = { success++ })
        } }
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.runOnIdle { snapshotMatches = false; complete(UI9PlaylistEditResult.APPLIED) }
        compose.runOnIdle { assertEquals(1, success) }
    }
    @Test fun failedWriteAllowsDismissButRequiresFreshSnapshotForRetry() {
        var calls = 0; var dismissed = 0; var success = 0
        lateinit var complete: (UI9PlaylistEditResult) -> Unit
        val p = prompt()
        compose.setContent { UI9TouchScope {
            UI9PlaylistEditDialog(p, current = { true }, ownerCurrent = { true },
                submit = { _, callback -> calls++; complete = callback },
                onDismiss = { dismissed++ }, onSuccess = { success++ })
        } }
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.runOnIdle { complete(UI9PlaylistEditResult.FAILED) }
        compose.onNodeWithTag("ui9_playlist_edit_error").assertIsDisplayed()
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").assertIsNotEnabled()
        compose.runOnIdle { complete(UI9PlaylistEditResult.APPLIED) }
        compose.onNodeWithTag("delete_playlist_dialog_cancel_button").performClick()
        compose.runOnIdle { assertEquals(1, calls); assertEquals(1, dismissed); assertEquals(0, success) }
    }
    @Test fun synchronousSubmitFailureDoesNotStrandBusyModal() {
        var dismissed = 0; val p = prompt()
        compose.setContent { UI9TouchScope {
            UI9PlaylistEditDialog(p, current = { true }, ownerCurrent = { true },
                submit = { _, _ -> throw IllegalStateException("uncertain") },
                onDismiss = { dismissed++ }, onSuccess = {})
        } }
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.onNodeWithTag("ui9_playlist_edit_error").assertIsDisplayed()
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").assertIsNotEnabled()
        compose.onNodeWithTag("delete_playlist_dialog_cancel_button").performClick()
        compose.runOnIdle { assertEquals(1, dismissed) }
    }
    @Test fun missingCallbackExpiresOnlyItsOwnAttemptAndAllowsReview() {
        var calls = 0; var success = 0; var dismissed = 0
        lateinit var complete: (UI9PlaylistEditResult) -> Unit
        val p = prompt()
        compose.setContent { UI9TouchScope {
            UI9PlaylistEditDialog(p, current = { true }, ownerCurrent = { true },
                submit = { _, callback -> calls++; complete = callback },
                onDismiss = { dismissed++ }, onSuccess = { success++ })
        } }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").performClick()
        compose.mainClock.advanceTimeBy(100L)
        compose.onNodeWithTag("delete_playlist_dialog_cancel_button").assertIsNotEnabled()
        compose.mainClock.advanceTimeBy(org.michimusic.mobile.ui.components.UI9_MODAL_OUTCOME_TIMEOUT_MS + 100L)
        compose.onNodeWithTag("ui9_playlist_edit_error").assertIsDisplayed()
        compose.onNodeWithTag("delete_playlist_dialog_confirm_button").assertIsNotEnabled()
        compose.runOnIdle { complete(UI9PlaylistEditResult.APPLIED); assertEquals(0,success); assertEquals(1,calls) }
        compose.onNodeWithTag("delete_playlist_dialog_cancel_button").performClick()
        compose.runOnIdle { assertEquals(1,dismissed) }
    }
}
