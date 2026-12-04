package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CueSessionReceiptTest {
    private val owner = Wave2CueSessionReceipt.ObservedOwner(
        trackId = "physical-8", sourceId = "", sourceUri = "content://media/external/audio/8",
        durationMs = 240_000L, local = true,
    )
    private val claim = Wave2CueSessionReceipt.Claim(
        virtualId = Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile(owner.trackId, owner.sourceId, owner.durationMs),
            "album.flac", 2, 30_000L, 60_000L,
        ),
        physicalTrackId = owner.trackId, sourceId = owner.sourceId,
        cueFile = "album.flac", cueTrackNumber = 2, sourceUri = owner.sourceUri,
        startMs = 30_000L, endMs = 60_000L, queueEntryId = "unique-queue-row",
    )
    private fun permitted(c: Wave2CueSessionReceipt.Claim = claim,
        o: Wave2CueSessionReceipt.ObservedOwner = owner) = Wave2CueSessionReceipt.authorized(c, o)

    @Test fun exactOwnerAndClipReceiptAccepted() = assertTrue(permitted())
    @Test fun differentLibraryNeverBorrowsAnotherOwner() =
        assertFalse(permitted(o = owner.copy(sourceId = "other-library")))
    @Test fun remoteOrSyncedNeverBecomesLocal() = assertFalse(permitted(o = owner.copy(local = false)))
    @Test fun forgedPhysicalTrackIdRejected() = assertFalse(permitted(c = claim.copy(physicalTrackId = "other")))
    @Test fun changedPhysicalUriRejected() =
        assertFalse(permitted(o = owner.copy(sourceUri = "content://media/external/audio/99")))
    @Test fun alteredStartCannotUseOldVirtualId() =
        assertFalse(permitted(c = claim.copy(startMs = 31_000L)))
    @Test fun alteredEndCannotUseOldVirtualId() =
        assertFalse(permitted(c = claim.copy(endMs = 59_000L)))
    @Test fun clipBeyondObservedFileRejected() =
        assertFalse(permitted(o = owner.copy(durationMs = 59_000L)))
    @Test fun staleUnknownObservedDurationRejected() =
        assertFalse(permitted(o = owner.copy(durationMs = 0L)))
    @Test fun emptyQueueTokenIsNotEvidence() =
        assertFalse(permitted(c = claim.copy(queueEntryId = "")))
    @Test fun malformedQueueTokenIsNotEvidence() =
        assertFalse(permitted(c = claim.copy(queueEntryId = "abc\nX")))
    @Test fun virtualTrackMustHaveVerifiedCueFormat() =
        assertFalse(permitted(c = claim.copy(virtualId = "song/physical-8")))
    @Test fun cueFileTraversalRejected() =
        assertFalse(permitted(c = claim.copy(cueFile = "../album.flac")))
    @Test fun clipOrderMustBeStrict() =
        assertFalse(permitted(c = claim.copy(endMs = claim.startMs)))
    @Test fun physicalPathNeverOpensHttpOrRelative() {
        listOf("https://host/audio.flac", "http://host/a", "a.flac", "file:relative", "", "//server/share",
            "content:///noAuthority", "bad\npath").forEach { path ->
            assertFalse(Wave2CueSessionReceipt.allowedLocalPath(path))
        }
    }
    @Test fun explicitLocalUrisAreAllowed() {
        listOf("content://media/external/audio/8", "content://com.example.document/track/8",
            "/storage/emulated/0/Music/file.flac", "file:///storage/emulated/0/file.flac").forEach {
            assertTrue(Wave2CueSessionReceipt.allowedLocalPath(it))
        }
    }
    @Test fun mediaIdIsDeterministicWithoutPrivateSourceIdDisclosure() {
        assertEquals(claim.virtualId, Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile(owner.trackId, owner.sourceId, owner.durationMs),
            claim.cueFile, claim.cueTrackNumber, claim.startMs, claim.endMs))
        assertFalse(claim.virtualId.contains(owner.trackId))
    }
}
