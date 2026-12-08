package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.playback.UI9ActionIdentity
import org.michimusic.mobile.playback.UI9TransportTarget
import org.michimusic.mobile.ui.components.ui9OpenMenu
import org.michimusic.mobile.ui.components.ui9MenuCanClaim

class UI9NowPlayingMenuIdentityTest {
    private val id = UI9ActionIdentity("a", "library", "LOCAL", "content://a")
    private val target = UI9TransportTarget(1, "phone", false, id, 0, "occurrence-a")
    private val evidence = UI9RenderedTrackEvidence(id, 10L, "hash")
    private val menu = UI9NowPlayingMenuIdentity(target, evidence)
    @Test fun repeatOpenIsIdempotentButReopenHasFreshOwner() {
        val a = ui9OpenMenu(null, menu)
        assertSame(a, ui9OpenMenu(a, menu))
        val b = ui9OpenMenu(null, menu)
        assertFalse(ui9MenuCanClaim(b, a)); assertTrue(ui9MenuCanClaim(b, b))
    }
    @Test fun anotherOccurrenceEndpointOrFileCannotInheritMenu() {
        val a = ui9OpenMenu(null, menu)
        for (replacement in listOf(menu.copy(transport = target.copy(occurrence = "other")),
            menu.copy(transport = target.copy(epoch = 2)), menu.copy(transport = target.copy(endpointId = "other")),
            menu.copy(evidence = evidence.copy(size = 11L)), menu.copy(evidence = evidence.copy(digest = "new")))) {
            assertFalse(ui9MenuCanClaim(ui9OpenMenu(a, replacement), a))
        }
    }
}
