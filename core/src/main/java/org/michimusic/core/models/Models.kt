package org.michimusic.core.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val albumId: String = "",
    val duration: Long = 0,
    val size: Long = 0,
    val format: String = "",
    val bitrate: Int = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val coverId: String = "",
    val trackNumber: Int = 0,
    val year: Int = 0,
    val filepath: String = "",
    val dateAdded: Long = 0L,
    val source: TrackSource = TrackSource.LOCAL,
    val replayGainTrack: Float = Float.NaN,
    val replayGainAlbum: Float = Float.NaN,
    val contentHash: String = "",
    /**
     * Library owner of this track. Empty is the local library; a non-empty
     * value identifies the paired server or SAF root that owns the row.
     * [source] describes where the bytes live, which is a separate dimension.
     */
    val sourceId: String = "",
    /** Verbatim provider MIME. Local runtime evidence; never part of Michi Link payloads. */
    @Transient val sourceMimeType: String = "",
    /** Lowercase extension from the provider display name, without a leading dot. */
    @Transient val sourceFileExtension: String = "",
    /** True only when [trackNumber] came from MediaStore.Audio.AudioColumns.TRACK. */
    @Transient val trackNumberFromMediaStore: Boolean = false,
    /**
     * Album-level credit (ID3 TPE2 / Vorbis ALBUMARTIST / MediaStore album
     * artist). Distinct from the per-track [artist]; compilations must group by
     * this value, never by the guest artist of each song.
     */
    val albumArtist: String = "",
    /** Raw optional genre evidence; no taxonomy is inferred when metadata is absent. */
    val genre: String = "",
    /**
     * Verified local-only individual tag values. Never serialized in Michi Link
     * or inferred by splitting a literal semicolon inside one genre.
     * Empty means the legacy [genre] representation is all that is available.
     */
    @Transient val genreValues: List<String> = emptyList(),
    /** Only from an existing authorized metadata read; never serialized or treated as verified. */
    @Transient val observedArtistMbids: List<String> = emptyList(),
    @Transient val observedAlbumArtistMbids: List<String> = emptyList(),
    @Transient val observedRecordingMbids: List<String> = emptyList(),
    @Transient val observedReleaseMbids: List<String> = emptyList(),
    /** True only for a successfully parsed existing tag read; a cache hit is not fresh evidence. */
    @Transient val observedTagsParsed: Boolean = false,
    /** Existing Room identity clock; local playback evidence only, not a Link field. */
    @Transient val playbackCatalogRevision: Long? = null,
) {
    /**
     * Normalized metadata signature fallback: "title|artist|album|duration_secs".
     * Used only as a fallback heuristic when canonical contentHash is not available.
     */
    val metadataFallbackIdentity: String
        get() = "${title.trim().lowercase()}|${artist.trim().lowercase()}|${album.trim().lowercase()}|${duration / 1000}"

    /**
     * Verifiable classification of track audio codec: LOSSLESS, LOSSY, or UNKNOWN.
     * Conforms to Decision D-04: sampleRate >= 48000 does NOT make lossy audio (MP3/AAC/Opus) lossless.
     * Empty, missing, or unrecognized codec returns UNKNOWN.
     */
    val codecClassification: CodecClassification
        get() {
            val fmt = format.trim().lowercase()
            if (fmt.isEmpty() || fmt == "unknown") return CodecClassification.UNKNOWN

            // Mobile scope: DSD/DSF/DFF is strictly out of scope and not supported on mobile (D-01/D-04)
            if (fmt.contains("dsd") || fmt.contains("dsf") || fmt.contains("dff")) {
                return CodecClassification.UNKNOWN
            }

            // WavPack hybrid may be lossy without its .wvc correction stream.
            // Mobile cannot certify that companion file; report UNKNOWN.
            if (fmt.contains("wavpack") || fmt == "wv") {
                return CodecClassification.UNKNOWN
            }

            // ADPCM is compressed lossy audio, never linear PCM
            if (fmt.contains("adpcm")) {
                return CodecClassification.LOSSY
            }

            // Container-only without explicit codec: .m4a or .mp4 could be AAC (lossy) or ALAC (lossless)
            if (fmt == "m4a" || fmt == "mp4" || fmt == "audio/mp4" || fmt == "audio/m4a") {
                return CodecClassification.UNKNOWN
            }

            // WAV/AIFF are containers, not proof of uncompressed PCM.
            if (fmt in setOf("wav", "audio/wav", "audio/x-wav", "aiff", "aif", "audio/aiff"))
                return CodecClassification.UNKNOWN

            // Explicit lossless codecs / linear PCM formats
            if (fmt.contains("flac") || fmt.contains("alac") || fmt.contains("aiff") ||
                fmt.contains("wav") || fmt.contains("lpcm") || fmt.contains("pcm")
            ) {
                return CodecClassification.LOSSLESS
            }

            // Explicit lossy codecs
            if (fmt.contains("mp3") || fmt == "mpeg" || fmt == "audio/mpeg" ||
                fmt.contains("aac") || fmt.contains("ogg") ||
                fmt.contains("vorbis") || fmt.contains("opus") || fmt.contains("wma")
            ) {
                return CodecClassification.LOSSY
            }

            return CodecClassification.UNKNOWN
        }

    /**
     * True if the track format indicates a genuine lossless compression or uncompressed PCM.
     * Conforms to Decision D-04.
     */
    val isLossless: Boolean
        get() = codecClassification == CodecClassification.LOSSLESS
}

enum class CodecClassification {
    LOSSLESS,
    LOSSY,
    UNKNOWN,
}

enum class TrackSource {
    LOCAL,
    SYNCED,
    STREAMING,
}

@Serializable
data class Album(
    val id: String,
    val title: String,
    val artist: String = "",
    val year: Int = 0,
    val trackCount: Int = 0,
    val coverId: String = "",
)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val albumCount: Int = 0,
    val trackCount: Int = 0,
)

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
    val trackCount: Int = 0,
    /** Empty is the local library; non-empty is the exact remote/library owner. */
    val sourceId: String = "",
)
