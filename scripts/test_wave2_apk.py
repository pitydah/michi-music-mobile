#!/usr/bin/env python3
"""Fixtures for QA06; not APK signing, Android SDK or distribution evidence."""
import copy
import hashlib
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path
from unittest.mock import patch

from verify_wave2_apk import (check_badging, check_payload, digest, inspect_zip,
                              parse_signers, verify_one)

CERT = 'ab' * 32
SIGN = f'Verified using v2 scheme (APK Signature Scheme v2): true\nSigner #1 certificate SHA-256 digest: {CERT}\n'
BADGING = "package: name='org.example' versionCode='7' versionName='1.0'\napplication-debuggable\n"
NATIVE = 'lib/arm64-v8a/libmichi.so'


def elf():
    h = bytearray(64)
    h[:7] = b'\x7fELF\x02\x01\x01'
    h[16:20] = b'\x03\x00\xb7\x00'
    return bytes(h)


class ApkFixtures(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.apk = self.root / 'sample.apk'
        self.files = {'AndroidManifest.xml': b'manifest', 'classes.dex': b'dex',
                      'assets/licenses/OPRA-ATTRIBUTION.txt': b'notice',
                      'assets/licenses/CC-BY-SA-4.0-LICENSE.txt': b'legal', NATIVE: elf()}
        self.make()
        self.entries = inspect_zip(self.apk)
        self.policy = {'apkSha256': digest(self.apk), 'signerSha256': [CERT], 'applicationId': 'org.example',
                       'versionCode': '7', 'versionName': '1.0', 'debuggable': True,
                       'nativeEntries': {NATIVE: self.entries[NATIVE]},
                       'assetSha256': {k: v['sha256'] for k, v in self.entries.items() if k.startswith('assets/')}}

    def make(self, extra=()):
        with zipfile.ZipFile(self.apk, 'w') as z:
            for name, data in list(self.files.items()) + list(extra):
                z.writestr(name, data)

    def test_payload(self):
        check_payload(self.entries, self.policy)

    def test_traversal(self):
        for name in ('../classes.dex', '/root', 'assets/./foo', 'assets//foo', 'assets\\foo', 'a:b'):
            with self.subTest(name=name):
                self.make([(name, b'x')])
                with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_duplicate(self):
        with warnings.catch_warnings():
            warnings.simplefilter('ignore', UserWarning)
            self.make([('classes.dex', b'x')])
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_file_directory_collision(self):
        self.make([('classes.dex/sub', b'x')])
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_symlink(self):
        item = zipfile.ZipInfo('assets/symlink')
        item.create_system = 3
        item.external_attr = 0o120777 << 16
        self.make([(item, b'classes.dex')])
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_missing_required(self):
        del self.files['classes.dex']
        self.make()
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_empty_required(self):
        self.files['AndroidManifest.xml'] = b''
        self.make()
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_hidden_elf(self):
        self.make([('assets/payload.dat', elf())])
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_unclassified_native_extension(self):
        self.make([('assets/payload.so', b'x')])
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_wrong_abi(self):
        self.make([('lib/x86/libwrong.so', elf())])
        with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_extra_native(self):
        self.make([('lib/arm64-v8a/libextra.so', elf())])
        with self.assertRaises(ValueError): check_payload(inspect_zip(self.apk), self.policy)

    def test_missing_native(self):
        del self.files[NATIVE]
        self.make()
        with self.assertRaises(ValueError): check_payload(inspect_zip(self.apk), self.policy)

    def test_changed_legal(self):
        self.files['assets/licenses/CC-BY-SA-4.0-LICENSE.txt'] = b'other'
        self.make()
        with self.assertRaises(ValueError): check_payload(inspect_zip(self.apk), self.policy)

    def test_size_bound(self):
        with patch('verify_wave2_apk.MAX_ENTRY', 32):
            with self.assertRaises(ValueError): inspect_zip(self.apk)

    def test_signer_parse(self):
        self.assertEqual(parse_signers(SIGN), [CERT])

    def test_v1_only(self):
        with self.assertRaises(ValueError): parse_signers(SIGN.replace('true', 'false'))

    def test_missing_signer(self):
        with self.assertRaises(ValueError): parse_signers(SIGN.splitlines()[0])

    def test_ambiguous_signer(self):
        with self.assertRaises(ValueError): parse_signers(SIGN + SIGN)

    def test_badging(self):
        self.assertEqual(check_badging(BADGING, self.policy)['applicationId'], 'org.example')

    def test_wrong_package(self):
        with self.assertRaises(ValueError): check_badging(BADGING.replace('org.example', 'org.other'), self.policy)

    def test_wrong_version(self):
        with self.assertRaises(ValueError): check_badging(BADGING.replace("versionCode='7'", "versionCode='8'"), self.policy)

    def test_wrong_build_type(self):
        with self.assertRaises(ValueError): check_badging(BADGING, dict(self.policy, debuggable=False))

    def test_tool_receipt_mocked(self):
        with patch('verify_wave2_apk.run_tool', side_effect=[SIGN, BADGING]) as tool:
            result = verify_one(self.apk, self.policy, 'apksigner', 'aapt2', self.root)
        self.assertEqual(result['apkSha256'], self.policy['apkSha256'])
        self.assertEqual(tool.call_count, 2)
        self.assertFalse((self.root / 'snapshot.apk').exists())

    def test_wrong_pin_precedes_tool(self):
        with patch('verify_wave2_apk.run_tool') as tool:
            with self.assertRaises(ValueError): verify_one(self.apk, dict(self.policy, apkSha256='0'*64), 'apksigner', 'aapt2', self.root)
        tool.assert_not_called()

    def test_wrong_signer(self):
        with patch('verify_wave2_apk.run_tool', return_value=SIGN):
            with self.assertRaises(ValueError): verify_one(self.apk, dict(self.policy, signerSha256=['0'*64]), 'apksigner', 'aapt2', self.root)

    def test_modified_snapshot(self):
        def tool(*args):
            if args[0] == 'aapt2':
                (self.root / 'snapshot.apk').write_bytes(b'changed')
                return BADGING
            return SIGN
        with patch('verify_wave2_apk.run_tool', side_effect=tool):
            with self.assertRaises(ValueError): verify_one(self.apk, self.policy, 'apksigner', 'aapt2', self.root)


if __name__ == '__main__':
    unittest.main()
