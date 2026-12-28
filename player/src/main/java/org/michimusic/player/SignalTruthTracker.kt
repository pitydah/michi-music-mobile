package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.SignalFlacIntegrityStatus
import org.michimusic.core.models.SignalMeasurementCoverage
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEpistemicClass
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.core.models.SignalTruthEvidencePolicy
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate
import org.michimusic.core.models.BitPerfectStatus
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.Track
import org.michimusic.player.metrology.SignalTruthFlacMd5Verifier

/**
 * Rastreador centralizado de la señal de audio que construye [AudioSignalObservation]
 * basándose únicamente en mediciones y eventos reales de MediaCodec, AudioTrack y DSP.
 * Nunca inventa tasas de muestreo ni certifica bit-perfect sin confirmación explícita.
 */
class SignalTruthTracker(
    private val audioModeManager: AudioModeManager? = null,
    private val audioEffects: MichiAudioEffects? = null,
    private val replayGainProcessor: ReplayGainAudioProcessor? = null,
    private val usbDacManager: UsbDacManager? = null,
    private val headphonePeq: HeadphonePeqAudioProcessor? = null,
    headphoneProfileStore: HeadphoneProfileStore? = null,
    /** Monotonic process clock shared with the UI consumer; injectable for JVM regression tests. */
    private val elapsedClockMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    crossfeed: org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor? = null,
    postDspPcmObserver: Wave2PostDspPcmObserver? = null,
) {
    // PHYS-AUD01: Explicit @Volatile references for service-owned processors attached on the
    // main thread and potentially observed/recomputed across playback/lifecycle boundaries.
    @Volatile private var headphoneProfileStore: HeadphoneProfileStore? = headphoneProfileStore
    @Volatile private var crossfeed: org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor? = crossfeed
    @Volatile private var postDspPcmObserver: Wave2PostDspPcmObserver? = postDspPcmObserver
    @Volatile private var attachedServiceSessionId: String? = null
    private val sessionOwnershipLock = Any()
    private val httpContentTypeLock = Any()
    private val pendingHttpContentTypeByUri = LinkedHashMap<String, String>()
    @Volatile private var observedHttpContentType: String? = null
    @Volatile private var observedHttpContentTypeEpoch: Long = 0L
    private val mainRecomputeHandler: android.os.Handler? =
        runCatching { android.os.Handler(android.os.Looper.getMainLooper()) }.getOrNull()
    private val _observation = MutableStateFlow(AudioSignalObservation())
    val observation: StateFlow<AudioSignalObservation> = _observation.asStateFlow()

    private var currentSourceFormat: SignalFormat? = null
    private var currentDecodedFormat: SignalFormat? = null
    private var currentOutputConfig: SignalFormat? = null
    private var currentFileFacts: SourceAudioFileFacts? = null
    private var currentMetadataTrack: Track? = null
    private var currentTrackIdentity: String? = null
    private var currentTrackSourceId: String? = null
    @Volatile private var currentMediaEpoch: Long = 0L
    @Volatile private var playbackEvidenceSessionId: String? = null
    @Volatile private var playbackOccurrenceId: String? = null
    private var pcmReceiptElapsedMs: Long? = null
    private var pcmReceiptEpoch: Long = 0L
    private var outputReceiptElapsedMs: Long? = null
    private var outputReceiptEpoch: Long = 0L
    private var dspReceiptElapsedMs: Long? = null
    private var dspFrameFingerprint: String? = null
    private var lastPostDspFrames: Long = 0L
    private var lastUpstreamFrames: Long = 0L
    private var lastPeqFrames: Long = 0L
    private var lastPcmAdvanceElapsedMs: Long = 0L
    private var lastPcmReceiptSequence: Long = 0L
    @Volatile private var flacBaselineGeneration: Long = 0L
    @Volatile private var previousFlacTrackKey: String? = null
    @Volatile private var flacMd5Verifier: SignalTruthFlacMd5Verifier? = null
    @Volatile private var observedStreamMimeTracker: org.michimusic.player.metrology.SignalTruthObservedStreamMimeTracker? = null
    @Volatile private var signalTruthPulse: SignalTruthReactivePulse? = null

    fun attachSignalTruthPulse(pulse: SignalTruthReactivePulse?) {
        signalTruthPulse = pulse
        flacMd5Verifier?.attachPulse(pulse)
        observedStreamMimeTracker?.attachPulse(pulse)
        postDspPcmObserver?.attachSignalTruthPulse(pulse)
    }

    /**
     * PHYS-AUD01: Atomically bind service-owned processors onto the Koin singleton tracker
     * tagged by [sessionId] so an older destroyed service can never detach a newer recreated service.
     */
    fun attachServiceSession(
        sessionId: String,
        pulse: SignalTruthReactivePulse?,
        headphoneProfileStore: HeadphoneProfileStore?,
        crossfeed: org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor?,
        postDspPcmObserver: Wave2PostDspPcmObserver?,
    ) {
        synchronized(sessionOwnershipLock) {
            val switchingSession = attachedServiceSessionId != null && attachedServiceSessionId != sessionId
            if (switchingSession) {
                flacMd5Verifier?.attachPulse(null)
                flacMd5Verifier = null
                observedStreamMimeTracker?.attachPulse(null)
                observedStreamMimeTracker = null
            }
            attachedServiceSessionId = sessionId
            signalTruthPulse = pulse
            this.headphoneProfileStore = headphoneProfileStore
            this.crossfeed = crossfeed
            val previousObserver = this.postDspPcmObserver
            if (previousObserver !== postDspPcmObserver) {
                previousObserver?.attachSignalTruthPulse(null)
                this.postDspPcmObserver = postDspPcmObserver
            }
            postDspPcmObserver?.attachSignalTruthPulse(pulse)
            flacMd5Verifier?.attachPulse(pulse)
            observedStreamMimeTracker?.attachPulse(pulse)
        }
        recompute()
    }

    /** Detach atomically only when [sessionId] still owns the active service attachment. */
    fun detachServiceSession(sessionId: String) {
        val owned = synchronized(sessionOwnershipLock) {
            if (attachedServiceSessionId != sessionId) return@synchronized false
            attachedServiceSessionId = null
            postDspPcmObserver?.attachSignalTruthPulse(null)
            postDspPcmObserver = null
            crossfeed = null
            headphoneProfileStore = null
            flacMd5Verifier?.attachPulse(null)
            flacMd5Verifier = null
            observedStreamMimeTracker?.attachPulse(null)
            observedStreamMimeTracker = null
            signalTruthPulse = null
            true
        }
        if (owned) clearPlayback(resetInstrumentation = true)
    }

    fun isOwnedBySession(sessionId: String?): Boolean =
        !sessionId.isNullOrBlank() && attachedServiceSessionId == sessionId

    fun onPlaybackStoppedIfOwned(sessionId: String?) {
        val allowed = synchronized(sessionOwnershipLock) {
            attachedServiceSessionId == null || (!sessionId.isNullOrBlank() && attachedServiceSessionId == sessionId)
        }
        if (allowed) onPlaybackStopped()
    }

    /** R46-AUD04: Record an HTTP Content-Type header keyed by exact stream URI so gapless
     * prefetch of a subsequent item never overwrites the currently active track's header. */
    fun onHttpResponseContentTypeObserved(uri: String, contentType: String) {
        val cleanUri = uri.trim()
        val cleanMime = contentType.substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
        if (cleanUri.isEmpty() || cleanMime.isEmpty()) return
        val matchesActiveTrack: Boolean
        synchronized(httpContentTypeLock) {
            val activeEpoch = currentMediaEpoch
            val activeUri = currentMetadataTrack?.filepath?.trim()
            matchesActiveTrack = activeEpoch > 0L && activeUri == cleanUri
            if (matchesActiveTrack) {
                observedHttpContentType = cleanMime
                observedHttpContentTypeEpoch = activeEpoch
                pendingHttpContentTypeByUri.remove(cleanUri)
            } else {
                pendingHttpContentTypeByUri.remove(cleanUri)
                while (pendingHttpContentTypeByUri.size >= 16) {
                    val eldest = pendingHttpContentTypeByUri.entries.iterator()
                    if (eldest.hasNext()) { eldest.next(); eldest.remove() } else break
                }
                pendingHttpContentTypeByUri[cleanUri] = cleanMime
            }
        }
        if (matchesActiveTrack) {
            val onMain = runCatching { android.os.Looper.myLooper() == android.os.Looper.getMainLooper() }.getOrDefault(true)
            if (onMain || mainRecomputeHandler == null) {
                recompute()
            } else {
                mainRecomputeHandler.post { recompute() }
            }
        }
    }

    fun attachHeadphoneProfileStore(store: HeadphoneProfileStore?) {
        headphoneProfileStore = store
        recompute()
    }

    fun attachCrossfeed(processor: org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor?) {
        crossfeed = processor
        recompute()
    }

    fun attachPostDspPcmObserver(observer: Wave2PostDspPcmObserver?) {
        if (postDspPcmObserver !== observer) {
            postDspPcmObserver?.attachSignalTruthPulse(null)
            postDspPcmObserver = observer
            observer?.attachSignalTruthPulse(signalTruthPulse)
        }
        recompute()
    }

    fun attachFlacMd5Verifier(verifier: SignalTruthFlacMd5Verifier?) {
        flacMd5Verifier?.attachPulse(null)
        flacMd5Verifier = verifier
        flacBaselineGeneration = verifier?.currentResult()?.generation ?: 0L
        verifier?.attachPulse(signalTruthPulse)
        recompute()
    }

    fun attachObservedStreamMimeTracker(tracker: org.michimusic.player.metrology.SignalTruthObservedStreamMimeTracker?) {
        observedStreamMimeTracker?.attachPulse(null)
        observedStreamMimeTracker = tracker
        tracker?.attachPulse(signalTruthPulse)
        recompute()
    }
    private var sourceObservedAtMs = 0L
    private var decodedObservedAtMs = 0L
    private var outputObservedAtMs = 0L
    private var routeObservedAtMs = 0L
    private var trackGeneration = 0L
    private var routeGeneration = 0L
    private var lastRouteFingerprint: String? = null
    @Volatile private var lastPostDspRejectReason: String? = null
    private var instrumentationAvailable = true
    /** A fallback renderer/sink lacks the instrumentation path for its entire lifetime.
     * A transient ambiguous AudioTrack callback must only degrade the current track.
     */
    private var instrumentationPermanentlyUnavailable = false

    private fun allowFreshInstrumentationForNextTrack() {
        if (!instrumentationPermanentlyUnavailable) instrumentationAvailable = true
    }
    // A configured effect may still exist while paused/stopped: do not label it
    // as actively processing samples unless Media3 reports actual playback.
    private var playbackActive = false

    fun setPlaybackActive(isPlaying: Boolean) {
        if (playbackActive != isPlaying) {
            // Both pause and resume require fresh PCM from this playback interval.
            // Prebuffered frames from the paused period must not become a new receipt.
            postDspPcmObserver?.invalidateStageEvidence()
            if (!isPlaying) {
                replayGainProcessor?.invalidateRenderEvidence()
                crossfeed?.invalidateRenderEvidence()
                // A pause invalidates causal observation, but preserves configured options.
                pcmReceiptElapsedMs = null
                outputReceiptElapsedMs = null
                dspReceiptElapsedMs = null
                dspFrameFingerprint = null
                lastPostDspFrames = 0L
                lastUpstreamFrames = 0L
                lastPeqFrames = 0L
                lastPcmAdvanceElapsedMs = 0L
            }
            // Resuming needs new PEQ frames; a buffer from the previous play epoch is stale.
            headphonePeq?.invalidateRenderEvidence()
            playbackActive = isPlaying
            recompute()
        }
    }

    fun clearPlayback(resetInstrumentation: Boolean = false) {
        replayGainProcessor?.invalidateRenderEvidence()
        headphonePeq?.invalidateRenderEvidence()
        crossfeed?.invalidateRenderEvidence()
        postDspPcmObserver?.invalidateStageEvidence()
        playbackActive = false
        currentSourceFormat = null
        currentDecodedFormat = null
        currentOutputConfig = null
        currentFileFacts = null
        currentMetadataTrack = null
        previousFlacTrackKey = if (currentTrackIdentity != null && currentTrackSourceId != null) {
            org.michimusic.player.metrology.SignalTruthTrackKey.encode(currentTrackSourceId!!, currentTrackIdentity!!)
        } else null
        currentTrackIdentity = null
        currentTrackSourceId = null
        currentMediaEpoch = 0L
        playbackEvidenceSessionId = null
        playbackOccurrenceId = null
        synchronized(httpContentTypeLock) {
            observedHttpContentType = null
            observedHttpContentTypeEpoch = 0L
            if (resetInstrumentation) pendingHttpContentTypeByUri.clear()
        }
        pcmReceiptElapsedMs = null
        pcmReceiptEpoch = 0L
        outputReceiptElapsedMs = null
        outputReceiptEpoch = 0L
        dspReceiptElapsedMs = null
        dspFrameFingerprint = null
        lastPostDspFrames = 0L
        lastUpstreamFrames = 0L
        lastPeqFrames = 0L
        lastPcmAdvanceElapsedMs = 0L
        flacBaselineGeneration = flacMd5Verifier?.currentResult()?.generation ?: 0L
        sourceObservedAtMs = 0L
        decodedObservedAtMs = 0L
        outputObservedAtMs = 0L
        routeObservedAtMs = 0L
        // Keep the route fingerprint during a track reset: a cached route is not
        // new hardware evidence and must not gain a fresh observation timestamp.
        // A real route callback changes the fingerprint and renews route time.
        trackGeneration++
        if (resetInstrumentation) {
            // A recreated service owns a fresh RtpPcmAudioTap whose sequence restarts.
            // Never reset this on ordinary track changes: the SAME tap stays monotonic.
            instrumentationPermanentlyUnavailable = false
            instrumentationAvailable = true
            lastPcmReceiptSequence = 0L
        }
        recompute()
    }

    /** Playback finished: never display measurements belonging to the previous track. */
    fun onPlaybackStopped() {
        clearPlayback()
    }

    /** Media3 switched to an uninstrumented fallback; never present previous PCM measurements. */
    fun markInstrumentationDegraded(permanent: Boolean = false) {
        crossfeed?.invalidateRenderEvidence()
        postDspPcmObserver?.invalidateStageEvidence()
        if (permanent) instrumentationPermanentlyUnavailable = true
        instrumentationAvailable = false
        currentDecodedFormat = null
        currentOutputConfig = null
        decodedObservedAtMs = 0L
        outputObservedAtMs = 0L
        pcmReceiptElapsedMs = null
        outputReceiptElapsedMs = null
        dspReceiptElapsedMs = null
        recompute()
    }

    private var currentAudioTrackGeneration: Long = 0L

    /** Media3 may reuse AudioTrack across gapless tracks. Preserve only the actual sink
     * and route observation; old source and decoder facts must expire immediately. */
    fun onMediaItemTransitionPending(
        trackIdentity: String? = null,
        mediaEpoch: Long = 0L,
        playbackSessionId: String? = null,
        playbackOccurrenceId: String? = null,
    ) {
        currentSourceFormat = null
        currentFileFacts = null
        currentMetadataTrack = null
        previousFlacTrackKey = if (currentTrackIdentity != null && currentTrackSourceId != null) {
            org.michimusic.player.metrology.SignalTruthTrackKey.encode(currentTrackSourceId!!, currentTrackIdentity!!)
        } else null
        currentTrackIdentity = trackIdentity
        currentTrackSourceId = null // identity becomes known from guarded service metadata
        currentMediaEpoch = mediaEpoch
        // Only service-owned transition callbacks may mint these opaque tokens.
        playbackEvidenceSessionId = playbackSessionId?.takeIf { it.isNotBlank() }
        this.playbackOccurrenceId = playbackOccurrenceId?.takeIf { it.isNotBlank() }
        synchronized(httpContentTypeLock) {
            observedHttpContentType = null
            observedHttpContentTypeEpoch = 0L
        }
        pcmReceiptElapsedMs = null
        pcmReceiptEpoch = 0L
        outputReceiptElapsedMs = null // a reused sink needs a fresh playback-time sample
        outputReceiptEpoch = 0L
        dspReceiptElapsedMs = null
        dspFrameFingerprint = null
        lastPostDspFrames = 0L
        lastUpstreamFrames = 0L
        lastPeqFrames = 0L
        lastPcmAdvanceElapsedMs = 0L
        flacBaselineGeneration = flacMd5Verifier?.currentResult()?.generation ?: 0L
        postDspPcmObserver?.invalidateStageEvidence()
        allowFreshInstrumentationForNextTrack()
        replayGainProcessor?.invalidateOccurrenceEvidence()
        headphonePeq?.invalidateRenderEvidence()
        crossfeed?.invalidateOccurrenceEvidence()
        currentDecodedFormat = null
        sourceObservedAtMs = 0L
        decodedObservedAtMs = 0L
        trackGeneration++
        recompute()
    }

    fun onTrackChanged(track: Track?) {
        if (track == null) {
            clearPlayback()
            return
        }
        replayGainProcessor?.invalidateRenderEvidence()
        headphonePeq?.invalidateRenderEvidence()
        crossfeed?.invalidateRenderEvidence()
        // The decoder belongs to a track, not to the reusable AudioTrack sink.
        // Even if this is called without onMediaItemTransitionPending(), never
        // allow the previous track's PCM to appear under the new title.
        currentSourceFormat = null
        currentDecodedFormat = null
        currentFileFacts = null
        currentMetadataTrack = null
        previousFlacTrackKey = if (currentTrackIdentity != null && currentTrackSourceId != null) {
            org.michimusic.player.metrology.SignalTruthTrackKey.encode(currentTrackSourceId!!, currentTrackIdentity!!)
        } else null
        currentTrackIdentity = track.id.toString()
        currentTrackSourceId = track.sourceId
        currentMediaEpoch = 0L
        playbackEvidenceSessionId = null
        playbackOccurrenceId = null
        synchronized(httpContentTypeLock) {
            observedHttpContentType = null
            observedHttpContentTypeEpoch = 0L
        }
        pcmReceiptElapsedMs = null
        outputReceiptElapsedMs = null
        dspReceiptElapsedMs = null
        dspFrameFingerprint = null
        lastPostDspFrames = 0L
        lastUpstreamFrames = 0L
        lastPeqFrames = 0L
        lastPcmAdvanceElapsedMs = 0L
        flacBaselineGeneration = flacMd5Verifier?.currentResult()?.generation ?: 0L
        allowFreshInstrumentationForNextTrack()
        sourceObservedAtMs = 0L
        decodedObservedAtMs = 0L
        trackGeneration++
        recompute()
    }

    /** Media3 renderer input callbacks do NOT carry a producer-signed track/epoch.
     * They may arrive late during gapless A→B or decoder reuse. They are therefore
     * not eligible to publish the current track's file/source format. Source format
     * is populated only from owner+epoch-validated file/track metadata below.
     * Decoded PCM is independently observed after flush + real input in RtpPcmAudioTap.
     */
    @OptIn(UnstableApi::class)
    @Suppress("UNUSED_PARAMETER")
    fun onDecoderInputFormat(format: Format) {
        // Intentionally no mutation: quarantined unowned renderer event.
    }

    /** Metadata must be tied to the transition epoch that resolved the playable URI.
     * A repeated ID, even from the same library, is not proof of the current epoch.
     * Legacy direct onTrackChanged() calls may use epoch 0 (no pending transition).
     */
    fun onTrackFileMetadata(track: Track, facts: SourceAudioFileFacts?, mediaEpoch: Long? = null) {
        if (currentMediaEpoch > 0L && mediaEpoch != currentMediaEpoch) return
        if (mediaEpoch != null && mediaEpoch != currentMediaEpoch) return
        val nextIdentity = track.id.toString()
        if (currentTrackIdentity != null && currentTrackIdentity != nextIdentity) return
        if (currentTrackSourceId != null && currentTrackSourceId != track.sourceId) return
        currentTrackIdentity = nextIdentity
        currentTrackSourceId = track.sourceId
        currentMetadataTrack = track
        currentFileFacts = facts
        synchronized(httpContentTypeLock) {
            val uri = track.filepath.trim()
            val pending = if (uri.isNotEmpty() && currentMediaEpoch > 0L) pendingHttpContentTypeByUri.remove(uri) else null
            if (pending != null) {
                observedHttpContentType = pending
                observedHttpContentTypeEpoch = currentMediaEpoch
            } else if (observedHttpContentTypeEpoch != currentMediaEpoch) {
                observedHttpContentType = null
                observedHttpContentTypeEpoch = 0L
            }
        }
        val previous = currentSourceFormat
        val codec = previous?.codec?.takeUnless { it.isBlank() || it == "Desconocido" }
            ?: facts?.mimeType ?: track.format
        val rate = previous?.sampleRate?.takeIf { it > 0 } ?: facts?.sampleRateHz?.takeIf { it > 0 }
            ?: track.sampleRate.takeIf { it > 0 } ?: 0
        val fileBps = facts?.bitrateBps?.takeIf { it > 0 }
        val declaredBps = track.bitrate.let { when (it) {
            in 8..8000 -> it * 1000
            in 8001..50_000_000 -> it
            else -> 0
        } }
        val next = SignalFormat(codec = codec, bitDepth =
            if (sourceHasRealDepth(codec, track.format)) facts?.bitsPerSample ?: 0 else 0,
            sampleRate = rate, channels = previous?.channels ?: track.channels,
            bitrateBps = fileBps ?: previous?.bitrateBps?.takeIf { it > 0 } ?: declaredBps,
            bitrateKind = when {
                fileBps != null -> "FILE_AVG"
                previous != null && previous.bitrateBps > 0 -> previous.bitrateKind
                else -> "UNKNOWN"
            })
        if (next != previous) sourceObservedAtMs = System.currentTimeMillis()
        currentSourceFormat = next
        recompute()
    }

    private fun sourceHasRealDepth(codec: String?, trackFormat: String?): Boolean {
        val declared = "${codec.orEmpty()} ${trackFormat.orEmpty()}".lowercase()
        // WAV/AIFF/MP4/Ogg containers alone do not prove original PCM bit depth.
        // WavPack hybrid may be lossy without a validated correction file.
        if (listOf("adpcm", "mpeg", "mp3", "aac", "opus", "vorbis", "wma", "ogg", "wavpack")
                .any { it in declared }) return false
        return listOf("flac", "alac", "lpcm", "audio/raw", "audio/pcm", "pcm_s", "pcm_u")
            .any { it in declared }
    }

    fun onPcmFormatDecoded(pcmFormat: PcmFormat?, mediaEpoch: Long? = null,
                           receiptSequence: Long? = null) {
        if (!instrumentationAvailable) return
        // A nonzero media epoch requires both owner-binding and an ordered receipt.
        // Otherwise a queued old null/configure event can revoke newer PCM evidence.
        if (currentMediaEpoch > 0L && (mediaEpoch != currentMediaEpoch ||
                    receiptSequence == null || receiptSequence <= lastPcmReceiptSequence)) return
        if (mediaEpoch != null && mediaEpoch != currentMediaEpoch) return
        if (receiptSequence != null) {
            if (receiptSequence <= lastPcmReceiptSequence) return
            lastPcmReceiptSequence = receiptSequence
        }
        val next = pcmFormat?.takeIf {
            it.sampleRate > 0 && it.bitDepth > 0 && it.channels > 0
        }?.let {
            val enc = when (it.codec.trim().lowercase(java.util.Locale.ROOT)) {
                "pcm_s16le", "pcm_16", "pcm16" -> androidx.media3.common.C.ENCODING_PCM_16BIT
                "pcm_s24le", "pcm_24", "pcm24" -> androidx.media3.common.C.ENCODING_PCM_24BIT
                "pcm_s32le", "pcm_32", "pcm32" -> androidx.media3.common.C.ENCODING_PCM_32BIT
                "pcm_f32le", "pcm_float", "float32" -> androidx.media3.common.C.ENCODING_PCM_FLOAT
                else -> null
            }
            SignalFormat(
                codec = it.codec,
                bitDepth = it.bitDepth,
                sampleRate = it.sampleRate,
                channels = it.channels,
                pcmEncoding = enc,
            )
        }
        if (currentDecodedFormat != next) decodedObservedAtMs = if (next != null) System.currentTimeMillis() else 0L
        pcmReceiptElapsedMs = if (next != null && currentMediaEpoch > 0L && receiptSequence != null)
            elapsedClockMs() else null
        pcmReceiptEpoch = if (pcmReceiptElapsedMs != null) currentMediaEpoch else 0L
        currentDecodedFormat = next
        recompute()
    }

    @OptIn(UnstableApi::class)
    fun onAudioTrackInitialized(sampleRate: Int, channelCount: Int, encoding: Int, generation: Long = 0L) {
        if (!instrumentationAvailable) return
        // No instance-generation receipt, no provable output configuration. Unknown
        // and late renderer callbacks cannot replace the active AudioTrack evidence.
        if (generation <= 0L || generation < currentAudioTrackGeneration) return
        val newAudioTrack = generation > currentAudioTrackGeneration
        currentAudioTrackGeneration = generation
        val bits = when (encoding) {
            androidx.media3.common.C.ENCODING_PCM_16BIT -> 16
            androidx.media3.common.C.ENCODING_PCM_24BIT -> 24
            androidx.media3.common.C.ENCODING_PCM_32BIT,
            androidx.media3.common.C.ENCODING_PCM_FLOAT -> 32
            else -> 0 // unsupported/unknown encoding must not be reported as 16-bit
        }
        val next = if (bits > 0 && sampleRate > 0 && channelCount > 0) {
            SignalFormat(
                codec = "AudioTrack_PCM",
                bitDepth = bits,
                sampleRate = sampleRate,
                channels = channelCount,
                pcmEncoding = encoding,
            )
        } else null
        if (newAudioTrack || currentOutputConfig != next) outputObservedAtMs =
            if (next != null) System.currentTimeMillis() else 0L
        currentOutputConfig = next
        // Initialization alone is not an ongoing playback sample.
        outputReceiptElapsedMs = null
        outputReceiptEpoch = 0L
        recompute()
    }

    /** A real AudioTrack in PLAYSTATE_PLAYING was checked by PlayerController. */
    fun onAudioTrackPlaybackSample(generation: Long) {
        if (!playbackActive || !instrumentationAvailable || currentOutputConfig == null ||
            generation <= 0L || generation != currentAudioTrackGeneration || currentMediaEpoch <= 0L) return
        outputReceiptEpoch = currentMediaEpoch
        outputReceiptElapsedMs = elapsedClockMs()
        recompute()
    }

    fun onAudioTrackReleased(generation: Long = 0L) {
        // Releasing an unknown/older/future AudioTrack cannot revoke this sink.
        // Only the currently bound producer instance owns the output evidence.
        if (generation <= 0L || generation != currentAudioTrackGeneration) return
        currentOutputConfig = null
        outputObservedAtMs = 0L
        outputReceiptElapsedMs = null
        outputReceiptEpoch = 0L
        recompute()
    }

    fun recompute() {
        val eqActive = playbackActive && audioEffects?.effectsState?.value?.isEnabled == true &&
            audioEffects?.hasActiveAudioSession == true
        val rgActive = playbackActive && instrumentationAvailable && replayGainProcessor?.isGainActive == true
        // This producer also runs the DSP preamp without ReplayGain. Count its
        // PCM receipt independently of the ReplayGain toggle.
        val upstreamReceipt = if (playbackActive && instrumentationAvailable)
            replayGainProcessor?.currentRenderReceipt() else null
        val rgPcmReceipt = if (rgActive) upstreamReceipt else null
        val peqReceipt = if (playbackActive && instrumentationAvailable)
            headphonePeq?.currentRenderReceipt() else null
        val routeFingerprintBeforePostDsp = usbDacManager?.routeStatus?.value.toString()
        if (routeFingerprintBeforePostDsp != lastRouteFingerprint) {
            postDspPcmObserver?.invalidateStageEvidence()
        }
        // The service-owned occurrence and live decoder receipt are BOTH required.
        // This is local PCM after DSP, not physical DAC output or host audio.
        val postDspReceipt = if (playbackActive && instrumentationAvailable &&
            currentMediaEpoch > 0L && pcmReceiptEpoch == currentMediaEpoch &&
            !playbackEvidenceSessionId.isNullOrBlank() && !playbackOccurrenceId.isNullOrBlank() &&
            currentTrackIdentity != null && currentTrackSourceId != null) {
            postDspPcmObserver?.currentStageReceipt()?.takeIf { receipt ->
                val now = elapsedClockMs()
                receipt.mediaEpoch == currentMediaEpoch && receipt.hasMeasuredWindow &&
                    receipt.peakSinceEpochDbfs.isFinite() &&
                    receipt.observedAtElapsedMs in 1L..now &&
                    now - receipt.observedAtElapsedMs < 3_000L
            }
        } else null
        if (playbackActive && (replayGainProcessor?.currentRenderProcessedFrames() ?: 0L) > 0L && postDspReceipt == null) {
            val reason = when {
                postDspPcmObserver == null -> "observer_null"
                !instrumentationAvailable -> "instrumentation_unavailable"
                currentMediaEpoch <= 0L -> "media_epoch_zero"
                pcmReceiptEpoch != currentMediaEpoch -> "pcm_epoch_mismatch"
                playbackEvidenceSessionId.isNullOrBlank() || playbackOccurrenceId.isNullOrBlank() -> "occurrence_unbound"
                currentTrackIdentity == null || currentTrackSourceId == null -> "track_identity_missing"
                else -> {
                    val raw = postDspPcmObserver?.currentStageReceipt()
                    val now = elapsedClockMs()
                    when {
                        raw == null -> "receipt_null"
                        raw.mediaEpoch != currentMediaEpoch -> "receipt_epoch_mismatch"
                        !raw.hasMeasuredWindow -> "no_measured_window"
                        !raw.peakSinceEpochDbfs.isFinite() -> "peak_nonfinite"
                        raw.observedAtElapsedMs !in 1L..now || now - raw.observedAtElapsedMs >= 3_000L -> "stale_timestamp"
                        else -> "unknown"
                    }
                }
            }
            if (reason != lastPostDspRejectReason) {
                lastPostDspRejectReason = reason
                runCatching { android.util.Log.d("SignalTruthPostDsp", "post_dsp_missing=$reason") }
            }
        } else if (postDspReceipt != null) {
            lastPostDspRejectReason = null
        }
        // ST-AUD05: DSP receipt timestamp comes strictly from producer-emitted monotonic timestamps,
        // never rejuvenated with elapsedClockMs() at read time.
        val nowForDsp = elapsedClockMs()
        val rgProducerTs = if (rgPcmReceipt != null || upstreamReceipt != null) {
            maxOf(
                rgPcmReceipt?.observedAtElapsedMs ?: 0L,
                upstreamReceipt?.observedAtElapsedMs ?: 0L,
                replayGainProcessor?.currentRenderObservedElapsedMs() ?: 0L,
            ).takeIf { it in 1L..nowForDsp && nowForDsp - it < 15_000L } ?: 0L
        } else 0L
        val peqProducerTs = peqReceipt?.observedAtMs?.takeIf {
            it in 1L..nowForDsp && nowForDsp - it < 15_000L
        } ?: 0L
        val latestProducerDspTs = maxOf(rgProducerTs, peqProducerTs)
        // R42-AUD04: Use live monotonic ReplayGain render counter so steady-state
        // buffers keep Neon Flow fresh even when upstreamReceipt.processedFrames freezes.
        val rgFramesNow = if (upstreamReceipt != null) {
            maxOf(
                upstreamReceipt.processedFrames,
                replayGainProcessor?.currentRenderProcessedFrames() ?: 0L,
            )
        } else 0L
        if (!playbackActive || !instrumentationAvailable ||
            (rgFramesNow <= 0L && (peqReceipt?.processedFrames ?: 0L) <= 0L)
        ) {
            dspReceiptElapsedMs = null
            dspFrameFingerprint = null
        } else {
            val dspFingerprint = "$rgFramesNow:${peqReceipt?.revision}:${peqReceipt?.processedFrames}"
            dspFrameFingerprint = dspFingerprint
            dspReceiptElapsedMs = if (latestProducerDspTs > 0L) latestProducerDspTs else null
        }
        val postFramesNow = postDspReceipt?.processedFrames ?: 0L
        val upFramesNow = rgFramesNow
        val peqFramesNow = peqReceipt?.processedFrames ?: 0L
        if (!playbackActive || !instrumentationAvailable || currentMediaEpoch <= 0L) {
            lastPostDspFrames = 0L
            lastUpstreamFrames = 0L
            lastPeqFrames = 0L
            lastPcmAdvanceElapsedMs = 0L
        } else {
            val advancedPost = postFramesNow > lastPostDspFrames
            val advancedUp = upFramesNow > lastUpstreamFrames
            val advancedPeq = peqFramesNow > lastPeqFrames
            val dropped = postFramesNow < lastPostDspFrames || upFramesNow < lastUpstreamFrames || peqFramesNow < lastPeqFrames
            lastPostDspFrames = postFramesNow
            lastUpstreamFrames = upFramesNow
            lastPeqFrames = peqFramesNow
            when {
                advancedPost -> lastPcmAdvanceElapsedMs = maxOf(lastPcmAdvanceElapsedMs, postDspReceipt!!.observedAtElapsedMs)
                advancedUp || advancedPeq -> {
                    val producerTs = maxOf(pcmReceiptElapsedMs ?: 0L, dspReceiptElapsedMs ?: 0L)
                    if (producerTs > lastPcmAdvanceElapsedMs) lastPcmAdvanceElapsedMs = producerTs
                }
                dropped -> lastPcmAdvanceElapsedMs = 0L
            }
        }
        val sourceIsDeclaredNonFlac = currentSourceFormat?.codec?.let { codec ->
            val lc = codec.trim().lowercase(java.util.Locale.ROOT)
            lc.isNotBlank() && lc != "desconocido" && !lc.contains("flac")
        } == true
        val expectedFlacTrackKey = if (currentTrackIdentity != null && currentTrackSourceId != null) {
            org.michimusic.player.metrology.SignalTruthTrackKey.encode(currentTrackSourceId!!, currentTrackIdentity!!)
        } else null
        // ST-AUD02 (DeepSeek HIGH): Strict producer-owned occurrence binding.
        // Whenever the tracker has a bound occurrence (sessionId + queueEntryId present),
        // unconditionally reject mediaEpoch <= 0 and require exact session, entry, trackKey,
        // and epoch equality. Never accept unowned epoch=0 results via previousFlacTrackKey.
        val hasBoundOccurrence = !playbackEvidenceSessionId.isNullOrBlank() && !playbackOccurrenceId.isNullOrBlank()
        if (hasBoundOccurrence && instrumentationAvailable && currentMediaEpoch > 0L && expectedFlacTrackKey != null) {
            observedStreamMimeTracker?.reconcilePendingEpoch(
                mediaEpoch = currentMediaEpoch,
                sessionId = playbackEvidenceSessionId!!,
                queueEntryId = playbackOccurrenceId!!,
                trackKey = expectedFlacTrackKey,
            )
        }
        val observedMimeSnap = if (hasBoundOccurrence && instrumentationAvailable && currentMediaEpoch > 0L &&
            expectedFlacTrackKey != null
        ) {
            observedStreamMimeTracker?.current()?.takeIf { snap ->
                snap.mimeType != null &&
                    snap.trackKey == expectedFlacTrackKey &&
                    snap.mediaEpoch == currentMediaEpoch &&
                    snap.sessionId == playbackEvidenceSessionId &&
                    snap.queueEntryId == playbackOccurrenceId
            }
        } else null
        if (hasBoundOccurrence && instrumentationAvailable && currentMediaEpoch > 0L &&
            !sourceIsDeclaredNonFlac && expectedFlacTrackKey != null
        ) {
            flacMd5Verifier?.reconcilePendingEpoch(
                mediaEpoch = currentMediaEpoch,
                sessionId = playbackEvidenceSessionId!!,
                queueEntryId = playbackOccurrenceId!!,
                trackKey = expectedFlacTrackKey,
            )
        }
        val flacResult = if (instrumentationAvailable && currentMediaEpoch > 0L && !sourceIsDeclaredNonFlac &&
            expectedFlacTrackKey != null
        ) {
            if (hasBoundOccurrence) {
                flacMd5Verifier?.resultForOccurrence(
                    mediaEpoch = currentMediaEpoch,
                    sessionId = playbackEvidenceSessionId,
                    queueEntryId = playbackOccurrenceId,
                    trackKey = expectedFlacTrackKey,
                )
            } else {
                flacMd5Verifier?.currentResult()?.takeIf { res ->
                    res.trackKey != null && res.trackKey == expectedFlacTrackKey &&
                        res.mediaEpoch <= 0L &&
                        res.sessionId == null &&
                        res.queueEntryId == null &&
                        res.generation > flacBaselineGeneration
                }
            }
        } else null
        val mappedFlacStatus = when (flacResult?.status) {
            SignalTruthFlacMd5Verifier.Status.VERIFYING -> SignalFlacIntegrityStatus.VERIFYING
            SignalTruthFlacMd5Verifier.Status.MATCH -> SignalFlacIntegrityStatus.MATCH
            SignalTruthFlacMd5Verifier.Status.MISMATCH -> SignalFlacIntegrityStatus.MISMATCH
            SignalTruthFlacMd5Verifier.Status.NO_REFERENCE -> SignalFlacIntegrityStatus.NO_REFERENCE
            SignalTruthFlacMd5Verifier.Status.NOT_COMPLETE -> SignalFlacIntegrityStatus.NOT_COMPLETE
            SignalTruthFlacMd5Verifier.Status.DECODE_ERROR -> SignalFlacIntegrityStatus.DECODE_ERROR
            SignalTruthFlacMd5Verifier.Status.UNSUPPORTED_FORMAT -> SignalFlacIntegrityStatus.UNSUPPORTED_FORMAT
            else -> SignalFlacIntegrityStatus.IDLE
        }
        val rgVol = replayGainProcessor?.currentReplayGainVolume ?: 1f
        val rgDb = if (rgVol > 0f) (20f * kotlin.math.log10(rgVol)) else 0f
        val preampDb = if (playbackActive && instrumentationAvailable) {
            replayGainProcessor?.currentDspPreampDb ?: 0f
        } else 0f
        val bbActive = eqActive && audioEffects?.isBassBoostEffective == true &&
            ((audioEffects?.effectsState?.value?.bassBoostStrength ?: 0) > 0)
        val virtActive = eqActive && audioEffects?.isVirtualizerEffective == true &&
            ((audioEffects?.effectsState?.value?.virtualizerStrength ?: 0) > 0)

        val dspStatus = DspPipelineStatus(
            isEqActive = eqActive,
            isReplayGainActive = rgActive,
            replayGainAppliedDb = if (rgActive) rgDb else 0f,
            replayGainPcmObserved = rgPcmReceipt != null,
            replayGainRampPendingFrames = rgPcmReceipt?.rampFramesRemaining ?: 0,
            replayGainFramesProcessed = maxOf(
                rgPcmReceipt?.processedFrames ?: 0L,
                replayGainProcessor?.currentRenderProcessedFrames() ?: 0L,
            ),
            bassBoostActive = bbActive,
            virtualizerActive = virtActive,
            preampAppliedDb = preampDb,
            headphonePeqConfigured = (headphoneProfileStore ?: PlayerDependencies.headphoneProfileStore)
                ?.state?.value?.enabled == true,
            headphonePeqActive = peqReceipt != null,
            headphonePeqAppliedRevision = peqReceipt?.revision ?: -1L,
            headphonePeqObservedAtMs = peqReceipt?.observedAtMs ?: 0L,
            headphoneHeadroomDb = peqReceipt?.headroomDb ?: 0f,
            headphoneFramesProcessed = peqReceipt?.processedFrames ?: 0L,
            headphoneClipSamples = peqReceipt?.clippedSamples ?: 0L,
            // Wave 2 reports local processing only when the active session has
            // independent upstream render evidence; never infer a remote/DAC receipt.
            crossfeedActive = playbackActive && instrumentationAvailable &&
                upstreamReceipt != null && crossfeed?.isApplied == true,
            crossfeedFramesProcessed = if (playbackActive && instrumentationAvailable &&
                upstreamReceipt != null && crossfeed?.isApplied == true)
                crossfeed?.framesProcessed ?: 0L else 0L,
            upstreamPcmClipSamples = if (upstreamReceipt != null)
                replayGainProcessor?.pcmClipSamples ?: 0L else 0L,
            upstreamPcmObserved = upstreamReceipt != null,
            upstreamPcmFramesProcessed = rgFramesNow,
            upstreamSafetyReductionDb = if (playbackActive) replayGainProcessor?.safetyReductionDb ?: 0f else 0f,
            postDspPcmObserved = postDspReceipt != null,
            postDspMediaEpoch = postDspReceipt?.mediaEpoch ?: 0L,
            postDspFramesProcessed = postDspReceipt?.processedFrames ?: 0L,
            postDspPeakSinceEpochDbfs = postDspReceipt?.peakSinceEpochDbfs,
            postDspNonFiniteSamples = postDspReceipt?.clippedSamples ?: 0L,
            postDspObservedAtElapsedMs = postDspReceipt?.observedAtElapsedMs ?: 0L,
            postDspLevelState = postDspReceipt?.levelState ?: org.michimusic.core.models.SignalLevelState.SIN_DATOS,
            postDspPeakDbfsDouble = postDspReceipt?.peakSinceEpochDbfsDouble,
            postDspTruePeakWindowDbtp = postDspReceipt?.truePeakWindowDbtp,
            postDspTruePeakSegmentDbtp = postDspReceipt?.truePeakSegmentDbtp,
            postDspTruePeakMode = postDspReceipt?.truePeakOversamplingMode,
            postDspTruePeakLevelState = postDspReceipt?.truePeakLevelState ?: org.michimusic.core.models.SignalLevelState.SIN_DATOS,
            postDspMomentaryLufs = postDspReceipt?.momentaryLufs,
            postDspShortTermLufs = postDspReceipt?.shortTermLufs,
            postDspIntegratedLufs = postDspReceipt?.integratedLufs,
            postDspLoudnessLevelState = postDspReceipt?.loudnessLevelState ?: org.michimusic.core.models.SignalLevelState.SIN_DATOS,
            postDspMeasurementCoverage = postDspReceipt?.measurementCoverage ?: SignalMeasurementCoverage.NONE,
        )

        val routeStatusStr = when (val s = usbDacManager?.routeStatus?.value as? AudioRouteStatus) {
            is AudioRouteStatus.Confirmed -> "RUTA CONFIRMADA (${s.device.name})"
            is AudioRouteStatus.RoutedElsewhere -> "DESVIADO: ${s.actual.name} (solicitado: ${s.requested.name})"
            is AudioRouteStatus.LastObserved -> "ÚLTIMA RUTA OBSERVADA (${s.device.name})"
            is AudioRouteStatus.Requested -> "SOLICITADO (${s.device.name})"
            is AudioRouteStatus.Detected -> "DETECTADO (${s.device.name})"
            is AudioRouteStatus.Failed -> "ERROR"
            is AudioRouteStatus.Unknown -> "NO VERIFICABLE"
            AudioRouteStatus.NoDevice -> "SIN RUTA OBSERVADA"
            null -> "SIN OBSERVADOR"
        }

        val newFingerprint = usbDacManager?.routeStatus?.value.toString()
        if (newFingerprint != lastRouteFingerprint) {
            lastRouteFingerprint = newFingerprint
            routeGeneration++
            // Route changes invalidate the last physical AudioTrack sample.
            // Never relabel that sample with a newer routeGeneration.
            outputReceiptElapsedMs = null
            outputReceiptEpoch = 0L
            routeObservedAtMs = when (usbDacManager?.routeStatus?.value) {
                is AudioRouteStatus.Confirmed, is AudioRouteStatus.RoutedElsewhere -> System.currentTimeMillis()
                else -> 0L
            }
        }
        // Conforme a D-03 del Plan Maestro V5, Mobile no ofrece ni infiere certificación bit-perfect
        val bitPerfectStatus = BitPerfectStatus.UNVERIFIABLE

        val evidenceEpoch = if (currentMediaEpoch > 0L &&
            !playbackEvidenceSessionId.isNullOrBlank() && !playbackOccurrenceId.isNullOrBlank() &&
            currentTrackIdentity != null && currentTrackSourceId != null) {
            SignalTruthEpoch(
                playbackSessionId = playbackEvidenceSessionId!!,
                trackGeneration = trackGeneration,
                // The post-flush PCM tap epoch, not an unowned MediaCodec callback.
                decoderGeneration = if (pcmReceiptEpoch == currentMediaEpoch) currentMediaEpoch else 0L,
                audioTrackGeneration = currentAudioTrackGeneration,
                routeGeneration = routeGeneration,
                endpointId = "local_phone",
                mediaEpoch = currentMediaEpoch,
                sourceId = SignalTruthRuntimeEvidenceGate.sourceOwnerId(currentTrackSourceId!!),
                // Stable for the service's actual transition occurrence, NOT an inferred UI row.
                queueEntryId = playbackOccurrenceId,
            )
        } else null
        val receipts = if (evidenceEpoch != null) buildList {
            val now = elapsedClockMs()
            fun addObserved(stage: SignalTruthEvidenceStage, authority: EvidenceAuthority,
                            timestamp: Long?, ttl: Long, claim: String) {
                if (timestamp == null || timestamp < 0L || timestamp > Long.MAX_VALUE - ttl) return
                val receipt = SignalTruthReceipt(evidenceEpoch, stage, authority, EvidenceState.OBSERVED,
                    timestamp, timestamp + ttl, claim)
                if (SignalTruthEvidencePolicy.isObserved(receipt, evidenceEpoch, now)) add(receipt)
            }
            if (currentSourceFormat != null) {
                val sourceReceipt = SignalTruthReceipt(
                    evidenceEpoch, SignalTruthEvidenceStage.SOURCE,
                    EvidenceAuthority.FILE_METADATA, EvidenceState.DECLARED,
                    null, null, "Metadatos de archivo asignados a transición activa",
                )
                if (SignalTruthEvidencePolicy.evaluate(sourceReceipt, evidenceEpoch, now) ==
                    org.michimusic.core.models.SignalTruthEvidenceVerdict.ACCEPTED) add(sourceReceipt)
            }
            if (playbackActive && instrumentationAvailable && currentDecodedFormat != null &&
                pcmReceiptEpoch == currentMediaEpoch) addObserved(
                SignalTruthEvidenceStage.PCM_PROCESSOR, EvidenceAuthority.PCM_PROCESSOR,
                pcmReceiptElapsedMs, 15_000L, "PCM post-flush procesado por tap local")
            if (postDspReceipt != null && currentDecodedFormat != null) addObserved(
                SignalTruthEvidenceStage.POST_DSP_PCM, EvidenceAuthority.PCM_PROCESSOR,
                postDspReceipt.observedAtElapsedMs, 3_000L,
                "PCM observado tras DSP local; no acredita AudioTrack, HAL ni DAC")
            if (playbackActive && instrumentationAvailable &&
                ((upstreamReceipt?.processedFrames ?: 0L) > 0L ||
                    (peqReceipt?.processedFrames ?: 0L) > 0L)) addObserved(
                SignalTruthEvidenceStage.DSP_APPLIED, EvidenceAuthority.DSP_FRAME_COUNTER,
                dspReceiptElapsedMs, 15_000L, "Fotogramas DSP procesados localmente")
            if (playbackActive && instrumentationAvailable && currentOutputConfig != null &&
                outputReceiptEpoch == currentMediaEpoch) addObserved(
                SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, EvidenceAuthority.AUDIOTRACK_EVENT,
                outputReceiptElapsedMs, 5_000L, "AudioTrack en reproducción comprobado")
        } else emptyList()

        _observation.value = AudioSignalObservation(
            sourceFormat = currentSourceFormat,
            decodedFormat = currentDecodedFormat.takeIf { instrumentationAvailable },
            dspStatus = dspStatus,
            routeStatus = routeStatusStr,
            outputConfig = currentOutputConfig.takeIf { instrumentationAvailable },
            bitPerfect = bitPerfectStatus,
            observedAtMs = maxOf(sourceObservedAtMs, decodedObservedAtMs, outputObservedAtMs, routeObservedAtMs),
            sourceObservedAtMs = sourceObservedAtMs,
            decodedObservedAtMs = decodedObservedAtMs,
            outputObservedAtMs = outputObservedAtMs,
            routeObservedAtMs = routeObservedAtMs,
            trackGeneration = trackGeneration,
            audioTrackGeneration = currentAudioTrackGeneration,
            routeGeneration = routeGeneration,
            trackIdentity = currentTrackIdentity,
            trackSourceId = currentTrackSourceId,
            mediaEpoch = currentMediaEpoch,
            evidenceEpoch = evidenceEpoch,
            evidenceReceipts = receipts,
            flacMd5Status = mappedFlacStatus,
            flacMd5SamplesVerified = if (mappedFlacStatus != SignalFlacIntegrityStatus.IDLE) flacResult?.samplesFed ?: 0L else 0L,
            flacMd5ExpectedSamples = if (mappedFlacStatus != SignalFlacIntegrityStatus.IDLE) flacResult?.expectedSamples ?: 0L else 0L,
            flacMd5MediaEpoch = if (mappedFlacStatus != SignalFlacIntegrityStatus.IDLE) {
                flacResult?.mediaEpoch?.takeIf { it > 0L } ?: 0L
            } else 0L,
            lastPcmAdvanceElapsedMs = lastPcmAdvanceElapsedMs,
            epistemicClass = when {
                postDspReceipt != null || (playbackActive && currentDecodedFormat != null && pcmReceiptEpoch == currentMediaEpoch) ->
                    SignalTruthEpistemicClass.E4_OBSERVED
                receipts.any { it.state == EvidenceState.CONFIGURED } -> SignalTruthEpistemicClass.E3_CONFIGURED
                currentSourceFormat != null -> SignalTruthEpistemicClass.E1_DECLARED
                else -> SignalTruthEpistemicClass.E9_UNKNOWN
            },
            observedStreamInputMime = observedMimeSnap?.mimeType,
            observedStreamInputMimeEpoch = if (observedMimeSnap != null) observedMimeSnap.mediaEpoch else 0L,
            observedStreamInputSampleRateHz = observedMimeSnap?.sampleRateHz ?: 0,
            observedStreamInputBitDepth = observedMimeSnap?.bitDepth ?: 0,
            observedHttpResponseContentType = observedHttpContentType.takeIf {
                currentMediaEpoch > 0L && observedHttpContentTypeEpoch == currentMediaEpoch &&
                    currentMetadataTrack?.source == org.michimusic.core.models.TrackSource.STREAMING
            },
            observedHttpResponseEpoch = if (currentMediaEpoch > 0L &&
                observedHttpContentTypeEpoch == currentMediaEpoch &&
                observedHttpContentType != null &&
                currentMetadataTrack?.source == org.michimusic.core.models.TrackSource.STREAMING
            ) currentMediaEpoch else 0L,
        )
    }
}
