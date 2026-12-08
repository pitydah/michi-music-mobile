package org.michimusic.mobile.screens

import org.junit.Assert.*
import org.junit.Test

class UI9PlaylistSnapshotTest {
    private val ids = listOf("a", "b", "c")
    private fun matches(presented: List<String>? = ids, first: List<String> = ids,
                        resolved: List<String> = ids, last: List<String> = ids,
                        lastSource: String = "local", lastId: String = "p") =
        ui9PlaylistSnapshotMatches("p", presented, "p", "local", first, resolved, lastId, lastSource, last)

    @Test fun exactOrderAccepted() { assertTrue(matches()) }
    @Test fun missingFirstRejected() { assertFalse(matches(resolved = listOf("b", "c"))) }
    @Test fun missingMiddleRejected() { assertFalse(matches(resolved = listOf("a", "c"))) }
    @Test fun permutationRejected() { assertFalse(matches(resolved = listOf("b", "a", "c"))) }
    @Test fun changedPresentedOrderRejected() { assertFalse(matches(presented = listOf("b", "a", "c"))) }
    @Test fun mutationDuringIoRejected() { assertFalse(matches(last = listOf("a", "b", "d"))) }
    @Test fun sameIdDifferentSourceRejected() { assertFalse(matches(lastSource = "other")) }
    @Test fun replacementPlaylistRejected() { assertFalse(matches(lastId = "other")) }
    @Test fun repeatedPersistedOccurrencesPreserved() {
        val repeated = listOf("a", "b", "a")
        assertTrue(matches(repeated, repeated, repeated, repeated))
        assertFalse(matches(repeated, repeated, listOf("a", "b"), repeated))
    }
    @Test fun emptyOrBlankRejected() {
        assertFalse(matches(emptyList(), emptyList(), emptyList(), emptyList()))
        val blank = listOf("a", "")
        assertFalse(matches(blank, blank, blank, blank))
    }
}
