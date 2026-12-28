package org.michimusic.mobile.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.SignalFlacIntegrityStatus
import org.michimusic.core.models.SignalFormat
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalMeasurementCoverage
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEpistemicClass
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.michimusic.player.PlayerDependencies
import java.io.File

/**
 * R4.1 live functional-state visual capture suite verifying Signal Truth UI renders
 * real True Peak / LUFS / coverage / all FLAC MD5 states / high-rate SAMPLE_PEAK_ONLY /
 * expired evidence / remote unconfirmed / RTL / high-contrast without crashing or clipping.
 */
@RunWith(AndroidJUnit4::class)
class SignalTruthR41LiveStatesCaptureTest {
    @get:Rule val compose = createComposeRule()

    private val prevOccurrence = PlayerDependencies.playbackEvidenceOccurrence.value

    @org.junit.Before
    fun isolateGlobalState() {
        // R4.3: Prevent shared MichiApplication state leakage across tests (e.g. captureFlacMd5VerifyingState flake).
        PlayerDependencies.publishPlaybackEvidenceOccurrence(SignalTruthPlaybackOccurrence())
    }

    @After
    fun restore() {
        PlayerDependencies.publishPlaybackEvidenceOccurrence(prevOccurrence)
    }

    private val nowMs = 50_000L
    private val flacTrack = Track(
        id = "r41-flac", title = "A View To A Kill", artist = "Duran Duran",
        album = "Reference Master", format = "flac", bitrate = 1411,
        sampleRate = 48_000, channels = 2, filepath = "/music/ref.flac",
        source = TrackSource.LOCAL, sourceId = "local",
    )
    private val epoch = SignalTruthEpoch(
        playbackSessionId = "r41-sess", trackGeneration = 1L, decoderGeneration = 1L,
        audioTrackGeneration = 1L, routeGeneration = 1L, endpointId = "local_phone",
        mediaEpoch = 1L, sourceId = SignalTruthRuntimeEvidenceGate.sourceOwnerId("local"),
        queueEntryId = "r41-q1",
    )
    private val occurrence = SignalTruthPlaybackOccurrence("r41-sess", 1L, "r41-q1", "r41-flac", "local")

    private fun receipt(stage: SignalTruthEvidenceStage, authority: EvidenceAuthority, at: Long = nowMs - 100L) =
        SignalTruthReceipt(epoch, stage, authority, EvidenceState.OBSERVED, at, at + 3_000L, "r41-live")

