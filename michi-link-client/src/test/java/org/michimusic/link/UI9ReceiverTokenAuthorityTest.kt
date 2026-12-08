package org.michimusic.link

import org.junit.Assert.*
import org.junit.Test

class UI9ReceiverTokenAuthorityTest {
    @Test fun outOfOrderCreateCannotReplaceNewToken() {
        val authority = UI9ReceiverTokenAuthority()
        val a = authority.beginCreate()
        val b = authority.beginCreate()
        assertTrue(authority.publish(b, "new"))
        assertFalse(authority.publish(a, "old"))
        assertEquals("new", authority.current())
    }
    @Test fun lateDeleteCannotClearReplacement() {
        val authority = UI9ReceiverTokenAuthority()
        authority.replace("old")
        val delete = requireNotNull(authority.beginDelete("old"))
        assertTrue(authority.publish(authority.beginCreate(), "new"))
        assertFalse(authority.clear(delete))
        assertEquals("new", authority.current())
    }
    @Test fun explicitRevocationInvalidatesInFlightCreate() {
        val authority = UI9ReceiverTokenAuthority()
        val a = authority.beginCreate()
        authority.replace(null)
        assertFalse(authority.publish(a, "old"))
        assertNull(authority.current())
    }
    @Test fun staleDeleteDoesNotRetireCurrentClaim() {
        val authority = UI9ReceiverTokenAuthority()
        val a = authority.beginCreate()
        assertNull(authority.beginDelete("old"))
        assertTrue(authority.publish(a, "new"))
        assertNull(authority.beginDelete("old"))
        assertEquals("new", authority.current())
    }
    @Test fun deleteClaimCannotBeReusedAcrossAba() {
        val authority = UI9ReceiverTokenAuthority()
        authority.replace("same")
        val a = requireNotNull(authority.beginDelete("same"))
        authority.replace("same")
        assertFalse(authority.clear(a))
        assertEquals("same", authority.current())
    }
    @Test fun blankAndDuplicateResponsesCannotPublish() {
        val authority = UI9ReceiverTokenAuthority()
        val a = authority.beginCreate()
        assertFalse(authority.publish(a, " "))
        assertTrue(authority.publish(a, "valid"))
        assertFalse(authority.publish(a, "other"))
        assertEquals("valid", authority.current())
    }
    @Test fun successfulDeleteConsumesClaim() {
        val authority = UI9ReceiverTokenAuthority()
        authority.replace("old")
        assertNull(authority.beginDelete(null))
        val a = requireNotNull(authority.beginDelete("old"))
        assertTrue(authority.clear(a))
        assertFalse(authority.clear(a))
        assertNull(authority.current())
    }
}
