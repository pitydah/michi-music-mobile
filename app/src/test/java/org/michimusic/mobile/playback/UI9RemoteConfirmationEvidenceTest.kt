package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.link.dto.CurrentTrackDto
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.dto.QueueTrackDto

class UI9RemoteConfirmationEvidenceTest {
    private val request = listOf(Track(id = "a", title = "A"), Track(id = "b", title = "B"))
    private val rows = listOf(QueueTrackDto("a"), QueueTrackDto("b"))
    private val state = PlaybackStateDto(playing = true, trackId = "a", queueIndex = 0, queueId = "q1")
    private val queue = QueueDto(rows, currentIndex = 0, queueId = "q1")
    @Test fun pairedTelemetryConfirmsWhenBothAgree() {
        assertTrue(RemoteQueueConfirmation.verify(request, 0, rows, state, queue).isFullyConfirmed)
    }
    @Test fun invalidRequestedIndexCannotBeClampedToFirstTrack() {
        assertFalse(RemoteQueueConfirmation.verify(request, -1, rows, state, queue).isFullyConfirmed)
    }
    @Test fun conflictingQueueRevisionIsNeverConfirmed() {
        assertFalse(RemoteQueueConfirmation.verify(request, 0, rows, state, queue.copy(queueId = "q2")).isFullyConfirmed)
    }
    @Test fun conflictingQueueIndexIsNeverConfirmed() {
        assertFalse(RemoteQueueConfirmation.verify(request, 0, rows, state, queue.copy(currentIndex = 1)).isFullyConfirmed)
    }
    @Test fun conflictingActiveAliasesAreNeverConfirmed() {
        assertFalse(RemoteQueueConfirmation.verify(request, 0, rows, state.copy(currentTrack = CurrentTrackDto(trackId = "b")), queue).isFullyConfirmed)
    }
    @Test fun explicitPauseCannotBeConfirmedByStaleBoolean() {
        assertFalse(RemoteQueueConfirmation.verify(request, 0, rows, state.copy(state = "paused"), queue).isFullyConfirmed)
    }
}
