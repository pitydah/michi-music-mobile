package org.michimusic.mobile.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun receiptCarriesEffectiveResourceKeyAndOwnerGateGeneration() {
        val gate = MpxArtworkReceiptGate()
        val embeddedKey = MpxArtworkResourceKey(
            namespace = "LOCAL", sourceId = "", branch = MpxArtworkBranch.EMBEDDED,
            model = "content://music/a.flac", revision = "content:hash-a",
        )
        val receipts = mutableListOf<MpxArtworkReceipt>()
        val keyState = mutableStateOf<MpxArtworkResourceKey?>(embeddedKey)
        compose.setContent {
            AlbumArtView(
                imageModel = null,
                fallbackMediaUri = null,
                mpxReceiptGate = gate,
                mpxEmbeddedResourceKey = keyState.value,
                onMpxArtworkReceipt = { receipts += it },
            )
        }
        compose.waitForIdle()
        val receipt = receipts.last()
        assertEquals(MpxArtworkResultKind.ABSENT, receipt.resultKind)
        assertEquals(embeddedKey, receipt.resourceKey)
        assertTrue(gate.isCurrent(receipt.owner))
        val firstOwner = receipt.owner

        // A new resource owner retires the previous generation; an old callback
        // cannot be accepted as current even if its key repeats later.
        keyState.value = embeddedKey.copy(revision = "content:hash-b")
        compose.waitForIdle()
        val second = receipts.last()
        assertTrue(second.owner !== firstOwner)
        assertFalse(gate.isCurrent(firstOwner))
        assertTrue(gate.isCurrent(second.owner))
        assertEquals("content:hash-b", second.resourceKey?.revision)
        gate.retire()
        assertFalse(gate.isCurrent(second.owner))
    }

    @Test fun abaReturnsWithFreshGenerationAndRejectsFirstOwner() {
        val gate = MpxArtworkReceiptGate()
        val keyA = MpxArtworkResourceKey(
            namespace = "LOCAL", sourceId = "", branch = MpxArtworkBranch.EMBEDDED,
            model = "content://music/a.flac", revision = "content:hash-a",
        )
        val keyB = MpxArtworkResourceKey(
            namespace = "LOCAL", sourceId = "", branch = MpxArtworkBranch.EMBEDDED,
            model = "content://music/b.flac", revision = "content:hash-b",
        )
        val receipts = mutableListOf<MpxArtworkReceipt>()
        val keyState = mutableStateOf<MpxArtworkResourceKey?>(keyA)
        compose.setContent {
            AlbumArtView(
                imageModel = null,
                fallbackMediaUri = null,
                mpxReceiptGate = gate,
                mpxEmbeddedResourceKey = keyState.value,
                onMpxArtworkReceipt = { receipts += it },
            )
        }
        compose.waitForIdle()
        val ownerA1 = receipts.last().owner
        keyState.value = keyB
        compose.waitForIdle()
        val ownerB = receipts.last().owner
        keyState.value = keyA
        compose.waitForIdle()
        val ownerA2 = receipts.last().owner
        assertFalse(ownerA1 === ownerB)
        assertFalse(ownerB === ownerA2)
        assertFalse("A->B->A must use a fresh request owner", ownerA1 === ownerA2)
        assertFalse(gate.isCurrent(ownerA1))
        assertFalse(gate.isCurrent(ownerB))
        assertTrue(gate.isCurrent(ownerA2))
        assertEquals("content:hash-a", receipts.last().resourceKey?.revision)
    }

}
