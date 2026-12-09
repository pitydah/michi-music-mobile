#!/usr/bin/env python3
"""Read-only qualification transport for an already installed debug instrumentation APK.
Never builds, installs, plays audio, sets mixer preferences or approves distribution.
Only for independently reviewed, non-listening physical fixtures; never headphones.
"""
import argparse
import json
import os
from pathlib import Path
import re
import secrets
import select
import subprocess
import sys
import time
import tempfile

from wave2_tier2_t7_authority import Provision, Fixture, reviewed_bytes, MAX_CONFIG

TEST = ('org.michimusic.player.wave2.Wave2Tier2InstrumentQualificationTest'
        '#readOnlyRealInstrument')
COMPONENT = re.compile(r'[A-Za-z][A-Za-z0-9_.]*/[A-Za-z.][A-Za-z0-9_.]*')
SERIAL = re.compile(r'[A-Za-z0-9_.-]{1,128}')
SHA = re.compile(r'[0-9a-f]{64}')
PACKAGE = re.compile(r'[A-Za-z][A-Za-z0-9_.]*')
APK_PATH = re.compile(r'/[A-Za-z0-9_./~+=-]+\.apk')
READY = 'Reviewed non-listening fixture authority; no acoustic safety certification'


def run(cmd, timeout=10):
    result = subprocess.run(cmd, check=True, capture_output=True, text=True,
                            timeout=timeout, env={**os.environ, 'LC_ALL': 'C'})
    if len(result.stdout) > 131072:
        raise ValueError('unexpectedly large adb output')
    return result.stdout


def mappings(output):
    result = {}
    for line in output.splitlines():
        if not line.strip():
            continue
        parts = line.split()
        if len(parts) != 3 or parts[1] in result:
            raise ValueError('ambiguous adb reverse listing')
        result[parts[1]] = parts[2]
    return result


def installed_target(output, component):
    prefix = f'instrumentation:{component} (target='
    matches = [line[len(prefix):-1] for line in output.splitlines()
               if line.startswith(prefix) and line.endswith(')')]
    if len(matches) != 1 or not PACKAGE.fullmatch(matches[0]):
        raise ValueError('exact installed instrumentation target missing')
    return matches[0]


def installed_apk(adb, package, expected):
    if not PACKAGE.fullmatch(package) or not SHA.fullmatch(expected):
        raise ValueError('reviewed installed APK SHA-256 required')
    paths = run(adb + ['shell', 'pm', 'path', package]).splitlines()
    if len(paths) != 1 or not paths[0].startswith('package:'):
        raise ValueError('single installed APK required; split APK qualification unsupported')
    path = paths[0][len('package:'):]
    if not APK_PATH.fullmatch(path) or '..' in path.split('/'):
        raise ValueError('unexpected installed APK path')
    digest_line = run(adb + ['shell', 'sha256sum', path]).strip().split()
    if digest_line != [expected, path]:
        raise ValueError('installed APK digest differs from reviewed build')
    return path


def receipts(output, token, digest):
    marker = f'INSTRUMENTATION_STATUS: wave2QualificationReceipt={token}:{digest}:READ_ONLY_TWO_SIGNED_EXCHANGES'
    lines = [line.strip() for line in output.splitlines()]
    if (lines.count(marker) != 1 or lines.count('INSTRUMENTATION_CODE: -1') != 1 or
            lines.count('OK (1 test)') != 1 or any('FAILURES!!!' in line or
            line.startswith('INSTRUMENTATION_FAILED:') or line.startswith('INSTRUMENTATION_STATUS_CODE: -')
            for line in lines)):
        raise ValueError('missing exact successful Android qualification receipt')


def host_receipts(output, token):
    result = []
    for line in output.splitlines():
        if not line.startswith('MW2V_QUALIFICATION '):
            continue
        parts = line.split()
        if len(parts) != 4 or parts[1] != token or parts[2] != str(len(result)+1) or not SHA.fullmatch(parts[3]):
            raise ValueError('invalid host transcript receipt')
        result.append(parts[3])
    if len(result) != 2 or len(set(result)) != 2:
        raise ValueError('two independent host transcript receipts required')
    return result


def wait_ready(process):
    # Binary unbuffered pipe: no buffered readline preceding select.
    deadline = time.monotonic() + 20
    data = bytearray()
    while time.monotonic() < deadline and len(data) < 1024:
        if not select.select([process.stdout], [], [], max(0, deadline-time.monotonic()))[0]:
            break
        ch = os.read(process.stdout.fileno(), 1)
        if not ch:
            break
        if ch == b'\n':
            if data.decode('utf-8') == READY:
                return
            raise ValueError('instrument producer startup not confirmed')
        data.extend(ch)
    raise TimeoutError('instrument producer readiness missing')


def stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=3)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=3)


