package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UI9PageIdentityTest {
    @Test fun followsKeyAcrossReorder() {
        assertEquals(2, ui9RestoredPage(listOf("c", "a", "b"), "b", 1))
    }
    @Test fun removedKeyClampsOnlyPresentation() {
        assertEquals(0, ui9RestoredPage(listOf("a"), "b", 9))
        assertNull(ui9RestoredPage(emptyList(), "b", 0))
    }
    @Test fun duplicateAndBlankKeysNeverAuthorizeActions() {
        assertNull(ui9UniquePageIndex(listOf("a", "b", "a"), "a"))
        assertNull(ui9UniquePageIndex(listOf(""), ""))
    }
    private data class Card(val key: String, val payload: String)
    @Test fun currentRenderedCardMustStillBeSettled() {
        val a = Card("a", "original")
        val b = Card("b", "other")
        assertEquals(a, ui9CurrentPageItem(listOf(b, a), a, 1) { it.key })
        assertNull(ui9CurrentPageItem(listOf(b, a), a, 0) { it.key })
    }
    @Test fun changedPayloadAndRemovedCardRejectOldPress() {
        val a = Card("a", "original")
        assertNull(ui9CurrentPageItem(listOf(a.copy(payload = "replacement")), a, 0) { it.key })
        assertNull(ui9CurrentPageItem(listOf(Card("b", "other")), a, 0) { it.key })
        assertNull(ui9CurrentPageItem(listOf(a, a), a, 0) { it.key })
    }
}
