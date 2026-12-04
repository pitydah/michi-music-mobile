#!/usr/bin/env python3
"""DT-AUD-028.CODECS: synthetic lossless/lossy fixtures and independently checked PCM.
Host decoder results are reference evidence, NOT Android codec certification.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile


def run(*args, data=None):
    return subprocess.run(args, input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True).stdout


def sha(data):
    return hashlib.sha256(data).hexdigest()


def pcm(frames, bits):
    # Non-aligned lengths for priming/gapless; independent channels, full scale,
    # silence, and nonzero low bits (including bits 25..32).
    state = 0x12345678
    result = bytearray()
    for i in range(frames * 2):
        state = (1664525 * state + 1013904223) & 0xffffffff
        value = (state >> (32 - bits)) - (1 << (bits - 1))
        if i < 128:
            value = 0
        elif i == 128:
            value = -(1 << (bits - 1))
        elif i == 129:
            value = (1 << (bits - 1)) - 1
        result.extend(value.to_bytes(bits // 8, 'little', signed=True))
    return bytes(result)


def generate(out, ffmpeg, ffprobe, flac):
    entries = []
    frames = 44117
    specs = [
        ('flac16.flac', 44100, 16, 'flac', ['-c:a', 'flac'], True),
        ('flac24.flac', 96000, 24, 'flac', ['-c:a', 'flac', '-bits_per_raw_sample', '24'], True),
        ('flac32.flac', 96000, 32, 'flac', None, True),
        ('alac16.m4a', 48000, 16, 'alac', ['-c:a', 'alac', '-bits_per_raw_sample', '16'], True),
        ('alac24.m4a', 44100, 24, 'alac', ['-c:a', 'alac', '-bits_per_raw_sample', '24'], True),
        ('aiff24.aiff', 48000, 24, 'pcm_s24be', ['-c:a', 'pcm_s24be'], True),
        ('mp3_gapless.mp3', 44100, 16, 'mp3', ['-c:a', 'libmp3lame', '-b:a', '320k'], False),
        ('aac_priming.m4a', 44100, 16, 'aac', ['-c:a', 'aac', '-b:a', '256k'], False),
    ]
    for name, rate, bits, codec, options, lossless in specs:
        source = pcm(frames, bits)
        target = out / name
        fmt = f's{bits}le'
        if options is None:
            # FFmpeg encoders may silently reduce 32-bit FLAC to 24-bit.
            # Use libFLAC CLI, with bit depth checked by ffprobe below.
            run(flac, '--silent', '--force', '--force-raw-format', '--endian=little', '--sign=signed',
                '--channels=2', '--bps=32', f'--sample-rate={rate}', f'--output-name={target}', '-', data=source)
        else:
            run(ffmpeg, '-v', 'error', '-nostdin', '-y', '-f', fmt, '-ar', str(rate), '-ac', '2', '-i', 'pipe:0',
                '-map_metadata', '-1', *options, str(target), data=source)
        stream = json.loads(run(ffprobe, '-v', 'error', '-select_streams', 'a:0', '-show_streams', '-of', 'json', str(target)))['streams'][0]
        if (stream['codec_name'], int(stream['sample_rate']), stream['channels']) != (codec, rate, 2):
            raise ValueError(f'{name}: unexpected codec/rate/channels')
        if lossless and int(stream.get('bits_per_raw_sample') or stream.get('bits_per_sample') or 0) != bits:
            raise ValueError(f'{name}: unexpected bit depth: {stream}')
        decoded = run(ffmpeg, '-v', 'error', '-xerror', '-nostdin', '-i', str(target), '-map', '0:a:0', '-f', fmt, '-c:a', f'pcm_{fmt}', 'pipe:1')
        if len(decoded) % (2 * (bits // 8)) or not decoded:
            raise ValueError(f'{name}: empty or incomplete decoded frame')
        if lossless and decoded != source:
            raise ValueError(f'{name}: lossless PCM mismatch')
        entries.append(dict(file=name, codec=codec, sample_rate=rate, channels=2, pcm_bits=bits,
            source_frames=frames, decoded_frames=len(decoded)//(2*(bits//8)), source_pcm_sha256=sha(source),
            decoded_pcm_sha256=sha(decoded), encoded_sha256=sha(target.read_bytes()),
            lossless_pcm_equal=lossless, expected_android_result='NOT_RUN'))
    corrupt = out / 'truncated.flac'
    corrupt.write_bytes((out / 'flac16.flac').read_bytes()[:20])
    try:
        run(ffmpeg, '-v', 'error', '-xerror', '-nostdin', '-i', str(corrupt), '-f', 'null', '-')
    except subprocess.CalledProcessError:
        entries.append(dict(file=corrupt.name, encoded_sha256=sha(corrupt.read_bytes()), expected_host_error=True, expected_android_result='NOT_RUN'))
    else:
        raise ValueError('truncated FLAC unexpectedly decoded without error')
    manifest = dict(schema=1, ffmpeg=run(ffmpeg, '-version').decode().splitlines()[0],
        flac=run(flac, '--version').decode().strip(), fixtures=entries)
    (out / 'codec_manifest.json').write_text(json.dumps(manifest, indent=2, sort_keys=True)+'\n')
    return entries


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, default=Path('qa_corpus_codecs'))
    args = parser.parse_args()
    tools = [shutil.which(t) for t in ('ffmpeg', 'ffprobe', 'flac')]
    if not all(tools):
        parser.exit(2, 'NOT_RUN: ffmpeg, ffprobe and libFLAC CLI are required\n')
    out = args.out.resolve()
    if out.exists():
        parser.exit(2, 'Refusing to overwrite existing corpus directory\n')
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.wave2-codecs-', dir=out.parent) as tmp:
        staged = Path(tmp) / 'corpus'
        staged.mkdir()
        entries = generate(staged, *tools)
        staged.rename(out)
    print(f'PASS: {len(entries)} fixtures; 6 bit-exact lossless host checks, 2 lossy observations, 1 corrupt rejection. Android NOT_RUN')


if __name__ == '__main__':
    main()
