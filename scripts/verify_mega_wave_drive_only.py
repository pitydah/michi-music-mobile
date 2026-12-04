#!/usr/bin/env python3
"""R27.90: verify a pinned cumulative patch in a temporary host-only fixture.

No checkout, SDK, Gradle, NDK, network, APK, hardware or GitHub mutation.
Only new-file sections are materialized. Existing-file preimages remain unverified.
--run-host explicitly executes the pinned project's isolated tests, not arbitrary patches.
"""
from __future__ import annotations
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

BASE = 'ac3e5b6e4a17979bb03380e9e7511bf56dc4c315'
HEADER = re.compile(rb'^diff --git a/([A-Za-z0-9_./+@-]+) b/([A-Za-z0-9_./+@-]+)$')
SHA = re.compile(r'[0-9a-f]{64}\Z')
SCOPE = 'scripts/mega_wave_audio_scope_manifest.txt'
HOST_GATES = (
    ('drive_gate', ('python3','-m','unittest','discover','-s','scripts','-p','test_wave2_drive_only.py')),
    ('qa', ('python3','-m','unittest','discover','-s','scripts','-p','test_wave2_fdroid_inventory.py')),
    ('apk', ('python3','-m','unittest','discover','-s','scripts','-p','test_wave2_apk*.py')),
    ('schema', ('python3','-m','unittest','discover','-s','scripts','-p','test_wave2_cyclonedx_schema.py')),
    ('native_provision', ('python3','-m','unittest','discover','-s','scripts','-p','test_wave2_lossless_provision.py')),
    ('assets', ('python3','scripts/audit_fdroid_sbom_licenses.py','--assets-only')),
    ('lossless', ('bash','scripts/mega-wave-lossless-jvm/run.sh')),
    ('gapless', ('bash','scripts/verify_mega_wave_gapless_pcm_jvm.sh')),
    ('usb_output', ('bash','scripts/verify_mega_wave_usb_media3_output_jvm.sh')),
)


def valid_path(path: str) -> bool:
    return all(part not in ('', '.', '..', '.git') and not part.endswith('.') for part in path.split('/'))


def sections(raw: bytes):
    if not raw.startswith(b'diff --git ') or not raw.endswith(b'\n') or b'\x00' in raw or b'\r' in raw:
        raise ValueError('invalid cumulative patch envelope')
    files = {}; new = {}
    for part in re.split(rb'(?=^diff --git )',raw,flags=re.M)[1:]:
        lines = part.splitlines()
        match = HEADER.fullmatch(lines[0])
        if not match or match[1] != match[2]:
            raise ValueError('unsupported path or rename')
        path = match[1].decode('ascii')
        if not valid_path(path) or path in files:
            raise ValueError('unsafe or duplicate path: '+path)
        # Require explicit side headers and text hunks. Reject modes, binary,
        # renames, copies or metadata-only transformations outside this format.
        i=1; is_new=False
        if lines[i] in (b'new file mode 100644',b'new file mode 100755'):
            is_new=True; i+=1
        if re.fullmatch(rb'index [0-9a-f]+\.\.[0-9a-f]+(?: 100(?:644|755))?',lines[i]): i+=1
        expected_old = b'--- /dev/null' if is_new else b'--- a/'+match[1]
        if lines[i] != expected_old or lines[i+1] != b'+++ b/'+match[1] or not lines[i+2].startswith(b'@@ '):
            raise ValueError('unexpected diff metadata: '+path)
        files[path]=part
        if is_new: new[path]=part
    if not files or list(files) != sorted(files) or SCOPE not in new:
        raise ValueError('noncanonical order or absent new-file scope manifest')
    return files,new


def execute(argv, cwd, timeout=180):
    # Remove Git environment overrides: run against the isolated fixture only.
    env={k:v for k,v in os.environ.items() if not k.startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1',GIT_CONFIG_GLOBAL=os.devnull, GIT_CEILING_DIRECTORIES=str(cwd.parent),PYTHONDONTWRITEBYTECODE='1')
    return subprocess.run(argv,cwd=cwd,env=env,check=True,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout).stdout


def verify(patch: Path, expected: str, run_host: bool):
    if not SHA.fullmatch(expected): raise ValueError('independent lowercase SHA-256 required')
    raw=patch.read_bytes(); digest=hashlib.sha256(raw).hexdigest()
    if digest != expected: raise ValueError('patch SHA-256 mismatch')
    files,new=sections(raw)
    with tempfile.TemporaryDirectory(prefix='wave2-drive-') as temp:
        root=Path(temp); fixture=root/'fixture'; fixture.mkdir()
        snapshot=root/'cumulative.patch'; snapshot.write_bytes(raw)
        new_patch=root/'new.patch'; new_patch.write_bytes(b''.join(new.values()))
        execute(['git','apply','--numstat',str(snapshot)],fixture)
        execute(['git','apply','--check',str(new_patch)],fixture)
        execute(['git','apply',str(new_patch)],fixture)
        manifest=[line.strip() for line in (fixture/SCOPE).read_text(encoding='utf-8').splitlines() if line.strip() and not line.lstrip().startswith('#')]
        if manifest != list(files): raise ValueError('scope manifest mismatch')
        materialized={p.relative_to(fixture).as_posix() for p in fixture.rglob('*') if p.is_file()}
        if materialized != set(new) or any(p.is_symlink() for p in fixture.rglob('*')):
            raise ValueError('unexpected materialized paths')
        execute(['git','apply','--reverse','--check',str(new_patch)],fixture)
        # Test actual reversal independently of any later test-generated files.
        execute(['git','apply','--reverse',str(new_patch)],fixture)
        if any(p.is_file() for p in fixture.rglob('*')): raise ValueError('reverse left materialized files')
        gates={name:'NOT_RUN' for name,_ in HOST_GATES}
        if run_host:
            execute(['git','apply',str(new_patch)],fixture)
            for name,argv in HOST_GATES:
                output=execute(argv,fixture,timeout=240)
                print(f'=== {name} ===\n{output}',end='' if output.endswith('\n') else '\n')
                gates[name]='PASS'
        return {'schema':'michi-wave2-drive-fixture-v1','base':BASE,'patchSha256':digest,
                'paths':len(files),'newFileSections':len(new),'existingFileSections':len(files)-len(new),
                'newFileApplyReverse':'PASS','scope':'PASS','hostGates':gates,
                'existingPreimages':'NOT_VERIFIED','fullCheckoutApply':'NOT_RUN','android':'NOT_RUN_EXCLUDED',
                'physical':'NOT_RUN_EXCLUDED','distribution':'NOT_AUTHORIZED'}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('patch',type=Path)
    parser.add_argument('--sha256',required=True,help='Independent digest from Drive plan')
    parser.add_argument('--run-host',action='store_true',help='Execute explicit isolated host gates from the pinned patch')
    args=parser.parse_args()
    try:
        print(json.dumps(verify(args.patch,args.sha256,args.run_host),indent=2))
    except (OSError,ValueError,IndexError,subprocess.SubprocessError) as exc:
        if isinstance(exc,subprocess.CalledProcessError): print(exc.stdout or '')
        parser.exit(2,f'BLOCKED: {exc}\n')

if __name__=='__main__': main()
