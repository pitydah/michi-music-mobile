package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.QueueEntry
import org.michimusic.player.PlayerState
import org.michimusic.player.PlaybackStatus

class UI9TransportAuthorityTest {
    private val a = Track(id = "a", title = "A", filepath = "/music/a.flac", duration = 1000L)
    private val b = Track(id = "b", title = "B", filepath = "/music/b.flac", duration = 2000L)
    private val remote = PlaybackEndpoint("server", "Server", EndpointType.SERVER, isConnected = true)
    private val receiver = PlaybackEndpoint("receiver", "Receiver", EndpointType.STREAM_RECEIVER, isConnected = true)
    private fun local(track: Track = a, entry: String = "entry-a", playing: Boolean = false) = PlayerState(
        currentTrack = track, queue = listOf(track), queueIndex = 0,
        queueEntries = listOf(QueueEntry(entryId = entry, canonicalTrackId = track.id, track = track, position = 0)),
        isPlaying = playing, position = 0L, duration = track.duration,
    )

    @Test fun clearedEngineNeverResurrectsStaleMirror() {
        val stale = PlaybackSessionState(currentTrack = a, queue = listOf(a), queueIndex = 0,
            isPlaying = true, position = 800L, duration = 1000L)
        val value = resolvePlaybackPresentation(stale, PlayerState())
        assertNull(value.currentTrack)
        assertTrue(value.queue.isEmpty())
        assertEquals(-1, value.queueIndex)
        assertEquals(0L, value.duration)
        assertEquals(0L, value.position)
        assertFalse(value.canControlTransport)
    }

    @Test fun localEngineWinsWholeSnapshotIncludingZeroPositionAndDuration() {
        val stale = PlaybackSessionState(currentTrack = a, duration = 1000L, position = 500L, isPlaying = true)
        val value = resolvePlaybackPresentation(stale, local(b.copy(duration = 0L)).copy(duration = 0L))
        assertEquals("b", value.currentTrack?.id)
        assertEquals(0L, value.position)
        assertEquals(0L, value.duration)
        assertFalse(value.isPlaying)
        assertEquals(listOf(b.id), value.queue.map { it.id })
    }

    @Test fun receiverUsesDecoderSnapshotNotOldMirror() {
        val stale = PlaybackSessionState(activeEndpoint = receiver, isRemoteActive = true,
            currentTrack = a, isPlaying = true, position = 700L, duration = 1000L, queue = listOf(a), queueIndex = 0)
        val value = resolvePlaybackPresentation(stale, local(b))
        assertEquals(b, value.currentTrack)
        assertEquals(0L, value.position)
        assertEquals(2000L, value.duration)
        assertFalse(value.isPlaying)
        assertEquals(receiver, value.endpoint)
        assertTrue(value.canControlTransport)
        assertNull(resolvePlaybackPresentation(stale, PlayerState()).currentTrack)
    }

    @Test fun unavailableOrPreparingAuthorityDisablesBothSurfaces() {
        val s = PlaybackSessionState()
        assertFalse(resolvePlaybackPresentation(s.copy(currentTrack = a), null).canControlTransport)
        assertFalse(resolvePlaybackPresentation(s, local(), selectionPending = true).canControlTransport)
        assertFalse(resolvePlaybackPresentation(s, local().copy(playbackStatus = PlaybackStatus.Buffering)).canControlTransport)
        assertFalse(resolvePlaybackPresentation(s.copy(handoffState = HandoffState.REMOTE_PREPARING), local()).canControlTransport)
        val disconnected = s.copy(activeEndpoint = remote.copy(isConnected = false), isRemoteActive = true, currentTrack = a)
        assertFalse(resolvePlaybackPresentation(disconnected, local()).canControlTransport)
        assertTrue(resolvePlaybackPresentation(disconnected.copy(activeEndpoint = remote), local()).canControlTransport)
    }

    @Test fun remoteHostCannotBorrowLocalTrackOrPendingSelection() {
        val s = PlaybackSessionState(activeEndpoint = remote, isRemoteActive = true, currentTrack = b)
        val value = resolvePlaybackPresentation(s, local(), selectionPending = true)
        assertEquals(b, value.currentTrack)
        assertTrue(value.canControlTransport)
        assertNull(resolvePlaybackPresentation(s.copy(currentTrack = null), local()).currentTrack)
    }

