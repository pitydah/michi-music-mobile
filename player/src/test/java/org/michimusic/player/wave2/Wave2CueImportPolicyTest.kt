package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class Wave2CueImportPolicyTest {
    private val single = """FILE "Album.flac" WAVE
      TRACK 01 AUDIO
        TITLE "Prelude"
        INDEX 01 00:00:00
      TRACK 02 AUDIO
        TITLE "Finale"
        INDEX 01 02:00:00
    """.trimIndent()

    @Test fun acceptsExactLocalDisplayNameAndClips() {
        val r = Wave2CueImportPolicy.preview(single, "Album.flac", 240_000L)!!
        assertEquals(2, r.trackCount)
        assertEquals("Prelude", r.firstTitle)
    }
    @Test fun rejectsMismatchedDisplayName() {
        assertTrue(Wave2CueImportPolicy.preview(single, "Other.flac", 240_000L) == null)
    }
    @Test fun rejectsCaseFoldedNameWithoutProviderProof() {
        assertTrue(Wave2CueImportPolicy.preview(single, "album.flac", 240_000L) == null)
    }
    @Test fun rejectsTraversalFileFromCue() {
        val unsafe = single.replace("Album.flac", "../Album.flac")
        assertTrue(Wave2CueImportPolicy.preview(unsafe, "Album.flac", 240_000L) == null)
    }
    @Test fun rejectsTwoFileCueWithoutSeparateOwners() {
        val two = single + "\nFILE \"Disc2.flac\" WAVE\nTRACK 03 AUDIO\nINDEX 01 00:00:00\n"
        assertTrue(Wave2CueImportPolicy.preview(two, "Album.flac", 240_000L) == null)
    }
    @Test fun rejectsSegmentsBeyondObservedPhysicalDuration() {
        assertTrue(Wave2CueImportPolicy.preview(single, "Album.flac", 10_000L) == null)
    }
    @Test fun rejectsBlankOrPathBasedDisplayName() {
        assertTrue(Wave2CueImportPolicy.preview(single, "../Album.flac", 240_000L) == null)
        assertTrue(Wave2CueImportPolicy.preview(single, "", 240_000L) == null)
    }
    @Test fun enforcesHardPayloadLimit() {
        assertTrue(Wave2CueImportPolicy.preview(single + " " .repeat(256_001), "Album.flac", 240_000L) == null)
    }
    @Test fun ownerRequiresExactSourceTrackAndPath() {
        fun same(id: String?, source: String?, path: String?, duration: Long?) =
            Wave2CueImportPolicy.sameOwner("physical-1", "saf1", "content://audio/1", 240_000L,
                id, source, path, duration)
        assertTrue(same("physical-1", "saf1", "content://audio/1", 240_000L))
        assertFalse(same("physical-1", "saf2", "content://audio/1", 240_000L))
        assertFalse(same("physical-1", "saf1", "content://audio/2", 240_000L))
        assertFalse(same("virtual", "saf1", "content://audio/1", 240_000L))
        assertFalse(same("physical-1", "saf1", "content://audio/1", 100_000L))
    }
}
