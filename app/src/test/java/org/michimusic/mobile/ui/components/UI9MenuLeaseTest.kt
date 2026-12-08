package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9MenuLeaseTest {
    private fun identity(id: String = "a", ids: List<String> = listOf("1")) = UI9PlaylistMenuIdentity(id,"Mix",ids.size,ids)
    @Test fun repeatedOpenReturnsSameLease() {
        val a = ui9OpenMenu(null, identity()); assertTrue(a === ui9OpenMenu(a, identity()))
    }
    @Test fun staleDismissCannotConsumeAnotherMenu() {
        val a = ui9OpenMenu(null, identity()); val b = ui9OpenMenu(a, identity("b"))
        assertFalse(ui9MenuCanClaim(b,a)); assertTrue(ui9MenuCanClaim(b,b))
    }
    @Test fun closingThenReopeningSameOwnerCreatesNewLease() {
        val a = ui9OpenMenu(null, identity()); val b = ui9OpenMenu(null, identity())
        assertFalse(ui9MenuCanClaim(b,a)); assertFalse(ui9MenuCanClaim(null,a))
    }
    @Test fun differentPlaylistVectorRevokesPreviousLease() {
        val a = ui9OpenMenu(null,identity(ids=listOf("1","2")))
        val b = ui9OpenMenu(a,identity(ids=listOf("2","1")))
        assertFalse(ui9MenuCanClaim(b,a)); assertTrue(ui9MenuCanClaim(b,b))
    }
    @Test fun retiredCallbackCannotDismissIdenticalReopening() {
        var live: UI9MenuLease<String>? = ui9OpenMenu(null, "same")
        val old = live
        fun dismiss(expected: UI9MenuLease<String>?) {
            if (ui9MenuCanClaim(live, expected)) live = null
        }
        dismiss(old)
        live = ui9OpenMenu(null, "same")
        val replacement = live
        dismiss(old)
        assertTrue(live === replacement)
        dismiss(replacement)
        assertNull(live)
    }
    @Test fun missingExpectedNeverClaimsEvenWhenClosed() {
        assertFalse(ui9MenuCanClaim<UI9PlaylistMenuIdentity>(null,null))
    }
}
