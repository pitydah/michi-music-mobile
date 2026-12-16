package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class AlbumArtReceiptTest {
    @get:Rule val compose = createComposeRule()

    @Test fun absentArtworkEmitsReceiptForCurrentOwnerAndRetireRejectsStaleOwner() {
        val gate = MpxArtworkReceiptGate()
        val receipts = mutableListOf<MpxArtworkReceipt>()
        compose.setContent {
            AlbumArtView(
                imageModel = null,
                fallbackMediaUri = null,
                mpxReceiptGate = gate,
                onMpxArtworkReceipt = { receipts += it },
            )
        }
        compose.waitForIdle()
        val receipt = receipts.lastOrNull()
        assertTrue(receipt == null || receipt.resultKind == MpxArtworkResultKind.ABSENT)
        assertTrue(receipts.any { it.resultKind == MpxArtworkResultKind.ABSENT })
        val current = receipts.last()
        assertTrue(gate.isCurrent(current.owner))
        gate.retire()
        assertFalse(gate.isCurrent(current.owner))
    }
}
