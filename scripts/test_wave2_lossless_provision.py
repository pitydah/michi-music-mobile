#!/usr/bin/env python3
"""Host CMake configure tests with real ELF archives of synthetic objects; no codecs linked."""
import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
PINS = ('FLAC 1507800de4b70e21be71f38caa0d9079d0bc6e45\n'
        'FFmpeg db69d06eeeab4f46da15030a80d539efb4503ca8\nAPI 31\n')

class ProvisionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.deps = self.root / 'deps'
        self.abi = self.deps / 'x86_64'
        (self.abi / 'lib').mkdir(parents=True)
        (self.abi / 'include' / 'FLAC').mkdir(parents=True)
        for filename, content in {'complete.txt': 'michi-wave2-lossless-v1\n', 'source-pins.txt': PINS,
                'source-provenance.txt': 'synthetic fixture only', 'FLAC-COPYING.Xiph': 'fixture',
                'FFmpeg-COPYING.LGPLv2.1': 'fixture'}.items():
            (self.deps / filename).write_text(content)
        source = self.root / 'stub.c'; source.write_text('int fixture(void){return 0;}')
        obj = self.root / 'stub.o'
        subprocess.run(['cc','-c',str(source),'-o',str(obj)],check=True)
        for name in ('libFLAC.a', 'libavcodec.a', 'libavutil.a'):
            subprocess.run(['ar','rcs',str(self.abi / 'lib' / name),str(obj)],check=True)
        for name in ('FLAC/stream_decoder.h','libavcodec/avcodec.h','libavutil/samplefmt.h','libavutil/mem.h'):
            header=self.abi / 'include' / name; header.parent.mkdir(parents=True,exist_ok=True); header.write_bytes(b'// synthetic\n')
        self.refresh_manifests()
        # Configure actual CMakeLists and ABI checker, never link.
        self.src = self.root / 'src'; self.src.mkdir()
        for name in ('CMakeLists.txt','wave2_verify_native_archive.cmake'):
            (self.src / name).write_bytes((ROOT / 'player/src/main/cpp' / name).read_bytes())
        for name in ('wave2_usbfs_ring.cpp', 'wave2_usbfs_jni.cpp', 'wave2_lossless_jni.cpp'):
            (self.src / name).write_text('// fixture only\n')

    def refresh_manifests(self):
        for category, manifest in [('lib', 'archives.sha256'), ('include', 'headers.sha256')]:
            paths = sorted(p for p in (self.abi / category).rglob('*') if p.is_file())
            (self.abi / manifest).write_text(''.join(hashlib.sha256(p.read_bytes()).hexdigest() + '  ' +
                p.relative_to(self.abi).as_posix() + '\n' for p in paths))
    def configure(self, abi='x86_64', enabled=True):
        return subprocess.run(['cmake', '-S', str(self.src), '-B', str(self.root / 'build'),
            '-DANDROID_ABI=' + abi, '-DWAVE2_NATIVE_LOSSLESS_ROOT=' + (str(self.deps) if enabled else '')],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=30)

    def assertRejected(self, message, abi='x86_64'):
        result = self.configure(abi)
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn(message, result.stdout)

    def test_opt_in_complete(self):
        result = self.configure()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_normal_build_does_not_require_native_deps(self):
        (self.deps / 'complete.txt').unlink()
        result = self.configure(enabled=False)
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_invalid_abi(self):
        self.assertRejected('Unsupported lossless ABI', '../x86_64')

    def test_header_tamper(self):
        (self.abi / 'include/FLAC/stream_decoder.h').write_text('tampered')
        self.assertRejected('digest mismatch')

    def test_unlisted_header(self):
        (self.abi / 'include/FLAC/other.h').write_text('unlisted')
        self.assertRejected('Incomplete header inventory')

    def test_ancestor_symlink(self):
        original = self.abi / 'include/FLAC'
        original.rename(self.root / 'external')
        original.symlink_to(self.root / 'external', target_is_directory=True)
        self.assertRejected('Linked or noncanonical native input')

    def test_linked_abi(self):
        self.abi.rename(self.root / 'external-abi')
        self.abi.symlink_to(self.root / 'external-abi', target_is_directory=True)
        self.assertRejected('Missing or linked lossless ABI directory')

    def test_linked_manifest(self):
        p = self.abi / 'headers.sha256'
        p.rename(self.root / 'manifest')
        p.symlink_to(self.root / 'manifest')
        self.assertRejected('Missing or linked native manifest')

    def test_incomplete_marker(self):
        (self.deps / 'complete.txt').unlink()
        self.assertRejected('Incomplete native lossless root')

    def test_hash_valid_empty_archive(self):
        (self.abi / 'lib/libFLAC.a').write_bytes(b'!<arch>\n')
        self.refresh_manifests()
        self.assertRejected('Empty or invalid native archive')

    def test_hash_valid_non_elf_member(self):
        p=self.abi / 'lib/libavcodec.a'; p.unlink()
        bad=self.root / 'not-an-object';bad.write_text('not ELF')
        subprocess.run(['ar','rcs',str(p),str(bad)],check=True)
        self.refresh_manifests()
        self.assertRejected('Native archive member is not readable ELF')

    def test_wrong_abi_with_correct_hashes(self):
        self.abi.rename(self.deps / 'arm64-v8a')
        self.assertRejected('Native archive member ABI mismatch', 'arm64-v8a')

    def test_missing_essential_header_with_valid_manifest(self):
        (self.abi / 'include/libavcodec/avcodec.h').unlink()
        self.refresh_manifests()
        self.assertRejected('Required lossless header missing')

if __name__ == '__main__':
    unittest.main()
