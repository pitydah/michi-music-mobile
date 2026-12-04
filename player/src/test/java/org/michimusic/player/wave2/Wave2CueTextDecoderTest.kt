package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CueTextDecoderTest {
    private val cue = """PERFORMER "Michi QA"
FILE "Disc_A.flac" WAVE
  TRACK 01 AUDIO
    TITLE "Pista A"
    INDEX 01 00:00:00
FILE "Disc_B.flac" WAVE
  TRACK 02 AUDIO
    TITLE "Pista B"
    INDEX 00 00:00:00
    INDEX 01 00:00:05
"""

    @Test fun utf8NoBomAndWithBomParseTwoAuthorizedFileReferences() {
        for (bytes in listOf(cue.toByteArray(Charsets.UTF_8),
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + cue.toByteArray())) {
            val text = Wave2CueTextDecoder.decodeStrict(bytes)
            assertNotNull(text)
            val program = Wave2CueSheetParser.parse(text!!)
            assertEquals(2, program.tracks.size)
            assertEquals(listOf("Disc_A.flac", "Disc_B.flac"), program.tracks.map { it.sourceFile })
            assertEquals(5L, program.tracks[1].index01Frames)
        }
    }

    @Test fun utf16LittleAndBigEndianWithBomParse() {
        val encodings = listOf(
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + cue.toByteArray(Charsets.UTF_16LE),
            byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + cue.toByteArray(Charsets.UTF_16BE),
        )
        encodings.forEach { bytes ->
            val text = Wave2CueTextDecoder.decodeStrict(bytes)
            assertEquals(cue, text)
            assertEquals(2, Wave2CueSheetParser.parse(text!!).tracks.size)
        }
    }

    @Test fun corruptUtf8AndUnpairedUtf16SurrogatesFailClosed() {
        assertNull(Wave2CueTextDecoder.decodeStrict(byteArrayOf(0xC3.toByte(), 0x28)))
        // BOM UTF-16LE followed by a high surrogate without its low surrogate.
        assertNull(Wave2CueTextDecoder.decodeStrict(
            byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0xD8.toByte())))
        assertNull(Wave2CueTextDecoder.decodeStrict(byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
    }

    @Test fun oversizedNulAndEmbeddedBomFailClosed() {
        assertNull(Wave2CueTextDecoder.decodeStrict(ByteArray(Wave2CueTextDecoder.MAX_BYTES + 1) { 'a'.code.toByte() }))
        assertNull(Wave2CueTextDecoder.decodeStrict("FILE \u0000evil".toByteArray()))
        assertNull(Wave2CueTextDecoder.decodeStrict("FILE \uFEFFhidden".toByteArray()))
        assertNull(Wave2CueTextDecoder.decodeStrict(ByteArray(0)))
    }

    @Test fun pathTraversalStillRejectedByDownstreamCueParser() {
        val unsafe = "FILE \"../secret.flac\" WAVE\n TRACK 01 AUDIO\n INDEX 01 00:00:00\n"
        val decoded = Wave2CueTextDecoder.decodeStrict(unsafe.toByteArray())
        assertNotNull(decoded)
        val result = runCatching { Wave2CueSheetParser.parse(decoded!!) }
        assertTrue(result.isFailure)
    }
}
