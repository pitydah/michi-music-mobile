#!/usr/bin/env python3
"""Isolated regression checks for the AVD runner and asset gate; not Android QA."""
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
AUDIT = ROOT / 'scripts/audit_fdroid_sbom_licenses.py'
AVD = ROOT / 'scripts/verify_mega_wave_r26_visual_avd.sh'
MOCK_ADB = r'''#!/usr/bin/env bash
set -eu
printf '%s\n' "$*" >> "$MOCK_LOG"
if [[ "$*" == devices ]]; then printf 'List of devices attached\nemulator-5554\tdevice\n'; exit 0; fi
[[ "${1:-}" == -s && "${2:-}" == emulator-5554 ]] || exit 9
shift 2
case "$*" in
  get-state) echo device;;
  'shell wm density') printf 'Physical density: 320\nOverride density: 240\n';;
  'shell wm size') echo 'Physical size: 1080x1920'; if [[ "${MOCK_NO_OVERRIDE:-0}" != 1 ]]; then echo 'Override size: 900x1500'; fi;;
  'shell settings get system font_scale') if [[ "${MOCK_NO_OVERRIDE:-0}" == 1 ]]; then echo null; else echo 1.3; fi;;
  'shell am instrument -w'*) if [[ "${MOCK_INSTR_FAIL:-0}" == 1 ]]; then echo 'FAILURES!!!'; else echo 'OK (2 tests)'; fi;;
  pull*) d="${!#}"; mkdir -p "$d"
     for width in 320 330 360 393 480; do for scale in 1.0 1.5 2.0; do for name in empty system_font; do
       if [[ "${MOCK_MISSING_CAPTURE:-0}" == 1 && "$width:$scale:$name" == 330:1.5:system_font ]]; then continue; fi
       printf 'mock capture' > "$d/signal_truth_${name}_${width}dp_${scale}x.png"
     done; done; done;;
  install*|'shell wm size '*|'shell settings put '*|'shell settings delete '*) :;;
  *) exit 8;;
esac
'''

def avd_case(name, fail=None, no_override=False):
    with tempfile.TemporaryDirectory() as tmp:
        t=Path(tmp);(t/'scripts').mkdir();(t/'bin').mkdir()
        shutil.copy(AVD,t/'scripts/run.sh')
        (t/'gradlew').write_text('#!/bin/sh\nexit 0\n');(t/'gradlew').chmod(0o755)
        (t/'bin/adb').write_text(MOCK_ADB);(t/'bin/adb').chmod(0o755)
        env=os.environ.copy();env.pop('ANDROID_SERIAL',None);env.pop('ALLOW_PHYSICAL_DEVICE',None)
        env.update(PATH=str(t/'bin')+os.pathsep+env['PATH'],MOCK_LOG=str(t/'adb.log'),OUTPUT_DIR=str(t/'out'))
        if fail: env[fail]='1'
        if no_override: env['MOCK_NO_OVERRIDE']='1'
        result=subprocess.run(['bash',str(t/'scripts/run.sh')],env=env,capture_output=True,text=True)
        lines=(t/'adb.log').read_text().splitlines()
        assert (result.returncode!=0)==bool(fail),(name,result.stdout,result.stderr)
        assert lines[-2].endswith('wm size reset' if no_override else 'wm size 900x1500'),lines[-2:]
        assert lines[-1].endswith('settings delete system font_scale' if no_override else 'settings put system font_scale 1.3'),lines[-2:]
        if not fail:
            assert sum('shell am instrument' in line for line in lines)==15
            assert any('wm size 495x' in line for line in lines), '330dp must use override density 240'
            assert '15/15 configurations' in result.stdout
        if fail=='MOCK_MISSING_CAPTURE': assert 'missing capture' in result.stdout
        print('PASS',name)

# Exercise the real asset checker in a temporary fixture. No global repo scan.
spec=importlib.util.spec_from_file_location('audit', AUDIT)
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
with tempfile.TemporaryDirectory() as tmp:
    t=Path(tmp); assets=t/'app/src/main/assets/licenses';assets.mkdir(parents=True)
    for name in ('OPRA-ATTRIBUTION.txt','CC-BY-SA-4.0-LICENSE.txt'):
        shutil.copy(ROOT/'app/src/main/assets/licenses'/name,assets/name)
    assert module.check_opra_assets(t)==[];print('PASS assets intact')
    (assets/'CC-BY-SA-4.0-LICENSE.txt').write_bytes(b'stub')
    assert 'CC_BY_SA_LEGALCODE_MISSING_OR_HASH_MISMATCH' in module.check_opra_assets(t);print('PASS modified license rejected')
    (assets/'OPRA-ATTRIBUTION.txt').unlink()
    assert 'MISSING_OPRA_ATTRIBUTION' in module.check_opra_assets(t);print('PASS missing notice rejected')
avd_case('15 cells and exact override restored')
avd_case('instrumentation failure restores original', 'MOCK_INSTR_FAIL')
avd_case('missing screenshot fails and restores', 'MOCK_MISSING_CAPTURE', no_override=True)
print('R27.7 tooling 6 PASS (mock ADB and asset fixtures only)')
