package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class Wave2PreparedGainCacheTest {
    @Test fun staleTicketCannotPublishAfterQueueChange() {
        val c = Wave2PreparedGainCache<String, String>()
        val old = c.begin("same")
        val fresh = c.begin("same")
        assertFalse(c.publish(old,"old",100))
        assertTrue(c.publish(fresh,"new",100))
        assertFalse(c.publish(fresh,"duplicate",101))
        assertEquals("new",c.consume("same",101))
        assertNull(c.consume("same",102))
    }
    @Test fun mismatchAndExpiryAreNeverReused() {
        val c = Wave2PreparedGainCache<String, String>()
        assertTrue(c.publish(c.begin("source-A"),"gain",100))
        assertNull(c.consume("source-B",101))
        assertTrue(c.publish(c.begin("source-A"),"gain",100))
        assertNull(c.consume("source-A",30_101))
        assertTrue(c.publish(c.begin("source-A"),"gain",100))
        assertNull(c.consume("source-A",99))
    }
    @Test fun missIsBoundedAndInvalidationRejectsLateResult() {
        val c = Wave2PreparedGainCache<String, String>()
        val t = c.begin("key")
        assertTrue(c.isPending("key"))
        assertTrue(c.publish(t,null,100))
        assertTrue(c.isFresh("key",100))
        c.clear()
        assertFalse(c.publish(t,"late",101))
    }
}
