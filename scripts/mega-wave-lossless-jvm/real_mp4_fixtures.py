#!/usr/bin/env python3
"""Generate bounded real ALAC MP4 fixtures. FFmpeg is a host test tool only."""
import json, pathlib, subprocess, sys
root = pathlib.Path(sys.argv[1]); root.mkdir(parents=True, exist_ok=True)
def call(*args):
    subprocess.run(args, check=True)
def encode(name, rate=48000, fmt='s16p', codec='alac', opts=(), extra=()):
    call('ffmpeg','-hide_banner','-loglevel','error','-y','-f','lavfi','-i',
         f'sine=frequency=997:sample_rate={rate}:duration=0.25', '-ac','2',
         *extra,'-c:a',codec,'-sample_fmt',fmt,*opts,str(root/(name+'.m4a')))
for name,rate,fmt,opts in [('fast',48000,'s16p',('-use_editlist','0','-movflags','+faststart')),
                           ('tail',44100,'s16p',('-use_editlist','0',)),
                           ('hires',96000,'s32p',('-use_editlist','0',))]:
    encode(name,rate,fmt,opts=opts)
    src=root/(name+'.m4a')
    probe=json.loads(subprocess.check_output(['ffprobe','-v','error','-select_streams','a:0',
        '-show_entries','stream=sample_rate,channels,bits_per_raw_sample:packet=pts,duration,pos,size',
        '-of','json',str(src)]))
    stream=probe['streams'][0]; rows=[[stream['sample_rate'],stream['channels'],stream['bits_per_raw_sample']]]
    rows += [[p[k] for k in ('pts','duration','pos','size')] for p in probe['packets']]
    (root/(name+'.tsv')).write_text(''.join('\t'.join(map(str,row))+'\n' for row in rows))
    call('ffmpeg','-hide_banner','-loglevel','error','-y','-i',str(src),'-f','s32le','-acodec','pcm_s32le',str(root/(name+'.pcm')))
encode('edit',opts=('-use_editlist','1',))
encode('aac',fmt='fltp',codec='aac',opts=('-use_editlist','0',))
encode('fragment',opts=('-movflags','frag_keyframe+empty_moov',))
encode('multi',extra=('-map','0:a','-map','0:a'),opts=('-use_editlist','0',))
