package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9ReceiverSessionOwnerTest {
    private data class Client(val url: String)
    private val client = Client("same-host")
    private val owner = UI9ReceiverSessionOwner(7L, "stream", client, "session-A", "token-A")
    private fun current(epoch: Long = 7L, endpoint: String = "stream", actualClient: Any? = client,
        id: String? = "session-A", token: String? = "token-A", selected: Boolean = true) =
        owner.current(selected, epoch, endpoint, actualClient, id, token)

    @Test fun onlyInstalledTopologyCanAuthorizeAnAck() {
        assertTrue(current())
        assertFalse(current(selected = false))
        assertFalse(current(endpoint = "phone"))
        assertFalse(current(epoch = 9L))
    }
    @Test fun reconnectToSameUrlCannotInheritOldAuthority() {
        assertFalse(current(actualClient = client.copy()))
        assertFalse(current(actualClient = null))
    }
    @Test fun teardownAckCannotRetireReplacementSession() {
        assertFalse(current(id = "session-B"))
        assertFalse(current(token = "token-B"))
        assertFalse(current(id = null, token = null))
    }
    @Test fun invalidLeaseNeverAuthorizesAndCredentialsAreRedacted() {
        val invalid = UI9ReceiverSessionOwner(7L, "stream", client, "session-A", "")
        assertFalse(invalid.valid)
        assertFalse(invalid.current(true, 7L, "stream", client, "session-A", ""))
        assertFalse(owner.toString().contains("token-A"))
        assertFalse(owner.toString().contains("session-A"))
    }
    @Test fun playPermissionIsSeparateFromTransportReinstallation() {
        val resume = UI9ReceiverResumeOwner("queue-A", 3L, 4L, "occ-A", true)
        assertTrue(resume.canResume("queue-A", 3L, 4L, "occ-A"))
        assertFalse(resume.canResume("queue-B", 3L, 4L, "occ-A"))
        assertFalse(resume.canResume("queue-A", 4L, 4L, "occ-A"))
        assertFalse(resume.canResume("queue-A", 3L, 5L, "occ-A"))
        assertFalse(resume.canResume("queue-A", 3L, 4L, "occ-B"))
    }
    @Test fun pausedOrUnverifiedOccurrenceNeverAutoResumes() {
        assertFalse(UI9ReceiverResumeOwner(null, 0L, 0L, "a", false).canResume(null, 0L, 0L, "a"))
        assertFalse(UI9ReceiverResumeOwner(null, 0L, 0L, null, true).canResume(null, 0L, 0L, null))
        assertFalse(UI9ReceiverResumeOwner(null, 0L, 0L, "", true).canResume(null, 0L, 0L, ""))
    }
}
