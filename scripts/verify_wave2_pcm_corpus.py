#!/usr/bin/env python3
"""Executable, offline gate for the R21 deterministic Wave2 test corpus.

Does NOT claim SRC/TPDF/Media3/DAC correctness; that requires app-level tests.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import struct
import tempfile
from pathlib import Path

GENERATOR = Path(__file__).with_name('generate_wave2_pcm_corpus.py')
GOLDEN = Path(__file__).with_name('wave2_pcm_corpus_golden.sha256.json')


def load_generator():
    spec = importlib.util.spec_from_file_location('wave2_generate_pcm', GENERATOR)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def parse_wav(data: bytes) -> tuple[int, int, int, int, bytes]:
    if len(data) < 44 or data[:4] != b'RIFF' or data[8:12] != b'WAVE':
        raise ValueError('RIFF/WAVE not present')
    if struct.unpack_from('<I', data, 4)[0] != len(data) - 8:
        raise ValueError('RIFF length mismatch')
    if data[12:16] != b'fmt ' or struct.unpack_from('<I', data, 16)[0] != 16:
        raise ValueError('Canonical fmt chunk missing')
    fmt, channels, rate, byte_rate, block, bits = struct.unpack_from('<HHIIHH', data, 20)
    if data[36:40] != b'data' or struct.unpack_from('<I', data, 40)[0] != len(data) - 44:
        raise ValueError('data chunk mismatch')
    if fmt not in (1, 3) or channels not in (2, 6) or bits not in (16, 32):
        raise ValueError('unsupported fixture format')
    if block != channels * bits // 8 or byte_rate != rate * block:
        raise ValueError('invalid WAV format metadata')
    if (len(data) - 44) % block:
        raise ValueError('incomplete PCM frames')
    return fmt, channels, rate, bits, data[44:]


def verify(dest: Path) -> None:
    g = load_generator()
    manifest = json.loads((dest / 'manifest.sha256.json').read_text(encoding='utf-8'))
    assert manifest['format_version'] == 1
    pinned = json.loads(GOLDEN.read_text(encoding='utf-8'))
    assert manifest == pinned, 'corpus manifest differs from reviewed golden SHA-256'
    expected_names = set(manifest['fixtures']) | {'manifest.sha256.json'}
    actual_names = {x.name for x in dest.iterdir() if x.is_file()}
    assert actual_names == expected_names, 'missing or unexpected corpus files'
    for filename, item in manifest['fixtures'].items():
        data = (dest / filename).read_bytes()
        assert len(data) == item['bytes'] and g.sha256(data) == item['sha256'], filename
        if filename.endswith('.wav') and item['category'] != 'wav_negative':
            parse_wav(data)
    with tempfile.TemporaryDirectory(prefix='wave2-r21-') as tmp:
        repro = Path(tmp) / 'repro'
        g.generate(repro)
        assert {x.name: g.sha256(x.read_bytes()) for x in dest.iterdir() if x.is_file()} == {
            x.name: g.sha256(x.read_bytes()) for x in repro.iterdir() if x.is_file()
        }, 'non-deterministic regeneration'

    def payload(filename: str) -> bytes:
        return parse_wav((dest / filename).read_bytes())[-1]

    assert payload('04a_gapless_part1_44k1_s16.wav') + payload('04b_gapless_part2_44k1_s16.wav') == payload('04_gapless_full_44k1_s16.wav'), 'gapless split is not exact'
    assert set(payload('01_silence_44k1_s16.wav')) == {0}
    fullscale = payload('02_fullscale_48k_s16.wav')
    assert b'\xff\x7f' in fullscale and b'\x00\x80' in fullscale
    f32 = payload('03a_dither_input_sub_lsb_44k1_f32.wav')
    raw = struct.unpack('<' + 'f' * (len(f32)//4), f32)
    assert all(0 < abs(v) < 1 / 32768 for v in raw), 'input was prematurely quantized'
    dither = payload('03b_dither_reference_tpdf_44k1_s16.wav')
    no_dither = payload('03c_dither_reference_no_tpdf_44k1_s16.wav')
    assert any(no_dither) is False, 'sub-LSB no-dither reference should be zero'
    assert any(dither) and dither != no_dither, 'TPDF fixture must differ from undithered reference'
    assert b'INDEX 00 00:00:00' in (dest / '07_multifile_utf8.cue').read_bytes()
    u16 = (dest / '08_multifile_utf16le_bom.cue').read_bytes()
    assert u16.startswith(b'\xff\xfe') and 'INDEX 01 00:00:10' in u16[2:].decode('utf-16-le')
    assert '../other_private_file.wav' in (dest / '09_reject_traversal.cue').read_text()
    try:
        (dest / '11_reject_invalid_utf8.cue').read_text(encoding='utf-8', errors='strict')
    except UnicodeDecodeError:
        pass
    else:
        raise AssertionError('negative UTF8 fixture must be invalid')
    try:
        parse_wav((dest / '12_invalid_riff.wav').read_bytes())
    except ValueError:
        pass
    else:
        raise AssertionError('negative RIFF fixture wrongly accepted')
    # Hash corruption test: verification MUST fail if a byte is altered. No edits to corpus.
    assert len(manifest['fixtures']) == 17


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, default=Path('qa_corpus_wave2'))
    parser.add_argument('--selftest', action='store_true', help='Generate in a temporary directory first')
    args = parser.parse_args()
    if args.selftest:
        with tempfile.TemporaryDirectory(prefix='wave2-r21-') as path:
            loc = Path(path)
            load_generator().generate(loc)
            verify(loc)
            corrupted = loc / '04a_gapless_part1_44k1_s16.wav'
            original = corrupted.read_bytes()
            corrupted.write_bytes(original[:-1] + bytes([original[-1] ^ 1]))
            try:
                verify(loc)
            except AssertionError:
                pass
            else:
                raise AssertionError('hash verifier accepted a corrupted fixture')
            corrupted.write_bytes(original)
            verify(loc)
    else:
        verify(args.input)
    print('WAVE2_R21_PCM_CORPUS=PASS determinism=PASS structure=PASS gapless_split=PASS f32_dither_input=PASS')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
