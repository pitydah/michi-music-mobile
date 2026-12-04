package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CueProgramTest {
    private fun cue(source: String) = Wave2CueSheetParser.parse(source.trimIndent())
    private fun files(vararg entries: Pair<String, Wave2CueProgram.OwnedFile>) = mapOf(*entries)
    private fun owner(id: String, ms: Long = 600_000L, source: String = "local") =
        Wave2CueProgram.OwnedFile(id, source, ms)
    private fun fails(block: () -> Any?) = assertTrue(runCatching(block).exceptionOrNull() is IllegalArgumentException)

    @Test fun singleFileClipsShareExactBoundaryAndRetainLastFileTail() {
        val c = cue("""
            TITLE "Album"
            FILE "full.flac" WAVE
            TRACK 01 AUDIO
            TITLE "A"
            INDEX 01 00:00:00
            TRACK 02 AUDIO
            TITLE "B"
            INDEX 01 01:03:01
            TRACK 03 AUDIO
            INDEX 01 03:00:00
        """)
        val s = Wave2CueProgram.plan(c, files("full.flac" to owner("full", 240_000L)))
        assertEquals(3, s.size)
        assertEquals(0L, s[0].startMs)
        assertEquals(63_013L, s[0].endMs)
        assertEquals(s[0].endMs, s[1].startMs)
        assertEquals(s[1].endMs, s[2].startMs)
        assertEquals(240_000L, s.last().endMs)
        assertEquals("B", s[1].title)
    }

    @Test fun multiFileUsesEachOwnedDurationAndDoesNotLeakOtherFile() {
        val c = cue("""
            FILE "a.flac" WAVE
            TRACK 01 AUDIO
            INDEX 01 00:00:00
            FILE "b.flac" WAVE
            TRACK 02 AUDIO
            INDEX 01 00:00:00
        """)
        val s = Wave2CueProgram.plan(c, files("a.flac" to owner("A", 90_000), "b.flac" to owner("B", 54_000)))
        assertEquals(90_000L, s[0].endMs)
        assertEquals(0L, s[1].startMs)
        assertEquals(54_000L, s[1].endMs)
        assertTrue(s[0].mediaId != s[1].mediaId)
    }

    @Test fun noUnknownDurationOrHiddenFileMapping() {
        val c = cue("FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00")
        fails { Wave2CueProgram.plan(c, emptyMap()) }
        fails { Wave2CueProgram.plan(c, files("a.flac" to owner("a", 0))) }
        fails { Wave2CueProgram.plan(c, files("a.flac" to owner("a"), "unused.flac" to owner("b"))) }
    }

    @Test fun rejectsMixedLibrariesEvenIfAllFilesExist() {
        val c = cue("""
            FILE "a.flac" WAVE
            TRACK 01 AUDIO
            INDEX 01 00:00:00
            FILE "b.flac" WAVE
            TRACK 02 AUDIO
            INDEX 01 00:00:00
        """)
        fails { Wave2CueProgram.plan(c, files("a.flac" to owner("a", source="lib-A"), "b.flac" to owner("b", source="lib-B"))) }
    }

    @Test fun clippedPositionMustStayInsideKnownFile() {
        val c = cue("FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 09:59:00")
        fails { Wave2CueProgram.plan(c, files("a.flac" to owner("a", 10_000))) }
    }

    @Test fun durationAndIdentityChangeWhenCueBoundaryChanges() {
        val a = cue("FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nINDEX 01 01:00:00")
        val b = cue("FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nINDEX 01 01:01:00")
        val x = Wave2CueProgram.plan(a, files("a.flac" to owner("row-1")))
        val y = Wave2CueProgram.plan(b, files("a.flac" to owner("row-1")))
        assertTrue(x[0].mediaId != y[0].mediaId)
        assertTrue(x[0].mediaId != x[1].mediaId)
        assertEquals(x, Wave2CueProgram.plan(a, files("a.flac" to owner("row-1"))))
        assertFalse(x[0].mediaId.contains('/'))
    }

    @Test fun index00NeverRedefinesAudibleTrackStart() {
        val c = cue("FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nINDEX 00 02:58:00\nINDEX 01 03:00:00")
        val s = Wave2CueProgram.plan(c, files("a.flac" to owner("a")))
        assertEquals(180_000L, s[0].endMs)
        assertEquals(180_000L, s[1].startMs)
    }

    @Test fun maliciousOutOfOrderProgramIsRejectedWithoutFileIO() {
        val tracks = listOf(
            Wave2CueSheetParser.CueTrack(2,"a.flac",null,null,0),
            Wave2CueSheetParser.CueTrack(1,"a.flac",null,null,75),
        )
        fails { Wave2CueProgram.plan(Wave2CueSheetParser.Result(tracks,null,null), files("a.flac" to owner("a"))) }
    }
    @Test fun repeatedFileAfterAnotherFileDoesNotOverlapItsOwnTail() {
        val c = cue("""
            FILE "a.flac" WAVE
            TRACK 01 AUDIO
            INDEX 01 00:00:00
            FILE "b.flac" WAVE
            TRACK 02 AUDIO
            INDEX 01 00:00:00
            FILE "a.flac" WAVE
            TRACK 03 AUDIO
            INDEX 01 01:00:00
        """)
        fails { Wave2CueProgram.plan(c, files(
            "a.flac" to owner("A", 180_000L), "b.flac" to owner("B", 75_000L),
        )) }
    }

    @Test fun contiguousFileTracksRemainAccepted() {
        val c = cue("""
            FILE "a.flac" WAVE
            TRACK 01 AUDIO
            INDEX 01 00:00:00
            TRACK 02 AUDIO
            INDEX 01 00:10:00
            FILE "b.flac" WAVE
            TRACK 03 AUDIO
            INDEX 01 00:00:00
        """)
        val segments = Wave2CueProgram.plan(c, files(
            "a.flac" to owner("A", 18_000L), "b.flac" to owner("B", 20_000L),
        ))
        assertEquals(3, segments.size)
        assertEquals(10_000L, segments[0].endMs)
        assertEquals(18_000L, segments[1].endMs)
    }

    @Test fun invalidCueMediaIdsNeverPassVirtualOwnerCheck() {
        assertFalse(Wave2CueProgram.isCueMediaId("cue-v1-0000-1"))
        assertFalse(Wave2CueProgram.isCueMediaId("cue-v1-" + "f".repeat(32) + "-0"))
        assertFalse(Wave2CueProgram.isCueMediaId("cue-v1-" + "f".repeat(32) + "-100"))
    }

}
