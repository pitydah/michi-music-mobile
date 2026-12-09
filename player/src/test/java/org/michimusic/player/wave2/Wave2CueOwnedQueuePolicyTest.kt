package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class Wave2CueOwnedQueuePolicyTest {
    private fun assertNull(actual: Any?) = assertFalse(actual != null)
    private val cue = """
        FILE "Disc 1.flac" WAVE
        TRACK 01 AUDIO
        TITLE "One"
        INDEX 01 00:00:00
        TRACK 02 AUDIO
        TITLE "Two"
        INDEX 01 02:00:00
        FILE "Disc 2.flac" WAVE
        TRACK 03 AUDIO
        TITLE "Three"
        INDEX 01 00:00:00
        TRACK 04 AUDIO
        TITLE "Four"
        INDEX 01 03:00:00
    """.trimIndent()
    private val a = row("Disc 1.flac", "id-1", "content://music/a", 400_000)
    private val b = row("Disc 2.flac", "id-2", "content://music/b", 500_000)
    private fun row(name: String, id: String, uri: String, duration: Long, source: String="") =
        Wave2CueOwnedQueuePolicy.Candidate(name,id,source,uri,duration,true)
    private fun resolve(text: String = cue, candidates: List<Wave2CueOwnedQueuePolicy.Candidate> = listOf(a,b),
        anchor: Wave2CueOwnedQueuePolicy.Candidate = a) = Wave2CueOwnedQueuePolicy.preview(text,candidates,anchor)

    @Test fun acceptsTwoPhysicalFilesFromOneLocalQueue() {
        val value = resolve()!!
        assertEquals(4,value.trackCount)
        assertEquals(listOf("Disc 1.flac","Disc 2.flac"),value.files.keys.toList())
        assertEquals("One",value.firstTitle)
    }
    @Test fun allowsRepeatedQueueOccurrenceOfExactSameRow() {
        assertTrue(resolve(candidates=listOf(a,a,b)) != null)
    }
    @Test fun alsoAcceptsSinglePhysicalFile() {
        val one = "FILE \"Disc 1.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00"
        assertEquals(1,resolve(one,listOf(a),a)?.trackCount)
    }
    @Test fun refusesMissingSecondFileRatherThanPartialProgram() {
        assertNull(resolve(candidates=listOf(a)))
    }
    @Test fun refusesDuplicateBasenameForDifferentUris() {
        assertNull(resolve(candidates=listOf(a,a.copy(sourceUri="content://music/other",trackId="other"),b)))
    }
    @Test fun refusesForeignLibraryOwner() {
        assertNull(resolve(candidates=listOf(a,b.copy(sourceId="remote-library"))))
    }
    @Test fun refusesCueFileBasenameResolvingToAnotherRowWhileAnchorExcluded() {
        assertNull(resolve(anchor=row("Outside.flac","c","content://music/c",100_000),
            candidates=listOf(a,b,row("Outside.flac","c","content://music/c",100_000))))
    }
    @Test fun refusesDifferentPhysicalUrisWithSameRowIdentity() {
        assertNull(resolve(candidates=listOf(a,b.copy(trackId=a.trackId))))
    }
    @Test fun refusesDuplicateUriUnderTwoNames() {
        assertNull(resolve(candidates=listOf(a,b.copy(sourceUri=a.sourceUri))))
    }
    @Test fun refusesRemoteTrackEvenIfNameMatches() {
        assertNull(resolve(candidates=listOf(a,b.copy(local=false))))
    }
    @Test fun refusesUntrustedHttpUri() {
        assertNull(resolve(candidates=listOf(a,b.copy(sourceUri="https://example.invalid/b"))))
    }
    @Test fun refusesVirtualTrackAsPhysicalOwner() {
        assertNull(resolve(candidates=listOf(a,b.copy(trackId="cue-v1-fake"))))
    }
    @Test fun refusesSameNameWithDifferentCase() {
        assertNull(resolve(candidates=listOf(a,b.copy(displayName="disc 2.flac"))))
    }
    @Test fun refusesCuePathTraversalEvenIfQueueContainsMatchingName() {
        val modified = cue.replace("Disc 2.flac", "sub/Disc 2.flac")
        assertNull(resolve(modified,listOf(a,b.copy(displayName="sub/Disc 2.flac"))))
    }
    @Test fun refusesFileReappearingAfterDifferentFile() {
        val modified=cue + "\nFILE \"Disc 1.flac\" WAVE\nTRACK 05 AUDIO\nINDEX 01 00:00:00"
        assertNull(resolve(modified))
    }
    @Test fun refusesOutOfBoundsClipDuration() {
        assertNull(resolve(candidates=listOf(a.copy(durationMs=20_000),b),anchor=a.copy(durationMs=20_000)))
    }
    @Test fun refusesQueueBeyondBoundInsteadOfReadingUnboundedUriNames() {
        assertNull(resolve(candidates=List(129) { a }))
    }
    @Test fun refusesCuePayloadOverHardLimit() {
        assertNull(resolve(text=cue+" ".repeat(Wave2CueImportPolicy.MAX_CUE_BYTES)))
    }
    @Test fun refusesUnselectedOrStaleAnchorOwner() {
        assertNull(resolve(anchor=a.copy(sourceUri="content://music/stale")))
    }
    @Test fun refusesMissingLocalAuthority() {
        assertNull(resolve(anchor=a.copy(local=false),candidates=listOf(a.copy(local=false),b)))
    }
}
