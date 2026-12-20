package org.michimusic.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.core.models.SignalEvidenceType

class SignalTruthChainPresentationTest {
    private fun node(id: String, branch: String, evidence: SignalEvidenceType = SignalEvidenceType.UNKNOWN) =
        SignalStageUi(id, branch, "Nombre", "No observado", evidence, "local_phone", 0L)

    @Test fun preservesDifferentBranchesWithoutInventingConnectors() {
        val stages = listOf(node("main:source", "main"), node("main:decode", "main"),
            node("rtp:sender", "rtp"), node("local:monitor", "local"))
        val sections = SignalTruthChainPresentation.sections(stages)
        assertEquals(listOf("main", "rtp", "local"), sections.map { it.branchId })
        assertEquals(listOf("main:source", "main:decode"), sections.first().stages.map { it.stableId })
        assertEquals("Rama Michi Stream · envío RTP", SignalTruthChainPresentation.branchTitle("rtp"))
    }

    @Test fun interleavedBranchRetainsOrderInsteadOfMovingNodes() {
        val stages = listOf(node("main:1", "main"), node("rtp:2", "rtp"), node("main:3", "main"))
        assertEquals(listOf("main", "rtp", "main"),
            SignalTruthChainPresentation.sections(stages).map { it.branchId })
        assertEquals(stages.map { it.stableId },
            SignalTruthChainPresentation.sections(stages).flatMap { it.stages }.map { it.stableId })
    }

    @Test fun unknownIsStillUnknownAndHasNoInventedNumericFormat() {
        val stage = node("main:decode", "main")
        assertEquals(SignalEvidenceType.UNKNOWN, stage.evidenceType)
        assertEquals("PCM pendiente de observación", SignalTruthChainPresentation.summary(stage))
        assertEquals("Decodificación PCM", SignalTruthChainPresentation.label(stage))
    }

    @Test fun actionableStagesExposeClearControlNamesWithoutNewDspEngines() {
        assertEquals("Editar ecualizador", SignalTruthChainPresentation.actionLabel(SignalStageAction.OPEN_EQ))
        assertEquals("Elegir perfil", SignalTruthChainPresentation.actionLabel(SignalStageAction.HEADPHONE_PROFILE))
        assertEquals("Ajustar ReplayGain", SignalTruthChainPresentation.actionLabel(SignalStageAction.REPLAY_GAIN))
        assertEquals("Ajustar crossfeed", SignalTruthChainPresentation.actionLabel(SignalStageAction.CROSSFEED))
        assertEquals("Ajustar SRC", SignalTruthChainPresentation.actionLabel(SignalStageAction.SRC))
        assertEquals("Ajustar TPDF", SignalTruthChainPresentation.actionLabel(SignalStageAction.TPDF))
        assertEquals("Ajustar mezclador USB", SignalTruthChainPresentation.actionLabel(SignalStageAction.USB_MIXER))
        assertNull(SignalTruthChainPresentation.actionLabel(SignalStageAction.NONE))
    }

    @Test fun observedRoutePreservesRealDeviceNameInValueAndScopeInContext() {
        val speaker = SignalStageUi(
            stableId = "main:route",
            branchId = "main",
            label = "Ruta de salida Android",
            summary = "Altavoz del teléfono",
            evidenceType = SignalEvidenceType.OBSERVED,
            origin = "local_phone",
            freshnessMs = 100L,
        )
        val displaySpeaker = SignalTruthChainPresentation.display(speaker)
        assertEquals("Salida de audio", displaySpeaker.title)
        assertEquals("Altavoz del teléfono", displaySpeaker.value)
        assertEquals("Ruta observada", displaySpeaker.context)

        val usb = speaker.copy(summary = "FiiO KA13 USB DAC")
        val displayUsb = SignalTruthChainPresentation.display(usb)
        assertEquals("FiiO KA13 USB DAC", displayUsb.value)
        assertEquals("Ruta observada", displayUsb.context)

        val unknown = speaker.copy(
            summary = "Salida Android sin identificar",
            evidenceType = SignalEvidenceType.UNKNOWN,
            note = "Pendiente de confirmar; la salida física no está verificada.",
        )
        val displayUnknown = SignalTruthChainPresentation.display(unknown)
        assertEquals("Salida de audio", displayUnknown.title)
        assertEquals("Salida Android sin identificar", displayUnknown.value)
        assertEquals("Pendiente de confirmar; la salida física no está verificada.", displayUnknown.context)
    }
}
