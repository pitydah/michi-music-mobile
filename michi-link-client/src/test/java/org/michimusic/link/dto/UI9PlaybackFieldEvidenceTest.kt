package org.michimusic.link.dto

import org.junit.Assert.*
import org.junit.Test

class UI9PlaybackFieldEvidenceTest {
    @Test fun missingFieldsDoNotBecomeFalseOrOff() {
        val v = UI9PlaybackFieldEvidence.fromFields(null, null, null, null)
        assertNull(v.playing); assertNull(v.shuffle); assertNull(v.repeat)
    }
    @Test fun explicitStoppedIsEvidenceOfNotPlaying() {
        assertEquals(false, UI9PlaybackFieldEvidence.fromFields("stopped", null, null, null).playing)
    }
    @Test fun legacyBooleanOnlyIsEvidence() {
        assertEquals(false, UI9PlaybackFieldEvidence.fromFields(null, false, false, null).playing)
        assertEquals(true, UI9PlaybackFieldEvidence.fromFields(null, true, true, null).playing)
    }
    @Test fun conflictingFieldsDoNotConfirm() {
        assertNull(UI9PlaybackFieldEvidence.fromFields("paused", true, null, null).playing)
        assertNull(UI9PlaybackFieldEvidence.fromFields("playing", false, null, null).playing)
    }
    @Test fun invalidStateDoesNotBorrowBoolean() {
        assertNull(UI9PlaybackFieldEvidence.fromFields("unknown", true, null, null).playing)
    }
    @Test fun onlyExplicitModesAreRecognised() {
        for ((wire, mode) in listOf("off" to 0, "one" to 1, "all" to 2)) {
            val v = UI9PlaybackFieldEvidence.fromFields("paused", false, false, wire)
            assertEquals(mode, v.repeat); assertEquals(false, v.shuffle)
        }
        assertNull(UI9PlaybackFieldEvidence.fromFields(null, null, null, "invalid").repeat)
    }
}
