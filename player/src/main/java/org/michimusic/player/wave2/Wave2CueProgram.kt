package org.michimusic.player.wave2

import java.security.MessageDigest

/**
 * Deterministic, fail-closed conversion from CUE INDEX 01 positions into bounded
 * Media3 clipping windows. This code does NO file discovery, decoding or IO.
 * The caller supplies already-owned library files and their observed durations.
 *
 * CD frames are 1/75 s; Media3's public clipping builder accepts milliseconds.
 * Adjacent clips share the exact same rounded boundary to avoid overlaps/gaps
 * caused by rounding each side independently. This is NOT sample-accurate CD
 * subframe seeking and is NOT a guarantee of gapless output on all codecs.
 */
object Wave2CueProgram {
    data class OwnedFile(
        val libraryTrackId: String,
        val sourceId: String,
        val durationMs: Long,
    )

    data class Segment(
        val mediaId: String,
        val libraryTrackId: String,
        val sourceId: String,
        val cueFile: String,
        val trackNumber: Int,
        val title: String?,
        val performer: String?,
        val startMs: Long,
        val endMs: Long,
        val startCdFrame: Long,
        val endCdFrameExclusive: Long?,
    ) {
        val durationMs: Long get() = endMs - startMs
    }

    class InvalidCueProgram(message: String) : IllegalArgumentException(message)

    fun plan(cue: Wave2CueSheetParser.Result, ownedFiles: Map<String, OwnedFile>): List<Segment> {
        if (cue.tracks.isEmpty() || cue.tracks.size > 99) invalid("Invalid CUE track count")
        if (ownedFiles.isEmpty() || ownedFiles.size > 99) invalid("Missing CUE file owners")
        val ownerIds = ownedFiles.values.map { it.sourceId }.distinct()
        if (ownerIds.size != 1) invalid("Mixed library owners in one CUE")
        val usedFiles = cue.tracks.map { it.sourceFile }.toSet()
        if (ownedFiles.keys != usedFiles) invalid("CUE FILE mapping must be exact")
        if (ownedFiles.values.any { it.libraryTrackId.isBlank() || it.durationMs !in 1L..86_400_000L }) {
            invalid("Missing or implausible observed file duration")
        }
        var previousNumber = 0
        // The same physical FILE cannot reappear after another FILE: its earlier
        // segment would otherwise play to EOF and overlap a later CUE segment.
        val seenFiles = mutableSetOf<String>()
        var lastFile: String? = null
        return cue.tracks.mapIndexed { index, track ->
            if (track.number !in 1..99 || track.number <= previousNumber) invalid("Track sequence not increasing")
            previousNumber = track.number
            if (lastFile != track.sourceFile) {
                if (!seenFiles.add(track.sourceFile)) invalid("Non-contiguous repeated CUE FILE")
                lastFile = track.sourceFile
            }
            val owner = ownedFiles[track.sourceFile] ?: invalid("No owned source for CUE FILE")
            val start = cdFramesToMs(track.index01Frames)
            val next = cue.tracks.getOrNull(index + 1)
            val end = if (next != null && next.sourceFile == track.sourceFile) {
                cdFramesToMs(next.index01Frames)
            } else {
                owner.durationMs
            }
            if (start < 0L || end <= start || end > owner.durationMs) invalid("CUE clip outside verified file")
            if (track.index00Frames != null && track.index00Frames > track.index01Frames) {
                invalid("INDEX 00 after INDEX 01")
            }
            // Hash includes source library identity, per-file ID and all CUE
            // positions. Replaying the same file with a DIFFERENT CUE must not
            // inherit another program's track ID or Signal Truth evidence.
            Segment(
                mediaId = mediaIdFor(owner, track.sourceFile, track.number, start, end),
                libraryTrackId = owner.libraryTrackId,
                sourceId = owner.sourceId,
                cueFile = track.sourceFile,
                trackNumber = track.number,
                title = track.title?.take(512),
                performer = track.performer?.take(512),
                startMs = start,
                endMs = end,
                startCdFrame = track.index01Frames,
                endCdFrameExclusive = next?.takeIf { it.sourceFile == track.sourceFile }?.index01Frames,
            )
        }
    }

    /** Deterministic identity verifiable again by the MediaSession owner.
     * Metadata and other CUE tracks are NOT hardware evidence; queue occurrence
     * and service epoch still distinguish repeated playback of the same segment.
     */
    fun mediaIdFor(owner: OwnedFile, cueFile: String, number: Int, startMs: Long, endMs: Long): String {
        val identity = buildString {
            append(owner.sourceId.length).append(':').append(owner.sourceId)
            append(owner.libraryTrackId.length).append(':').append(owner.libraryTrackId)
            append(cueFile.length).append(':').append(cueFile)
            append(':').append(number).append(':').append(startMs).append(':').append(endMs)
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it.toInt() and 255) }
        return "cue-v1-$hash-$number"
    }

    fun isCueMediaId(value: String): Boolean =
        value.startsWith("cue-v1-") && value.matches(Regex("cue-v1-[0-9a-f]{32}-([1-9]|[1-9][0-9])"))

    fun cdFramesToMs(frames: Long): Long {
        if (frames < 0L || frames > 45_000_000L) invalid("CD frame value out of bounds")
        return frames * 1000L / 75L
    }

    private fun invalid(message: String): Nothing = throw InvalidCueProgram(message)
}