    private fun liveObservation(
        sampleRate: Int = 48_000,
        tpMode: String = "X4_POLYPHASE",
        tpDbtp: Double? = -13.99,
        tpState: SignalLevelState = SignalLevelState.VALOR_FINITO,
        flacStatus: SignalFlacIntegrityStatus = SignalFlacIntegrityStatus.MATCH,
        lastAdvanceMs: Long = nowMs - 100L,
    ): AudioSignalObservation {
        val fmt = SignalFormat("flac", 24, sampleRate, 2, bitrateBps = 1_411_000, bitrateKind = "FILE_AVG")
        return AudioSignalObservation(
            sourceFormat = fmt,
            decodedFormat = fmt,
            outputConfig = fmt,
            trackIdentity = "r41-flac",
            trackSourceId = "local",
            trackGeneration = 1L,
            audioTrackGeneration = 1L,
            routeGeneration = 1L,
            mediaEpoch = 1L,
            sourceObservedAtMs = nowMs - 200L,
            decodedObservedAtMs = nowMs - 100L,
            outputObservedAtMs = nowMs - 100L,
            routeObservedAtMs = nowMs - 100L,
            dspStatus = DspPipelineStatus(
                postDspPcmObserved = true,
                postDspMediaEpoch = 1L,
                postDspFramesProcessed = 48_000L,
                postDspPeakSinceEpochDbfs = -14.0f,
                postDspPeakDbfsDouble = -14.0,
                postDspLevelState = SignalLevelState.VALOR_FINITO,
                postDspObservedAtElapsedMs = nowMs - 100L,
                postDspTruePeakWindowDbtp = tpDbtp,
                postDspTruePeakSegmentDbtp = tpDbtp,
                postDspTruePeakMode = tpMode,
                postDspTruePeakLevelState = tpState,
                postDspMomentaryLufs = -14.0,
                postDspShortTermLufs = -14.1,
                postDspIntegratedLufs = -14.0,
                postDspLoudnessLevelState = SignalLevelState.VALOR_FINITO,
                postDspMeasurementCoverage = SignalMeasurementCoverage.PARTIAL,
            ),
            evidenceEpoch = epoch,
            evidenceReceipts = listOf(
                receipt(SignalTruthEvidenceStage.PCM_PROCESSOR, EvidenceAuthority.PCM_PROCESSOR),
                receipt(SignalTruthEvidenceStage.POST_DSP_PCM, EvidenceAuthority.PCM_PROCESSOR),
                receipt(SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, EvidenceAuthority.AUDIOTRACK_EVENT),
                receipt(SignalTruthEvidenceStage.ANDROID_ROUTE, EvidenceAuthority.ANDROID_ROUTE),
            ),
            flacMd5Status = flacStatus,
            flacMd5SamplesVerified = 96_000L,
            flacMd5ExpectedSamples = 96_000L,
            flacMd5MediaEpoch = 1L,
            lastPcmAdvanceElapsedMs = lastAdvanceMs,
            epistemicClass = SignalTruthEpistemicClass.E4_OBSERVED,
        )
    }

