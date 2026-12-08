package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9ResultFeedbackTest {
    @Test fun onlyConfirmedStateVibratesSuccess() {
        for (status in RemoteCommandStatus.values()) {
            val expected = if (status == RemoteCommandStatus.CONFIRMED) UI9ResultFeedback.CONFIRMED else null
            assertEquals(expected, ui9RemoteResultFeedback(status,false))
        }
    }
    @Test fun onlyDefiniteRejectionVibratesFailure() {
        assertEquals(UI9ResultFeedback.REJECTED,ui9RemoteResultFeedback(RemoteCommandStatus.REJECTED,true))
        assertNull(ui9RemoteResultFeedback(RemoteCommandStatus.REJECTED,false))
        for (status in listOf(RemoteCommandStatus.PENDING,RemoteCommandStatus.ACCEPTED,RemoteCommandStatus.TIMED_OUT,
            RemoteCommandStatus.FAILED,RemoteCommandStatus.DISCONNECTED,RemoteCommandStatus.OBSOLETE)) {
            assertNull(ui9RemoteResultFeedback(status,true))
        }
    }
    @Test fun feedbackRequiresExactCurrentOwner() {
        val event = UI9RemoteFeedbackEvent("cmd",4,"host",UI9ResultFeedback.CONFIRMED)
        assertTrue(event.matches("cmd",4,"host"))
        assertFalse(event.matches("cmd2",4,"host"))
        assertFalse(event.matches("cmd",5,"host"))
        assertFalse(event.matches("cmd",4,"other"))
        assertFalse(event.matches(null,4,"host"))
    }
}
