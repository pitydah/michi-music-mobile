package org.michimusic.player

import org.junit.Assert.*
import org.junit.Test

class UI9LocalDiagnosticsTest {
    @Test fun disabledByDefaultNeverRetainsEvent() {
        val buffer = UI9DiagnosticBuffer()
        buffer.record(UI9DiagnosticEvent.SELECTION_REQUESTED)
        assertFalse(buffer.state.value.enabled)
        assertTrue(buffer.state.value.entries.isEmpty())
    }
    @Test fun ringRetainsOnlyLatest64Events() {
        val buffer = UI9DiagnosticBuffer()
        buffer.setEnabled(true)
        repeat(80) { buffer.record(UI9DiagnosticEvent.QUEUE_EDIT_REJECTED) }
        assertEquals(64, buffer.state.value.entries.size)
        assertEquals(17L, buffer.state.value.entries.first().ordinal)
        assertEquals(80L, buffer.state.value.entries.last().ordinal)
    }
    @Test fun disableErasesAndReenableStartsFresh() {
        val buffer = UI9DiagnosticBuffer()
        buffer.setEnabled(true)
        buffer.record(UI9DiagnosticEvent.SELECTION_INSTALLED)
        buffer.setEnabled(false)
        buffer.record(UI9DiagnosticEvent.SELECTION_REJECTED)
        assertTrue(buffer.state.value.entries.isEmpty())
        buffer.setEnabled(true)
        buffer.record(UI9DiagnosticEvent.SELECTION_REQUESTED)
        assertEquals(listOf(UI9DiagnosticEntry(1, UI9DiagnosticEvent.SELECTION_REQUESTED)), buffer.state.value.entries)
    }
    @Test fun clearPreservesExplicitOptIn() {
        val buffer = UI9DiagnosticBuffer()
        buffer.setEnabled(true)
        buffer.record(UI9DiagnosticEvent.REMOTE_ACCEPTED)
        buffer.clear()
        assertTrue(buffer.state.value.enabled)
        assertTrue(buffer.state.value.entries.isEmpty())
        buffer.record(UI9DiagnosticEvent.REMOTE_CONFIRMED)
        assertEquals(1L, buffer.state.value.entries.single().ordinal)
    }
    @Test fun concurrentWritersAreBoundedAndOrdered() {
        val buffer = UI9DiagnosticBuffer()
        buffer.setEnabled(true)
        val threads = List(4) { Thread { repeat(100) { buffer.record(UI9DiagnosticEvent.EXTERNAL_REJECTED) } } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        assertEquals((337L..400L).toList(), buffer.state.value.entries.map { it.ordinal })
    }
}
