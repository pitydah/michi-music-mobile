package org.michimusic.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class GhostTrackProvenanceDiagnosticsTest {
    @Test
    fun distinguishesExactDuplicatesVariantsStagingAndPlaylistOccurrences() {
        val t1 = Track(id = "1", title = "Song", artist = "Band", filepath = "content://media/1", source = TrackSource.LOCAL, sourceId = "ms")
        val t1Dup = t1.copy()
        val tVariant = t1.copy(id = "2", filepath = "content://media/2")
        val tCue = t1.copy(id = "1", filepath = "content://media/1")
        val tStaging = Track(id = "9", title = "Fixture", artist = "Test", filepath = "content://media/9", source = TrackSource.LOCAL, sourceId = "ms")

        val report = GhostTrackProvenanceDiagnostics.diagnose(
            tracks = listOf(t1, t1Dup, tVariant, tCue, tStaging),
            relativePathsByTrackId = mapOf("9" to "Music/MPXHost/"),
            cueSegmentsByIndex = mapOf(3 to "cue-02"),
            playlistOccurrencesByIndex = emptyMap(),
        )
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.UNIQUE, report.entries[0].classification)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.EXACT_DUPLICATE, report.entries[1].classification)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.LEGITIMATE_VARIANT, report.entries[2].classification)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.LEGITIMATE_VARIANT, report.entries[3].classification)
        assertEquals(GhostTrackProvenanceDiagnostics.Classification.TEST_STAGING_ARTIFACT, report.entries[4].classification)
        assertEquals(1, report.exactDuplicateCount)
        assertEquals(2, report.legitimateVariantCount)
        assertEquals(1, report.stagingArtifactCount)
    }

    @Test
    fun preservesIntentionalPlaylistOccurrences() {
        val t = Track(id = "1", title = "Song", artist = "Band", filepath = "content://media/1", source = TrackSource.LOCAL, sourceId = "ms")
        val report = GhostTrackProvenanceDiagnostics.diagnose(
            tracks = listOf(t, t),
            playlistOccurrencesByIndex = mapOf(0 to "occ-a", 1 to "occ-b"),
        )
        assertEquals(2, report.playlistOccurrenceCount)
        assertEquals(0, report.exactDuplicateCount)
    }
}
