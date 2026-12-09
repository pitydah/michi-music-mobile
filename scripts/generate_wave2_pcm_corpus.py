#!/usr/bin/env python3
"""Generate an offline, deterministic audio/CUE QA corpus for Mega Wave.

The generated signals are original synthetic test vectors. No musical recordings,
external dependencies, device access, Android claims, or network access.

Important: the float32 dither input is deliberately NOT prequantized to PCM16.
Hash verification concerns fixture bytes, not physical bit-perfect playback.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import struct
from pathlib import Path

SR = 44_100
CHANNELS = 2
SEED = 0x4D494348  # "MICH"


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def wav_bytes(sample_rate: int, channels: int, fmt: int, bits: int, payload: bytes) -> bytes:
    """Minimal canonical little-endian RIFF/WAVE; fmt=1 PCM or fmt=3 IEEE float."""
    assert sample_rate > 0 and channels > 0 and fmt in (1, 3)
    assert bits in (16, 32) and (fmt != 3 or bits == 32)
    block_align = channels * (bits // 8)
    assert len(payload) % block_align == 0
    fmt_chunk = struct.pack('<HHIIHH', fmt, channels, sample_rate,
                            sample_rate * block_align, block_align, bits)
    chunks = ((b'fmt ', fmt_chunk), (b'data', payload))
    body = b''.join(tag + struct.pack('<I', len(data)) + data +
                    (b'\x00' if len(data) % 2 else b'') for tag, data in chunks)
    return b'RIFF' + struct.pack('<I', len(body) + 4) + b'WAVE' + body


def pcm16(samples: list[int], sample_rate: int = SR, channels: int = CHANNELS) -> bytes:
    assert samples and len(samples) % channels == 0
    assert all(-32768 <= v <= 32767 for v in samples)
    return wav_bytes(sample_rate, channels, 1, 16,
                     struct.pack('<' + 'h' * len(samples), *samples))


def float32(samples: list[float], sample_rate: int = SR, channels: int = CHANNELS) -> bytes:
    assert samples and len(samples) % channels == 0
    return wav_bytes(sample_rate, channels, 3, 32,
                     struct.pack('<' + 'f' * len(samples), *samples))


def synthetic_wave_frame(i: int) -> int:
    """Exact integer saw/triangle composite with a non-integer-period boundary."""
    triangle_phase = (i * 997) % SR
    peak = SR - abs(2 * triangle_phase - SR)  # [0, SR]
    y = ((peak * 22000) // SR) - 11000
    return y if i % 2 else -y


def xorshift32(state: int) -> int:
    state ^= (state << 13) & 0xffffffff
    state ^= state >> 17
    state ^= (state << 5) & 0xffffffff
    return state & 0xffffffff


def tpdf_quantize_float32(samples: list[float], *, enabled: bool) -> list[int]:
    """Fixture reference ONLY, not the production Wave2 quantizer algorithm."""
    out: list[int] = []
    state = SEED
    for sample in samples:
        if enabled:
            state = xorshift32(state)
            u1 = state / 4294967296.0
            state = xorshift32(state)
            u2 = state / 4294967296.0
            # Sum of two uniforms minus one -> triangular distribution, +/- 1 LSB.
            tpdf_lsb = u1 + u2 - 1.0
        else:
            tpdf_lsb = 0.0
        val = round(sample * 32768.0 + tpdf_lsb)
        out.append(max(-32768, min(32767, val)))
    return out


def fixtures() -> dict[str, tuple[bytes, str, str]]:
    """Return filename -> bytes, test category, expected property."""
    samples_silence = [0] * (SR * CHANNELS)
    fullscale = [32767 if (i % 4) < 2 else -32768 for i in range(48_000 * 2)]
    continuity = [synthetic_wave_frame(i // 2) if i % 2 == 0
                  else -synthetic_wave_frame(i // 2) for i in range(SR * 2 * 2)]
    midpoint = SR * CHANNELS
    # 1/2^18 is ~-108.4 dBFS: well below one 16-bit LSB, but precise in f32.
    fractional = [((1 if (i // 2) % 4 < 2 else -1) / 262_144.0)
                  for i in range(SR * 2 * CHANNELS)]
    # A second float32 case at exactly 1/2^15 (approx -90.3 dBFS).
    near_lsb = [((1 if (i // 2) % 3 else -1) / 32_768.0)
                for i in range(SR * CHANNELS)]
    pcm_hires = [synthetic_wave_frame(i // 2) for i in range(96_000 * 2)]
    multi = [((i // 6) % 4 - 2) * 4000 for i in range(48_000 * 6)]
    cue = ('PERFORMER "Michi QA"\nTITLE "Multi-file CUE QA"\n'
           'FILE "04a_gapless_part1_44k1_s16.wav" WAVE\n'
           '  TRACK 01 AUDIO\n    TITLE "Part 1"\n    INDEX 01 00:00:00\n'
           'FILE "04b_gapless_part2_44k1_s16.wav" WAVE\n'
           '  TRACK 02 AUDIO\n    TITLE "Part 2"\n'
           '    INDEX 00 00:00:00\n    INDEX 01 00:00:10\n')
    invalid_traversal = ('FILE "../other_private_file.wav" WAVE\n'
                         '  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n')
    invalid_missing = ('FILE "does_not_exist.wav" WAVE\n'
                       '  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n')
    return {
        '01_silence_44k1_s16.wav': (pcm16(samples_silence), 'silence', 'all_samples_zero'),
        '02_fullscale_48k_s16.wav': (pcm16(fullscale, 48_000), 'clipping', 'signed_extremes_present'),
        '03a_dither_input_sub_lsb_44k1_f32.wav': (float32(fractional), 'tpdf', 'float32_nonzero_sub_pcm16_lsb'),
        '03b_dither_reference_tpdf_44k1_s16.wav': (pcm16(tpdf_quantize_float32(fractional, enabled=True)), 'tpdf', 'deterministic_tpdf_reference_not_production_oracle'),
        '03c_dither_reference_no_tpdf_44k1_s16.wav': (pcm16(tpdf_quantize_float32(fractional, enabled=False)), 'tpdf', 'deterministic_no_dither_reference'),
        '03d_dither_input_near_lsb_44k1_f32.wav': (float32(near_lsb), 'tpdf', 'float32_nonzero_approx_minus_90dbfs'),
        '04_gapless_full_44k1_s16.wav': (pcm16(continuity), 'gapless', 'direct_two_seconds_reference'),
        '04a_gapless_part1_44k1_s16.wav': (pcm16(continuity[:midpoint]), 'gapless', 'first_second'),
        '04b_gapless_part2_44k1_s16.wav': (pcm16(continuity[midpoint:]), 'gapless', 'second_second'),
        '05_hires_96k_s16.wav': (pcm16(pcm_hires, 96_000), 'src', '96khz_pcm16_not_24bit'),
        '06_multichannel_5_1_48k_s16.wav': (pcm16(multi, 48_000, 6), 'multichannel', 'six_channels_pcm16'),
        '07_multifile_utf8.cue': (cue.encode('utf-8'), 'cue', 'utf8_two_files_index00_and_index01'),
        '08_multifile_utf16le_bom.cue': (b'\xff\xfe' + cue.encode('utf-16-le'), 'cue', 'utf16le_bom_two_files'),
        '09_reject_traversal.cue': (invalid_traversal.encode('utf-8'), 'cue_negative', 'must_reject_path_traversal'),
        '10_reject_missing_file.cue': (invalid_missing.encode('utf-8'), 'cue_negative', 'must_reject_missing_reference'),
        '11_reject_invalid_utf8.cue': (b'\xc3\x28', 'cue_negative', 'must_reject_malformed_encoding'),
        '12_invalid_riff.wav': (b'RIFF\x00\x00\x00\x00BAD!', 'wav_negative', 'must_reject_bad_wave_header'),
    }


def generate(dest: Path) -> dict:
    dest.mkdir(parents=True, exist_ok=True)
    data = fixtures()
    manifest = {'format_version': 1,
                'generator': 'scripts/generate_wave2_pcm_corpus.py',
                'sample_origin': 'synthetic_original_offline',
                'hash_algorithm': 'sha256',
                'fixtures': {}}
    for filename, (contents, category, expectation) in sorted(data.items()):
        (dest / filename).write_bytes(contents)
        manifest['fixtures'][filename] = {
            'bytes': len(contents), 'sha256': sha256(contents),
            'category': category, 'expected': expectation,
        }
    (dest / 'manifest.sha256.json').write_text(json.dumps(manifest, ensure_ascii=False,
            indent=2, sort_keys=True) + '\n', encoding='utf-8')
    return manifest


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=Path('qa_corpus_wave2'))
    args = parser.parse_args()
    m = generate(args.output)
    print(f'GENERATED fixtures={len(m["fixtures"])} output={args.output}')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
