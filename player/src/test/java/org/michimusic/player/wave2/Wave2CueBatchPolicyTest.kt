package org.michimusic.player.wave2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CueBatchPolicyTest {
    private val first = Wave2CueBatchPolicy.VerifiedClip(
        mediaId = "song/" + Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile("physical-1", "", 120_000L),
            "album.flac", 1, 0L, 60_000L),
        queueEntryId = "q1", physicalTrackId = "physical-1", sourceId = "",
        sourceUri = "content://media/external/audio/1", trackNumber = 1,
        startMs = 0L, endMs = 60_000L,
    )
    private val second = Wave2CueBatchPolicy.VerifiedClip(
        mediaId = "song/" + Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile("physical-1", "", 120_000L),
            "album.flac", 2, 60_000L, 120_000L),
        queueEntryId = "q2", physicalTrackId = "physical-1", sourceId = "",
        sourceUri = "content://media/external/audio/1", trackNumber = 2,
        startMs = 60_000L, endMs = 120_000L,
    )
    private val original = listOf(first, second)
    private val ids get() = original.map { it.mediaId }
    private fun valid(rows: List<Wave2CueBatchPolicy.VerifiedClip> = original,
        request: List<String> = ids) = Wave2CueBatchPolicy.acceptsWholeProgram(request, rows)

    @Test fun validTwoSegmentAlbumIsAtomic() = assertTrue(valid())
    @Test fun oneClipAloneIsPermittedAsFreshSet() = assertTrue(valid(listOf(first), listOf(first.mediaId)))
    @Test fun droppedSegmentFailsClosed() = assertFalse(valid(listOf(first)))
    @Test fun reorderedSegmentsFailsClosed() = assertFalse(valid(original.reversed()))
    @Test fun duplicateMediaIdsCannotPretendToBeTwoClips() = assertFalse(valid(request = listOf(first.mediaId, first.mediaId)))
    @Test fun duplicateQueueOccurrenceFailsClosed() = assertFalse(valid(listOf(first, second.copy(queueEntryId = "q1"))))
    @Test fun lostQueueOccurrenceFailsClosed() = assertFalse(valid(listOf(first, second.copy(queueEntryId = ""))))
    @Test fun malformedQueueOccurrenceFailsClosed() = assertFalse(valid(listOf(first, second.copy(queueEntryId = "q\n2"))))
    @Test fun wrongLibraryOwnerFailsClosed() = assertFalse(valid(listOf(first, second.copy(sourceId = "remote"))))
    @Test fun changedPhysicalTrackSameUriFailsClosed() = assertFalse(valid(listOf(first, second.copy(physicalTrackId = "p2"))))
    @Test fun clippedGapCannotShiftConfirmedProgram() = assertFalse(valid(listOf(first, second.copy(startMs = 70_000L))))
    @Test fun clippedOverlapCannotShiftConfirmedProgram() = assertFalse(valid(listOf(first, second.copy(startMs = 50_000L))))
    @Test fun decreasingTrackNumbersFailClosed() = assertFalse(valid(listOf(first, second.copy(trackNumber = 1))))
    @Test fun invalidTimeRangeFailsClosed() = assertFalse(valid(listOf(first, second.copy(endMs = 59_000L))))
    @Test fun mediaIdsMustMatchExactlyEvenForValidClips() = assertFalse(valid(request = ids.reversed()))
    @Test fun mixedPhysicalAndCueRejectsWholeRequest() = assertFalse(valid(request = listOf(first.mediaId, "song/normal")))
    @Test fun malformedCueReservedNamespaceCannotUseSongFallback() {
        assertTrue(Wave2CueBatchPolicy.containsReservedCue(listOf("song/cue-v1-malformed")))
        assertFalse(Wave2CueBatchPolicy.isCanonicalRequest(listOf("song/cue-v1-malformed")))
    }
    @Test fun nestedContextualCueRejected() =
        assertFalse(Wave2CueBatchPolicy.isCanonicalRequest(listOf("album/x/${first.mediaId}")))
    @Test fun URIReappearingAfterAnotherFileIsRejected() {
        val middle = second.copy(
            mediaId = "song/" + Wave2CueProgram.mediaIdFor(
                Wave2CueProgram.OwnedFile("physical-2", "", 80_000L),
                "other.flac", 3, 0, 80_000L),
            queueEntryId = "q3", physicalTrackId = "physical-2",
            sourceUri = "content://media/external/audio/2", trackNumber = 3,
            startMs = 0L, endMs = 80_000L,
        )
        val last = second.copy(queueEntryId = "q4", trackNumber = 4)
        val rows = listOf(first, middle, last)
        assertFalse(valid(rows, rows.map { it.mediaId }))
    }
    @Test fun distinctPhysicalFilesWithSingleLibraryOwnerAreAllowed() {
        val next = second.copy(
            mediaId = "song/" + Wave2CueProgram.mediaIdFor(
                Wave2CueProgram.OwnedFile("physical-2", "", 80_000L),
                "other.flac", 2, 0, 80_000L),
            physicalTrackId = "physical-2", sourceUri = "content://media/external/audio/2",
            startMs = 0L, endMs = 80_000L,
        )
        val rows = listOf(first, next)
        assertTrue(valid(rows, rows.map { it.mediaId }))
    }
}
