#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthQuickLayoutPolicy.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunSignalTruthResponsive.kt" -include-runtime -d "$TMP/quick-layout.jar"
java -jar "$TMP/quick-layout.jar"
python3 - "$ROOT" <<'PYTEST'
from pathlib import Path
import sys
r=Path(sys.argv[1]);ui=r/'app/src/main/java/org/michimusic/mobile/ui/components'
np=(r/'app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt').read_text()
sheet=(ui/'SignalTruthMobileSheet.kt').read_text()
menu=(ui/'TrackActionMenu.kt').read_text()
checks = 0
def verify(condition, label):
 global checks
 assert condition, label
 checks += 1
verify('wave2_cue_now_playing_entry' not in np, 'CUE removed from Now Playing footer')
verify('onImportCue = if (' in np, 'CUE action gated by local playback')
verify('onImportCue()' in menu, 'Contextual gesture wired')
verify('Wave2SignalTruthBackendSection(' not in np, 'Legacy duplicate diagnostic removed')
verify('launchRequestId = cueImportRequestSerial' in np, 'Picker stays mounted')
cue=(ui/'wave2/Wave2CueImportAction.kt').read_text()
verify('LaunchedEffect(launchRequestId)' in cue and 'if (!showLaunchButton' in cue, 'One-shot CUE launch')
verify('PickerRequest(stamp, queueFingerprint, candidates)' in cue, 'Owner/queue CUE fence preserved')
verify(sheet.count('SignalTruthFourAxisPanel(fourAxis)') == 1, 'Exactly one four-axis panel')
verify(sheet.index('SignalTruthFourAxisPanel(fourAxis)') > sheet.index('if (showTechnicalDetails)'), 'Technical disclosure')
verify('SignalTruthVisualPanel(' not in sheet, 'No second visual trail')
for name in ['SignalTruthAudioModeControls.kt','SignalTruthHeadphoneControls.kt']:
 s=(ui/name).read_text()
 verify('signalTruthStackThreeChoices(' in s, name + ' responsive')
 verify('Modifier.fillMaxWidth()' in s and 'heightIn(min = 48.dp)' in s, name + ' touch target')
print(f'KILLCRITIC_WIRING={checks}/{checks} PASS')
PYTEST
