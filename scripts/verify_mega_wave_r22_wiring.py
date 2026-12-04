#!/usr/bin/env python3
"""R22 fail-closed wiring checks; complement, never replace, Android tests."""
from pathlib import Path
import argparse
import re


def blocks(patch: str) -> dict[str, str]:
    parsed = {}
    for section in re.split(r"(?=^diff --git a/)", patch, flags=re.M):
        if not section.startswith("diff --git a/"):
            continue
        match = re.match(r"diff --git a/(.*?) b/", section)
        assert match
        assert match.group(1) not in parsed
        parsed[match.group(1)] = section
    return parsed


def new_file_body(block: str) -> str:
    assert "new file mode" in block
    return "".join(line[1:] for line in block.splitlines(keepends=True)
                   if line.startswith("+") and not line.startswith("+++"))


def validate(patch_path: Path) -> None:
    b = blocks(patch_path.read_text(encoding="utf-8"))
    ui = b["app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthMobileSheet.kt"]
    assert "+import org.michimusic.mobile.playback.SignalTruthFourAxisProjector" in ui
    assert "+                fourAxis = SignalTruthFourAxisProjector.project(safeObservation, graph))" in ui
    assert "+    fourAxis: org.michimusic.mobile.playback.SignalTruthFourAxisSummary," in ui
    assert "+        SignalTruthFourAxisPanel(fourAxis)" in ui
    panel = new_file_body(b["app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthFourAxisPanel.kt"])
    assert "summary.axes.forEach" in panel and "signal_truth_four_axes" in panel
    assert "contentDescription" in panel
    projector = new_file_body(b["app/src/main/java/org/michimusic/mobile/playback/SignalTruthFourAxisProjector.kt"])
    assert "causa no atribuida" in projector
    assert "Recepción, reproducción y DAC remoto siguen sin verificar." in projector
    assert "graph.destination == SignalDestination.MICHI_STREAM" in projector
    cue = new_file_body(b["app/src/main/java/org/michimusic/mobile/ui/components/wave2/Wave2CueImportAction.kt"])
    assert "Wave2CueTextDecoder.decodeStrict(bytes) ?: return null" in cue
    assert "Wave2CueOwnedQueuePolicy.preview(cueText" in cue
    assert "StandardCharsets.UTF_8.newDecoder()" not in cue
    decoder = new_file_body(b["player/src/main/java/org/michimusic/player/wave2/Wave2CueTextDecoder.kt"])
    assert "Charsets.UTF_16LE" in decoder and "Charsets.UTF_16BE" in decoder
    assert "CodingErrorAction.REPORT" in decoder
    assert "MAX_BYTES = 256 * 1024" in decoder
    assert "Wave2CueTextDecoderTest" in b["player/src/test/java/org/michimusic/player/wave2/Wave2CueTextDecoderTest.kt"]
    assert "SignalTruthFourAxisProjectorTest" in b["app/src/test/java/org/michimusic/mobile/playback/SignalTruthFourAxisProjectorTest.kt"]
    print("MEGA_WAVE_R22_WIRING=PASS axes_ui=true cue_saf=true safety_gate=true")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("patch", type=Path)
    validate(parser.parse_args().patch)
