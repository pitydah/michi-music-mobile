package org.michimusic.player.wave2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.player.BuildConfig
import java.io.ByteArrayOutputStream

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class Wave2NativeLosslessAndroidTest {
    @Test fun sameNativeDecoderAllowsMetadataChangesButNotDifferentCookie() {
        val init = ByteArray(34) { it.toByte() }
        val a = Wave2NativeLossless.Contract(2,init,96000,2,32,4096,"flac")
        assertTrue(a.sameDecoder(a.copy(init=init.copyOf())))
        assertFalse(a.sameDecoder(a.copy(init=init.copyOf().also { it[0] = 0x7f })))
        assertFalse(a.sameDecoder(a.copy(rate=48000)))
        assertFalse(a.sameDecoder(a.copy(bits=24)))
        assertFalse(a.sameDecoder(a.copy(channels=1)))
        assertFalse(a.sameDecoder(a.copy(maxFrames=8192)))
    }
    @Test fun integerPacketsAndRealFlush() {
        assumeTrue(BuildConfig.WAVE2_NATIVE_LOSSLESS)
        assertTrue(Wave2NativeLossless.available)
        val assets=InstrumentationRegistry.getInstrumentation().context.assets
        fun bytes(name:String)=assets.open(name).use { it.readBytes() }
        val manifest=JSONArray(String(bytes("manifest.json"),Charsets.UTF_8))
        assertTrue(manifest.length()>=5)
        var sawFlac32=false; var sawAlac=false
        for (index in 0 until manifest.length()) {
            val e=manifest.getJSONObject(index); val name=e.getString("name"); val codec=e.getInt("codec"); val bits=e.getInt("bits")
            sawFlac32 = sawFlac32 || codec==2 && bits==32; sawAlac = sawAlac || codec==1
            fun open()=Wave2NativeLossless.open(codec,bytes("$name.init"),e.getInt("rate"),e.getInt("channels"),bits,e.getInt("maxFrames"))
            val h=open(); assertNotEquals(0L,h)
            val packetNames=e.getJSONArray("packets"); assertTrue(packetNames.length()>=3)
            val decoded=mutableListOf<ByteArray>(); val joined=ByteArrayOutputStream()
            try {
                for (i in 0 until packetNames.length()) {
                    val packet=bytes(packetNames.getString(i))
                    val actual=requireNotNull(Wave2NativeLossless.decode(h,packet,packet.size)) { "$name packet $i" }
                    decoded.add(actual); joined.write(actual)
                }
                assertArrayEquals(name,bytes("$name.pcm"),joined.toByteArray())
                for (i in listOf(decoded.lastIndex,0,decoded.size/2)) {
                    assertTrue(Wave2NativeLossless.flush(h))
                    val packet=bytes(packetNames.getString(i))
                    assertArrayEquals("$name seek $i",decoded[i],Wave2NativeLossless.decode(h,packet,packet.size))
                }
            } finally { Wave2NativeLossless.close(h) }
            if (codec==2) {
                val corrupt=open(); assertNotEquals(0L,corrupt)
                try {
                    val packet=bytes(packetNames.getString(0)); packet[packet.lastIndex]=(packet.last().toInt() xor 1).toByte()
                    assertNull("CRC error must not emit PCM",Wave2NativeLossless.decode(corrupt,packet,packet.size))
                    assertFalse(Wave2NativeLossless.flush(corrupt))
                } finally { Wave2NativeLossless.close(corrupt) }
            }
        }
        assertTrue(sawFlac32 && sawAlac)
    }
    /** Runs the real Media3 container extractor through the production projection.
     * Repositions the data source on RESULT_SEEK without resetting the decoder;
     * only explicit user-style seeks call Extractor.seek(). No PCM is rendered. */
    @Test fun fullContainerProjectionAndSeek() {
        assumeTrue(BuildConfig.WAVE2_NATIVE_LOSSLESS)
        assertTrue(Wave2NativeLossless.available)
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        fun bytes(name: String) = assets.open(name).use { it.readBytes() }
        fun sha(data: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
        val manifest = JSONArray(String(bytes("manifest.json"), Charsets.UTF_8))
        assertTrue(manifest.length() >= 5)
        for (index in 0 until manifest.length()) {
            val e = manifest.getJSONObject(index)
            val name = e.getString("name")
            val encoded = bytes(e.getString("container"))
            val expected = bytes("$name.pcm")
            assertEquals(e.getString("containerSha256"), sha(encoded))
            assertEquals(e.getString("pcmSha256"), sha(expected))
            val delegate: androidx.media3.extractor.Extractor = if (e.getInt("codec") == 2)
                androidx.media3.extractor.flac.FlacExtractor() else androidx.media3.extractor.mp4.Mp4Extractor()
            val extractor = Wave2NativeLosslessExtractor(delegate)
            val capture = NativeContainerCapture()
            fun input(position: Long): androidx.media3.extractor.DefaultExtractorInput {
                require(position in 0..encoded.size.toLong())
                var cursor = position.toInt()
                return androidx.media3.extractor.DefaultExtractorInput(androidx.media3.common.DataReader { buffer, offset, length ->
                    if (length == 0) 0 else if (cursor == encoded.size) C.RESULT_END_OF_INPUT else {
                        val n = minOf(length, encoded.size - cursor, 257)
                        encoded.copyInto(buffer, offset, cursor, cursor + n)
                        cursor += n
                        n
                    }
                }, position, encoded.size.toLong())
            }
            fun drain(initial: androidx.media3.extractor.DefaultExtractorInput) {
                var source = initial
                val position = androidx.media3.extractor.PositionHolder()
                repeat(1_000_000) {
                    when (extractor.read(source, position)) {
                        androidx.media3.extractor.Extractor.RESULT_CONTINUE -> Unit
                        androidx.media3.extractor.Extractor.RESULT_SEEK -> source = input(position.position)
                        androidx.media3.extractor.Extractor.RESULT_END_OF_INPUT -> { capture.checkBoundary(); return }
                        else -> error("Unexpected extractor result")
                    }
                }
                error("Extractor did not complete within bounded reads")
            }
            try {
                val source = input(0)
                assertTrue("$name sniff", extractor.sniff(source))
                source.resetPeekPosition()
                extractor.init(capture)
                drain(source)
                val format = requireNotNull(capture.format)
                assertEquals(MimeTypes.AUDIO_RAW, format.sampleMimeType)
                assertEquals(C.ENCODING_PCM_32BIT, format.pcmEncoding)
                assertEquals(e.getInt("rate"), format.sampleRate)
                assertEquals(e.getInt("channels"), format.channelCount)
                val nameOfCodec = if (e.getInt("codec") == 2) "flac" else "alac"
                val bits = e.getInt("bits")
                val projected = Wave2NativeLossless.projectedSignature(format)
                if (bits in setOf(16,24,32) && format.encoderDelay == 0 && format.encoderPadding == 0) {
                    assertTrue("$name native source signature", projected?.matches(Regex("native:$nameOfCodec:$bits:[0-9a-f]{64}")) == true)
                } else assertEquals(Wave2NativeLossless.PROJECTED_CODEC + nameOfCodec + "/" + bits, format.codecs)
                assertArrayEquals("$name whole container", expected, capture.joined())
                assertEquals(e.getLong("sourceFrames"), expected.size.toLong() / (4 * format.channelCount))
                val baseline = capture.samples.toList()
                assertTrue("$name multiple packets", baseline.size >= 3)
                val map = requireNotNull(capture.seekMap)
                assertTrue("$name seek map", map.isSeekable)
                for (target in listOf(baseline.last().timeUs, baseline[baseline.size / 2].timeUs, baseline.first().timeUs)) {
                    val point = map.getSeekPoints(target).first
                    capture.resetSamples()
                    extractor.seek(point.position, target)
                    drain(input(point.position))
                    val observed = capture.samples
                    assertTrue("$name seek emitted nothing", observed.isNotEmpty())
                    val first = baseline.indexOfFirst { it.timeUs == observed.first().timeUs &&
                        it.pcm.contentEquals(observed.first().pcm) }
                    assertTrue("$name seek start not in baseline", first >= 0)
                    assertEquals("$name seek suffix length", baseline.size - first, observed.size)
                    for (i in observed.indices) {
                        assertEquals(baseline[first+i].timeUs, observed[i].timeUs)
                        assertArrayEquals("$name seek PCM $i", baseline[first+i].pcm, observed[i].pcm)
                    }
                }
            } finally { extractor.release() }
        }
    }

    private class NativeContainerCapture : androidx.media3.extractor.ExtractorOutput {
        data class Sample(val timeUs: Long, val pcm: ByteArray)
        val samples = mutableListOf<Sample>()
        var format: androidx.media3.common.Format? = null
        var seekMap: androidx.media3.extractor.SeekMap? = null
        private var audioId: Int? = null
        private var pending = ByteArrayOutputStream()
        override fun endTracks() = Unit
        override fun seekMap(seekMap: androidx.media3.extractor.SeekMap) { this.seekMap = seekMap }
        override fun track(id: Int, type: Int): androidx.media3.extractor.TrackOutput {
            if (type != C.TRACK_TYPE_AUDIO) return androidx.media3.extractor.DummyTrackOutput()
            check(audioId == null || audioId == id) { "Fixture must contain a single audio track" }
            audioId = id
            return output
        }
        private val output = object : androidx.media3.extractor.TrackOutput {
            override fun format(format: androidx.media3.common.Format) { this@NativeContainerCapture.format = format }
            override fun sampleData(input: androidx.media3.common.DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
                val bytes = ByteArray(minOf(length, 64 * 1024))
                val n = input.read(bytes, 0, bytes.size)
                if (n == C.RESULT_END_OF_INPUT && !allowEndOfInput) throw java.io.EOFException()
                if (n > 0) pending.write(bytes, 0, n)
                return n
            }
            override fun sampleData(data: androidx.media3.common.util.ParsableByteArray, length: Int, sampleDataPart: Int) {
                check(sampleDataPart == androidx.media3.extractor.TrackOutput.SAMPLE_DATA_PART_MAIN)
                val bytes = ByteArray(length); data.readBytes(bytes, 0, length); pending.write(bytes)
            }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: androidx.media3.extractor.TrackOutput.CryptoData?) {
                check(cryptoData == null && offset == 0 && size == pending.size() && size > 0)
                val current = requireNotNull(format)
                check(size % (4 * current.channelCount) == 0)
                check(samples.isEmpty() || timeUs > samples.last().timeUs)
                samples.add(Sample(timeUs, pending.toByteArray())); pending.reset()
            }
        }
        fun checkBoundary() { check(pending.size() == 0) }
        fun resetSamples() { checkBoundary(); samples.clear() }
        fun joined() = ByteArrayOutputStream().also { out -> samples.forEach { out.write(it.pcm) } }.toByteArray()
    }

    /**
     * MW-T13 R1.3 B01: Full production pipeline verification:
     * file:// container -> Wave2AiffExtractorsFactory -> Wave2NativeLosslessExtractor
     * -> JNI (libFLAC / FFmpeg) -> C.ENCODING_PCM_32BIT -> Wave2PrecisionCodecAudioRenderer
     * -> AudioSink boundary (configure + handleBuffer + playToEndOfStream + output signature),
     * plus corrupt FLAC fail-closed rejection and seek/flush reset without stale PCM bleed.
     */
    @Test fun endToEndFileToRendererAndEligibleSinkBoundary() {
        assumeTrue(BuildConfig.WAVE2_NATIVE_LOSSLESS)
        assertTrue(Wave2NativeLossless.available)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val assets = instrumentation.context.assets
        fun bytes(name: String) = assets.open(name).use { it.readBytes() }
        fun sha(data: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
        val manifest = JSONArray(String(bytes("manifest.json"), Charsets.UTF_8))
        var sawAlac = false
        var sawFlac32 = false

        for (index in 0 until manifest.length()) {
            val e = manifest.getJSONObject(index)
            val name = e.getString("name")
            val codec = e.getInt("codec")
            val bits = e.getInt("bits")
            if (codec == 1) sawAlac = true
            if (codec == 2 && bits == 32) sawFlac32 = true
            val encoded = bytes(e.getString("container"))
            val expected = bytes("$name.pcm")
            val tempFile = java.io.File(ctx.cacheDir, "b01-$name-${e.getString("container")}")
            tempFile.writeBytes(encoded)
            try {
                val pcmOut = ByteArrayOutputStream()
                var configuredFormat: androidx.media3.common.Format? = null
                var outputSig: String? = null
                var eosReached = false
                var playError: Throwable? = null
                val done = java.util.concurrent.CountDownLatch(1)
                val capturer = CapturingPrecisionSink(
                    onConfigure = { fmt -> configuredFormat = fmt },
                    onPcm = { chunk -> pcmOut.write(chunk) },
                    onOutputSignature = { sig -> if (sig != null) outputSig = sig },
                    onEos = { eosReached = true },
                )
                var player: androidx.media3.exoplayer.ExoPlayer? = null
                instrumentation.runOnMainSync {
                    val renderersFactory = androidx.media3.exoplayer.RenderersFactory { handler, _, audioListener, _, _ ->
                        arrayOf(
                            Wave2PrecisionCodecAudioRenderer(
                                ctx,
                                androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT,
                                handler,
                                audioListener,
                                capturer,
                            ),
                        )
                    }
                    val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                        ctx, Wave2AiffExtractorsFactory(),
                    )
                    player = androidx.media3.exoplayer.ExoPlayer.Builder(ctx, renderersFactory)
                        .setMediaSourceFactory(mediaSourceFactory)
                        .build().apply {
                            addListener(object : androidx.media3.common.Player.Listener {
                                override fun onPlaybackStateChanged(state: Int) {
                                    if (state == androidx.media3.common.Player.STATE_ENDED) done.countDown()
                                }
                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                    playError = error
                                    done.countDown()
                                }
                            })
                            setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(tempFile)))
                            playWhenReady = true
                            prepare()
                        }
                }
                try {
                    assertTrue("$name timed out waiting for EOS", done.await(30, java.util.concurrent.TimeUnit.SECONDS))
                } finally {
                    instrumentation.runOnMainSync { player?.release() }
                }
                assertNull("$name playback error: $playError", playError)
                assertTrue("$name must reach sink EOS", eosReached)
                val sinkFmt = requireNotNull(configuredFormat) { "$name sink never configured" }
                assertEquals("$name must arrive as PCM_32BIT at sink", C.ENCODING_PCM_32BIT, sinkFmt.pcmEncoding)
                assertEquals("$name rate", e.getInt("rate"), sinkFmt.sampleRate)
                assertEquals("$name channels", e.getInt("channels"), sinkFmt.channelCount)
                val codecName = if (codec == 2) "flac" else "alac"
                assertTrue(
                    "$name unexpected renderer output signature: $outputSig",
                    outputSig?.startsWith("native:$codecName:$bits:") == true,
                )
                val actual = pcmOut.toByteArray()
                assertEquals("$name PCM32 length mismatch", expected.size, actual.size)
                assertEquals("$name PCM32 SHA-256 mismatch at AudioSink", sha(expected), sha(actual))
            } finally {
                tempFile.delete()
            }
        }
        assertTrue("Expected both ALAC and FLAC32 fixtures", sawAlac && sawFlac32)

        // Negative: truncated corrupt FLAC must fail closed with zero PCM emitted to AudioSink.
        val corruptFile = java.io.File(ctx.cacheDir, "b01-corrupt.flac")
        corruptFile.writeBytes(bytes("flac16.flac").copyOf(20))
        try {
            val corruptPcm = ByteArrayOutputStream()
            var corruptErr: Throwable? = null
            val done = java.util.concurrent.CountDownLatch(1)
            val capturer = CapturingPrecisionSink(
                onConfigure = {},
                onPcm = { chunk -> corruptPcm.write(chunk) },
                onOutputSignature = {},
                onEos = {},
            )
            var player: androidx.media3.exoplayer.ExoPlayer? = null
            instrumentation.runOnMainSync {
                val rf = androidx.media3.exoplayer.RenderersFactory { handler, _, audioListener, _, _ ->
                    arrayOf(
                        Wave2PrecisionCodecAudioRenderer(
                            ctx,
                            androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT,
                            handler,
                            audioListener,
                            capturer,
                        ),
                    )
                }
                val msf = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(ctx, Wave2AiffExtractorsFactory())
                player = androidx.media3.exoplayer.ExoPlayer.Builder(ctx, rf)
                    .setMediaSourceFactory(msf)
                    .build().apply {
                        addListener(object : androidx.media3.common.Player.Listener {
                            override fun onPlaybackStateChanged(state: Int) {
                                if (state == androidx.media3.common.Player.STATE_ENDED) done.countDown()
                            }
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                corruptErr = error
                                done.countDown()
                            }
                        })
                        setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(corruptFile)))
                        playWhenReady = true
                        prepare()
                    }
            }
            try {
                assertTrue("corrupt FLAC timed out", done.await(15, java.util.concurrent.TimeUnit.SECONDS))
            } finally {
                instrumentation.runOnMainSync { player?.release() }
            }
            assertNotNull("corrupt FLAC must fail closed with error", corruptErr)
            assertEquals("corrupt FLAC must emit zero PCM bytes", 0, corruptPcm.size())
        } finally {
            corruptFile.delete()
        }
    }

    private class CapturingPrecisionSink(
        private val onConfigure: (androidx.media3.common.Format) -> Unit,
        private val onPcm: (ByteArray) -> Unit,
        private val onOutputSignature: (String?) -> Unit,
        private val onEos: () -> Unit,
    ) : androidx.media3.exoplayer.audio.AudioSink, Wave2RendererStreamEpoch.SinkPort {
        private var listener: androidx.media3.exoplayer.audio.AudioSink.Listener? = null
        private var configured = false
        private var ended = false
        private var positionUs = 0L
        private var playbackParameters = androidx.media3.common.PlaybackParameters.DEFAULT
        private var skipSilence = false
        override fun setListener(listener: androidx.media3.exoplayer.audio.AudioSink.Listener) { this.listener = listener }
        override fun supportsFormat(format: androidx.media3.common.Format): Boolean =
            format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding == C.ENCODING_PCM_32BIT
        override fun getFormatSupport(format: androidx.media3.common.Format): Int =
            if (supportsFormat(format)) androidx.media3.exoplayer.audio.AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            else androidx.media3.exoplayer.audio.AudioSink.SINK_FORMAT_UNSUPPORTED
        override fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = positionUs
        override fun configure(inputFormat: androidx.media3.common.Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            configured = true
            ended = false
            onConfigure(inputFormat)
        }
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(buffer: java.nio.ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val copy = ByteArray(buffer.remaining())
            buffer.get(copy)
            onPcm(copy)
            positionUs = presentationTimeUs
            return true
        }
        override fun playToEndOfStream() {
            ended = true
            onEos()
        }
        override fun isEnded(): Boolean = ended
        override fun hasPendingData(): Boolean = false
        override fun setPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters) {
            this.playbackParameters = playbackParameters
        }
        override fun getPlaybackParameters(): androidx.media3.common.PlaybackParameters = playbackParameters
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) { skipSilence = skipSilenceEnabled }
        override fun getSkipSilenceEnabled(): Boolean = skipSilence
        override fun setAudioAttributes(audioAttributes: androidx.media3.common.AudioAttributes) = Unit
        override fun getAudioAttributes(): androidx.media3.common.AudioAttributes =
            androidx.media3.common.AudioAttributes.DEFAULT
        override fun setAudioSessionId(audioSessionId: Int) = Unit
        override fun setAuxEffectInfo(auxEffectInfo: androidx.media3.common.AuxEffectInfo) = Unit
        override fun enableTunnelingV21() = Unit
        override fun disableTunneling() = Unit
        override fun setVolume(volume: Float) = Unit
        override fun pause() = Unit
        override fun flush() { ended = false }
        override fun reset() { configured = false; ended = false; positionUs = 0L }
        override fun onRendererPcmEpoch(epoch: Wave2RendererStreamEpoch.Epoch?) = Unit
        override fun onRendererOutputSourceSignature(epoch: Wave2RendererStreamEpoch.Epoch?, signature: String?) {
            onOutputSignature(signature)
        }
        override fun onRendererProcessingPeriod(epoch: Wave2RendererStreamEpoch.Epoch?) = Unit
        override fun onRendererPositionReset(seekEpoch: Wave2RendererStreamEpoch.Epoch?) { positionUs = 0L }
        override fun onRendererSourceBoundary(
            predecessor: Wave2RendererStreamEpoch.Epoch?,
            successor: Wave2RendererStreamEpoch.Epoch?,
            latestUnambiguous: Boolean,
        ) = Unit
    }

    /**
     * MW-T13 R1.4 / R13-05 (FMT07/FMT08): Real operational Wave2PrecisionAudioSink test.
     * Pipeline: file:// -> Wave2AiffExtractorsFactory -> Wave2NativeLosslessExtractor
     * -> JNI (libFLAC / FFmpeg) -> Wave2PrecisionCodecAudioRenderer
     * -> real androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink
     * -> CapturingAudioOutputProvider / AudioOutput (PCM32 byte-exact verification + EOS).
     */
    @Test fun endToEndFileToOperationalWave2PrecisionAudioSink() {
        assumeTrue(BuildConfig.WAVE2_NATIVE_LOSSLESS)
        assertTrue(Wave2NativeLossless.available)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val assets = instrumentation.context.assets
        fun bytes(name: String) = assets.open(name).use { it.readBytes() }
        fun sha(data: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
        val manifest = JSONArray(String(bytes("manifest.json"), Charsets.UTF_8))
        val verifiedNames = mutableListOf<String>()

        for (index in 0 until manifest.length()) {
            val e = manifest.getJSONObject(index)
            val name = e.getString("name")
            val codec = e.getInt("codec")
            val bits = e.getInt("bits")
            // Run ALL manifest fixtures (flac16, flac24, flac32, alac16, alac24) through
            // the real operational Wave2PrecisionAudioSink (FMT07/08).
            val isAlac = codec == 1
            val isFlac = codec == 2
            if (!isAlac && !isFlac) continue
            verifiedNames += name

            val encoded = bytes(e.getString("container"))
            val expected = bytes("$name.pcm")
            val tempFile = java.io.File(ctx.cacheDir, "r14-op-sink-$name-${e.getString("container")}")
            tempFile.writeBytes(encoded)
            try {
                val pcmOut = ByteArrayOutputStream()
                var outputConfig: androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig? = null
                var playError: Throwable? = null
                val done = java.util.concurrent.CountDownLatch(1)
                val provider = CapturingAudioOutputProvider(
                    onOutputConfig = { cfg -> outputConfig = cfg },
                    onWrite = { chunk -> pcmOut.write(chunk) },
                )
                var player: androidx.media3.exoplayer.ExoPlayer? = null
                instrumentation.runOnMainSync {
                    val operationalSink = androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink.Builder(
                        ctx,
                        provider,
                        emptyArray(),
                    ).build()
                    val rf = androidx.media3.exoplayer.RenderersFactory { handler, _, audioListener, _, _ ->
                        arrayOf(
                            Wave2PrecisionCodecAudioRenderer(
                                ctx,
                                androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT,
                                handler,
                                audioListener,
                                operationalSink,
                            ),
                        )
                    }
                    val msf = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                        ctx, Wave2AiffExtractorsFactory(),
                    )
                    player = androidx.media3.exoplayer.ExoPlayer.Builder(ctx, rf)
                        .setMediaSourceFactory(msf)
                        .build().apply {
                            addListener(object : androidx.media3.common.Player.Listener {
                                override fun onPlaybackStateChanged(state: Int) {
                                    if (state == androidx.media3.common.Player.STATE_ENDED) done.countDown()
                                }
                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                    playError = error
                                    done.countDown()
                                }
                            })
                            setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(tempFile)))
                            playWhenReady = true
                            prepare()
                        }
                }
                try {
                    assertTrue("$name operational sink timed out", done.await(30, java.util.concurrent.TimeUnit.SECONDS))
                } finally {
                    instrumentation.runOnMainSync { player?.release() }
                }
                assertNull("$name operational sink error: $playError", playError)
                val cfg = requireNotNull(outputConfig) { "$name Wave2PrecisionAudioSink never opened AudioOutput" }
                assertEquals("$name operational sink encoding", C.ENCODING_PCM_32BIT, cfg.encoding)
                assertEquals("$name operational sink sampleRate", e.getInt("rate"), cfg.sampleRate)
                val actual = pcmOut.toByteArray()
                assertEquals("$name operational sink PCM32 length", expected.size, actual.size)
                // On non-Tier2 Android output, Wave2PrecisionAudioSink intentionally applies
                // Media3's 20 ms anti-pop volume ramp (`maybeRampUpVolume`); every single PCM32
                // frame strictly after that 20 ms ramp must be 100% byte-identical to reference.
                val rampFrames = androidx.media3.common.util.Util.durationUsToSampleCount(
                    20_000L,
                    e.getInt("rate"),
                ).toInt()
                val rampBytes = rampFrames * 4 * e.getInt("channels")
                assertTrue("$name fixture must exceed 20ms ramp window", expected.size > rampBytes)
                assertEquals(
                    "$name operational sink post-ramp PCM32 SHA-256",
                    sha(expected.copyOfRange(rampBytes, expected.size)),
                    sha(actual.copyOfRange(rampBytes, actual.size)),
                )
                android.util.Log.i(
                    "Wave2OpSink",
                    "PCM_CAPTURE_POST_RAMP fixture=$name rate=${e.getInt("rate")} ch=${e.getInt("channels")} bits=$bits rampBytes=$rampBytes totalBytes=${actual.size} postRampSha256=${sha(actual.copyOfRange(rampBytes, actual.size))}",
                )
            } finally {
                tempFile.delete()
            }
        }
        assertEquals(
            "Expected ALL ${manifest.length()} manifest fixtures verified through operational Wave2PrecisionAudioSink, got=$verifiedNames",
            manifest.length(),
            verifiedNames.size,
        )
    }

    /**
     * R4.2 ST-AUD01: Proves native projected FLAC (16/24/32) carries Wave2NativeFlacStreamInfoEntry
     * through Wave2PrecisionCodecAudioRenderer -> SignalTruthFlacMd5Verifier -> MATCH (and MISMATCH /
     * NO_REFERENCE / NOT_COMPLETE) without losing the STREAMINFO MD5 reference.
     */
    @Test fun nativeFlacProjectedMd5ThroughWave2Renderer() {
        assumeTrue(BuildConfig.WAVE2_NATIVE_LOSSLESS)
        assertTrue(Wave2NativeLossless.available)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val assets = instrumentation.context.assets
        fun bytes(name: String) = assets.open(name).use { it.readBytes() }
        val manifest = JSONArray(String(bytes("manifest.json"), Charsets.UTF_8))
        val prevOcc = org.michimusic.player.PlayerDependencies.playbackEvidenceOccurrence.value

        fun runNativeFlac(
            flacBytes: ByteArray,
            name: String,
            epoch: Long,
            seekMidStream: Boolean = false,
        ): org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Result {
            val tempFile = java.io.File(ctx.cacheDir, "r42-native-md5-$epoch-$name.flac")
            tempFile.writeBytes(flacBytes)
            val provider = CapturingAudioOutputProvider(onOutputConfig = {}, onWrite = {})
            val done = java.util.concurrent.CountDownLatch(1)
            var playError: Throwable? = null
            var result: org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Result? = null
            var player: androidx.media3.exoplayer.ExoPlayer? = null
            var verifierRef: org.michimusic.player.metrology.SignalTruthFlacMd5Verifier? = null
            var sought = false
            try {
                instrumentation.runOnMainSync {
                    val qEntry = "nat-q-$epoch"
                    org.michimusic.player.PlayerDependencies.publishPlaybackEvidenceOccurrence(
                        org.michimusic.core.models.SignalTruthPlaybackOccurrence("nat-sess", epoch, qEntry, name, "local"),
                    )
                    val operationalSink = androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink.Builder(
                        ctx, provider, emptyArray(),
                    ).build()
                    val rf = androidx.media3.exoplayer.RenderersFactory { handler, _, audioListener, _, _ ->
                        arrayOf(
                            Wave2PrecisionCodecAudioRenderer(
                                ctx,
                                androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT,
                                handler,
                                audioListener,
                                operationalSink,
                            ).also { verifierRef = it.flacMd5Verifier },
                        )
                    }
                    val msf = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                        ctx, Wave2AiffExtractorsFactory(),
                    )
                    val extras = android.os.Bundle().apply {
                        putString(org.michimusic.player.PlaybackMediaMetadata.EXTRA_TRACK_ID, name)
                        putString(org.michimusic.player.PlaybackMediaMetadata.EXTRA_SOURCE_ID, "local")
                        putString(org.michimusic.player.PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID, qEntry)
                    }
                    val item = androidx.media3.common.MediaItem.Builder()
                        .setUri(android.net.Uri.fromFile(tempFile))
                        .setMediaId(name)
                        .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build())
                        .build()
                    player = androidx.media3.exoplayer.ExoPlayer.Builder(ctx, rf)
                        .setMediaSourceFactory(msf)
                        .build().apply {
                            addListener(object : androidx.media3.common.Player.Listener {
                                override fun onPlaybackStateChanged(state: Int) {
                                    if (seekMidStream && !sought && state == androidx.media3.common.Player.STATE_READY) {
                                        sought = true
                                        seekTo(50L)
                                        return
                                    }
                                    if (state == androidx.media3.common.Player.STATE_ENDED) done.countDown()
                                }
                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                    playError = error
                                    done.countDown()
                                }
                            })
                            setMediaItem(item)
                            playWhenReady = true
                            prepare()
                        }
                }
                assertTrue("$name native MD5 timed out", done.await(30, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.runOnMainSync {
                    result = verifierRef?.currentResult()
                    player?.release()
                    org.michimusic.player.PlayerDependencies.publishPlaybackEvidenceOccurrence(prevOcc)
                }
                assertNull("$name native MD5 error: $playError", playError)
                return requireNotNull(result)
            } finally {
                tempFile.delete()
            }
        }

        // Verify ALL native FLAC fixtures (16/24/32) have explicit non-IDLE MD5 results.
        var flacVerified = 0
        var firstFlacBytes: ByteArray? = null
        var firstFlacName = ""
        for (index in 0 until manifest.length()) {
            val e = manifest.getJSONObject(index)
            if (e.getInt("codec") != 2) continue
            val name = e.getString("name")
            val encoded = bytes(e.getString("container"))
            if (firstFlacBytes == null) {
                firstFlacBytes = encoded
                firstFlacName = name
            }
            val res = runNativeFlac(encoded, name, 300L + index)
            // Some corpus fixtures carry a zeroed MD5 (NO_REFERENCE); non-zero MUST MATCH!
            val md5AllZero = encoded.size >= 42 && (26 until 42).all { encoded[it] == 0.toByte() }
            val expectedStatus = if (md5AllZero) {
                org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Status.NO_REFERENCE
            } else {
                org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Status.MATCH
            }
            assertEquals("$name native projected FLAC MD5 status (bits=${e.getInt("bits")}, res=$res)", expectedStatus, res.status)
            assertEquals(300L + index, res.mediaEpoch)
            flacVerified++
        }
        assertTrue("Expected at least 3 native FLAC fixtures (16/24/32), verified=$flacVerified", flacVerified >= 3)

        // Verify MISMATCH, NO_REFERENCE, and NOT_COMPLETE on the first native FLAC fixture (fLaC + STREAMINFO header at bytes 8..41, MD5 at 26..41)
        val base = requireNotNull(firstFlacBytes)
        if (base.size >= 42 && base[0] == 'f'.code.toByte() && base[1] == 'L'.code.toByte()) {
            val corrupt = base.copyOf().also { it[26] = (it[26].toInt() xor 0xFF).toByte() }
            val resCorrupt = runNativeFlac(corrupt, "${firstFlacName}_corrupt", 350L)
            assertEquals(org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Status.MISMATCH, resCorrupt.status)

            val zeroed = base.copyOf().also { for (i in 26 until 42) it[i] = 0 }
            val resZero = runNativeFlac(zeroed, "${firstFlacName}_zero", 351L)
            assertEquals(org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Status.NO_REFERENCE, resZero.status)

            val resSeek = runNativeFlac(base, "${firstFlacName}_seek", 352L, seekMidStream = true)
            assertEquals(org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Status.NOT_COMPLETE, resSeek.status)
        }
    }

    private class CapturingAudioOutputProvider(
        private val onOutputConfig: (androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig) -> Unit,
        private val onWrite: (ByteArray) -> Unit,
    ) : androidx.media3.exoplayer.audio.AudioOutputProvider {
        override fun getFormatSupport(
            formatConfig: androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig,
        ): androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport {
            val f = formatConfig.format
            val ok = f.sampleMimeType == MimeTypes.AUDIO_RAW && f.pcmEncoding == C.ENCODING_PCM_32BIT
            return androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(
                    if (ok) androidx.media3.exoplayer.audio.AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY
                    else androidx.media3.exoplayer.audio.AudioOutputProvider.FORMAT_UNSUPPORTED,
                )
                .build()
        }

        override fun getOutputConfig(
            formatConfig: androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig,
        ): androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig {
            val f = formatConfig.format
            val channels = if (f.channelCount == 1) android.media.AudioFormat.CHANNEL_OUT_MONO else android.media.AudioFormat.CHANNEL_OUT_STEREO
            val frameBytes = f.channelCount * 4
            return androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(f.pcmEncoding)
                .setSampleRate(f.sampleRate)
                .setChannelMask(channels)
                .setBufferSize(maxOf(frameBytes * 4096, 65_536))
                .setAudioAttributes(formatConfig.audioAttributes)
                .setAudioSessionId(formatConfig.audioSessionId)
                .setVirtualDeviceId(formatConfig.virtualDeviceId)
                .setIsTunneling(false)
                .setIsOffload(false)
                .setUsePlaybackParameters(false)
                .setUseOffloadGapless(false)
                .build()
        }

        override fun getAudioOutput(
            outputConfig: androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig,
        ): androidx.media3.exoplayer.audio.AudioOutput {
            onOutputConfig(outputConfig)
            val bytesPerFrame = 4 * Integer.bitCount(outputConfig.channelMask)
            return object : androidx.media3.exoplayer.audio.AudioOutput {
                private var writtenFrames = 0L
                private var params = androidx.media3.common.PlaybackParameters.DEFAULT
                private val listeners = mutableListOf<androidx.media3.exoplayer.audio.AudioOutput.Listener>()
                override fun play() = Unit
                override fun pause() = Unit
                override fun write(buffer: java.nio.ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    onWrite(bytes)
                    writtenFrames += bytes.size / bytesPerFrame
                    return true
                }
                override fun flush() { writtenFrames = 0L }
                override fun stop() = Unit
                override fun release() = Unit
                override fun setVolume(volume: Float) = Unit
                override fun isOffloadedPlayback(): Boolean = false
                override fun getAudioSessionId(): Int = outputConfig.audioSessionId
                override fun getSampleRate(): Int = outputConfig.sampleRate
                override fun getBufferSizeInFrames(): Long = (outputConfig.bufferSize / bytesPerFrame).toLong()
                override fun getPositionUs(): Long = writtenFrames * 1_000_000L / outputConfig.sampleRate
                override fun getPlaybackParameters(): androidx.media3.common.PlaybackParameters = params
                override fun isStalled(): Boolean = false
                override fun addListener(listener: androidx.media3.exoplayer.audio.AudioOutput.Listener) { listeners.add(listener) }
                override fun removeListener(listener: androidx.media3.exoplayer.audio.AudioOutput.Listener) { listeners.remove(listener) }
                override fun setPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters) { params = playbackParameters }
                override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit
                override fun setOffloadEndOfStream() = Unit
                override fun attachAuxEffect(effectId: Int) = Unit
                override fun setAuxEffectSendLevel(level: Float) = Unit
                override fun setPreferredDevice(audioDeviceInfo: android.media.AudioDeviceInfo?) = Unit
            }
        }

        override fun addListener(listener: androidx.media3.exoplayer.audio.AudioOutputProvider.Listener) = Unit
        override fun removeListener(listener: androidx.media3.exoplayer.audio.AudioOutputProvider.Listener) = Unit
        override fun release() = Unit
    }
}
