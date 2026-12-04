package org.michimusic.player

import android.net.Uri
import androidx.media3.common.MediaItem
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.player.wave2.Wave2RawCueGeometry
import org.michimusic.player.wave2.Wave2WavPcm
import org.michimusic.player.wave2.Wave2CueExactPcmWindow
import org.michimusic.player.wave2.Wave2CueProgram
import org.michimusic.player.wave2.Wave2CueSessionReceipt
import org.michimusic.player.wave2.Wave2CueSheetParser
import java.io.File
import java.util.UUID

/** Explicit CUE queue projection for the app-owned Media3 session.
 * No FILE path is opened, resolved or used as an Android URI. Only the caller's
 * previously authorized local Track rows can supply a playback URI.
 * Entire batch is built before any active queue mutation.
 */
internal object Wave2CueSessionFactory {
    data class Projection(
        val tracks: List<Track>,
        val items: List<MediaItem>,
        val entries: List<QueueEntry>,
    )

    fun uriForOwnedPath(path: String): Uri? {
        if (!Wave2CueSessionReceipt.allowedLocalPath(path)) return null
        return when {
            path.startsWith("content://") || path.startsWith("file:///") -> Uri.parse(path)
            else -> Uri.fromFile(File(path))
        }
    }

    /** Only the app-owned projection issues this in-process tag. It is not a
     * persisted receipt or a USB grant. A source factory must consume it. */
    internal sealed class ExactPcmTag(
        val mediaId: String, val uri: String, val startMs: Long, val endMs: Long,
        val queueEntryId: String, val window: Wave2CueExactPcmWindow,
    ) {
        fun matches(item: MediaItem): Boolean = item.localConfiguration?.tag === this &&
            item.mediaId == mediaId && item.localConfiguration?.uri.toString() == uri &&
            item.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID) == queueEntryId &&
            item.clippingConfiguration.startPositionMs == startMs && item.clippingConfiguration.endPositionMs == endMs
    }
    /** Native codec identity is distinct from a raw PCM geometry proof. */
    internal sealed class ExactNativeTag(mediaId: String, uri: String, startMs: Long,
        endMs: Long, queueEntryId: String, window: Wave2CueExactPcmWindow,
        val codec: String,
    ) : ExactPcmTag(mediaId, uri, startMs, endMs, queueEntryId, window) {
        fun acceptsSignature(signature: String?): Boolean = signature?.startsWith("native:$codec:") == true
        abstract fun expectedFrames(signature: String?): Long?
    }
    internal class ExactFlacTag internal constructor(mediaId: String, uri: String, startMs: Long,
        endMs: Long, queueEntryId: String, window: Wave2CueExactPcmWindow,
    ) : ExactNativeTag(mediaId, uri, startMs, endMs, queueEntryId, window, "flac") {
        // The first actual FLAC format fixes the source geometry for this
        // occurrence. Reopening it may confirm, never replace, that evidence.
        private data class Proof(val signature: String, val bounds: Wave2CueExactPcmWindow.Bounds)
        private var proof: Proof? = null
        private var invalidated = false
        @Synchronized fun confirmNativeWindow(signature: String, bounds: Wave2CueExactPcmWindow.Bounds): Boolean {
            if (invalidated || !acceptsSignature(signature)) return false
            val proposed = Proof(signature,bounds)
            if (runCatching { window.resolve(bounds.rate,bounds.total) }.getOrNull() != bounds ||
                (proof != null && proof != proposed)) {
                invalidated = true; proof = null; return false
            }
            proof = proposed
            return true
        }
        @Synchronized override fun expectedFrames(signature: String?): Long? =
            proof?.takeIf { !invalidated && it.signature == signature }?.bounds?.let { it.end-it.first }
    }
    /** Raw identity is distinct from native lossless and scoped to this tag instance. */
    internal sealed class ExactRawTag(mediaId: String, uri: String, startMs: Long,
        endMs: Long, queueEntryId: String, window: Wave2CueExactPcmWindow, val kind: String,
    ) : ExactPcmTag(mediaId, uri, startMs, endMs, queueEntryId, window) {
        private fun newNonce() = java.security.MessageDigest.getInstance("SHA-256")
            .digest(UUID.randomUUID().toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        private var nonce = newNonce()
        private var generation = Any()
        private var fixedGeometry: Wave2RawCueGeometry? = null
        private var observedGeometry: Wave2RawCueGeometry? = null
        private var invalidated = false
        private fun rawSignature(bits: Int) = "rawcue:$kind:$bits:$nonce"
        private fun geometryMatches(geometry: Wave2RawCueGeometry, rate: Int, channels: Int, bits: Int) =
            geometry.bounds.rate == rate && geometry.channels == channels && geometry.bits == bits
        private fun accepts(geometry: Wave2RawCueGeometry): Boolean =
            geometry.kind == kind && geometry.validFor(window) && (fixedGeometry == null || fixedGeometry == geometry)
        @Synchronized fun invalidateRawProof() { invalidated=true; observedGeometry=null }
        /** Only from the stopped, local preflight. Never publishes a renderer
         * marker, never counts frames, and clears any old observed proof. */
        @Synchronized fun stageReentry(geometry: Wave2RawCueGeometry): String? {
            if (invalidated) return null
            if (!accepts(geometry)) { invalidateRawProof(); return null }
            fixedGeometry=geometry
            observedGeometry=null
            generation=Any()
            nonce=newNonce()
            return rawSignature(geometry.bits)
        }
        @Synchronized fun proposedFrames(signature: String?, rate: Int, channels: Int, bits: Int): Long? =
            fixedGeometry?.takeIf { !invalidated && signature == rawSignature(bits) && geometryMatches(it,rate,channels,bits) }
                ?.bounds?.let { it.end-it.first }
        /** Stale extractors cannot reconfirm a newly staged geometry or revoke
         * a subsequent generation. Even identical metadata requires a fresh
         * binding and produces a fresh renderer signature. */
        internal class RawExtractorBinding(val confirm: (Wave2RawCueGeometry) -> Boolean,
            val marker: (Int,Int,Int) -> String?, val fail: () -> Unit)
        @Synchronized fun bindExtractor(): RawExtractorBinding {
            val epoch=generation
            return RawExtractorBinding(
                { proof -> synchronized(this) { generation === epoch && confirmGeometry(proof) } },
                { rate,channels,bits -> synchronized(this) { if (generation === epoch) marker(rate,channels,bits) else null } },
                { synchronized(this) { if (generation === epoch) invalidateRawProof() } },
            )
        }
        /** Only the actual extractor can turn a proposal into live proof. */
        @Synchronized fun confirmGeometry(geometry: Wave2RawCueGeometry): Boolean {
            if (invalidated) return false
            if (!accepts(geometry)) { invalidateRawProof(); return false }
            fixedGeometry=geometry
            observedGeometry=geometry
            return true
        }
        @Synchronized fun expectedRawFrames(rate: Int, channels: Int, bits: Int): Long? =
            observedGeometry?.takeIf { !invalidated && geometryMatches(it,rate,channels,bits) }
                ?.bounds?.let { it.end-it.first }
        @Synchronized fun marker(rate: Int, channels: Int, bits: Int): String? =
            if (expectedRawFrames(rate,channels,bits) == null) null else
                org.michimusic.player.wave2.Wave2RendererStreamEpoch.rawExactMarker(kind,bits,nonce,rate,channels)
        @Synchronized fun expectedFrames(signature: String?, rate: Int, channels: Int, bits: Int): Long? =
            if (signature == rawSignature(bits)) expectedRawFrames(rate,channels,bits) else null
    }
    internal class ExactAiffTag internal constructor(mediaId: String, uri: String, startMs: Long,
        endMs: Long, queueEntryId: String, window: Wave2CueExactPcmWindow,
    ) : ExactRawTag(mediaId, uri, startMs, endMs, queueEntryId, window, "aiff")
    internal class ExactWavTag internal constructor(mediaId: String, uri: String, startMs: Long,
        endMs: Long, queueEntryId: String, window: Wave2CueExactPcmWindow,
    ) : ExactRawTag(mediaId, uri, startMs, endMs, queueEntryId, window, "wav") {
        fun confirmWavWindow(info: Wave2WavPcm.AudioInfo, bounds: Wave2CueExactPcmWindow.Bounds): Boolean =
            confirmGeometry(Wave2RawCueGeometry.Wav(info,bounds))
    }
    /** The .alac name only requests inspection; it never grants PCM or USB
     * authority. M4A is upgraded only after the service's local proof scan.
     * Actual extraction must corroborate the digest before publishing PCM. */
    internal class ExactAlacTag internal constructor(mediaId: String, uri: String, startMs: Long,
        endMs: Long, queueEntryId: String, window: Wave2CueExactPcmWindow,
        private val expectedMetadataDigest: String? = null,
    ) : ExactNativeTag(mediaId, uri, startMs, endMs, queueEntryId, window, "alac") {
        private var metadataDigest: String? = null
        private var proof: Pair<String,Wave2CueExactPcmWindow.Bounds>? = null
        private var invalidated = false
        @Synchronized fun confirmMetadata(digest: String): Boolean {
            if (invalidated) return false
            if (!digest.matches(Regex("[0-9a-f]{64}")) ||
                (expectedMetadataDigest != null && expectedMetadataDigest != digest) ||
                (metadataDigest != null && metadataDigest != digest)) {
                invalidated = true; proof = null; return false
            }
            metadataDigest = digest
            return true
        }
        /** Metadata-only reentry may compare, but cannot create decoder proof. */
        @Synchronized fun acceptsInspectedMetadata(digest: String): Boolean = !invalidated &&
            digest.matches(Regex("[0-9a-f]{64}")) &&
            (expectedMetadataDigest == null || expectedMetadataDigest == digest) &&
            (metadataDigest == null || metadataDigest == digest)
        @Synchronized override fun expectedFrames(signature: String?): Long? =
            proof?.takeIf { !invalidated && metadataDigest != null && it.first == signature }
                ?.second?.let { it.end - it.first }
        @Synchronized fun confirmNativeWindow(signature: String, bounds: Wave2CueExactPcmWindow.Bounds): Boolean {
            if (invalidated || metadataDigest == null) return false
            val proposed=signature to bounds
            if (!acceptsSignature(signature) ||
                runCatching { window.resolve(bounds.rate,bounds.total) }.getOrNull()!=bounds ||
                (proof!=null && proof!=proposed)) {
                invalidated=true; proof=null; return false
            }
            proof=proposed
            return true
        }
    }
    fun exactPcmTag(item: MediaItem?): ExactPcmTag? {
        val value = item ?: return null
        return (value.localConfiguration?.tag as? ExactPcmTag)?.takeIf { it.matches(value) }
    }
    fun exactFlacTag(item: MediaItem?): ExactFlacTag? = exactPcmTag(item) as? ExactFlacTag
    fun exactNativeTag(item: MediaItem?): ExactNativeTag? = exactPcmTag(item) as? ExactNativeTag

    private fun isAiff(cueFile: String): Boolean = cueFile.substringAfterLast('.', "")
        .lowercase(java.util.Locale.ROOT) in setOf("aif", "aiff", "aifc")
    private fun exactTagFor(cueFile: String, mediaId: String, uri: String, startMs: Long, endMs: Long,
        queueEntryId: String, window: Wave2CueExactPcmWindow): ExactPcmTag? = when {
        cueFile.endsWith(".flac", ignoreCase = true) -> ExactFlacTag(mediaId, uri, startMs, endMs, queueEntryId, window)
        cueFile.endsWith(".alac", ignoreCase = true) -> ExactAlacTag(mediaId, uri, startMs, endMs, queueEntryId, window)
        cueFile.endsWith(".wav", ignoreCase = true) -> ExactWavTag(mediaId, uri, startMs, endMs, queueEntryId, window)
        isAiff(cueFile) -> ExactAiffTag(mediaId, uri, startMs, endMs, queueEntryId, window)
        else -> null
    }

    /** Called only after LibraryProvider independently resolves the CUE owner.
     * The MediaSession boundary need not preserve arbitrary application tags.
     * Canonical legacy milliseconds are injective for CD frames; no rounding
     * inference is allowed for arbitrary non-CUE clips. */
    fun verifiedServiceFlacTag(mediaId: String, uri: String, cueFile: String,
        startMs: Long, endMs: Long, ownerDurationMs: Long, queueEntryId: String): ExactFlacTag? {
        if (!cueFile.endsWith(".flac", ignoreCase = true)) return null
        return verifiedServicePcmTag(mediaId, uri, cueFile, startMs, endMs, ownerDurationMs, queueEntryId) as? ExactFlacTag
    }
    fun verifiedServicePcmTag(mediaId: String, uri: String, cueFile: String,
        startMs: Long, endMs: Long, ownerDurationMs: Long, queueEntryId: String,
        inspectedAlacDigest: String? = null): ExactPcmTag? {
        if (queueEntryId.isBlank()) return null
        if (!mediaId.startsWith("song/") || !Wave2CueProgram.isCueMediaId(mediaId.removePrefix("song/"))) return null
        if (!Wave2CueSessionReceipt.allowedLocalPath(uri)) return null
        val window = Wave2CueExactPcmWindow.fromVerifiedMillis(startMs,endMs,ownerDurationMs) ?: return null
        if (cueFile.endsWith(".m4a", ignoreCase = true)) {
            val digest = inspectedAlacDigest?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
            return ExactAlacTag(mediaId, uri, startMs, endMs, queueEntryId, window, digest)
        }
        return exactTagFor(cueFile, mediaId, uri, startMs, endMs, queueEntryId, window)
    }

    fun project(cueText: String, files: Map<String, Track>, startIndex: Int,
        exactNativeFlac: Boolean = false): Projection? {
        if (files.isEmpty() || files.size > 99 || files.values.any {
                it.source != TrackSource.LOCAL || it.id.isBlank() ||
                    uriForOwnedPath(it.filepath) == null
            }) return null
        if (files.values.map { it.id to it.sourceId }.distinct().size != files.size ||
            files.values.map { it.filepath }.distinct().size != files.size) return null
        return runCatching {
            val cue = Wave2CueSheetParser.parse(cueText)
            val segments = Wave2CueProgram.plan(cue, files.mapValues { (_, track) ->
                Wave2CueProgram.OwnedFile(track.id, track.sourceId, track.duration)
            })
            require(startIndex in segments.indices)
            val tracks = ArrayList<Track>(segments.size)
            val items = ArrayList<MediaItem>(segments.size)
            val entries = ArrayList<QueueEntry>(segments.size)
            segments.forEachIndexed { index, segment ->
                val physical = requireNotNull(files[segment.cueFile])
                val uri = requireNotNull(uriForOwnedPath(physical.filepath))
                val token = UUID.randomUUID().toString()
                val claim = Wave2CueSessionReceipt.Claim(
                    virtualId = segment.mediaId,
                    physicalTrackId = physical.id,
                    sourceId = physical.sourceId,
                    cueFile = segment.cueFile,
                    cueTrackNumber = segment.trackNumber,
                    sourceUri = uri.toString(),
                    startMs = segment.startMs,
                    endMs = segment.endMs,
                    queueEntryId = token,
                )
                require(Wave2CueSessionReceipt.authorized(claim,
                    Wave2CueSessionReceipt.ObservedOwner(
                        physical.id, physical.sourceId, uri.toString(), physical.duration,
                        local = physical.source == TrackSource.LOCAL,
                    )))
                val virtual = physical.copy(
                    id = segment.mediaId,
                    title = segment.title?.takeIf { it.isNotBlank() } ?: "Track ${segment.trackNumber}",
                    artist = segment.performer ?: cue.albumPerformer ?: physical.artist,
                    album = cue.albumTitle ?: physical.album,
                    albumArtist = cue.albumPerformer ?: physical.albumArtist,
                    duration = segment.durationMs,
                    trackNumber = segment.trackNumber,
                    contentHash = "",
                    replayGainTrack = Float.NaN,
                    replayGainAlbum = Float.NaN,
                    observedArtistMbids = emptyList(),
                    observedAlbumArtistMbids = emptyList(),
                    observedRecordingMbids = emptyList(),
                    observedReleaseMbids = emptyList(),
                    observedTagsParsed = false,
                )
                val entry = QueueEntry(
                    entryId = token,
                    canonicalTrackId = virtual.id,
                    track = virtual,
                    position = index,
                )
                tracks += virtual
                entries += entry
                val mediaId = LibraryProvider.buildSongId(virtual.id)
                // The same opt-in gates all exact tags; exactTagFor owns format selection.
                // Raw and ALAC tags do not acquire FLAC-specific USB authority.
                val exactTag = if (exactNativeFlac)
                    exactTagFor(segment.cueFile, mediaId, uri.toString(), segment.startMs, segment.endMs, token,
                        Wave2CueExactPcmWindow(segment.startCdFrame, segment.endCdFrameExclusive)) else null
                items += MediaItem.Builder()
                    .setMediaId(mediaId)
                    .setUri(uri)
                    .setTag(exactTag)
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(segment.startMs)
                        .setEndPositionMs(segment.endMs)
                        .build())
                    .setMediaMetadata(PlaybackMediaMetadata.build(
                        virtual,
                        queueEntryId = token,
                        cueReceipt = PlaybackMediaMetadata.CueReceipt(
                            physicalTrackId = physical.id,
                            cueFile = segment.cueFile,
                            cueTrackNumber = segment.trackNumber,
                        ),
                    ))
                    .build()
            }
            Projection(tracks, items, entries)
        }.getOrNull()
    }
}
