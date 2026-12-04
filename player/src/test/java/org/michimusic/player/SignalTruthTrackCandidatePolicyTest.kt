package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.Track

class SignalTruthTrackCandidatePolicyTest {
    private fun item(id: String, source: String, file: String): Track =
        Track(id = id, title = "Test", sourceId = source, filepath = file)

    @Test fun uniqueLegacyIdIsAccepted() {
        val local = item("7", "", "/music/test.flac")
        assertEquals(local, SignalTruthTrackCandidatePolicy.choose(listOf(local), null))
    }

    @Test fun identicalIdsResolveOnlyUsingActualMediaUri() {
        val local = item("7", "", "/music/local.flac")
        val server = item("7", "server-x", "content://media/source-x")
        assertEquals(local, SignalTruthTrackCandidatePolicy.choose(
            listOf(server,local), "file:///music/local.flac"))
        assertEquals(server, SignalTruthTrackCandidatePolicy.choose(
            listOf(local,server), "content://media/source-x"))
    }

    @Test fun ambiguousIdWithoutUriIsNotSelected() {
        val a = item("7", "", "/music/a.flac")
        val b = item("7", "server", "/music/b.flac")
        assertNull(SignalTruthTrackCandidatePolicy.choose(listOf(a,b), null))
        assertNull(SignalTruthTrackCandidatePolicy.choose(listOf(a,b), "unknown://file"))
    }

    @Test fun singleIdWithMismatchedPlaybackUriIsRejected() {
        val local = item("7", "", "/music/a.flac")
        assertNull(SignalTruthTrackCandidatePolicy.choose(
            listOf(local), "file:///music/different.flac", "/music/different.flac"))
    }

    @Test fun encodedFileUriCanMatchDecodedAndroidPath() {
        val local = item("7", "", "/music/My Song.flac")
        val server = item("7", "remote", "content://other")
        assertEquals(local, SignalTruthTrackCandidatePolicy.choose(
            listOf(server, local), "file:///music/My%20Song.flac", "/music/My Song.flac"))
    }

    @Test fun duplicateUriRemainsAmbiguous() {
        val a = item("7", "", "/music/dup.flac")
        val b = item("7", "saf", "/music/dup.flac")
        assertNull(SignalTruthTrackCandidatePolicy.choose(listOf(a,b), "file:///music/dup.flac"))
    }

    @Test fun daoFallbackUriMustMatchTheActualMediaItem() {
        val candidate = item("7", "remote", "content://device/correct")
        assertNull(SignalTruthTrackCandidatePolicy.chooseWithFallback(
            emptyList(), listOf(candidate), "content://device/other"))
        assertEquals(candidate, SignalTruthTrackCandidatePolicy.chooseWithFallback(
            emptyList(), listOf(candidate), "content://device/correct"))
    }

    @Test fun fallbackAmbiguityFailsClosedEvenWhenTrackIdIsUnique() {
        val first = item("7", "serverA", "content://device/same")
        val second = item("7", "serverB", "content://device/same")
        assertNull(SignalTruthTrackCandidatePolicy.chooseWithFallback(
            emptyList(), listOf(first, second), "content://device/same"))
    }

    @Test fun primaryMismatchNeverBorrowsRemoteDaoEvidence() {
        val local = item("7", "", "file:///local/a")
        val remote = item("7", "remote", "content://remote/valid")
        assertNull(SignalTruthTrackCandidatePolicy.chooseWithFallback(
            listOf(local), listOf(remote), "content://remote/valid"))
    }

    @Test fun emptyCandidatesDoNotProduceOwner() {
        assertNull(SignalTruthTrackCandidatePolicy.choose(emptyList(), "file:///a.flac"))
    }
}
