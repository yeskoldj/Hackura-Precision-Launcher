#!/usr/bin/env python3
"""Builds a signed welcome animation that the phone app carries and the vehicle (mirror21+) accepts.

pack-welcome.py ID "Car name" REVISION precision.mp4 sport.mp4 [--center 1470] [--top 470] [--width 840]
Clips: 1920x720, H.264, no sound, 3 s and 5 s. Raise REVISION when a clip changes. Then rebuild the phone app.
"""
import argparse, json, pathlib, struct, subprocess
A = pathlib.Path(__file__).resolve().parent.parent / 'phone-app'
p = argparse.ArgumentParser(); p.add_argument('id'); p.add_argument('name'); p.add_argument('rev', type=int); p.add_argument('clips', nargs=2)
p.add_argument('--center', type=int, default=1470); p.add_argument('--top', type=int, default=470); p.add_argument('--width', type=int, default=840)
p.add_argument('--out', type=pathlib.Path, default=A / 'assets/welcome'); a = p.parse_args()
key = subprocess.run(['openssl', 'pkcs12', '-in', A / 'hackuracast-signing.p12', '-passin', f"file:{A / 'hackuracast-signing.pass'}", '-nocerts', '-nodes'], check=True, capture_output=True).stdout
a.out.mkdir(parents=True, exist_ok=True)
for style, clip, greet, leave in ((1, a.clips[0], 1800, 2664), (2, a.clips[1], 3700, 4636)):
    video = pathlib.Path(clip).read_bytes(); ident = a.id.encode()
    body = struct.pack('>H', len(ident)) + ident + struct.pack('>iBHHHHH', a.rev, style, greet, leave, a.center, a.top, a.width) + video
    r, w = __import__('os').pipe(); __import__('os').write(w, key); __import__('os').close(w)
    sig = subprocess.run(['openssl', 'dgst', '-sha256', '-sign', f'/dev/fd/{r}'], input=b'HKWELCOME' + body, pass_fds=[r], check=True, capture_output=True).stdout
    data = b'HKW1' + struct.pack('>H', len(sig)) + sig + body
    assert len(data) <= 2 * 1024 * 1024, 'over 2 MB: compress the clip'
    (a.out / f'{a.id}-{style}.hkw').write_bytes(data); print(a.id, style, len(data), 'bytes')
index = a.out / 'cars.json'; cars = [c for c in (json.loads(index.read_text()) if index.exists() else []) if c['id'] != a.id]
index.write_text(json.dumps(cars + [dict(id=a.id, name=a.name, rev=a.rev)], indent=1) + '\n')