    private fun save(name: String) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir("signal_truth_r41_states"), "latest").apply { mkdirs() }
        val bmp = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun renderAndOpenDetails(
        obs: AudioSignalObservation,
        playbackActive: Boolean = true,
        evalNowMs: Long = nowMs,
        endpoint: PlaybackEndpoint = PlaybackEndpoint.LocalPhone,
        isRemote: Boolean = false,
        streamSelected: Boolean = false,
        highContrast: Boolean = false,
        rtl: Boolean = false,
        openDetails: Boolean = true,
    ) {
        PlayerDependencies.publishPlaybackEvidenceOccurrence(occurrence)
        compose.setContent {
            val prefs = VisualPreferences(highContrast = highContrast, reducedMotion = true)
            val dir = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            MichiTheme {
                CompositionLocalProvider(LocalVisualPreferences provides prefs, LocalLayoutDirection provides dir) {
                    Box(Modifier.fillMaxSize()) {
                        SignalTruthMobileSheet(
                            observation = obs,
                            activeEndpoint = endpoint,
                            currentTrack = flacTrack,
                            isRemote = isRemote,
                            streamSelectedBySession = streamSelected,
                            queueEntryId = "r41-q1",
                            evidenceNowMsOverride = evalNowMs,
                            playbackActive = playbackActive,
                            onOpenEqualizer = {},
                            onOpenOutputRoutes = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        if (openDetails && !isRemote) {
            compose.waitForIdle()
            compose.onNodeWithTag("signal_truth_technical_toggle").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    compose.onNodeWithTag("signal_truth_integrity_card").fetchSemanticsNode()
                    true
                }.getOrDefault(false)
            }
            compose.waitForIdle()
        }
    }

    @Test fun captureLiveTruePeakLufsAndFlacMatch() {
        renderAndOpenDetails(liveObservation())
        compose.onNodeWithTag("signal_truth_levels_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("dBTP", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("LUFS", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_01_live_tp_lufs_details")
        compose.onNodeWithTag("signal_truth_integrity_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("coincide con la referencia", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_02_flac_md5_match")
    }

    @Test fun captureFlacMd5MismatchAnd192k() {
        renderAndOpenDetails(
            liveObservation(
                sampleRate = 192_000,
                tpMode = "SAMPLE_PEAK_ONLY",
                tpDbtp = null,
                tpState = SignalLevelState.SIN_DATOS,
                flacStatus = SignalFlacIntegrityStatus.MISMATCH,
            ),
        )
        compose.onNodeWithTag("signal_truth_levels_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("solo pico de muestra", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_03_192k_sample_peak_only")
        compose.onNodeWithTag("signal_truth_integrity_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("difiere de la referencia", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_04_flac_md5_mismatch")
    }

    @Test fun captureFlacMd5VerifyingState() {
        renderAndOpenDetails(liveObservation(flacStatus = SignalFlacIntegrityStatus.VERIFYING))
        compose.onNodeWithTag("signal_truth_integrity_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("Verificación en curso", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_08_flac_md5_verifying")
    }

    @Test fun captureFlacMd5NotCompleteState() {
        renderAndOpenDetails(liveObservation(flacStatus = SignalFlacIntegrityStatus.NOT_COMPLETE))
        compose.onNodeWithTag("signal_truth_integrity_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("Verificación incompleta", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_09_flac_md5_not_complete")
    }

    @Test fun captureExpiredEvidenceClearsLiveLevels() {
        renderAndOpenDetails(liveObservation(), evalNowMs = nowMs + 5_000L)
        compose.onNodeWithTag("signal_truth_levels_card").performScrollTo()
        assertTrue(compose.onAllNodesWithText("Sin datos", substring = true).fetchSemanticsNodes().isNotEmpty())
        save("state_05_expired_evidence")
    }

    @Test fun captureRemoteUnconfirmedStreamHighContrastAndRtl() {
        val streamEndpoint = PlaybackEndpoint(
            id = "stream-1",
            name = "Michi Receiver",
            type = EndpointType.STREAM_RECEIVER,
            isLocal = false,
        )
        renderAndOpenDetails(
            liveObservation(flacStatus = SignalFlacIntegrityStatus.IDLE),
            endpoint = streamEndpoint,
            isRemote = true,
            streamSelected = true,
            openDetails = false,
        )
        compose.onNodeWithTag("signal_truth_popup").assertExists()
        save("state_06_remote_unconfirmed_stream")
    }

    @Test fun captureHighContrastAndRtlInitial() {
        renderAndOpenDetails(liveObservation(), highContrast = true, rtl = true, openDetails = false)
        compose.onNodeWithTag("signal_truth_popup").assertExists()
        save("state_07_high_contrast_rtl")
    }

    private fun bitmapDiffPixels(a: Bitmap, b: Bitmap): Int {
        if (a.width != b.width || a.height != b.height) return Int.MAX_VALUE
        val w = a.width
        val h = a.height
        val rowA = IntArray(w)
        val rowB = IntArray(w)
        var diff = 0
        for (y in 0 until h) {
            a.getPixels(rowA, 0, w, 0, y, w, 1)
            b.getPixels(rowB, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if (rowA[x] != rowB[x]) diff++
            }
        }
        return diff
    }

    /**
     * R4.2 / R4.3: Drives SignalTruthMobileSheet from a REAL ExoPlayer + Wave2PostDspPcmObserver +
     * SignalTruthTracker with reducedMotion = false to prove live Neon Flow pixel animation while
     * playing, clean halt when paused, and static output under reducedMotion = true.
     */
    @Test fun captureLiveExoPlayerSignalTruthAndNeonFlowMotion() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val wavFile = File(ctx.cacheDir, "r42_live_neon.wav")
        // Build 6.0 s 48 kHz 16-bit stereo WAV (-12 dBFS 1 kHz sine) so playback stays active
        // through both the playing and reducedMotion checks even on slower CI API 36 runners.
        val fs = 48_000
        val frames = fs * 6
        val dataBytes = frames * 4
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2)
            putInt(fs); putInt(fs * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(dataBytes)
        }.array()
        val pcm = java.nio.ByteBuffer.allocate(dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (n in 0 until frames) {
            val s = (0.25 * kotlin.math.sin(2.0 * kotlin.math.PI * 1000.0 * n / fs) * 32768.0)
                .toInt().coerceIn(-32768, 32767).toShort()
            pcm.putShort(s); pcm.putShort(s)
        }
        wavFile.outputStream().use { it.write(header); it.write(pcm.array()) }

        val observer = org.michimusic.player.Wave2PostDspPcmObserver(elapsedClockMs = { android.os.SystemClock.elapsedRealtime() })
        val tracker = org.michimusic.player.SignalTruthTracker(
            elapsedClockMs = { android.os.SystemClock.elapsedRealtime() },
            postDspPcmObserver = observer,
        )
        var exo: androidx.media3.exoplayer.ExoPlayer? = null
        val liveObsState = androidx.compose.runtime.mutableStateOf(AudioSignalObservation())
        val isPlayingState = androidx.compose.runtime.mutableStateOf(true)
        val reducedMotionState = androidx.compose.runtime.mutableStateOf(false)
        val liveTrack = flacTrack.copy(id = "r42-live-wav", format = "wav", filepath = wavFile.absolutePath)
        val liveOcc = SignalTruthPlaybackOccurrence("r42-live-sess", 42L, "r42-live-q", liveTrack.id, "local")
        PlayerDependencies.publishPlaybackEvidenceOccurrence(liveOcc)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val sink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(ctx)
                    .setAudioProcessors(arrayOf(observer))
                    .build()
                val rf = androidx.media3.exoplayer.RenderersFactory { h, _, l, _, _ ->
                    arrayOf(
                        androidx.media3.exoplayer.audio.MediaCodecAudioRenderer(
                            ctx, androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT, h, l, sink,
                        ),
                    )
                }
                exo = androidx.media3.exoplayer.ExoPlayer.Builder(ctx, rf).build().apply {
                    tracker.onMediaItemTransitionPending(liveTrack.id, 42L, "r42-live-sess", "r42-live-q")
                    tracker.onTrackFileMetadata(liveTrack, null, 42L)
                    tracker.setPlaybackActive(true)
                    observer.beginMediaEpoch(42L)
                    tracker.onPcmFormatDecoded(org.michimusic.core.models.PcmFormat(fs, 2, 16, "pcm_s16le"), 42L, 42L)
                    tracker.onAudioTrackInitialized(fs, 2, androidx.media3.common.C.ENCODING_PCM_16BIT, 42L)
                    tracker.onAudioTrackPlaybackSample(42L)
                    setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(wavFile)))
                    prepare()
                    play()
                }
            }
            compose.setContent {
                val prefs = VisualPreferences(highContrast = false, reducedMotion = reducedMotionState.value)
                MichiTheme {
                    CompositionLocalProvider(LocalVisualPreferences provides prefs) {
                        Box(Modifier.fillMaxSize()) {
                            SignalTruthMobileSheet(
                                observation = liveObsState.value,
                                activeEndpoint = PlaybackEndpoint.LocalPhone,
                                currentTrack = liveTrack,
                                isRemote = false,
                                streamSelectedBySession = false,
                                queueEntryId = "r42-live-q",
                                playbackActive = isPlayingState.value,
                                onOpenEqualizer = {},
                                onOpenOutputRoutes = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            // Wait until real ExoPlayer feeds >= 480ms into Wave2PostDspPcmObserver
            val deadline = android.os.SystemClock.elapsedRealtime() + 8_000L
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    tracker.recompute()
                    liveObsState.value = tracker.observation.value
                }
                if (liveObsState.value.dspStatus.postDspFramesProcessed >= fs / 2L) break
                Thread.sleep(80L)
            }
            assertTrue("Expected live ExoPlayer frames >= 24000, got ${liveObsState.value.dspStatus.postDspFramesProcessed}",
                liveObsState.value.dspStatus.postDspFramesProcessed >= fs / 2L)
            // R45-06: Compute ROI diff specifically on the Neon Flow rail connector region
            val popupBounds = compose.onNodeWithTag("signal_truth_popup").fetchSemanticsNode().boundsInRoot
            val railBounds = compose.onNodeWithTag("signal_truth_rail", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            fun cropRail(popupBmp: Bitmap): Bitmap {
                val left = (railBounds.left - popupBounds.left).toInt().coerceIn(0, popupBmp.width - 1)
                val top = (railBounds.top - popupBounds.top).toInt().coerceIn(0, popupBmp.height - 1)
                val width = railBounds.width.toInt().coerceAtLeast(1).coerceAtMost(popupBmp.width - left)
                val height = railBounds.height.toInt().coerceAtLeast(1).coerceAtMost(popupBmp.height - top)
                return Bitmap.createBitmap(popupBmp, left, top, width, height)
            }
            // Capture two live frames while Neon Flow animates with reducedMotion = false
            val bmpT0 = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            Thread.sleep(280L)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                tracker.recompute()
                liveObsState.value = tracker.observation.value
            }
            val bmpT1 = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            val playingDiff = bitmapDiffPixels(bmpT0, bmpT1)
            val railPlayingDiff = bitmapDiffPixels(cropRail(bmpT0), cropRail(bmpT1))
            android.util.Log.i("R45_NEON_RAIL", "playingPopupDiff=$playingDiff playingRailDiff=$railPlayingDiff")
            assertTrue("Expected Neon Flow popup to animate (diff > 0), got $playingDiff", playingDiff > 0)
            assertTrue("Expected Neon Flow rail ROI to animate (diff > 0), got $railPlayingDiff", railPlayingDiff > 0)

            // Verify reducedMotion = true keeps output static even while playing live PCM.
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                reducedMotionState.value = true
                tracker.recompute()
                liveObsState.value = tracker.observation.value
            }
            compose.waitForIdle()
            val bmpRm0 = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            Thread.sleep(120L)
            val bmpRm1 = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            val rmDiff = bitmapDiffPixels(bmpRm0, bmpRm1)
            val railRmDiff = bitmapDiffPixels(cropRail(bmpRm0), cropRail(bmpRm1))
            android.util.Log.i("R45_NEON_RAIL", "reducedMotionPopupDiff=$rmDiff reducedMotionRailDiff=$railRmDiff")
            assertTrue("Expected static Neon Flow popup under reducedMotion=true (diff == 0), got $rmDiff", rmDiff == 0)
            assertTrue("Expected static Neon Flow rail ROI under reducedMotion=true (diff == 0), got $railRmDiff", railRmDiff == 0)
            // Persist playing capture now that live timing checks have completed.
            run {
                val dir = File(ctx.getExternalFilesDir("signal_truth_r41_states"), "latest").apply { mkdirs() }
                File(dir, "state_10_live_exoplayer_neon_flow_playing.png").outputStream().use {
                    check(bmpT1.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }

            // Pause playback with reducedMotion=false and verify Neon Flow stops cleanly
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                reducedMotionState.value = false
                exo?.pause()
                tracker.setPlaybackActive(false)
                tracker.recompute()
                liveObsState.value = tracker.observation.value
                isPlayingState.value = false
            }
            compose.waitForIdle()
            val bmpP0 = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            Thread.sleep(280L)
            val bmpP1 = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            val pausedDiff = bitmapDiffPixels(bmpP0, bmpP1)
            val railPausedDiff = bitmapDiffPixels(cropRail(bmpP0), cropRail(bmpP1))
            android.util.Log.i("R45_NEON_RAIL", "pausedPopupDiff=$pausedDiff pausedRailDiff=$railPausedDiff")
            assertTrue("Expected paused Neon Flow popup to stop (diff == 0), got $pausedDiff", pausedDiff == 0)
            assertTrue("Expected paused Neon Flow rail ROI to stop (diff == 0), got $railPausedDiff", railPausedDiff == 0)
            save("state_11_live_exoplayer_paused")
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { exo?.release() }
            wavFile.delete()
        }
    }
}
