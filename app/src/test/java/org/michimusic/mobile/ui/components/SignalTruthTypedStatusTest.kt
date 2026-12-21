package org.michimusic.mobile.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.SignalEvidenceType

class SignalTruthTypedStatusTest {

    @Test
    fun `negative phrases never map to observed cyan or active violet`() {
        val neutralColor = Color(0xFF98A8B8)
        val amberColor = Color(0xFFEFBA75)

        val offRg = resolveSignalSettingVisualStatus(
            stableId = "settings:replaygain",
            evidenceType = SignalEvidenceType.OBSERVED,
            isCurrentGeneration = true,
            replayGainEnabled = false,
        )
        assertEquals(SignalSettingVisualStatus.OFF, offRg)
        assertEquals(null to neutralColor, signalSettingStatusColor(offRg, highContrast = false))

        val offSrc = resolveSignalSettingVisualStatus(
            stableId = "settings:src",
            evidenceType = SignalEvidenceType.OBSERVED,
            isCurrentGeneration = true,
            srcTargetHz = 0,
        )
        assertEquals(SignalSettingVisualStatus.OFF, offSrc)
        assertNull(signalSettingStatusColor(offSrc, highContrast = false).first)

        val pendingCrossfeed = resolveSignalSettingVisualStatus(
            stableId = "settings:crossfeed",
            evidenceType = SignalEvidenceType.OBSERVED, // stale stage evidence must not force cyan
            isCurrentGeneration = true,
            crossfeedEnabled = true,
        )
        assertEquals(SignalSettingVisualStatus.REQUESTED_PENDING, pendingCrossfeed)
        assertEquals(amberColor, signalSettingStatusColor(pendingCrossfeed, highContrast = false).first)
    }

    @Test
    fun `historical observed evidence downgrades to neutral without glow dot`() {
        val status = resolveSignalSettingVisualStatus(
            stableId = "stage:android_output",
            evidenceType = SignalEvidenceType.OBSERVED,
            isCurrentGeneration = false,
        )
        assertEquals(SignalSettingVisualStatus.HISTORICAL, status)
        val (dot, text) = signalSettingStatusColor(status, highContrast = false)
        assertNull(dot)
        assertEquals(Color(0xFF98A8B8), text)
    }

    @Test
    fun `error and unavailable remain distinct from observed and active`() {
        val err = resolveSignalSettingVisualStatus(
            stableId = "stage:dac",
            evidenceType = SignalEvidenceType.OBSERVED,
            isError = true,
        )
        assertEquals(SignalSettingVisualStatus.ERROR, err)
        assertEquals(Color(0xFFF5A0B1), signalSettingStatusColor(err, highContrast = false).first)

        val unavailable = resolveSignalSettingVisualStatus(
            stableId = "stage:dac",
            evidenceType = SignalEvidenceType.UNKNOWN,
        )
        assertEquals(SignalSettingVisualStatus.UNKNOWN, unavailable)
        assertNull(signalSettingStatusColor(unavailable, highContrast = false).first)

        val declared = resolveSignalSettingVisualStatus(
            stableId = "stage:dac_caps",
            evidenceType = SignalEvidenceType.DECLARED,
        )
        assertEquals(SignalSettingVisualStatus.UNKNOWN, declared)
        assertNull(signalSettingStatusColor(declared, highContrast = false).first)
    }

    @Test
    fun `current observed stage maps to cyan and configured maps to amber`() {
        val observed = resolveSignalSettingVisualStatus(
            stableId = "stage:pcm_decode",
            evidenceType = SignalEvidenceType.OBSERVED,
            isCurrentGeneration = true,
        )
        assertEquals(SignalSettingVisualStatus.OBSERVED_CURRENT, observed)
        assertEquals(Color(0xFF75E5EF), signalSettingStatusColor(observed, highContrast = false).first)

        val configured = resolveSignalSettingVisualStatus(
            stableId = "stage:eq",
            evidenceType = SignalEvidenceType.CONFIGURED,
            isCurrentGeneration = true,
        )
        assertEquals(SignalSettingVisualStatus.CONFIGURED_NOT_EFFECTIVE, configured)
        assertEquals(Color(0xFFEFBA75), signalSettingStatusColor(configured, highContrast = false).first)
    }

    @Test
    fun `effective observed receipt activates violet ACTIVE_CURRENT and unavailable stays neutral`() {
        val activeRg = resolveSignalSettingVisualStatus(
            stableId = "settings:replaygain",
            evidenceType = SignalEvidenceType.OBSERVED,
            isCurrentGeneration = true,
            replayGainEnabled = true,
            isEffectiveObserved = true,
        )
        assertEquals(SignalSettingVisualStatus.ACTIVE_CURRENT, activeRg)
        assertEquals(Color(0xFFC6AAF8), signalSettingStatusColor(activeRg, highContrast = false).first)

        val activeCf = resolveSignalSettingVisualStatus(
            stableId = "settings:crossfeed",
            evidenceType = SignalEvidenceType.CONFIGURED,
            isCurrentGeneration = true,
            crossfeedEnabled = true,
            isEffectiveObserved = true,
        )
        assertEquals(SignalSettingVisualStatus.ACTIVE_CURRENT, activeCf)

        val unavailableTpdf = resolveSignalSettingVisualStatus(
            stableId = "settings:tpdf",
            evidenceType = SignalEvidenceType.CONFIGURED,
            isCurrentGeneration = true,
            tpdfEnabled = true,
            isAvailable = false,
        )
        assertEquals(SignalSettingVisualStatus.UNAVAILABLE, unavailableTpdf)
        assertNull(signalSettingStatusColor(unavailableTpdf, highContrast = false).first)

        val offTpdf = resolveSignalSettingVisualStatus(
            stableId = "settings:tpdf",
            evidenceType = SignalEvidenceType.OBSERVED,
            isCurrentGeneration = true,
            tpdfEnabled = false,
            isEffectiveObserved = true,
        )
        assertEquals(SignalSettingVisualStatus.OFF, offTpdf)
    }
}
