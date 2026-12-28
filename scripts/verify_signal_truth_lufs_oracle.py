#!/usr/bin/env python3
"""Independent FFmpeg EBU R128 / True Peak oracle for Signal Truth metrology vectors."""

from __future__ import annotations

import math
import re
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path


def raised_cosine_env(n: int, total: int, ramp: int = 480) -> float:
    if n < ramp:
        return 0.5 * (1.0 - math.cos(math.pi * n / ramp))
    if n >= total - ramp:
        return 0.5 * (1.0 - math.cos(math.pi * (total - 1 - n) / ramp))
    return 1.0


def write_stereo_wav(path: Path, sample_rate: int, duration_s: float, gen_sample) -> None:
    total_frames = int(round(sample_rate * duration_s))
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(2)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        buf = bytearray()
        for n in range(total_frames):
            env = raised_cosine_env(n, total_frames)
            val = max(-1.0, min(1.0, env * gen_sample(n, sample_rate)))
            s = int(round(val * 32767.0))
            buf += struct.pack("<hh", s, s)
        wf.writeframes(buf)


def measure_ffmpeg_ebur128(wav_path: Path) -> tuple[float, float]:
    proc = subprocess.run(
        [
            "ffmpeg", "-hide_banner", "-nostats", "-i", str(wav_path),
            "-filter_complex", "ebur128=peak=true", "-f", "null", "-",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    stderr = proc.stderr
    m_i = re.search(r"Integrated loudness:\s+I:\s+([+-]?\d+(?:\.\d+)?)\s+LUFS", stderr)
    m_tp = re.search(r"True peak:\s+Peak:\s+([+-]?\d+(?:\.\d+)?)\s+dBFS", stderr)
    if not m_i or not m_tp:
        raise RuntimeError(f"Could not parse ffmpeg ebur128 output for {wav_path}:\n{stderr}")
    return float(m_i.group(1)), float(m_tp.group(1))


def main() -> int:
    # Note: ffmpeg ebur128 prints Integrated loudness and True peak rounded to 0.1 LU / dB.
    vectors = [
        {
            "name": "sine_1khz_minus12dbfs_48k_5s",
            "sr": 48_000,
            "dur": 5.0,
            "gen": lambda n, sr: 0.25 * math.sin(2.0 * math.pi * 1000.0 * n / sr),
            "expected_lufs": -12.04,
            "expected_tp": -12.04,
            "tol_lu": 0.15,
            "tol_tp": 0.15,
        },
        {
            "name": "sine_1khz_minus23dbfs_48k_5s",
            "sr": 48_000,
            "dur": 5.0,
            "gen": lambda n, sr: (10.0 ** (-23.0 / 20.0)) * math.sin(2.0 * math.pi * 1000.0 * n / sr),
            "expected_lufs": -23.00,
            "expected_tp": -23.00,
            "tol_lu": 0.15,
            "tol_tp": 0.15,
        },
        {
            "name": "isp_fs4_45deg_0p707_48k_2s",
            "sr": 48_000,
            "dur": 2.0,
            # Samples are +/-0.5 (-6.02 dBFS); true inter-sample peak is 0.7071 (-3.01 dBTP).
            "gen": lambda n, sr: (1.0 / math.sqrt(2.0)) * math.sin(2.0 * math.pi * (sr / 4.0) * n / sr + math.pi / 4.0),
            "expected_lufs": None,
            "expected_tp": -3.01,
            "tol_lu": None,
            "tol_tp": 0.15,
        },
    ]

    with tempfile.TemporaryDirectory(prefix="michi_lufs_oracle_") as tmp:
        tmp_dir = Path(tmp)
        all_ok = True
        for vec in vectors:
            wav_path = tmp_dir / f"{vec['name']}.wav"
            write_stereo_wav(wav_path, vec["sr"], vec["dur"], vec["gen"])
            obs_i, obs_tp = measure_ffmpeg_ebur128(wav_path)
            ok_tp = abs(obs_tp - vec["expected_tp"]) <= vec["tol_tp"]
            ok_i = True if vec["expected_lufs"] is None else abs(obs_i - vec["expected_lufs"]) <= vec["tol_lu"]
            status = "PASS" if (ok_i and ok_tp) else "FAIL"
            exp_i_txt = "n/a (fs/4 K-boost)" if vec["expected_lufs"] is None else f"{vec['expected_lufs']:.2f}"
            print(
                f"[{status}] {vec['name']}: ffmpeg I={obs_i:.2f} LUFS (exp {exp_i_txt}), "
                f"TP={obs_tp:.2f} dBTP (exp {vec['expected_tp']:.2f})"
            )
            all_ok = all_ok and ok_i and ok_tp
        return 0 if all_ok else 1


if __name__ == "__main__":
    sys.exit(main())