def qualify(args):
    if (not SERIAL.fullmatch(args.serial) or not COMPONENT.fullmatch(args.component) or
            not args.component.endswith("/androidx.test.runner.AndroidJUnitRunner")):
        raise ValueError('exact USB adb serial and instrumentation component required')
    if not args.reviewed_non_listening_fixture:
        raise ValueError('reviewed independent non-listening fixture required')
    raw = reviewed_bytes(args.provision, args.provision_sha256, 4096)
    provision = Provision.read(raw, args.provision_sha256)
    fixture = Fixture.read(reviewed_bytes(args.fixture, args.fixture_sha256, MAX_CONFIG), provision)
    if args.output.exists():
        raise FileExistsError('qualification evidence must not overwrite another run')
    adb = [args.adb, '-s', args.serial]
    # Explicit physical USB transport only. No implicit current device or wireless debugging.
    if run(adb + ['get-state']).strip() != 'device':
        raise ValueError('adb device not online')
    devpath = run(adb + ['get-devpath']).strip()
    if not devpath.startswith('usb:'):
        raise ValueError('USB adb transport required')
    sdk = run(adb + ['shell', 'getprop', 'ro.build.version.sdk']).strip()
    if sdk not in ('34', '35'):
        raise ValueError('reviewed Tier2 qualification supports API 34/35 only')
    target = installed_target(run(adb + ['shell', 'pm', 'list', 'instrumentation']), args.component)
    test_package = args.component.split('/')[0]
    def apk_fence():
        return (installed_apk(adb, test_package, args.test_apk_sha256),
                installed_apk(adb, target, args.target_apk_sha256))
    apk_identity = apk_fence()
    endpoint = f'tcp:{provision.port}'
    def current():
        return mappings(run(adb + ['reverse', '--list']))
    if endpoint in current():
        raise ValueError('existing reverse mapping; refusing to overwrite')
    token = secrets.token_hex(16)
    script = Path(__file__).resolve().with_name('wave2_tier2_t7_authority.py')
    command = [sys.executable, str(script), '--provision', str(args.provision),
               '--provision-sha256', provision.digest, '--fixture', str(args.fixture),
               '--fixture-sha256', args.fixture_sha256, '--private-key', str(args.private_key),
               '--qualification-token', token]
    process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, bufsize=0)
    installed = False
    try:
        wait_ready(process)
        # --no-rebind refuses a competing mapping rather than silently replacing it.
        try:
            run(adb + ['reverse', '--no-rebind', endpoint, endpoint])
        except (subprocess.SubprocessError, OSError):
            # A timed-out command may have installed the mapping. Do not remove
            # a mapping without positive ownership; report manual inspection.
            print('Reverse creation uncertain; inspect mapping on selected serial before retry', file=sys.stderr)
            raise
        installed = True
        if current().get(endpoint) != endpoint:
            raise ValueError('reverse mapping readback mismatch')
        output = run(adb + ['shell', 'am', 'instrument', '-w', '-r', '-e', 'class', TEST,
                           '-e', 'wave2QualificationToken', token, '-e', 'wave2ProvisionSha256', provision.digest,
                           '-e', 'wave2NonListeningFixture', 'REVIEWED', args.component], timeout=90)
        receipts(output, token, provision.digest)
        producer_output, _ = process.communicate(timeout=5)
        if process.returncode != 0:
            raise ValueError('instrument producer failed')
        hashes = host_receipts(producer_output.decode('ascii'), token)
        if (current().get(endpoint) != endpoint or run(adb + ['get-devpath']).strip() != devpath or
                time.time() >= fixture.expires_unix or apk_fence() != apk_identity):
            raise ValueError('mapping or reviewed calibration invalidated')
    finally:
        try:
            if installed:
                # No other adb operator may modify this mapping during qualification.
                if run(adb + ['get-devpath']).strip() != devpath or current().get(endpoint) != endpoint:
                    raise ValueError('mapping ownership uncertain; manual cleanup required')
                run(adb + ['reverse', '--remove', endpoint])
                if endpoint in current():
                    raise ValueError('reverse cleanup not confirmed')
        finally:
            stop(process)
    # No claim of current playback route, audio output or physical safety certification.
    # A result is local evidence, not a trusted signed release authorization.
    return {'schema': 'Michi/Wave2/Tier2ReadOnlyQualification/v1', 'scope': 'NON_LISTENING_READ_ONLY',
            'run_token': token, 'provision_sha256': provision.digest, 'fixture_sha256': args.fixture_sha256,
            'android_sdk': int(sdk), 'host_transcript_sha256': hashes,
            'test_apk_sha256': args.test_apk_sha256, 'target_apk_sha256': args.target_apk_sha256,
            'android_signature_verification': 'TWO_EXCHANGES_REPORTED', 'reverse_cleanup': 'CONFIRMED',
            'completed_unix': int(time.time()), 'hal_write': 'NOT_RUN', 'playback': 'NOT_RUN',
            'distribution': 'NO_GO', 'physical_certification': 'NOT_ESTABLISHED'}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--adb', default='adb')
    p.add_argument('--serial', required=True)
    p.add_argument('--component', required=True)
    p.add_argument('--test-apk-sha256', required=True)
    p.add_argument('--target-apk-sha256', required=True)
    p.add_argument('--provision', type=Path, required=True)
    p.add_argument('--provision-sha256', required=True)
    p.add_argument('--fixture', type=Path, required=True)
    p.add_argument('--fixture-sha256', required=True)
    p.add_argument('--private-key', type=Path, required=True)
    p.add_argument('--output', type=Path, required=True)
    p.add_argument('--reviewed-non-listening-fixture', action='store_true')
    args = p.parse_args()
    receipt = qualify(args)
    # Publish complete bytes atomically and never replace another receipt.
    fd, temp = tempfile.mkstemp(prefix='.wave2-qualification-', dir=args.output.parent)
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            json.dump(receipt, f, indent=2, sort_keys=True)
            f.write('\n')
            f.flush()
            os.fsync(f.fileno())
        os.link(temp, args.output)
    finally:
        os.unlink(temp)
    print('Read-only qualification receipt written; distribution remains NO-GO')


if __name__ == '__main__':
    main()
