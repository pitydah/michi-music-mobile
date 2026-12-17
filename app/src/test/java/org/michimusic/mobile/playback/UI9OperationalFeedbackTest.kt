package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.QueueEntry
import org.michimusic.mobile.ui.components.miniPlayerStableModel
import org.michimusic.mobile.ui.components.mpxProgressFraction
import org.michimusic.core.models.Track
import org.michimusic.link.dto.UI9QueueRevision
import org.michimusic.player.PlaybackStatus
import org.michimusic.player.PlayerState

class UI9OperationalFeedbackTest {
    private val track = Track("t1", "Song", "Artist", duration = 200_000L)
    private val remoteConnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = true)
    private val stateWithTrack = PlaybackSessionState(currentTrack = track, isPlaying = true, position = 10_000, duration = 200_000)
    private val trackKey = ui9TrackContentKey(track)
    private fun localState(occurrence: String? = "occ") = PlayerState(
        currentTrack = track, duration = 200_000, queue = listOf(track), queueIndex = 0,
        queueEntries = listOf(org.michimusic.core.models.QueueEntry(entryId = occurrence.orEmpty(), track = track)),
    )
    private fun localOutcome(
        epoch: Long = 1,
        endpointId: String = "local_phone",
        operation: UI9TransportAction = UI9TransportAction.NEXT,
        sequence: Long = 4,
        queueIntent: String? = "q",
        occurrence: String? = "occ",
        result: UI9CommandObservation = UI9CommandObservation.REJECTED,
        eventKey: String = "k",
    ) = UI9LocalTransportOutcome(epoch, endpointId, operation, sequence, queueIntent, occurrence,
        result, eventKey, trackKey = trackKey)

    @Test fun disconnectedWinsOnlyWithRealDisconnectEvidence() {
        val disconnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = false)
        val remote = resolvePlaybackPresentation(stateWithTrack.copy(activeEndpoint = disconnected, isRemoteActive = true), null, sessionEpoch = 1)
        assertEquals(UI9OperationalKind.DISCONNECTED, remote.operationalState.kind)
        assertEquals(UI9OperationalGlyph.DISCONNECTED, remote.operationalState.glyph)

        // Preparing handoff is not disconnection even when target/canControl are unavailable.
        val preparing = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true, handoffState = HandoffState.REMOTE_PREPARING),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.HANDOFF_PREPARING, preparing.operationalState.kind)
        assertEquals(UI9OperationalGlyph.CLOCK, preparing.operationalState.glyph)
    }

    @Test fun authorityPendingPriorityAndTypedFailureOrder() {
        val selection = resolvePlaybackPresentation(stateWithTrack, PlayerState(currentTrack = track, duration = 200_000),
            selectionPending = true, sessionEpoch = 1)
        assertEquals(UI9OperationalKind.SELECTION_PREPARING, selection.operationalState.kind)

        val buffering = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true,
                lastRemoteCommand = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next", status = RemoteCommandStatus.PENDING)),
            PlayerState(currentTrack = track, playbackStatus = PlaybackStatus.Buffering),
            sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_PENDING, buffering.operationalState.kind)

        val rejected = resolvePlaybackPresentation(
            stateWithTrack.copy(ui9LocalTransportOutcome = localOutcome()),
            localState(), sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_REJECTED, rejected.operationalState.kind)
        assertEquals(UI9OperationalGlyph.ALERT, rejected.operationalState.glyph)
        assertEquals(UI9TransportAction.NEXT, rejected.operationalState.action)

        // Pending dominates an older rejected outcome.
        val pendingDominates = resolvePlaybackPresentation(
            stateWithTrack.copy(ui9LocalTransportOutcome = localOutcome()),
            localState().copy(playbackStatus = PlaybackStatus.Preparing),
            sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.BUFFERING, pendingDominates.operationalState.kind)

        // A stale epoch outcome is not presented as the current failure.
        val staleEpoch = resolvePlaybackPresentation(
            stateWithTrack.copy(ui9LocalTransportOutcome = localOutcome(epoch = 9)),
            localState(), sessionEpoch = 1,
        )
        assertTrue(staleEpoch.operationalState.kind == UI9OperationalKind.NONE)
    }

    @Test fun disconnectedDominatesPendingCommand() {
        val disconnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = false)
        val pending = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next",
            status = RemoteCommandStatus.PENDING)
        val value = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = disconnected, isRemoteActive = true, lastRemoteCommand = pending),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.DISCONNECTED, value.operationalState.kind)
    }

    @Test fun authorityUnavailableIsNeutralAlertNotDisconnected() {
        val noLocal = resolvePlaybackPresentation(stateWithTrack.copy(activeEndpoint = PlaybackEndpoint.LocalPhone), null, sessionEpoch = 1)
        assertEquals(UI9OperationalKind.AUTHORITY_UNAVAILABLE, noLocal.operationalState.kind)
        assertTrue(noLocal.operationalState.glyph == UI9OperationalGlyph.ALERT)
    }

    @Test fun remoteStatusMapsAcceptedToUnknownAndRejectedToRejected() {
        val accepted = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true,
                lastRemoteCommand = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next", status = RemoteCommandStatus.ACCEPTED)),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_UNKNOWN, accepted.operationalState.kind)
        val rejected = resolvePlaybackPresentation(
            stateWithTrack.copy(activeEndpoint = remoteConnected, isRemoteActive = true,
                lastRemoteCommand = RemoteCommandRecord(endpointId = "host", epoch = 1, action = "ui9_transport_next", status = RemoteCommandStatus.REJECTED)),
            null, sessionEpoch = 1,
        )
        assertEquals(UI9OperationalKind.COMMAND_REJECTED, rejected.operationalState.kind)
    }

    @Test fun visualNoticeMappingSeparatesHapticAndTokens() {
        assertEquals(UI9VisualNoticeKind.UNVERIFIED_NEXT,
            ui9VisualNoticeKind(UI9TransportOrigin.MINI_PLAYER, UI9TransportAction.NEXT, UI9CommandObservation.UNKNOWN))
        assertEquals(UI9VisualNoticeKind.REJECTED_TOGGLE,
            ui9VisualNoticeKind(UI9TransportOrigin.MINI_PLAYER, UI9TransportAction.PLAY_PAUSE, UI9CommandObservation.REJECTED))
        assertEquals(UI9VisualNoticeKind.UNVERIFIED_REMOTE,
            ui9VisualNoticeKind(UI9TransportOrigin.OTHER, UI9TransportAction.NEXT, UI9CommandObservation.UNKNOWN))
    }

    @Test fun playbackCaptureKeepsRemoteEvidenceAndRejectsIncoherentQueueVector() {
        val queue = listOf(track, track.copy(id = "t2"))
        val remote = PlaybackSessionState(
            activeEndpoint = remoteConnected, isRemoteActive = true, currentTrack = track,
            isPlaying = true, position = 42_000, duration = 200_000,
            queue = queue, queueIndex = 0, queueItemIds = listOf("item-a", "item-b"),
            remoteQueueId = "q1", remoteServerBootId = "boot", remoteQueueVersionKnown = true,
            remoteQueueVersion = 0, remotePlaybackGeneration = 3,
        )
        val presentation = resolvePlaybackPresentation(remote, null, sessionEpoch = 7)
        val capture = ui9BuildPlaybackCapture(7, remote, presentation)
        assertTrue(capture.temporalValid)
        assertTrue(capture.identityKey.contains("item-a"))
        assertTrue(capture.identityKey.contains("boot"))
        val changedBoot = remote.copy(remoteServerBootId = "boot-2")
        val capture2 = ui9BuildPlaybackCapture(7, changedBoot, resolvePlaybackPresentation(changedBoot, null, sessionEpoch = 7))
        assertTrue(capture.identityKey != capture2.identityKey)

        val incoherent = remote.copy(queueItemIds = listOf("item-a"))
        val bad = ui9BuildPlaybackCapture(7, incoherent, resolvePlaybackPresentation(incoherent, null, sessionEpoch = 7))
        assertFalse(bad.temporalValid)

        val local = PlaybackSessionState(currentTrack = track, position = 1000, duration = 200_000)
        val localPlayer = PlayerState(
            currentTrack = track, queue = listOf(track),
            queueEntries = listOf(QueueEntry("local-occ", track)), queueIndex = 0,
            position = 1000, duration = 200_000,
        )
        val localCapture = ui9BuildPlaybackCapture(1, local, resolvePlaybackPresentation(local, localPlayer, sessionEpoch = 1))
        assertTrue(localCapture.temporalValid)
    }

    private fun remoteState(
        queue: List<Track> = listOf(track, track.copy(id = "t2")),
        index: Int = 0,
        itemIds: List<String> = listOf("item-a", "item-b"),
        versionKnown: Boolean = true,
        version: Long = 0L,
        boot: String = "boot",
        queueId: String = "q1",
        generation: Long = 3L,
        revision: UI9QueueRevision? = null,
        current: Track = track,
        degraded: Boolean = false,
    ) = PlaybackSessionState(
        activeEndpoint = remoteConnected, isRemoteActive = true, currentTrack = current,
        isPlaying = true, position = 42_000, duration = 200_000,
        queue = queue, queueIndex = index, queueItemIds = itemIds,
        queueDegraded = degraded,
        remoteQueueId = queueId, remoteServerBootId = boot,
        remoteQueueVersionKnown = versionKnown, remoteQueueVersion = version,
        remotePlaybackGeneration = generation, ui9QueueRevision = revision,
    )

    private fun captureOf(state: PlaybackSessionState, epoch: Long = 7): UI9PlaybackCapture {
        val presentation = resolvePlaybackPresentation(state, null, sessionEpoch = epoch)
        return ui9BuildPlaybackCapture(epoch, state, presentation)
    }

    @Test fun remoteTemporalEvidenceRequiresCoherentQueueOccurrenceAndKeepsZeroVersion() {
        val valid = captureOf(remoteState())
        assertTrue(valid.temporalValid)
        assertTrue(valid.identityKey.contains("versionKnown=true"))
        assertTrue(valid.identityKey.contains("version=0"))
        assertTrue(valid.identityKey.contains("occurrence=item-a"))
        assertTrue(valid.identityKey.contains("boot=boot"))
        assertEquals("item-a", ui9TemporalEvidence(7, remoteState(), resolvePlaybackPresentation(remoteState(), null, sessionEpoch = 7)).occurrence)

        // Empty queue, duplicate ids and out-of-range index never accredit time.
        assertFalse(captureOf(remoteState(queue = emptyList(), index = 0, itemIds = emptyList())).temporalValid)
        assertFalse(captureOf(remoteState(itemIds = listOf("item-a", "item-a"))).temporalValid)
        assertFalse(captureOf(remoteState(index = 4)).temporalValid)
        assertFalse(captureOf(remoteState(itemIds = listOf("item-a"))).temporalValid)
        assertFalse(captureOf(remoteState(itemIds = listOf("item-a", ""))).temporalValid)

        // Known zero version stays distinct from unknown version.
        val unknownVersion = captureOf(remoteState(versionKnown = false, version = 0L))
        assertTrue(unknownVersion.temporalValid)
        assertTrue(unknownVersion.identityKey.contains("versionKnown=false"))
        assertTrue(unknownVersion.identityKey != valid.identityKey)

        // Owner, boot, generation and occurrence changes create new identities.
        val boot2 = captureOf(remoteState(boot = "boot-2"))
        assertTrue(boot2.identityKey != valid.identityKey)
        val gen2 = captureOf(remoteState(generation = 4L))
        assertTrue(gen2.identityKey != valid.identityKey)
        val otherOccurrence = captureOf(remoteState(
            queue = listOf(track, track), itemIds = listOf("item-a", "item-b"), index = 1, current = track,
        ))
        assertTrue(otherOccurrence.temporalValid)
        assertTrue(otherOccurrence.identityKey != valid.identityKey)
        assertTrue(otherOccurrence.identityKey.contains("occurrence=item-b"))

        // A producer revision is authoritative when aligned; contradictory
        // revision evidence degrades instead of borrowing stale ids.
        val rev = UI9QueueRevision("boot", "q1", 0, listOf("item-a", "item-b"), listOf("t1", "t2"))
        val withRevision = captureOf(remoteState(revision = rev))
        assertTrue(withRevision.temporalValid)
        assertTrue(withRevision.identityKey.contains("revision=boot:q1:0:2"))
        val contradiction = UI9QueueRevision("boot", "q1", 0, listOf("item-a"), listOf("t1"))
        assertFalse(captureOf(remoteState(revision = contradiction)).temporalValid)
        assertFalse(captureOf(remoteState(queue = emptyList(), current = track, index = 0)).temporalValid)
    }

    @Test fun streamReceiverUsesPhoneClockWithoutRemoteQueueEvidence() {
        val streamEndpoint = PlaybackEndpoint("receiver", "Stream", EndpointType.STREAM_RECEIVER, isConnected = true)
        val localState = PlayerState(
            currentTrack = track, queue = listOf(track), queueIndex = 0,
            queueEntries = listOf(QueueEntry("stream-occ", track)),
            isPlaying = true, position = 12_000L, duration = 200_000L, playbackStatus = PlaybackStatus.Playing,
        )
        val session = PlaybackSessionState(
            activeEndpoint = streamEndpoint, isRemoteActive = true, currentTrack = track,
            queue = emptyList(), queueIndex = 0, queueItemIds = emptyList(),
            position = 12_000L, duration = 200_000L,
        )
        val presentation = resolvePlaybackPresentation(session, localState, sessionEpoch = 3)
        assertTrue(presentation.isStreamReceiver)
        val capture = ui9BuildPlaybackCapture(3, session, presentation)
        assertTrue(capture.temporalValid)
        assertTrue(capture.identityKey.contains("authority=STREAM_RECEIVER"))
        assertTrue(capture.identityKey.contains("occurrence=stream-occ"))
        assertFalse(capture.identityKey.contains("queueAligned"))

        // Same track on a different local occurrence must invalidate the identity.
        val secondEntry = localState.copy(queueEntries = listOf(QueueEntry("stream-occ-2", track)))
        val second = ui9BuildPlaybackCapture(3, session,
            resolvePlaybackPresentation(session, secondEntry, sessionEpoch = 3))
        assertTrue(second.temporalValid)
        assertTrue(second.identityKey != capture.identityKey)
    }

    @Test fun localOutcomeIsInvalidatedByOccurrenceQueueIntentOwnerAndConfirmation() {
        val outcome = localOutcome(queueIntent = "q", occurrence = "occ")
        val live = stateWithTrack
        val shown = resolvePlaybackPresentation(live.copy(ui9LocalTransportOutcome = outcome), localState(),
            sessionEpoch = 1, queueIntent = "q", validateQueueIntent = true)
        assertEquals(UI9OperationalKind.COMMAND_REJECTED, shown.operationalState.kind)

        // Same endpoint+epoch but different occurrence/track/queue intent is stale.
        val otherOccurrence = localState().copy(
            queueEntries = listOf(QueueEntry("other", track)), queue = listOf(track), queueIndex = 0)
        assertTrue(resolvePlaybackPresentation(live.copy(ui9LocalTransportOutcome = outcome), otherOccurrence,
            sessionEpoch = 1, queueIntent = "q", validateQueueIntent = true).operationalState.kind == UI9OperationalKind.NONE)
        val otherTrack = localState().copy(currentTrack = track.copy(id = "t2"),
            queue = listOf(track.copy(id = "t2")), queueEntries = listOf(QueueEntry("occ", track.copy(id = "t2"))))
        assertTrue(resolvePlaybackPresentation(live.copy(ui9LocalTransportOutcome = outcome), otherTrack,
            sessionEpoch = 1, queueIntent = "q", validateQueueIntent = true).operationalState.kind == UI9OperationalKind.NONE)
        assertTrue(resolvePlaybackPresentation(live.copy(ui9LocalTransportOutcome = outcome), localState(),
            sessionEpoch = 1, queueIntent = "q-new", validateQueueIntent = true).operationalState.kind == UI9OperationalKind.NONE)
        assertTrue(resolvePlaybackPresentation(live.copy(ui9LocalTransportOutcome = outcome), localState(),
            sessionEpoch = 2, queueIntent = "q", validateQueueIntent = true).operationalState.kind == UI9OperationalKind.NONE)
        assertTrue(resolvePlaybackPresentation(live.copy(ui9LocalTransportOutcome = outcome), localState(),
            sessionEpoch = 1, queueIntent = "q", validateQueueIntent = true,
        ).operationalState.eventKey == outcome.eventKey)
    }

    @Test fun invalidTrackIdDisablesTransportWithNeutralAuthorityState() {
        val invalid = Track("", "No id", "Artist", duration = 1000L)
        val local = PlayerState(currentTrack = invalid, queue = listOf(invalid), queueIndex = 0,
            queueEntries = listOf(QueueEntry("e", invalid)), position = 100L, duration = 1000L)
        val presentation = resolvePlaybackPresentation(PlaybackSessionState(), local, sessionEpoch = 1)
        assertNotNull(presentation.currentTrack)
        assertTrue(presentation.canControlTransport)
        assertNull(ui9TransportTarget(1, presentation))
        assertEquals(UI9OperationalKind.AUTHORITY_UNAVAILABLE, presentation.operationalState.kind)
        assertEquals(UI9OperationalGlyph.ALERT, presentation.operationalState.glyph)
    }


    @Test fun repeatedRemoteOccurrenceAndDisconnectedSampleStayHonest() {
        val repeat = remoteState(
            queue = listOf(track), index = 0, itemIds = listOf("only-item"), version = 0L,
        )
        val capture = captureOf(repeat)
        assertTrue(capture.temporalValid)
        assertTrue(capture.identityKey.contains("occurrence=only-item"))
        val presentationZero = resolvePlaybackPresentation(
            repeat.copy(position = 0L), null, sessionEpoch = 7,
        )
        assertEquals(0f, mpxProgressFraction(0L, 200_000L))
        assertTrue(ui9BuildPlaybackCapture(7, repeat.copy(position = 0L), presentationZero).temporalValid)

        // Disconnection keeps the accredited sample frozen and marks it stale.
        val disconnected = PlaybackEndpoint("host", "Host", EndpointType.SERVER, isConnected = false)
        val off = repeat.copy(activeEndpoint = disconnected)
        val offPresentation = resolvePlaybackPresentation(off, null, sessionEpoch = 7)
        val offCapture = ui9BuildPlaybackCapture(7, off, offPresentation)
        assertTrue(offCapture.temporalValid)
        assertTrue(offCapture.stale)
        assertEquals(UI9OperationalKind.DISCONNECTED, offPresentation.operationalState.kind)

        // Incoherent capture never exposes temporal data nor transport capability.
        val incoherent = ui9BuildPlaybackCapture(7, repeat, resolvePlaybackPresentation(repeat, null, sessionEpoch = 7),
            forceTemporalInvalid = true, coherent = false)
        assertFalse(incoherent.temporalValid)
        val model = miniPlayerStableModel(incoherent)
        assertNull(model.transportTarget)
        assertFalse(model.canPlayPause)
        assertFalse(model.canNext)
        assertEquals(UI9OperationalKind.AUTHORITY_UNAVAILABLE, model.operational.kind)
        assertEquals(UI9OperationalGlyph.ALERT, model.operational.glyph)
    }

    @Test fun remoteRevisionAndItemVectorMustAgreeInExactOrder() {
        val revision = UI9QueueRevision(
            "boot", "q1", 0L,
            listOf("item-a", "item-b"), listOf("t1", "t2"),
        )
        val both = captureOf(remoteState(revision = revision))
        assertTrue(both.temporalValid)
        assertTrue(both.identityKey.contains("occurrence=item-a"))
        assertTrue(both.identityKey.contains("revision=boot:q1:0:2"))
        val revisionOnly = captureOf(remoteState(revision = revision, itemIds = emptyList()))
        assertTrue(revisionOnly.temporalValid)
        assertTrue(revisionOnly.identityKey.contains("occurrence=item-a"))

        // Neighbor mismatch, order mismatch, length mismatch, duplicates and blank
        // entries are contradictions even when the current item still matches.
        for (conflicting in listOf(
            listOf("item-a", "item-c"),
            listOf("item-b", "item-a"),
            listOf("item-a"),
            listOf("item-a", "item-a"),
            listOf("item-a", ""),
        )) {
            val bad = captureOf(remoteState(revision = revision, itemIds = conflicting))
            assertFalse("conflict must degrade: $conflicting", bad.temporalValid)
            assertTrue(bad.identityKey.contains("accredited=false"))
            assertTrue(bad.identityKey.contains("conflict=true"))
        }

        val invalidRevision = captureOf(remoteState(
            revision = revision.copy(itemIds = listOf("item-a", "item-a")),
            itemIds = listOf("item-a", "item-b"),
        ))
        assertFalse(invalidRevision.temporalValid)
        assertFalse(captureOf(remoteState(revision = revision, queueId = "q2")).temporalValid)
        assertFalse(captureOf(remoteState(revision = revision, boot = "boot-2")).temporalValid)
        assertFalse(captureOf(remoteState(revision = revision, version = 1L)).temporalValid)
        assertFalse(captureOf(remoteState(revision = revision, degraded = true)).temporalValid)
    }

    @Test fun remoteFileEvidenceMismatchDegradesOccurrenceInsteadOfBorrowingIdentity() {
        val changedFile = track.copy(size = 999L)
        val state = PlaybackSessionState(
            activeEndpoint = remoteConnected, isRemoteActive = true, currentTrack = track,
            isPlaying = true, position = 42_000L, duration = 200_000L,
            queue = listOf(changedFile), queueIndex = 0,
            queueItemIds = listOf("item-a"), remoteQueueId = "q1", remoteServerBootId = "boot",
            remotePlaybackGeneration = 3L,
        )
        val presentation = resolvePlaybackPresentation(state, null, sessionEpoch = 7)
        assertNull(presentation.occurrenceId)
        val capture = ui9BuildPlaybackCapture(7, state, presentation)
        assertFalse(capture.temporalValid)
        assertFalse(capture.identityKey.contains("occurrence=item-a"))
    }

    @Test fun remoteTargetIsInvalidatedByOccurrenceRevisionGenerationAndFileEvidence() {
        val revision = UI9QueueRevision(
            "boot", "q1", 0L,
            listOf("item-a", "item-b"), listOf("t1", "t2"),
        )
        val base = remoteState(revision = revision)
        val epoch = 7L
        val shown = resolvePlaybackPresentation(base, null, sessionEpoch = epoch)
        val target = ui9TransportTarget(epoch, shown)
        assertNotNull(target)
        assertEquals("item-a", target?.occurrence)
        assertTrue(ui9TransportAllowed(target, epoch,
            resolvePlaybackPresentation(base.copy(position = 60_000L), null, sessionEpoch = epoch)))

        val reorderedRevision = revision.copy(itemIds = listOf("item-b", "item-a"))
        val reordered = base.copy(
            ui9QueueRevision = reorderedRevision,
            queueItemIds = listOf("item-b", "item-a"),
        )
        val reorderedShown = resolvePlaybackPresentation(reordered, null, sessionEpoch = epoch)
        assertNotEquals(target, ui9TransportTarget(epoch, reorderedShown))
        assertFalse(ui9TransportAllowed(target, epoch, reorderedShown))

        val nextVersion = revision.copy(version = 1L)
        val versioned = base.copy(ui9QueueRevision = nextVersion, remoteQueueVersion = 1L)
        val versionedShown = resolvePlaybackPresentation(versioned, null, sessionEpoch = epoch)
        assertNotEquals(target, ui9TransportTarget(epoch, versionedShown))
        assertFalse(ui9TransportAllowed(target, epoch, versionedShown))

        val nextGeneration = base.copy(remotePlaybackGeneration = 4L)
        val generationShown = resolvePlaybackPresentation(nextGeneration, null, sessionEpoch = epoch)
        assertNotEquals(target, ui9TransportTarget(epoch, generationShown))
        assertFalse(ui9TransportAllowed(target, epoch, generationShown))

        val changedFile = track.copy(size = 999L)
        val fileChanged = base.copy(
            currentTrack = changedFile,
            queue = listOf(changedFile, changedFile.copy(id = "t2")),
        )
        val fileShown = resolvePlaybackPresentation(fileChanged, null, sessionEpoch = epoch)
        assertEquals("item-a", fileShown.occurrenceId)
        assertNotEquals(target, ui9TransportTarget(epoch, fileShown))
        assertFalse(ui9TransportAllowed(target, epoch, fileShown))

        // Positive control: a valid new occurrence can still progress.
        val positive = captureOf(reordered)
        assertTrue(positive.temporalValid)
        assertTrue(positive.identityKey.contains("occurrence=item-b"))
    }

    @Test fun localDuplicateTrackOccurrencesHaveDistinctTemporalIdentity() {
        val same = Track("dup", "Same", "Artist", duration = 100_000L)
        val session = PlaybackSessionState()
        val local0 = PlayerState(
            currentTrack = same, queue = listOf(same, same), queueIndex = 0,
            queueEntries = listOf(QueueEntry("e1", same), QueueEntry("e2", same)),
            position = 1_000L, duration = 100_000L,
        )
        val local1 = local0.copy(queueIndex = 1)
        val p0 = resolvePlaybackPresentation(session, local0, sessionEpoch = 2)
        val p1 = resolvePlaybackPresentation(session, local1, sessionEpoch = 2)
        val c0 = ui9BuildPlaybackCapture(2, session, p0)
        val c1 = ui9BuildPlaybackCapture(2, session, p1)
        assertTrue(c0.temporalValid && c1.temporalValid)
        assertTrue(c0.identityKey != c1.identityKey)
        assertTrue(c0.identityKey.contains("occurrence=e1"))
        assertTrue(c1.identityKey.contains("occurrence=e2"))
    }

}
