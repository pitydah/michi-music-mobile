package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9CommitFenceTest {
    @Test fun allAuthoritiesAreNecessary() {
        assertTrue(ui9CommitStageAllowed({ true }, { true }, { true }))
        assertFalse(ui9CommitStageAllowed({ false }, { true }, { true }))
        assertFalse(ui9CommitStageAllowed({ true }, { false }, { true }))
        assertFalse(ui9CommitStageAllowed({ true }, { true }, { false }))
    }
    @Test fun obsoleteGenerationShortCircuitsCatalogCheck() {
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.advance()
        epoch.advance()
        var checked = false
        assertFalse(ui9CommitStageAllowed({ true }, { epoch.isCurrent(generation) }, { checked = true; true }))
        assertFalse(checked)
    }
    @Test fun generationRecheckedAfterReentrantCatalogGuard() {
        val epoch = UI9QueueRequestEpoch()
        val a = epoch.beginReplacement()
        assertFalse(ui9CommitStageAllowed({ true }, { epoch.isCurrent(a) }, { epoch.beginReplacement(); true }))
    }
    @Test fun callerAuthorityRecheckedAfterCatalogGuard() {
        var current = true
        assertFalse(ui9CommitStageAllowed({ current }, { true }, { current = false; true }))
    }
    @Test fun receiptDoesNotAliasCallerList() {
        val items = mutableListOf(androidx.media3.common.MediaItem.Builder().setMediaId("a").build())
        val receipt = UI9QueueCommitReceipt(items) { true }
        items.clear()
        assertEquals(1, receipt.items.size)
        assertEquals("a", receipt.items.single().mediaId)
    }
    @Test fun receiptDoesNotAuthorizeAfterInvalidation() {
        var active = true
        val receipt = UI9QueueCommitReceipt(emptyList()) { active }
        assertTrue(receipt.isCurrent())
        active = false
        assertFalse(receipt.isCurrent())
    }
    @Test fun receiptCannotPublishAcrossAbaEpoch() {
        val epoch = UI9QueueRequestEpoch()
        val first = epoch.advance()
        val receipt = UI9QueueCommitReceipt(emptyList()) { epoch.isCurrent(first) }
        assertTrue(receipt.isCurrent())
        epoch.advance()
        epoch.advance()
        assertFalse(receipt.isCurrent())
    }
}
