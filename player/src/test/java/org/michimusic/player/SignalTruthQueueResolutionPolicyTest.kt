package org.michimusic.player
import org.junit.Assert.assertEquals
import org.junit.Test
import org.michimusic.core.models.Track

class SignalTruthQueueResolutionPolicyTest {
    private fun track(owner: String, path: String) = Track(
        id="song-1", title="Song", sourceId=owner, filepath=path)
    private val local=track("", "/music/local.flac")
    private val cloud=track("cloud", "content://remote/001")
    private fun resolve(metadataTrackId: String? = "song-1", sourceId: String? = "cloud",
        token: String? = "entry-cloud", uri: String? = "content://remote/001",
        primary: List<Track> = listOf(local,cloud), fallback: List<Track> = emptyList()) =
        SignalTruthQueueResolutionPolicy.resolve("song-1",metadataTrackId,sourceId,token,
            uri, if(uri?.startsWith("file://")==true) uri.removePrefix("file://") else null,primary,fallback)
    @Test fun duplicateIdFromDifferentLibraryBindsCorrectSourceAndUri() {
        val selected = resolve()!!
        assertEquals(cloud,selected.track)
        assertEquals("entry-cloud",selected.queueEntryId)
    }
    @Test fun firstSameIdNeverOverridesExplicitUriOwner() {
        assertEquals(local, resolve(sourceId="",token="entry-local",uri="file:///music/local.flac")!!.track)
    }
    @Test fun wrongUriCannotBorrowMatchingSongAndLibrary() {
        assertEquals(null,resolve(uri="content://remote/WRONG"))
    }
    @Test fun forgedQueueTrackMetadataIsNeverPropagated() {
        val resolved=resolve(metadataTrackId="another-id")!!
        assertEquals(cloud,resolved.track)
        assertEquals(null,resolved.queueEntryId)
    }
    @Test fun noUriCannotTransportQueueOwnership() {
        assertEquals(null,resolve(uri=null,primary=listOf(cloud)))
    }
    @Test fun unknownLibraryCannotBorrowOtherOwnersEvenIfUriMatches() {
        assertEquals(null,resolve(sourceId="unknown"))
    }
    @Test fun daoFallbackUsesSameUriAndOwnerGate() {
        assertEquals(cloud,resolve(primary=emptyList(),fallback=listOf(cloud))!!.track)
        assertEquals(null,resolve(uri="content://other",primary=emptyList(),fallback=listOf(cloud)))
    }
    @Test fun ambiguousSameOwnerAndUriRejects() {
        assertEquals(null,resolve(primary=listOf(cloud,cloud)))
    }
}
