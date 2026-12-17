package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

/** Module-level regression for the OC-09 exact AIFF directory integrated in production. */
class Wave2AiffExactDirectoryModuleTest {
    private class Input(private val bytes: ByteArray) : ExtractorInput {
        private var position = 0
        private var peek = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position == bytes.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, bytes.size - position)
            bytes.copyInto(buffer, offset, position, position + count)
            position += count
            peek = position
            return count
        }
        override fun readFully(buffer: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (length > bytes.size - position) {
                if (allowEndOfInput) return false
                throw IOException("EOF")
            }
            bytes.copyInto(buffer, offset, position, position + length)
            position += length
            peek = position
            return true
        }
        override fun readFully(buffer: ByteArray, offset: Int, length: Int) =
            check(readFully(buffer, offset, length, false))
        override fun skip(length: Int): Int {
            val count = minOf(length, bytes.size - position)
            position += count
            peek = position
            return count
        }
        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length > bytes.size - position) {
                if (allowEndOfInput) return false
                throw IOException("EOF")
            }
            position += length
            peek = position
            return true
        }
        override fun skipFully(length: Int) = check(skipFully(length, false))
        override fun peek(buffer: ByteArray, offset: Int, length: Int): Int {
            if (peek == bytes.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, bytes.size - peek)
            bytes.copyInto(buffer, offset, peek, peek + count)
            peek += count
            return count
        }
        override fun peekFully(buffer: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (length > bytes.size - peek) {
                if (allowEndOfInput) return false
                throw IOException("EOF")
            }
            bytes.copyInto(buffer, offset, peek, peek + length)
            peek += length
            return true
        }
        override fun peekFully(buffer: ByteArray, offset: Int, length: Int) =
            check(peekFully(buffer, offset, length, false))
        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length > bytes.size - peek) {
                if (allowEndOfInput) return false
                throw IOException("EOF")
            }
            peek += length
            return true
        }
        override fun advancePeekPosition(length: Int) = check(advancePeekPosition(length, false))
        override fun resetPeekPosition() { peek = position }
        override fun getPeekPosition(): Long = peek.toLong()
        override fun getPosition(): Long = position.toLong()
        override fun getLength(): Long = bytes.size.toLong()
        override fun <E : Throwable> setRetryPosition(position: Long, e: E) { throw e }
        fun seekTo(target: Long) {
            require(target in 0..bytes.size.toLong())
            position = target.toInt()
            peek = position
        }
    }

    private class Output : ExtractorOutput, TrackOutput {
        var formats = mutableListOf<Format>()
        val chunks = mutableListOf<ByteArray>()
        var seekMap: SeekMap? = null
        var ended = false
        override fun track(id: Int, type: Int): TrackOutput = this
        override fun endTracks() { ended = true }
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
        override fun format(format: Format) { formats += format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buffer = ByteArray(length)
            val read = input.read(buffer, 0, length)
            if (read > 0) chunks += buffer.copyOf(read)
            return read
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            chunks += ByteArray(length).also { data.readBytes(it, 0, length) }
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = Unit
        fun pcm(): ByteArray = chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
    }

    private fun ascii(value: String) = value.toByteArray(Charsets.US_ASCII)
    private fun be16(value: Int) = byteArrayOf((value ushr 8).toByte(), value.toByte())
    private fun be32(value: Long) = ByteArray(4) { (value ushr (8 * (3 - it))).toByte() }
    private fun rate(hz: Int): ByteArray {
        val exponent = 31 - Integer.numberOfLeadingZeros(hz)
        val mantissa = BigInteger.valueOf(hz.toLong()).shiftLeft(63 - exponent)
            .toByteArray().takeLast(8).toByteArray()
        return be16(16383 + exponent) + ByteArray(8 - mantissa.size) + mantissa
    }
    private fun chunk(id: String, body: ByteArray) =
        ascii(id) + be32(body.size.toLong()) + body + ByteArray(body.size and 1)
    private fun form(kind: String, body: ByteArray) = ascii("FORM") + be32(4L + body.size) + ascii(kind) + body
    private fun comm(channels: Int, bits: Int, frames: Int, hz: Int, codec: String?) = chunk(
        "COMM", be16(channels) + be32(frames.toLong()) + be16(bits) + rate(hz) +
            (codec?.let(::ascii) ?: ByteArray(0)),
    )
    private fun ssnd(pcm: ByteArray, offset: Int = 0) =
        chunk("SSND", be32(offset.toLong()) + be32(0) + ByteArray(offset) + pcm)
    private fun fixture(
        channels: Int = 1,
        bits: Int = 16,
        frames: Int = 1800,
        hz: Int = 44100,
        codec: String? = null,
        offset: Int = 0,
        extra: ByteArray = ByteArray(0),
        raw: ByteArray = ByteArray(channels * bits / 8 * frames) { i -> (i * 31 + i / 7).toByte() },
    ): ByteArray = form(
        if (codec == null) "AIFF" else "AIFC",
        comm(channels, bits, frames, hz, codec) + ssnd(raw, offset) + extra,
    )

    private fun drain(extractor: Extractor, input: Input, collector: Output) {
        var seeks = 0
        while (true) {
            val holder = PositionHolder()
            when (extractor.read(input, holder)) {
                Extractor.RESULT_SEEK -> {
                    input.seekTo(holder.position)
                    if (++seeks > 16) error("too many internal seeks")
                }
                Extractor.RESULT_END_OF_INPUT -> return
                Extractor.RESULT_CONTINUE -> Unit
                else -> error("unexpected extractor result")
            }
        }
    }

    @Test
    fun exactAiffWindowValidatesDirectoryAndSeek() {
        val channels = 2
        val bits = 24
        val index = 44100 / 75
        val frames = index * 3 + 1
        val raw = ByteArray(frames * channels * bits / 8) { i -> (i * 17 + i / 5).toByte() }
        val file = fixture(channels, bits, frames, 44100, "sowt", 13, chunk("ANNO", byteArrayOf(1, 2, 3)), raw)
        val window = Wave2CueExactPcmWindow(1, 2)
        val proof = Wave2RawCuePreflight.inspect("aiff", window, { position, use ->
            val input = Input(file)
            input.seekTo(position)
            use(input)
        }) as Wave2RawCueGeometry.Aiff
        assertTrue(proof.validFor(window))
        assertEquals(index.toLong(), proof.bounds.first)
        assertEquals(2L * index, proof.bounds.end)

        val collector = Output()
        var confirmations = 0
        val extractor = MichiAiffCleanRoomExtractor(window, null, confirmGeometry = { confirms ->
            confirmations++
            confirms == proof
        })
        extractor.init(collector)
        val input = Input(file)
        drain(extractor, input, collector)
        assertEquals(1, confirmations)
        assertEquals(1, collector.formats.size)
        assertEquals(C.ENCODING_PCM_24BIT, collector.formats.single().pcmEncoding)
        val frameBytes = channels * bits / 8
        val start = index * frameBytes
        val end = 2 * index * frameBytes
        val expected = raw.copyOfRange(start, end) // AIFF-C sowt is already little-endian PCM
        assertArrayEquals(expected, collector.pcm())

        val target = proof.bounds.first + 5
        val us = proof.bounds.timestamp(target)
        val point = requireNotNull(collector.seekMap).getSeekPoints(us).first
        collector.chunks.clear()
        collector.formats.clear()
        extractor.seek(point.position, us)
        input.seekTo(point.position)
        drain(extractor, input, collector)
        assertArrayEquals(expected.copyOfRange(5 * frameBytes, expected.size), collector.pcm())
    }

    @Test
    fun exactAiffRejectsMalformedDirectoryWithoutPublishing() {
        val malformed = fixture(extra = comm(1, 16, 1800, 44100, null))
        val window = Wave2CueExactPcmWindow(1, 2)
        assertThrows(IOException::class.java) {
            Wave2RawCuePreflight.inspect("aiff", window, { position, use ->
                val input = Input(malformed)
                input.seekTo(position)
                use(input)
            })
        }
        var failed = 0
        var confirmed = 0
        val collector = Output()
        val extractor = MichiAiffCleanRoomExtractor(window, null, confirmGeometry = {
            confirmed++; true
        }, onExactFailure = { failed++ })
        extractor.init(collector)
        assertThrows(IOException::class.java) { drain(extractor, Input(malformed), collector) }
        assertEquals(1, failed)
        assertEquals(0, confirmed)
        assertTrue(collector.formats.isEmpty())
        assertTrue(collector.chunks.isEmpty())
    }

    @Test
    fun exactAiffRejectsNonIntegralRateAndTrailingBytes() {
        val badRate = rate(44100).also { it[9] = 1 }
        val file = form("AIFF", comm(1, 16, 1800, 44100, null) + ssnd(ByteArray(3600))) +
            byteArrayOf(1)
        val window = Wave2CueExactPcmWindow(1, 2)
        for (candidate in listOf(
            form("AIFF", chunk("COMM", be16(1) + be32(1800) + be16(16) + badRate) + ssnd(ByteArray(3600))),
            file,
        )) {
            val collector = Output()
            val extractor = MichiAiffCleanRoomExtractor(window, null)
            extractor.init(collector)
            assertThrows(IOException::class.java) { drain(extractor, Input(candidate), collector) }
            assertTrue(collector.formats.isEmpty())
        }
    }

    @Test
    fun ordinaryAiffPathRemainsAvailableWithoutExactCue() {
        val raw = ByteArray(2000) { i -> (i and 255).toByte() }
        val file = fixture(1, 16, 1000, 48000, null, raw = raw)
        val collector = Output()
        val extractor = MichiAiffCleanRoomExtractor()
        extractor.init(collector)
        drain(extractor, Input(file), collector)
        assertEquals(1, collector.formats.size)
        assertEquals(48000, collector.formats.single().sampleRate)
        assertEquals(C.ENCODING_PCM_16BIT, collector.formats.single().pcmEncoding)
        val expected = ByteArray(raw.size) { i ->
            raw[i / 2 * 2 + (1 - i % 2)]
        }
        assertArrayEquals(expected, collector.pcm())
    }
}
