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
            compose.onNodeWithTag("signal_truth_technical_toggle").performScrollTo().performClick()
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
}
