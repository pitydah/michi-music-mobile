package org.michimusic.player.wave2

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Host qualification fixtures for the opt-in native lossless decoder.
 *
 * The Android instrumented suite needs a pinned Android/FFmpeg staging tree and
 * device assets that are not distributed with this repository. This helper
 * drives the same production [Wave2NativeLossless] JNI surface from a host JVM
 * with a host build of the exact `wave2_lossless_jni.cpp` source.
 *
 * `scripts/mega-wave-lossless-native-host/prepare.sh` produces the directory.
 * When it is absent the tests are skipped, exactly like the instrumented suite
 * skips without `WAVE2_NATIVE_LOSSLESS`.
 */
internal object Wave2NativeLosslessHost {
    val output: Path? by lazy {
        var directory: Path? = Paths.get("").toAbsolutePath()
        while (directory != null && !Files.exists(directory.resolve("settings.gradle.kts"))) {
            directory = directory.parent
        }
        directory?.resolve("build/native-lossless-host")?.takeIf { Files.isDirectory(it) }
    }

    val loaded: Boolean by lazy {
        val library = output?.resolve("libmichi_wave2_lossless.so")
            ?.takeIf { Files.isRegularFile(it) } ?: return@lazy false
        // The production object gates deployment through `available`, which
        // resolves the soname on java.library.path. The host harness preloads
        // the exact same soname; a wrong ABI still fails on the first open().
        try {
            System.load(library.toAbsolutePath().toString())
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun requireFixtures(): Path? = output?.takeIf { loaded }

    fun bytes(name: String): ByteArray = Files.readAllBytes(requireNotNull(output).resolve(name))

    /** One FLAC/MP4 packet boundary reported by the real demuxer. */
    fun packets(name: String, container: String): List<ByteArray> {
        val data = bytes(container)
        return Files.readAllLines(requireNotNull(output).resolve(name)).filter { it.isNotBlank() }.map { line ->
            val (position, length) = line.trim().split(' ').map(String::toInt)
            require(position >= 0 && length > 0 && position + length <= data.size) { "packet outside $container" }
            data.copyOfRange(position, position + length)
        }
    }

    fun u32be(data: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(data, offset, 4).order(ByteOrder.BIG_ENDIAN).int

    fun u16be(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 255) shl 8) or (data[offset + 1].toInt() and 255)

    fun alacFormat(cookie: ByteArray): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_ALAC)
        .setSampleRate(u32be(cookie, 32))
        .setChannelCount(cookie[21].toInt() and 255)
        .setInitializationData(listOf(cookie))
        .build()

    fun flacFormat(streamInfo: ByteArray): Format {
        val rate = ((streamInfo[10].toInt() and 255) shl 12) or
            ((streamInfo[11].toInt() and 255) shl 4) or
            ((streamInfo[12].toInt() and 255) shr 4)
        val channels = (((streamInfo[12].toInt() and 255) shr 1) and 7) + 1
        return Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_FLAC)
            .setSampleRate(rate)
            .setChannelCount(channels)
            .setInitializationData(listOf(streamInfo))
            .build()
    }

    fun flacBits(streamInfo: ByteArray): Int =
        ((((streamInfo[12].toInt() and 255) and 1) shl 4) or
            ((streamInfo[13].toInt() and 255) shr 4)) + 1

    fun concat(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var cursor = 0
        for (chunk in chunks) {
            chunk.copyInto(out, cursor)
            cursor += chunk.size
        }
        return out
    }
}
