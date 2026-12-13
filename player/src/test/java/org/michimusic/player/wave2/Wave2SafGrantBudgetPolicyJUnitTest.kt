package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * INF-05 / SCN-103: adding a persisted grant must not evict existing ones.
 *
 * The policy is intentionally non-pruning: `removalCandidates` is empty and an
 * exact persisted read survives a budget audit that includes a new grant.
 */
class Wave2SafGrantBudgetPolicyJUnitTest {
    private fun grant(id: Int, kind: Wave2SafGrantBudgetPolicy.Kind = Wave2SafGrantBudgetPolicy.Kind.TREE,
                      read: Boolean = true, write: Boolean = false) =
        Wave2SafGrantBudgetPolicy.Grant("content://provider/$id", kind, read, write)

    @Test fun addingAGrantNeverEvictsExistingPermissions() {
        val existing = listOf(grant(1), grant(2, Wave2SafGrantBudgetPolicy.Kind.DOCUMENT))
        val afterAdd = existing + grant(3, Wave2SafGrantBudgetPolicy.Kind.DOCUMENT)

        val audit = Wave2SafGrantBudgetPolicy.audit(afterAdd, 512)
        assertEquals(3, afterAdd.size)
        assertEquals(509, audit.availableSlots)
        assertFalse(audit.overLimit)
        assertTrue(Wave2SafGrantBudgetPolicy.hasExactPersistedRead(afterAdd, "content://provider/1"))
        assertTrue(Wave2SafGrantBudgetPolicy.hasExactPersistedRead(afterAdd, "content://provider/2"))
        assertTrue(Wave2SafGrantBudgetPolicy.removalCandidates(afterAdd).isEmpty())
    }

    @Test fun aFullBudgetReportsOverLimitWithoutDroppingAnyGrant() {
        val grants = (0 until 512).map(::grant) + grant(999)
        val audit = Wave2SafGrantBudgetPolicy.audit(grants, 512)
        assertTrue(audit.overLimit)
        assertEquals(0, audit.availableSlots)
        assertEquals(513, grants.size)
        assertTrue(Wave2SafGrantBudgetPolicy.hasExactPersistedRead(grants, "content://provider/0"))
        assertTrue(Wave2SafGrantBudgetPolicy.hasExactPersistedRead(grants, "content://provider/999"))
    }
}
