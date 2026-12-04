package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Track

class SignalTruthPlayableMediaIdPolicyTest {
    @Test fun rawPlayerControllerIdWithUriIsResolved() = assertEquals(
        "local_1001", SignalTruthPlayableMediaIdPolicy.resolve("local_1001", true, null))

    @Test fun mediaLibrarySongIdIsResolved() = assertEquals(
        "local_1001", SignalTruthPlayableMediaIdPolicy.resolve("song/local_1001", true, "local_1001"))

    @Test fun nestedAlbumSongIdIsResolved() = assertEquals(
        "song-7", SignalTruthPlayableMediaIdPolicy.resolve("album/a/song/song-7", true, "song-7"))

    @Test fun playlistSongIdIsResolved() = assertEquals(
        "s-8", SignalTruthPlayableMediaIdPolicy.resolve("playlist/x/song/s-8", true, "s-8"))

    @Test fun rawIdWithoutPlayableUriIsNotAccepted() = assertNull(
        SignalTruthPlayableMediaIdPolicy.resolve("local_1001", false, null))

    @Test fun encodedIdWithoutUriIsNotAccepted() = assertNull(
        SignalTruthPlayableMediaIdPolicy.resolve("song/local_1001", false, "local_1001"))

    @Test fun structuredNavigationIdIsNotAccepted() = assertNull(
        SignalTruthPlayableMediaIdPolicy.resolve("album/abc", true, null))

    @Test fun rootAndCollectionIdsAreNotAccepted() {
        for (id in listOf("__ROOT__", "albums", "songs", "queue", "song", "smart_top_tracks")) {
            assertNull(SignalTruthPlayableMediaIdPolicy.resolve(id, true, null))
        }
    }

    @Test fun blankIdAndMalformedSongIdFailClosed() {
        assertNull(SignalTruthPlayableMediaIdPolicy.resolve("", true, null))
        assertNull(SignalTruthPlayableMediaIdPolicy.resolve(null, true, null))
        assertNull(SignalTruthPlayableMediaIdPolicy.resolve("song/", true, null))
    }

    @Test fun rawQueueIdPlusUriChoosesCorrectLibrary() {
        val id = SignalTruthPlayableMediaIdPolicy.resolve("42", true, null)!!
        val local = Track(id = "42", title = "Local", sourceId = "", filepath = "/local/a.flac")
        val remote = Track(id = "42", title = "Server", sourceId = "srv", filepath = "content://srv/b")
        assertEquals(remote, SignalTruthTrackCandidatePolicy.choose(
            listOf(local, remote).filter { it.id == id }, "content://srv/b"))
    }

    @Test fun rawQueueIdWithUnknownUriDoesNotBorrowAnotherLibrary() {
        val id = SignalTruthPlayableMediaIdPolicy.resolve("42", true, null)!!
        val only = Track(id = "42", title = "Wrong", sourceId = "srv", filepath = "content://srv/old")
        assertNull(SignalTruthTrackCandidatePolicy.choose(listOf(only).filter { it.id == id }, "content://srv/new"))
    }

    @Test fun navigationIdNeverReachesMetadataChooser() {
        val id = SignalTruthPlayableMediaIdPolicy.resolve("album/all", true, null)
        assertNull(id)
    }

    @Test fun rawRemoteTrackIdRemainsCandidateOnly() = assertEquals(
        "remote-a", SignalTruthPlayableMediaIdPolicy.resolve("remote-a", true, null))
}
