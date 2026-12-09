#!/usr/bin/env python3
"""Host fixtures; do not claim ART verification, actual Android signing or independent builds."""
import hashlib
import io
import json
import struct
import tempfile
import unittest
import zipfile
import zlib
from pathlib import Path
from unittest.mock import patch
from verify_wave2_apk import digest, inspect_zip, verify_one, main
from verify_wave2_apk_extended import check_dex, verify_dex_inventory, check_permission_dump, check_repeat
from test_wave2_apk import CERT, SIGN, BADGING, NATIVE, elf


def resign(b):
    b[12:32] = hashlib.sha1(b[32:]).digest()
    struct.pack_into('<I', b, 8, zlib.adler32(b[12:]))
    return bytes(b)


def dex():
    b = bytearray(128)
    b[:8] = b'dex\n039\0'
    struct.pack_into('<III', b, 32, len(b), 112, 0x12345678)
    struct.pack_into('<I', b, 52, 112)
    struct.pack_into('<II', b, 104, 16, 112)
    return resign(b)


class ExtendedTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.apk = self.root / 'primary.apk'
        self.payload = {'AndroidManifest.xml': b'manifest', 'classes.dex': dex(),
                        'assets/licenses/OPRA-ATTRIBUTION.txt': b'notice',
                        'assets/licenses/CC-BY-SA-4.0-LICENSE.txt': b'legal', NATIVE: elf()}
        self.dump = "package: org.example\nuses-permission: name='android.permission.INTERNET'\n"
        self.write()

    def write(self):
        with zipfile.ZipFile(self.apk, 'w') as z:
            for k, v in self.payload.items(): z.writestr(k, v)
        self.entries = inspect_zip(self.apk)
        self.expected = {k: v for k, v in self.entries.items() if k.startswith('classes')}

    def verify(self):
        return verify_dex_inventory(self.apk, self.entries, self.expected)

    def test_header(self):
        self.assertEqual(check_dex(io.BytesIO(dex()), 128)['bytes'], 128)

    def test_unsupported_container(self):
        b = bytearray(dex()); b[4:7] = b'041'
        with self.assertRaises(ValueError): check_dex(io.BytesIO(resign(b)), len(b))

    def test_bad_file_size(self):
        b = bytearray(dex()); struct.pack_into('<I', b, 32, 120)
        with self.assertRaises(ValueError): check_dex(io.BytesIO(resign(b)), len(b))

    def test_bad_endian(self):
        b = bytearray(dex()); struct.pack_into('<I', b, 40, 0x78563412)
        with self.assertRaises(ValueError): check_dex(io.BytesIO(resign(b)), len(b))

    def test_bad_table(self):
        b = bytearray(dex()); struct.pack_into('<II', b, 56, 10, 120)
        with self.assertRaises(ValueError): check_dex(io.BytesIO(resign(b)), len(b))

    def test_bad_map(self):
        b = bytearray(dex()); struct.pack_into('<I', b, 52, 108)
        with self.assertRaises(ValueError): check_dex(io.BytesIO(resign(b)), len(b))

    def test_bad_hash(self):
        b = bytearray(dex()); b[-1] ^= 1
        with self.assertRaises(ValueError): check_dex(io.BytesIO(b), len(b))

    def test_bad_adler(self):
        b = bytearray(dex()); b[8] ^= 1
        with self.assertRaises(ValueError): check_dex(io.BytesIO(b), len(b))

    def test_multidex(self):
        self.payload['classes2.dex'] = dex(); self.write()
        self.assertEqual(self.verify(), self.expected)

    def test_gap(self):
        self.payload['classes3.dex'] = dex(); self.write()
        with self.assertRaises(ValueError): self.verify()

    def test_hidden_dex(self):
        self.payload['assets/payload.dat'] = dex(); self.write()
        with self.assertRaises(ValueError): self.verify()

    def test_invalid_name(self):
        self.payload['classes01.dex'] = dex(); self.write()
        with self.assertRaises(ValueError): self.verify()

    def test_missing_pin(self):
        self.expected = {}
        with self.assertRaises(ValueError): self.verify()

    def test_wrong_pin(self):
        self.expected = {'classes.dex': {'sha256': 'a'*64, 'bytes': 128}}
        with self.assertRaises(ValueError): self.verify()

    def test_permissions(self):
        self.assertEqual(check_permission_dump(self.dump, self.dump)['dump'], self.dump)
        with self.assertRaises(ValueError): check_permission_dump(self.dump + 'extra\n', self.dump)
        with self.assertRaises(ValueError): check_permission_dump('', '')

    def test_repeat(self):
        repeat = self.root / 'copy.apk'; repeat.write_bytes(self.apk.read_bytes())
        self.assertEqual(check_repeat(self.apk, repeat, digest(self.apk), digest)['independentBuildProvenance'], 'NOT_VERIFIED')
        repeat.write_bytes(b'other')
        with self.assertRaises(ValueError): check_repeat(self.apk, repeat, digest(self.apk), digest)

    def test_alias(self):
        link = self.root / 'link.apk'; link.hardlink_to(self.apk)
        with self.assertRaises(ValueError): check_repeat(self.apk, link, digest(self.apk), digest)

    def test_v2_policy_required(self):
        policy = self.root / 'policy.json'
        policy.write_text(json.dumps({'schema': 'michi-wave2-apk-policy-v1', 'variants': {'normal': {}, 'fdroid': {}}}))
        out = self.root / 'receipt.json'
        argv = ['verify', '--normal-apk', str(self.apk), '--fdroid-apk', str(self.apk),
                '--policy', str(policy), '--build-tools', str(self.root), '--out', str(out), '--require-v2']
        with patch('sys.argv', argv): self.assertEqual(main(), 1)
        self.assertFalse(out.exists())

    def test_partial_repeat_rejected(self):
        policy = self.root / 'policy.json'
        policy.write_text(json.dumps({'schema': 'michi-wave2-apk-policy-v2', 'variants': {'normal': {}, 'fdroid': {}}}))
        out = self.root / 'receipt.json'
        argv = ['verify', '--normal-apk', str(self.apk), '--fdroid-apk', str(self.apk),
                '--policy', str(policy), '--build-tools', str(self.root), '--out', str(out), '--repeat-normal-apk', str(self.apk)]
        with patch('sys.argv', argv): self.assertEqual(main(), 1)
        self.assertFalse(out.exists())

    def test_extended_transaction(self):
        policy = {'apkSha256': digest(self.apk), 'signerSha256': [CERT], 'applicationId': 'org.example',
                  'versionCode': '7', 'versionName': '1.0', 'debuggable': True,
                  'nativeEntries': {NATIVE: self.entries[NATIVE]}, 'dexEntries': self.expected,
                  'permissionsDump': self.dump,
                  'assetSha256': {k: v['sha256'] for k, v in self.entries.items() if k.startswith('assets/')}}
        with patch('verify_wave2_apk.run_tool', side_effect=[SIGN, BADGING, self.dump]) as tool:
            receipt = verify_one(self.apk, policy, 'apksigner', 'aapt2', self.root, extended=True)
        self.assertEqual(tool.call_count, 3)
        self.assertEqual(receipt['dexEntries'], self.expected)
        self.assertEqual(receipt['permissions']['dump'], self.dump)
        with patch('verify_wave2_apk.run_tool', side_effect=[SIGN, BADGING, self.dump + 'extra\n']):
            with self.assertRaises(ValueError): verify_one(self.apk, policy, 'apksigner', 'aapt2', self.root, extended=True)


if __name__ == '__main__': unittest.main()
