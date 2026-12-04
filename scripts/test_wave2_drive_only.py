#!/usr/bin/env python3
"""Host structural tests; never execute arbitrary patch payloads."""
import hashlib
from pathlib import Path
import tempfile
import unittest
from verify_mega_wave_drive_only import sections,verify,SCOPE

def added(path,content,mode='100644'):
    return (f'diff --git a/{path} b/{path}\nnew file mode {mode}\n--- /dev/null\n+++ b/{path}\n@@ -0,0 +1,{len(content)} @@\n'+''.join('+'+line+'\n' for line in content)).encode()

def fixture(): return added('a.txt',['payload'])+added(SCOPE,['a.txt',SCOPE])

class DriveTests(unittest.TestCase):
    def check(self,raw,digest=None):
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/'patch';path.write_bytes(raw)
            return verify(path,digest or hashlib.sha256(raw).hexdigest(),False)
    def test_valid(self):
        r=self.check(fixture());self.assertEqual(r['paths'],2);self.assertEqual(r['newFileApplyReverse'],'PASS');self.assertEqual(r['android'],'NOT_RUN_EXCLUDED');self.assertEqual(r['fullCheckoutApply'],'NOT_RUN');self.assertEqual(set(r['hostGates'].values()),{'NOT_RUN'})
    def test_hash(self):
        with self.assertRaises(ValueError):self.check(fixture(),'0'*64)
    def test_duplicate(self):
        with self.assertRaises(ValueError):sections(added('a.txt',['p'])+fixture())
    def test_traversal(self):
        for p in ('../a','.git/config','a/../b','a//b'):
            with self.subTest(p=p),self.assertRaises(ValueError):sections(added(p,['p'])+fixture())
    def test_rename(self):
        with self.assertRaises(ValueError):sections(fixture().replace(b'b/a.txt',b'b/b.txt',1))
    def test_symlink_mode(self):
        with self.assertRaises(ValueError):sections(fixture().replace(b'100644',b'120000',1))
    def test_metadata(self):
        with self.assertRaises(ValueError):sections(fixture().replace(b'--- /dev/null',b'old mode 100644\n--- /dev/null',1))
    def test_wrong_order(self):
        with self.assertRaises(ValueError):sections(added(SCOPE,['a.txt',SCOPE])+added('a.txt',['p']))
    def test_manifest(self):
        with self.assertRaises(ValueError):self.check(added('a.txt',['p'])+added(SCOPE,[SCOPE]))
    def test_existing_not_claimed(self):
        raw=fixture()+b'diff --git a/z.txt b/z.txt\n--- a/z.txt\n+++ b/z.txt\n@@ -1 +1 @@\n-old\n+new\n'
        raw=raw.replace(b'@@ -0,0 +1,2 @@\n+a.txt\n+scripts/mega_wave_audio_scope_manifest.txt\n',b'@@ -0,0 +1,3 @@\n+a.txt\n+scripts/mega_wave_audio_scope_manifest.txt\n+z.txt\n')
        r=self.check(raw);self.assertEqual(r['existingFileSections'],1);self.assertEqual(r['existingPreimages'],'NOT_VERIFIED')
    def test_bad_hunk(self):
        import subprocess
        with self.assertRaises(subprocess.CalledProcessError):self.check(fixture().replace(b'@@ -0,0 +1,1 @@',b'@@ -0,0 +1,2 @@',1))

if __name__=='__main__':unittest.main()
