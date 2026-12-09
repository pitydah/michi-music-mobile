package org.michimusic.player

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.michimusic.core.models.PcmFormat
import org.michimusic.data.cache.AppDao
import org.michimusic.data.cache.ReplayGainDao

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PlayerDependencies {
    @JvmStatic
    var trackDao: org.michimusic.data.cache.TrackDao? = null
    @JvmStatic
    var localMediaRepository: org.michimusic.data.repository.LocalMediaRepository? = null
    @JvmStatic
    var historyDatabase: org.michimusic.data.cache.MichiDatabase? = null
    @JvmStatic
    var replayGainDao: ReplayGainDao? = null
    @JvmStatic
    var appDao: AppDao? = null
    @JvmStatic
    var audioEffects: MichiAudioEffects? = null
    @JvmStatic
    var usbDacManager: UsbDacManager? = null
    @JvmStatic
    var rtpPcmAudioTap: RtpPcmAudioTap? = null
    @JvmStatic
    var replayGainProcessor: ReplayGainAudioProcessor? = null
    @JvmStatic
    var headphoneProfileStore: HeadphoneProfileStore? = null
    @JvmStatic
    var headphonePeqProcessor: HeadphonePeqAudioProcessor? = null
    @JvmStatic var crossfeedProcessor: org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor? = null
    private data class LocalDspBinding(val sessionId: String,
        val processor: org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor)
    @Volatile private var localDspBinding: LocalDspBinding? = null
    @Synchronized internal fun registerLocalDsp(sessionId: String,
        processor: org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) {
        localDspBinding?.processor?.setObservationActive(false)
        localDspBinding = LocalDspBinding(sessionId, processor)
    }
    @Synchronized internal fun unregisterLocalDsp(sessionId: String) {
        val current = localDspBinding ?: return
        if (current.sessionId != sessionId) return
        current.processor.setObservationActive(false)
        localDspBinding = null
    }
    fun currentLocalDspQuantizationReceipt(): org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.QuantizationReceipt? {
        val binding = localDspBinding ?: return null
        val receipt = binding.processor.currentQuantizationReceipt() ?: return null
        return receipt.takeIf { localDspBinding === binding && it.authority.sessionId == binding.sessionId &&
            playbackEvidenceOccurrence.value.sessionId == binding.sessionId }
    }
    fun currentLocalDspCrossfeedReceipt(): org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.CrossfeedReceipt? {
        val binding = localDspBinding ?: return null
        val receipt = binding.processor.currentCrossfeedReceipt() ?: return null
        return receipt.takeIf { localDspBinding === binding && it.authority.sessionId == binding.sessionId &&
            playbackEvidenceOccurrence.value.sessionId == binding.sessionId }
    }
    fun currentLocalDspSrcReceipt(): org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.SrcReceipt? {
        val binding = localDspBinding ?: return null
        val receipt = binding.processor.currentSrcReceipt() ?: return null
        return receipt.takeIf { localDspBinding === binding && it.authority.sessionId == binding.sessionId &&
            playbackEvidenceOccurrence.value.sessionId == binding.sessionId }
    }
    private val playbackEvidenceOccurrenceState = MutableStateFlow(
        org.michimusic.core.models.SignalTruthPlaybackOccurrence())
    val playbackEvidenceOccurrence: kotlinx.coroutines.flow.StateFlow<
        org.michimusic.core.models.SignalTruthPlaybackOccurrence> = playbackEvidenceOccurrenceState

    private data class RendererPeriodBinding(val occurrence: org.michimusic.core.models.SignalTruthPlaybackOccurrence,
        val period: org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.RendererPeriod)
    @Volatile private var rendererPeriodBinding: RendererPeriodBinding? = null
    @Synchronized internal fun publishRendererPeriod(occurrence: org.michimusic.core.models.SignalTruthPlaybackOccurrence,
        periodId: androidx.media3.exoplayer.source.MediaSource.MediaPeriodId) {
        if (!occurrence.isBound || playbackEvidenceOccurrence.value != occurrence || periodId.isAd() || periodId.windowSequenceNumber < 0) return
        rendererPeriodBinding = RendererPeriodBinding(occurrence,
            org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.RendererPeriod(occurrence.sessionId, occurrence.mediaEpoch, periodId))
    }
    @Synchronized internal fun clearRendererPeriodIfOwned(sessionId: String) {
        if (rendererPeriodBinding?.occurrence?.sessionId == sessionId) rendererPeriodBinding = null
    }
    internal fun captureRendererPeriod(sessionId: String): org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor.RendererPeriod? {
        val b = rendererPeriodBinding ?: return null
        return b.period.takeIf { b.occurrence.sessionId == sessionId && playbackEvidenceOccurrence.value == b.occurrence && rendererPeriodBinding === b }
    }

    /** Called synchronously from the Media3 service transition callback. */
    @JvmStatic fun publishPlaybackEvidenceOccurrence(
        occurrence: org.michimusic.core.models.SignalTruthPlaybackOccurrence,
    ) {
        rendererPeriodBinding = null
        playbackEvidenceOccurrenceState.value = occurrence
        usbDacManager?.scheduleOwnedMixerReconciliation()
    }

    /** A closing service cannot clear a newer session's ownership token. */
    @JvmStatic fun clearPlaybackEvidenceOccurrenceIfOwned(sessionId: String) {
        if (sessionId.isBlank()) return
        synchronized(playbackEvidenceOccurrenceState) {
            if (playbackEvidenceOccurrenceState.value.sessionId == sessionId) {
                clearRendererPeriodIfOwned(sessionId)
                playbackEvidenceOccurrenceState.value =
                    org.michimusic.core.models.SignalTruthPlaybackOccurrence()
                usbDacManager?.scheduleOwnedMixerReconciliation()
            }
        }
    }
    /** Playback-owner boundary. A new controller endpoint revokes local PEQ immediately. */
    data class OutputAuthority(val endpointId: String, val isLocal: Boolean, val revision: Long)
    private val authorityState = MutableStateFlow(OutputAuthority("local_phone", true, 0L))
    val outputAuthority: kotlinx.coroutines.flow.StateFlow<OutputAuthority> = authorityState
    @JvmStatic fun publishOutputAuthority(endpointId: String, isLocal: Boolean) {
        val old = authorityState.value
        if (old.endpointId != endpointId || old.isLocal != isLocal) {
            authorityState.value = OutputAuthority(endpointId, isLocal, old.revision + 1L)
            usbDacManager?.scheduleOwnedMixerReconciliation()
        }
    }

    @JvmStatic
    val replayGainMode: ReplayGainMode
        get() = replayGainProcessor?.currentMode ?: ReplayGainMode.OFF

    @JvmStatic
    val replayGainPreAmp: ReplayGainPreAmp
        get() = replayGainProcessor?.currentPreAmp ?: ReplayGainPreAmp()

    @JvmStatic
    fun configureReplayGain(mode: ReplayGainMode, preAmp: ReplayGainPreAmp) {
        replayGainProcessor?.configure(mode, preAmp)
    }

    @JvmStatic
    var audioModeManager: AudioModeManager? = null
    @JvmStatic
    var signalTruthTracker: SignalTruthTracker? = null

    @JvmStatic
    var mockPcmFormatFlow: MutableStateFlow<PcmFormat?>? = null

    @JvmStatic
    var mockPcmFormatForTesting: PcmFormat? = null

    @JvmStatic
    var mockResumePcmStreamingResultForTesting: Boolean? = null

    @JvmStatic
    val pcmFormatFlow: Flow<PcmFormat?>
        get() = mockPcmFormatFlow ?: rtpPcmAudioTap?.currentFormat ?: emptyFlow()

    @JvmStatic
    fun getActivePcmFormat(): PcmFormat? = mockPcmFormatForTesting ?: rtpPcmAudioTap?.activeFormat

    @JvmStatic
    fun resetTestingOverrides() {
        stopPcmStreaming() // test lifecycle must not leak a worker thread or muted output
        publishOutputAuthority("local_phone", true)
        mockPcmFormatFlow = null
        mockPcmFormatForTesting = null
        mockResumePcmStreamingResultForTesting = null
        signalTruthTracker = null
        crossfeedProcessor = null
        localDspBinding?.let { unregisterLocalDsp(it.sessionId) }
        rendererPeriodBinding = null
        playbackEvidenceOccurrenceState.value = org.michimusic.core.models.SignalTruthPlaybackOccurrence()
        audioModeManager = null
        rtpPcmAudioTap = null
    }

    // A network callback may block indefinitely. NEVER invoke it on the Media3
    // audio-renderer thread: hand off through a bounded, nonblocking queue.
    private val networkLock = Any()
    private var networkWorker: BoundedPcmSender? = null

    @JvmStatic
    fun startPcmStreaming(listener: (ByteArray) -> Unit) {
        startPcmStreaming(listener, null)
    }

    @JvmStatic
    fun startPcmStreaming(listener: (ByteArray) -> Unit, sessionToken: String?) {
        synchronized(networkLock) {
            networkWorker?.close()
            networkWorker = null
            val tap = rtpPcmAudioTap ?: return
            var worker: BoundedPcmSender? = null
            // The callback identity is unique to this sender generation.
            val enqueue: (ByteArray) -> Unit = { bytes -> worker?.offer(bytes) }
            val next = BoundedPcmSender(
                send = listener,
                onFailure = { tap.reportSenderFailureIfCurrent(enqueue) },
            )
            worker = next
            tap.onFormatDiscontinuity = { next.discardPending() }
            tap.startSender(enqueue, sessionToken = sessionToken)
            networkWorker = next
            next.start()
        }
    }

    @JvmStatic
    fun stopPcmStreaming() {
        synchronized(networkLock) {
            rtpPcmAudioTap?.let { tap ->
                tap.stopSender()
                tap.onFormatDiscontinuity = null
            }
            networkWorker?.close()
            networkWorker = null
        }
    }

    @JvmStatic
    fun pausePcmStreaming() {
        synchronized(networkLock) {
            rtpPcmAudioTap?.isPaused = true
            networkWorker?.discardPending()
        }
    }

    @JvmStatic
    fun resumePcmStreaming(format: org.michimusic.core.models.PcmFormat, sessionToken: String? = null): Boolean {
        mockResumePcmStreamingResultForTesting?.let { return it }
        val tap = rtpPcmAudioTap ?: return false
        if (tap.hasDeliveryFault) return false
        if (tap.isRenegotiating) {
            val success = tap.completeRenegotiation(format, sessionToken)
            if (!success) return false
        } else {
            if (tap.activeFormat != null && tap.activeFormat != format) return false
            val activeToken = tap.activeSessionToken
            if (activeToken != null && sessionToken != null && activeToken != sessionToken) return false
            if (activeToken != null && sessionToken == null) return false
        }
        tap.isPaused = false
        return true
    }

    @JvmStatic
    val pcmStreamingDeliveryFailed: Boolean
        get() = rtpPcmAudioTap?.hasDeliveryFault == true

    @JvmStatic
    fun setMuteLocalOutput(muted: Boolean) {
        rtpPcmAudioTap?.muteLocalOutput = muted
    }
}
