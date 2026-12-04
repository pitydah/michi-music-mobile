#!/usr/bin/env python3
"""Additional APK v2 policy checks: exact DEX inventory, permission dump, byte equality.
DEX validation is deliberately header-level, not ART bytecode verification.
"""
import hashlib
import re
import struct
import zlib
import zipfile
from pathlib import Path

DEX_NAME = re.compile(r'classes(?:([2-9]|[1-9][0-9]+))?\.dex\Z')
MAGIC = {b'dex\n' + v + b'\0' for v in (b'035', b'037', b'038', b'039', b'040')}
MAX_DEX = 256 * 1024**2


def check_dex(stream, size):
    header = stream.read(112)
    if len(header) != 112 or header[:8] not in MAGIC:
        raise ValueError('unsupported or truncated DEX header (041 containers not supported)')
    checksum, = struct.unpack_from('<I', header, 8)
    file_size, header_size, endian = struct.unpack_from('<III', header, 32)
    if file_size != size or header_size != 112 or endian != 0x12345678 or not 112 <= size <= MAX_DEX:
        raise ValueError('DEX size, header size or endian mismatch')
    # Six fixed-width ID tables; empty tables must use zero offset.
    for offset, width in ((56, 4), (64, 4), (72, 12), (80, 8), (88, 8), (96, 32)):
        count, start = struct.unpack_from('<II', header, offset)
        if (not count and start) or (count and (start < 112 or start % 4 or count * width > size - start)):
            raise ValueError('DEX ID table bounds mismatch')
    data_size, data_off = struct.unpack_from('<II', header, 104)
    map_off, = struct.unpack_from('<I', header, 52)
    if (not data_size or data_off < 112 or data_off % 4 or data_size % 4 or data_off + data_size != size
            or map_off < data_off or map_off % 4 or map_off + 4 > size):
        raise ValueError('DEX data/map bounds mismatch')
    sha1 = hashlib.sha1(header[32:])  # Format-defined integrity, not authentication.
    adler = zlib.adler32(header[12:])
    sha256 = hashlib.sha256(header)
    length = len(header)
    for chunk in iter(lambda: stream.read(1024 * 1024), b''):
        length += len(chunk)
        if length > size:
            raise ValueError('DEX overrun')
        sha1.update(chunk)
        adler = zlib.adler32(chunk, adler)
        sha256.update(chunk)
    if length != size or sha1.digest() != header[12:32] or adler != checksum:
        raise ValueError('DEX internal integrity mismatch')
    return {'sha256': sha256.hexdigest(), 'bytes': length}


def verify_dex_inventory(apk, entries, expected):
    if not isinstance(expected, dict) or not expected:
        raise ValueError('reviewed DEX inventory required')
    actual, ordinals = {}, []
    with zipfile.ZipFile(apk) as z:
        for name in entries:
            match = DEX_NAME.fullmatch(name)
            with z.open(name) as f:
                if not match:
                    if name.lower().endswith('.dex') or f.read(4) == b'dex\n':
                        raise ValueError(f'unclassified DEX payload: {name}')
                    continue
            ordinals.append(int(match[1] or '1'))
            with z.open(name) as f:
                actual[name] = check_dex(f, entries[name]['bytes'])
            if actual[name] != entries[name]:
                raise ValueError('DEX changed since APK scan')
    if not ordinals or sorted(ordinals) != list(range(1, len(ordinals) + 1)):
        raise ValueError('noncontiguous DEX sequence')
    for value in expected.values():
        if not isinstance(value, dict) or set(value) != {'sha256', 'bytes'} or type(value['bytes']) is not int:
            raise ValueError('malformed reviewed DEX entry')
    if actual != expected:
        raise ValueError('DEX inventory differs from reviewed policy')
    return actual


def check_permission_dump(actual, expected):
    # Compare the complete tool output, not a lossy set of permission names.
    # The reviewed string is tied to the trusted tool version supplied by integrator.
    if not isinstance(expected, str) or not expected.strip() or not actual.strip() or actual != expected:
        raise ValueError('permission dump differs from reviewed policy')
    return {'sha256': hashlib.sha256(actual.encode('utf-8')).hexdigest(), 'dump': actual}


def check_repeat(primary, repeat, expected_sha, digest):
    if Path(primary).samefile(repeat):
        raise ValueError('repeat artifact aliases primary')
    if digest(primary) != expected_sha or digest(repeat) != expected_sha:
        raise ValueError('repeat APK bytes differ from verified primary')
    return {'apkSha256': expected_sha, 'byteEquality': True, 'independentBuildProvenance': 'NOT_VERIFIED'}