    @Test fun dispatchRejectsEpochEndpointIdentityOccurrenceAndUnavailability() {
        val s = PlaybackSessionState()
        val shown = resolvePlaybackPresentation(s, local())
        val target = ui9TransportTarget(7, shown)
        assertNotNull(target)
        assertTrue(ui9TransportAllowed(target, 7, shown.copy(position = 400L)))
        assertFalse(ui9TransportAllowed(target, 8, shown))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(endpoint = remote)))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(currentTrack = a.copy(filepath = "/other/a.flac"))))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(occurrenceId = "new-entry")))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(transportLoading = true)))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(queueIndex = 1)))
        assertFalse(ui9TransportAllowed(null, 7, shown))
    }

    @Test fun hostLanePendingKeepsControlsReadyButOtherOperationsBlock() {
        val state = PlaybackSessionState(activeEndpoint = remote, isRemoteActive = true, currentTrack = a)
        val pending = RemoteCommandRecord(endpointId = remote.id, action = "ui9_transport_next")
        assertTrue(resolvePlaybackPresentation(state.copy(lastRemoteCommand = pending), local()).canControlTransport)
        assertFalse(resolvePlaybackPresentation(state.copy(lastRemoteCommand = pending.copy(action = "jump_queue_index")), local()).canControlTransport)
        assertFalse(resolvePlaybackPresentation(state.copy(lastRemoteCommand = pending,
            handoffState = HandoffState.REMOTE_PREPARING), local()).canControlTransport)
    }

    @Test fun toggleDirectionMustStillMatchDisplayedState() {
        val shown = resolvePlaybackPresentation(PlaybackSessionState(), local())
        val target = ui9TransportTarget(7, shown)
        assertTrue(ui9TransportAllowed(target, 7, shown, displayedPlaying = false))
        assertFalse(ui9TransportAllowed(target, 7, shown.copy(isPlaying = true), displayedPlaying = false))
        assertTrue(ui9TransportAllowed(target, 7, shown.copy(isPlaying = true)))
    }

    @Test fun interactiveCapabilitiesFollowAccreditedTargetAndRealRoutes() {
        val localShown = resolvePlaybackPresentation(PlaybackSessionState(), local())
        val localTarget = ui9TransportTarget(7, localShown)
        assertTrue(ui9TransportCapabilities(localShown, localTarget).let { it.canPlayPause && it.canNext })
        assertFalse(ui9TransportCapabilities(localShown, null).let { it.canPlayPause || it.canNext })

        // Invalid ID produces no target, even if canControlTransport remains true.
        val blank = Track("", "Blank", filepath = "/m/blank.flac", duration = 1000L)
        val blankShown = resolvePlaybackPresentation(PlaybackSessionState(), local(blank))
        assertNull(ui9TransportTarget(7, blankShown))
        assertFalse(ui9TransportCapabilities(blankShown, null).let { it.canPlayPause || it.canNext })

        // Buffering, preparing, handoff and disconnect have no target/capability.
        val pending = resolvePlaybackPresentation(PlaybackSessionState(), local().copy(playbackStatus = PlaybackStatus.Buffering))
        assertNull(ui9TransportTarget(7, pending))
        assertFalse(ui9TransportCapabilities(pending, null).canPlayPause)
        val handoff = resolvePlaybackPresentation(PlaybackSessionState(handoffState = HandoffState.REMOTE_PREPARING), local())
        assertNull(ui9TransportTarget(7, handoff))

        val disconnected = PlaybackSessionState(activeEndpoint = remote.copy(isConnected = false),
            isRemoteActive = true, currentTrack = a)
        val disconnectedShown = resolvePlaybackPresentation(disconnected, local())
        assertNull(ui9TransportTarget(7, disconnectedShown))

        // Stream receiver: phone-owned toggle available, relative skip route
        // rejects non-local output, so Next is disabled rather than faked.
        val streamState = PlaybackSessionState(activeEndpoint = receiver, isRemoteActive = true, currentTrack = b)
        val streamShown = resolvePlaybackPresentation(streamState, local(b))
        assertTrue(streamShown.isStreamReceiver)
        val streamTarget = ui9TransportTarget(7, streamShown)
        assertNotNull(streamTarget)
        val streamCaps = ui9TransportCapabilities(streamShown, streamTarget)
        assertTrue(streamCaps.canPlayPause)
        assertFalse(streamCaps.canNext)

        // Remote host supports both host commands; queue length is irrelevant
        // (repeat/shuffle/duplicate occurrences stay engine decisions).
        val remoteState = PlaybackSessionState(activeEndpoint = remote, isRemoteActive = true, currentTrack = b,
            queue = listOf(b), queueIndex = 0)
        val remoteShown = resolvePlaybackPresentation(remoteState, null)
        val remoteCaps = ui9TransportCapabilities(remoteShown, ui9TransportTarget(7, remoteShown))
        assertTrue(remoteCaps.canPlayPause && remoteCaps.canNext)
    }

    @Test fun localOccurrenceEvidenceIsRequiredForTargetCapabilitiesAndClock() {
        val session = PlaybackSessionState()
        val missing = resolvePlaybackPresentation(session, local().copy(queueEntries = emptyList()), sessionEpoch = 7)
        assertNull(missing.occurrenceId)
        assertNull(ui9TransportTarget(7, missing))
        assertFalse(ui9TransportCapabilities(missing, null).let { it.canPlayPause || it.canNext })
        assertEquals(UI9OperationalKind.AUTHORITY_UNAVAILABLE, missing.operationalState.kind)
        assertFalse(ui9BuildPlaybackCapture(7, session, missing).temporalValid)

        val blankEntry = local().copy(queueEntries = listOf(QueueEntry(entryId = "  ", track = a)))
        val blankShown = resolvePlaybackPresentation(session, blankEntry, sessionEpoch = 7)
        assertNull(blankShown.occurrenceId)
        assertNull(ui9TransportTarget(7, blankShown))
        assertFalse(ui9BuildPlaybackCapture(7, session, blankShown).temporalValid)

        val mismatchedFile = local().copy(
            currentTrack = a.copy(size = 999L),
            queue = listOf(a.copy(size = 999L)),
            queueEntries = listOf(QueueEntry(entryId = "entry-a", track = a)),
        )
        val mismatchShown = resolvePlaybackPresentation(session, mismatchedFile, sessionEpoch = 7)
        assertNull(mismatchShown.occurrenceId)
        assertNull(ui9TransportTarget(7, mismatchShown))
        assertFalse(ui9BuildPlaybackCapture(7, session, mismatchShown).temporalValid)

        val emptyQueue = local().copy(queue = emptyList(), queueEntries = emptyList(), queueIndex = 0)
        assertNull(ui9TransportTarget(7, resolvePlaybackPresentation(session, emptyQueue, sessionEpoch = 7)))

        val staleMirror = resolvePlaybackPresentation(PlaybackSessionState(currentTrack = a, queue = listOf(a), queueIndex = 0), null, sessionEpoch = 7)
        assertNull(ui9TransportTarget(7, staleMirror))
        assertFalse(ui9TransportCapabilities(staleMirror, null).canPlayPause)

        val valid = resolvePlaybackPresentation(session, local(), sessionEpoch = 7)
        val target = ui9TransportTarget(7, valid)
        assertNotNull(target)
        assertEquals("entry-a", target?.occurrence)
        assertTrue(ui9TransportCapabilities(valid, target).let { it.canPlayPause && it.canNext })
        assertTrue(ui9TransportActionAuthorized(valid, target, UI9TransportAction.PLAY_PAUSE))
        assertTrue(ui9TransportActionAuthorized(valid, target, UI9TransportAction.NEXT))
        assertTrue(ui9BuildPlaybackCapture(7, session, valid).temporalValid)
    }

    @Test fun streamReceiverToggleRequiresOccurrenceAndNeverAuthorizesNext() {
        val streamState = PlaybackSessionState(
            activeEndpoint = receiver, isRemoteActive = true, currentTrack = b,
            queue = listOf(b), queueIndex = 0, position = 12_000L, duration = 2_000L,
        )
        val valid = resolvePlaybackPresentation(streamState, local(b), sessionEpoch = 7)
        val target = ui9TransportTarget(7, valid)
        assertNotNull(target)
        assertEquals("entry-a", target?.occurrence)
        val caps = ui9TransportCapabilities(valid, target)
        assertTrue(caps.canPlayPause)
        assertFalse(caps.canNext)
        assertTrue(ui9TransportActionAuthorized(valid, target, UI9TransportAction.PLAY_PAUSE))
        assertFalse(ui9TransportActionAuthorized(valid, target, UI9TransportAction.NEXT))

        val noOccurrence = resolvePlaybackPresentation(
            streamState, local(b).copy(queueEntries = emptyList()), sessionEpoch = 7,
        )
        assertNull(noOccurrence.occurrenceId)
        assertNull(ui9TransportTarget(7, noOccurrence))
        assertFalse(ui9TransportCapabilities(noOccurrence, null).canPlayPause)
        assertFalse(ui9TransportActionAuthorized(noOccurrence, target, UI9TransportAction.PLAY_PAUSE))
        assertFalse(ui9TransportActionAuthorized(valid, target, UI9TransportAction.NEXT))
    }

    @Test fun queueChangeWithSameTrackAndIndexInvalidatesTargetBinding() {
        val session = PlaybackSessionState()
        val shown = resolvePlaybackPresentation(session, local(), sessionEpoch = 7)
        val target = ui9TransportTarget(7, shown)!!
        val extra = b
        val changedLocal = local().copy(
            queue = listOf(a, extra),
            queueEntries = listOf(
                QueueEntry(entryId = "entry-a", track = a),
                QueueEntry(entryId = "entry-b", track = extra),
            ),
        )
        val changed = resolvePlaybackPresentation(session, changedLocal, sessionEpoch = 7)
        val changedTarget = ui9TransportTarget(7, changed)!!
        assertEquals(target.identity, changedTarget.identity)
        assertEquals(target.index, changedTarget.index)
        assertEquals(target.occurrence, changedTarget.occurrence)
        assertNotEquals(target, changedTarget)
        assertFalse(ui9TransportAllowed(target, 7, changed))
        assertTrue(ui9TransportAllowed(changedTarget, 7, changed))
        assertTrue(ui9TransportCapabilities(changed, changedTarget).canNext)
    }

    @Test fun remoteHostTargetBindsOccurrenceRevisionGenerationAndFileEvidence() {
        val remoteBase = PlaybackSessionState(
            activeEndpoint = remote, isRemoteActive = true, currentTrack = b,
            isPlaying = true, position = 42_000L, duration = 200_000L,
            queue = listOf(b), queueIndex = 0,
            queueItemIds = listOf("remote-occ"), remoteQueueId = "q1",
            remoteServerBootId = "boot", remotePlaybackGeneration = 3L,
        )
        val shown = resolvePlaybackPresentation(remoteBase, null, sessionEpoch = 7)
        val target = ui9TransportTarget(7, shown)
        assertNotNull(target)
        assertEquals("remote-occ", target?.occurrence)
        assertTrue(ui9TransportCapabilities(shown, target).let { it.canPlayPause && it.canNext })
        assertTrue(ui9TransportAllowed(target, 7, shown.copy(position = 50_000L)))

        val occurrenceChanged = resolvePlaybackPresentation(
            remoteBase.copy(queueItemIds = listOf("remote-occ-2")), null, sessionEpoch = 7,
        )
        val occurrenceTarget = ui9TransportTarget(7, occurrenceChanged)
        assertNotEquals(target, occurrenceTarget)
        assertFalse(ui9TransportAllowed(target, 7, occurrenceChanged))

        val generationChanged = resolvePlaybackPresentation(
            remoteBase.copy(remotePlaybackGeneration = 4L), null, sessionEpoch = 7,
        )
        assertNotEquals(target, ui9TransportTarget(7, generationChanged))
        assertFalse(ui9TransportAllowed(target, 7, generationChanged))

        val revision = org.michimusic.link.dto.UI9QueueRevision(
            "boot", "q1", 0L, listOf("remote-occ"), listOf(b.id),
        )
        val withRevision = remoteBase.copy(ui9QueueRevision = revision)
        val revisionShown = resolvePlaybackPresentation(withRevision, null, sessionEpoch = 7)
        val revisionTarget = ui9TransportTarget(7, revisionShown)
        assertNotNull(revisionTarget)
        val nextRevision = revision.copy(version = 1L)
        val nextShown = resolvePlaybackPresentation(withRevision.copy(ui9QueueRevision = nextRevision), null, sessionEpoch = 7)
        assertNotEquals(revisionTarget, ui9TransportTarget(7, nextShown))
        assertFalse(ui9TransportAllowed(revisionTarget, 7, nextShown))

        val replacedFile = remoteBase.copy(
            currentTrack = b.copy(size = 999L),
            queue = listOf(b.copy(size = 999L)),
        )
        val replacedShown = resolvePlaybackPresentation(replacedFile, null, sessionEpoch = 7)
        val replacedTarget = ui9TransportTarget(7, replacedShown)
        assertNotNull(replacedTarget)
        assertNotEquals(target, replacedTarget)
        assertFalse(ui9TransportAllowed(target, 7, replacedShown))
    }

}
