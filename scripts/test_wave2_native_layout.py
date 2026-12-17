import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
import struct
import warnings
import zipfile
from verify_wave2_native_layout import check_apk, elf_layout




class NativeLayoutTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.temp.name)
        if not shutil.which("gcc") or not shutil.which("readelf"):
            raise RuntimeError("gcc and readelf required for the real ELF fixture")
        c = cls.root / "fixture.c"
        c.write_text("int audio_fixture(void) { return 42; }\n")
        cls.good = cls.root / "16k.so"
        cls.bad = cls.root / "4k.so"
        for page, out in [(16384, cls.good), (4096, cls.bad)]:
            subprocess.run(["gcc", "-shared", "-fPIC", f"-Wl,-z,max-page-size={page}", str(c), "-o", str(out)], check=True)


    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()


    def apk(self, source=None, align=True, compressed=False, abi="x86_64", duplicate=False):
        path = self.root / "fixture.apk"
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("fixture.txt", b"local host fixture, not an Android package")
            if source is not None:
                name = f"lib/{abi}/libaudio.so"
                info = zipfile.ZipInfo(name)
                info.compress_type = zipfile.ZIP_DEFLATED if compressed else zipfile.ZIP_STORED
                if align:
                    base = z.fp.tell() + 30 + len(name.encode("ascii"))
                    total = (-base) % 16384
                    if total < 4:
                        total += 16384
                    info.extra = struct.pack("<HH", 0xCAFE, total-4) + bytes(total-4)
                z.writestr(info, source.read_bytes())
                if duplicate:
                    with warnings.catch_warnings():
                        warnings.simplefilter("ignore", UserWarning)
                        z.writestr(name, source.read_bytes())
        return path


    def test_real_16k_elf(self):
        r = elf_layout(self.good, "x86_64")
        self.assertEqual(r["errors"], [])
        self.assertTrue(all(s["align"] >= 16384 for s in r["segments"]))


    def test_real_4k_elf(self):
        self.assertIn("PT_LOAD_ALIGNMENT", elf_layout(self.bad, "x86_64")["errors"])


    def test_machine_mismatch(self):
        self.assertIn("ABI_MISMATCH", elf_layout(self.good, "arm64-v8a")["errors"])


    def test_aligned_package(self):
        r = check_apk(self.apk(self.good), ["x86_64"])
        self.assertTrue(r["pass_layout"])
        self.assertEqual(r["native_entries"][0]["payload_offset"] % 16384, 0)


    def test_unaligned_package(self):
        r = check_apk(self.apk(self.good, align=False), ["x86_64"])
        self.assertFalse(r["pass_layout"])
        self.assertIn("ZIP_PAYLOAD_ALIGNMENT", r["native_entries"][0]["errors"])


    def test_compressed_direct(self):
        r = check_apk(self.apk(self.good, compressed=True), ["x86_64"])
        self.assertFalse(r["pass_layout"])
        self.assertIn("COMPRESSED_FOR_DIRECT_LOAD", r["native_entries"][0]["errors"])


    def test_compressed_extract(self):
        r = check_apk(self.apk(self.good, compressed=True), ["x86_64"], extract_native_libs=True)
        self.assertTrue(r["pass_layout"])
        self.assertTrue(r["extraction_policy_assumed"])


    def test_zip_alignment_does_not_fix_elf(self):
        self.assertFalse(check_apk(self.apk(self.bad), ["x86_64"])["pass_layout"])


    def test_empty(self):
        self.assertFalse(check_apk(self.apk(), ["x86_64"])["pass_layout"])


    def test_missing_abi(self):
        self.assertEqual(check_apk(self.apk(self.good), ["x86_64", "arm64-v8a"])["missing_abis"], ["arm64-v8a"])


    def test_unexpected_abi(self):
        self.assertEqual(check_apk(self.apk(self.good), ["arm64-v8a"])["unexpected_abis"], ["x86_64"])


    def test_duplicate(self):
        with self.assertRaises(ValueError):
            check_apk(self.apk(self.good, duplicate=True), ["x86_64"])


    def test_invalid_elf(self):
        path = self.root / "invalid.so"
        path.write_bytes(b"not an ELF")
        with self.assertRaises(subprocess.CalledProcessError):
            check_apk(self.apk(path), ["x86_64"])




if __name__ == "__main__":
    unittest.main()
