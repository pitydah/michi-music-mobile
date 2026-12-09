#!/usr/bin/env python3
"""QA06: inspect exact APK bytes and Android tool output; never sign or authorize distribution.
Policy is an independently reviewed input, not generated from the APK under test.
"""
import argparse
import hashlib
import json
import re
import shutil
import stat
import subprocess
import tempfile
import zipfile
from pathlib import Path

from verify_wave2_fdroid_inventory import parse_json, SHA
from verify_wave2_apk_extended import verify_dex_inventory, check_permission_dump, check_repeat

ABI = {'armeabi-v7a': (1, 40), 'arm64-v8a': (2, 183), 'x86': (1, 3), 'x86_64': (2, 62)}
REQUIRED = {'AndroidManifest.xml', 'classes.dex', 'assets/licenses/OPRA-ATTRIBUTION.txt',
            'assets/licenses/CC-BY-SA-4.0-LICENSE.txt'}
MAX_ENTRY = 512 * 1024**2
MAX_TOTAL = 2 * 1024**3
MAX_ENTRIES = 100000


def digest(path):
    h = hashlib.sha256()
    with Path(path).open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def safe_name(name):
    return (bool(name) and not name.startswith('/') and '\\' not in name and ':' not in name
            and not any(ord(c) < 32 or ord(c) == 127 for c in name)
            and all(p not in {'', '.', '..'} for p in name.rstrip('/').split('/'))
            and not name.endswith('//'))


def native_abi(name, header):
    parts = name.split('/')
    if len(parts) != 3 or parts[0] != 'lib' or parts[1] not in ABI or not parts[2].endswith('.so'):
        raise ValueError(f'unclassified native payload: {name}')
    expected_class, expected_machine = ABI[parts[1]]
    if (len(header) < 20 or header[:4] != b'\x7fELF' or header[4] != expected_class
            or header[5:7] != b'\x01\x01' or int.from_bytes(header[16:18], 'little') != 3
            or int.from_bytes(header[18:20], 'little') != expected_machine):
        raise ValueError(f'ELF class/machine/type mismatch: {name}')


def inspect_zip(path):
    entries, seen, total = {}, set(), 0
    with zipfile.ZipFile(path) as z:
        infos = z.infolist()
        if len(infos) > MAX_ENTRIES:
            raise ValueError('APK entry count limit exceeded')
        for item in infos:
            name = item.filename
            canonical = name.rstrip('/')
            mode = item.external_attr >> 16
            if (item.orig_filename != name or not safe_name(name) or canonical in seen
                    or item.flag_bits & 1 or stat.S_IFMT(mode) not in (0, stat.S_IFREG, stat.S_IFDIR)
                    or (stat.S_ISDIR(mode) and not item.is_dir())
                    or (stat.S_ISREG(mode) and item.is_dir())):
                raise ValueError(f'invalid or duplicate APK entry: {name!r}')
            seen.add(canonical)
            if item.is_dir():
                if item.file_size:
                    raise ValueError(f'nonempty directory: {name}')
                continue
            total += item.file_size
            if item.file_size > MAX_ENTRY or total > MAX_TOTAL:
                raise ValueError('APK uncompressed size limit exceeded')
            h, size, header = hashlib.sha256(), 0, b''
            with z.open(item) as f:
                for chunk in iter(lambda: f.read(1024 * 1024), b''):
                    size += len(chunk)
                    if size > item.file_size:
                        raise ValueError('entry size mismatch')
                    if len(header) < 20:
                        header = (header + chunk)[:20]
                    h.update(chunk)
            if size != item.file_size:
                raise ValueError('entry size mismatch')
            if name.startswith('lib/') or name.lower().endswith(('.so', '.a', '.dll', '.dylib')) or header.startswith(b'\x7fELF'):
                native_abi(name, header)
            if name in REQUIRED and not size:
                raise ValueError(f'empty required entry: {name}')
            entries[name] = {'sha256': h.hexdigest(), 'bytes': size}
    for name in seen:
        parts = name.split('/')
        if any('/'.join(parts[:i]) in entries for i in range(1, len(parts))):
            raise ValueError(f'file/directory collision: {name}')
    if not REQUIRED <= entries.keys():
        raise ValueError('missing required APK payload')
    return entries


def valid_sha(value):
    return isinstance(value, str) and bool(SHA.fullmatch(value))


def check_payload(entries, policy):
    native = {k: v for k, v in entries.items() if k.startswith('lib/')}
    if not native or native != policy['nativeEntries']:
        raise ValueError('native APK payload differs from reviewed policy')
    for k in REQUIRED - {'AndroidManifest.xml', 'classes.dex'}:
        if not valid_sha(policy['assetSha256'][k]) or entries[k]['sha256'] != policy['assetSha256'][k]:
            raise ValueError(f'asset hash mismatch: {k}')


def parse_signers(output):
    signers = re.findall(r'^Signer #([1-9][0-9]*) certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$', output, re.M)
    if not signers or len({i for i, _ in signers}) != len(signers):
        raise ValueError('missing/ambiguous signer digest')
    if sorted(int(i) for i, _ in signers) != list(range(1, len(signers) + 1)):
        raise ValueError('incomplete signer list')
    v2 = re.findall(r'^Verified using v2 scheme .*?: (true|false)\s*$', output, re.M)
    v3 = re.findall(r'^Verified using v3 scheme .*?: (true|false)\s*$', output, re.M)
    if len(v2) > 1 or len(v3) > 1 or 'true' not in v2 + v3:
        raise ValueError('APK v2/v3 signature not verified')
    return sorted(x.lower() for _, x in signers)


