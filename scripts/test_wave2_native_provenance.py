import subprocess
import tempfile
import unittest
from pathlib import Path
from wave2_native_provenance import inspect_checkout

class ProvenanceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.repo = Path(self.temp.name)
        self.git('init','-q')
        self.git('config','user.email','fixture@example.invalid')
        self.git('config','user.name','Fixture')
        (self.repo/'source.c').write_text('int f(void) { return 1; }\n')
        self.git('add','source.c')
        self.git('commit','-qm','fixture')
        self.pin=self.git('rev-parse','HEAD').strip()
    def git(self,*args):
        return subprocess.run(['git','-C',str(self.repo),*args],check=True,capture_output=True,text=True).stdout
    def test_clean_repeatable(self):
        a=inspect_checkout(self.repo,self.pin)
        self.assertEqual(a,inspect_checkout(self.repo,self.pin))
        self.assertEqual(a['commit'],self.pin)
        self.assertEqual(len(a['archive_sha256']),64)
        self.assertGreater(a['archive_bytes'],0)
    def test_wrong_pin(self):
        with self.assertRaises(ValueError): inspect_checkout(self.repo,'0'*40)
    def test_short_pin(self):
        with self.assertRaises(ValueError): inspect_checkout(self.repo,self.pin[:7])
    def test_dirty_tracked(self):
        (self.repo/'source.c').write_text('changed')
        with self.assertRaises(ValueError): inspect_checkout(self.repo,self.pin)
    def test_dirty_untracked(self):
        (self.repo/'other.txt').write_text('new')
        with self.assertRaises(ValueError): inspect_checkout(self.repo,self.pin)
    def test_subdirectory(self):
        d=self.repo/'child'; d.mkdir()
        with self.assertRaises(ValueError): inspect_checkout(d,self.pin)
    def test_new_commit(self):
        self.git('commit','--allow-empty','-qm','second')
        with self.assertRaises(ValueError): inspect_checkout(self.repo,self.pin)

if __name__ == '__main__': unittest.main()
