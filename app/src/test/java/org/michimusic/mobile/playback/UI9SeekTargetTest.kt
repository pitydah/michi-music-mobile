package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track
import org.michimusic.player.PlayerState

class UI9SeekTargetTest {
    private val track = Track(id = "a", title = "A", filepath = "content://a")
    private fun local(entry: String = "entry", current: Track = track) = PlayerState(
        currentTrack = current, duration = 1000L, queue = listOf(current), queueIndex = 0,
        queueEntries = listOf(QueueEntry(entryId = entry, canonicalTrackId = current.id, track = current, position = 0)),
    )
    @Test fun localStampChangesWithOccurrenceFileOrSession() {
        val session = PlaybackSessionState()
        val expected = ui9SeekTarget(1, session, local())!!
        assertEquals(expected, ui9SeekTarget(1, session, local()))
        assertNotEquals(expected, ui9SeekTarget(1, session, local(entry = "new")))
        assertNotEquals(expected, ui9SeekTarget(1, session, local(current = track.copy(filepath = "content://b"))))
        assertNotEquals(expected, ui9SeekTarget(2, session, local()))
    }
    @Test fun finalSecondsMapToExactDurationWithoutRoundingOvershoot() {
        val target = ui9SeekTarget(1, PlaybackSessionState(), local().copy(duration = 123456789L))!!
        assertEquals(123456789L, target.positionForSeconds(123456789L / 1000f))
        assertNull(target.positionForSeconds(Float.NaN))
        assertNull(target.positionForSeconds(-1f))
    }
    @Test fun incompleteLocalTimelineDoesNotAuthorizeSeek() {
        assertNull(ui9SeekTarget(1, PlaybackSessionState(), local().copy(queueEntries = emptyList())))
        assertNull(ui9SeekTarget(1, PlaybackSessionState(), local().copy(duration = 0)))
        assertNull(ui9SeekTarget(1, PlaybackSessionState(), local().copy(currentTrack = track.copy(filepath = "content://other"))))
    }
    @Test fun remoteStampCannotSurviveTrackIndexOrEndpointChange() {
        val endpoint = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = true)
        val session = PlaybackSessionState(activeEndpoint = endpoint, isRemoteActive = true,
            currentTrack = track, duration = 1000L, queue = listOf(track, track), queueIndex = 0)
        val expected = ui9SeekTarget(1, session, null)!!
        assertNotEquals(expected, ui9SeekTarget(1, session.copy(queueIndex = 1), null))
        assertNotEquals(expected, ui9SeekTarget(1, session.copy(activeEndpoint = endpoint.copy(id = "other")), null))
        assertNull(ui9SeekTarget(1, session.copy(activeEndpoint = endpoint.copy(isConnected = false)), null))
        assertNull(ui9SeekTarget(1, session.copy(currentTrack = track.copy(id = "b")), null))
        assertNull(ui9SeekTarget(1, session.copy(queue = emptyList(), queueIndex = -1), null))
        val omittedUri = session.copy(currentTrack = track.copy(filepath = ""))
        val remoteStamp = ui9SeekTarget(1, omittedUri, null)!!
        assertNotEquals(remoteStamp, ui9SeekTarget(1, omittedUri.copy(queue = listOf(track.copy(filepath = "content://other"), track)), null))
    }
    @Test fun versionedSeekStampChangesOnAbaOrOccurrenceReplacement() {
        val endpoint = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = true)
        val rev = org.michimusic.link.dto.UI9QueueRevision("boot", "q", 0, listOf("one", "two"), listOf("a", "a"))
        val session = PlaybackSessionState(activeEndpoint = endpoint, isRemoteActive = true,
            currentTrack = track, duration = 1000L, queue = listOf(track, track), queueIndex = 1, ui9QueueRevision = rev)
        val target = requireNotNull(ui9SeekTarget(1, session, null))
        assertEquals("two", target.occurrence)
        assertNotEquals(target, ui9SeekTarget(1, session.copy(ui9QueueRevision = rev.copy(version = 1)), null))
        assertNotEquals(target, ui9SeekTarget(1, session.copy(ui9QueueRevision = rev.copy(itemIds = listOf("one", "new"))), null))
        assertNotEquals(target, ui9SeekTarget(1, session.copy(ui9QueueRevision = null), null))
        assertNull(ui9SeekTarget(1, session.copy(ui9QueueRevision = rev.copy(itemIds = listOf("one", "one"))), null))
    }

}