def check_badging(output, policy):
    matches = re.findall(r"^package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'", output, re.M)
    if len(matches) != 1 or matches[0] != (policy['applicationId'], policy['versionCode'], policy['versionName']):
        raise ValueError('package or version mismatch')
    debuggable = bool(re.search(r'^application-debuggable\s*$', output, re.M))
    if type(policy['debuggable']) is not bool or debuggable != policy['debuggable']:
        raise ValueError('debuggable mismatch')
    return {'applicationId': matches[0][0], 'versionCode': matches[0][1], 'versionName': matches[0][2], 'debuggable': debuggable}


def run_tool(tool, *args):
    result = subprocess.run([str(tool), *map(str, args)], check=True, capture_output=True,
                            text=True, encoding='utf-8', errors='strict', timeout=180)
    return result.stdout


def verify_one(path, policy, apksigner, aapt2, scratch, extended=False):
    if not valid_sha(policy['apkSha256']):
        raise ValueError('missing independent APK hash')
    expected = policy['signerSha256']
    if not isinstance(expected, list) or not expected or not all(valid_sha(x) for x in expected) or len(set(expected)) != len(expected):
        raise ValueError('invalid signer policy')
    snapshot = scratch / 'snapshot.apk'
    shutil.copyfile(path, snapshot)
    if digest(snapshot) != policy['apkSha256']:
        raise ValueError('APK hash mismatch')
    entries = inspect_zip(snapshot)
    check_payload(entries, policy)
    signers = parse_signers(run_tool(apksigner, 'verify', '--verbose', '--print-certs', '-Werr', snapshot))
    if signers != sorted(expected):
        raise ValueError('signer mismatch')
    package = check_badging(run_tool(aapt2, 'dump', 'badging', snapshot), policy)
    extra = {}
    if extended:
        extra['dexEntries'] = verify_dex_inventory(snapshot, entries, policy['dexEntries'])
        extra['permissions'] = check_permission_dump(
            run_tool(aapt2, 'dump', 'permissions', snapshot), policy['permissionsDump'])
    if digest(snapshot) != policy['apkSha256']:
        raise ValueError('APK changed during verification')
    snapshot.unlink()
    return {'apkSha256': policy['apkSha256'], 'signerSha256': signers, 'package': package, 'entries': entries, **extra}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--normal-apk', required=True)
    p.add_argument('--fdroid-apk', required=True)
    p.add_argument('--policy', required=True)
    p.add_argument('--build-tools', required=True, help='explicit trusted Android SDK build-tools directory')
    p.add_argument('--require-v2', action='store_true', help='reject legacy policy without DEX and permission checks')
    p.add_argument('--repeat-normal-apk')
    p.add_argument('--repeat-fdroid-apk')
    p.add_argument('--out', required=True, help='new report file')
    args = p.parse_args()
    try:
        policy_raw = Path(args.policy).read_bytes()
        policy = parse_json(policy_raw)
        policy_sha = hashlib.sha256(policy_raw).hexdigest()
        if policy['schema'] not in {'michi-wave2-apk-policy-v1', 'michi-wave2-apk-policy-v2'} or set(policy['variants']) != {'normal', 'fdroid'}:
            raise ValueError('invalid two-variant policy')
        extended = policy['schema'] == 'michi-wave2-apk-policy-v2'
        if args.require_v2 and not extended:
            raise ValueError('v2 APK policy required')
        if bool(args.repeat_normal_apk) != bool(args.repeat_fdroid_apk) or (args.repeat_normal_apk and not extended):
            raise ValueError('repeat comparison requires both artifacts and a v2 policy')
        normal, fdroid = policy['variants']['normal'], policy['variants']['fdroid']
        if normal['apkSha256'] == fdroid['apkSha256'] or normal['debuggable'] != fdroid['debuggable']:
            raise ValueError('variants must be distinct artifacts with same build type')
        tools = Path(args.build_tools).resolve(strict=True)
        with tempfile.TemporaryDirectory(prefix='wave2-apk-') as tmp:
            result = {name: verify_one(path, policy['variants'][name], tools / 'apksigner', tools / 'aapt2', Path(tmp), extended=extended)
                      for name, path in [('normal', args.normal_apk), ('fdroid', args.fdroid_apk)]}
        repeat = 'NOT_RUN'
        if args.repeat_normal_apk:
            repeat = {name: check_repeat(primary, other, result[name]['apkSha256'], digest)
                      for name, primary, other in [('normal', args.normal_apk, args.repeat_normal_apk),
                                                   ('fdroid', args.fdroid_apk, args.repeat_fdroid_apk)]}
        if digest(args.policy) != policy_sha:
            raise ValueError('policy changed during verification')
        with Path(args.out).open('x', encoding='utf-8') as f:
            json.dump({'schema': ('michi-wave2-apk-receipt-v2' if extended else 'michi-wave2-apk-receipt-v1'), 'policySha256': policy_sha,
                       'scope': 'APK identity, v2/v3 signature, package, reviewed native payload and assets'
                       + ('; DEX header integrity and reviewed permission dump' if extended else ' only'),
                       'policySchema': policy['schema'], 'repeatComparison': repeat,
                       'variants': result, 'distribution': 'NOT_AUTHORIZED'}, f, indent=2, sort_keys=True)
            f.write('\n')
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile, subprocess.SubprocessError, RuntimeError) as e:
        print(f'FAIL: {e}')
        return 1
    print('PASS: exact two-variant APK checks; integration, license approval and distribution remain independent.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
