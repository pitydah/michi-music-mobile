"""Check native library layout in an already-built APK; no changes to APK or build.
Use official zipalign and Android NDK llvm-readelf in production as complementary gates.
Does not attest Android loadability, dependency compatibility, signing or license.
"""
import argparse
import json
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import zipfile


ABI = {"arm64-v8a": ("ELF64", "AArch64", 16384),
       "x86_64": ("ELF64", "Advanced Micro Devices X86-64", 16384),
       "armeabi-v7a": ("ELF32", "ARM", 4096),
       "x86": ("ELF32", "Intel 80386", 4096)}




def elf_layout(path, abi, readelf="readelf"):
    cls, machine, minimum = ABI[abi]
    p = subprocess.run([readelf, "-W", "-h", "-l", "-d", str(path)],
                       capture_output=True, text=True, check=True, env={**__import__("os").environ, "LC_ALL": "C"})
    text = p.stdout
    fields = dict(re.findall(r"^\s*(Class|Machine|Type):\s*(.+?)\s*$", text, re.M))
    errors = []
    if fields.get("Class") != cls or fields.get("Machine") != machine:
        errors.append("ABI_MISMATCH")
    if not fields.get("Type", "").startswith("DYN"):
        errors.append("NOT_SHARED_ELF")
    segments = []
    for line in text.splitlines():
        parts = line.strip().split()
        if not parts or parts[0] != "LOAD":
            continue
        if len(parts) < 7:
            raise ValueError("unrecognized PT_LOAD row")
        offset, vaddr, filesz, memsz, align = [int(parts[j], 0) for j in (1, 2, 4, 5, -1)]
        segments.append({"offset": offset, "vaddr": vaddr, "filesz": filesz, "memsz": memsz, "align": align})
        if align < minimum or align & (align - 1) or offset % minimum != vaddr % minimum:
            errors.append("PT_LOAD_ALIGNMENT")
        if filesz > memsz or offset + filesz > Path(path).stat().st_size:
            errors.append("PT_LOAD_GEOMETRY")
    if not segments:
        errors.append("NO_LOAD_SEGMENTS")
    if re.search(r"\(TEXTREL\)|\(FLAGS\).*\bTEXTREL\b", text):
        errors.append("TEXTREL")
    return {"segments": segments, "errors": sorted(set(errors)), "required_alignment": minimum}




def check_apk(apk, expected_abis, readelf="readelf", extract_native_libs=False):
    expected_abis = set(expected_abis)
    if not expected_abis or not expected_abis <= ABI.keys():
        raise ValueError("provide actual expected ABIs")
    rows, present, seen = [], set(), set()
    with zipfile.ZipFile(apk) as z, open(apk, "rb") as f, tempfile.TemporaryDirectory() as tmp:
        for entry in z.infolist():
            name = entry.filename
            if name in seen:
                raise ValueError("duplicate ZIP entry: " + name)
            seen.add(name)
            match = re.fullmatch(r"lib/([^/]+)/([^/]+\.so)", name)
            if not match:
                continue
            abi = match[1]
            if abi not in ABI:
                raise ValueError("unknown native ABI: " + abi)
            present.add(abi)
            f.seek(entry.header_offset)
            h = f.read(30)
            if len(h) != 30 or h[:4] != b"PK\x03\x04":
                raise ValueError("invalid local ZIP header")
            name_len, extra_len = struct.unpack_from("<HH", h, 26)
            payload_offset = entry.header_offset + 30 + name_len + extra_len
            # zipfile validates each entry on full read; extract only to own temp path.
            target = Path(tmp) / "lib.so"
            with z.open(entry) as src, target.open("wb") as dst:
                import shutil
                shutil.copyfileobj(src, dst)
            result = elf_layout(target, abi, readelf)
            errors = result["errors"]
            if not extract_native_libs:
                if entry.compress_type != zipfile.ZIP_STORED:
                    errors.append("COMPRESSED_FOR_DIRECT_LOAD")
                elif payload_offset % result["required_alignment"]:
                    errors.append("ZIP_PAYLOAD_ALIGNMENT")
            rows.append({"entry": name, "abi": abi, "payload_offset": payload_offset,
                         "compressed": entry.compress_type != zipfile.ZIP_STORED, **result})
    missing, unexpected = sorted(expected_abis-present), sorted(present-expected_abis)
    return {"artifact": Path(apk).name, "native_entries": rows, "missing_abis": missing,
            "unexpected_abis": unexpected, "extraction_policy_assumed": extract_native_libs,
            "pass_layout": bool(rows) and not missing and not unexpected and all(not row["errors"] for row in rows)}




def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("apk", type=Path)
    p.add_argument("--abi", action="append", required=True, choices=sorted(ABI))
    p.add_argument("--readelf", default="readelf")
    p.add_argument("--extract-native-libs", action="store_true", help="only when effective packaging policy explicitly extracts native libraries")
    a = p.parse_args()
    result = check_apk(a.apk, a.abi, a.readelf, a.extract_native_libs)
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0 if result["pass_layout"] else 1




if __name__ == "__main__":
    raise SystemExit(main())
