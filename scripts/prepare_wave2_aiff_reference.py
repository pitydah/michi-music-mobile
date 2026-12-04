#!/usr/bin/env python3
"""Independent synthetic references consumed by the real AIFF extractor in the JVM gate."""
import json
from pathlib import Path
import sys
from generate_wave2_codec_corpus import pcm, run, sha

def main(root):
    manifest = json.loads((root/'codec_manifest.json').read_text())
    rows = []
    for name, rate, bits, channels, codec in [
        ('aiff24.aiff',48000,24,2,'pcm_s24be'),
        ('aiff16_44k.aiff',44100,16,2,'pcm_s16be'),
        ('aiff32_96k.aiff',96000,32,2,'pcm_s32be'),
        ('aifc16_sowt.aiff',48000,16,2,'pcm_s16le'),
        ('aiff24_192k.aiff',192000,24,2,'pcm_s24be'),
        ('aifc16_96k_sowt.aiff',96000,16,2,'pcm_s16le'),
    ]:
        frames = 44117
        source = pcm(frames,bits)
        path = root/name
        fmt = f's{bits}le'
        if not path.exists():
            run('ffmpeg','-v','error','-nostdin','-y','-f',fmt,'-ar',str(rate),'-ac',str(channels),'-i','pipe:0',
                '-map_metadata','-1','-c:a',codec,'-f','aiff',str(path),data=source)
        stream = json.loads(run('ffprobe','-v','error','-select_streams','a:0','-show_streams','-of','json',str(path)))['streams'][0]
        assert (stream['codec_name'], int(stream['sample_rate']),stream['channels']) == (codec,rate,channels)
        decoded=run('ffmpeg','-v','error','-xerror','-i',str(path),'-f',fmt,'-c:a',f'pcm_{fmt}','pipe:1')
        assert decoded == source, name
        if name == 'aiff24.aiff':
            item = next(x for x in manifest['fixtures'] if x['file'] == name)
            assert item['source_pcm_sha256'] == sha(source) and item['encoded_sha256'] == sha(path.read_bytes())
        (root/(name+'.pcm')).write_bytes(source)
        rows.append(f'{name}\t{rate}\t{bits}\t{frames}\t{channels}')
    (root/'aiff_cases.tsv').write_text('\n'.join(rows)+'\n')
    print('AIFF independent reference vectors: 6/6 PCM equality')

if __name__ == '__main__': main(Path(sys.argv[1]))
