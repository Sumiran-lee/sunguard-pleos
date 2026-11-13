#!/usr/bin/env python3
"""
Cut the start off an existing route (routes/<id>.json + navmap/<id>.json) without fetching anything again.

Every along-distance is shifted by --from metres; data before the new start is dropped.
--from must be a multiple of 600 m so the 60 m corridor rows and the 200 m horizon/scenery rows stay aligned.

Usage: python tools/trim_route.py <src id> <new id> <from m> <trip> <start name> [description]
"""
import base64
import json
import os
import struct
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, 'app', 'src', 'main', 'assets')
TOLL_BASE_WON = 900
TOLL_PER_KM_WON = 44.3
BUILDING_RECORD = '<IhBBH'  # Buildings.kt: along u32, lateral i16, length u8, width u8, height u16


def shift_ranges(ranges, cut, length):
    out = []
    for a, b in ranges:
        a, b = max(0.0, a - cut), min(length, b - cut)
        if b > a:
            out.append([round(a, 1), round(b, 1)])
    return out


def drop_rows(block, cut, width=1):
    step = block['stepM']
    assert cut % step == 0, f'{cut} is not a multiple of {step}'
    for key in ('data', 'urban'):
        if key in block:
            raw = base64.b64decode(block[key])
            w = width if key == 'data' else 1
            block[key] = base64.b64encode(raw[int(cut // step) * w:]).decode('ascii')
    return block


def trim_route(src, cut):
    r = json.load(open(os.path.join(ASSETS, 'routes', f'{src}.json'), encoding='utf-8'))
    pts = r['points']
    # 새 출발점은 잘린 자리에서 보간한다
    i = next(k for k, p in enumerate(pts) if p[2] >= cut)
    a, b = pts[i - 1], pts[i]
    f = (cut - a[2]) / max(1e-6, b[2] - a[2])
    t0 = a[3] + (b[3] - a[3]) * f
    first = [round(a[0] + (b[0] - a[0]) * f, 6), round(a[1] + (b[1] - a[1]) * f, 6), 0.0, 0.0]
    nodes = [first] + [[p[0], p[1], round(p[2] - cut, 1), round(p[3] - t0, 1)] for p in pts[i:] if p[2] > cut]
    length = nodes[-1][2]
    r['points'] = nodes
    r['lengthM'] = round(length, 1)
    r['durationS'] = round(nodes[-1][3], 1)
    r['tunnels'] = shift_ranges(r['tunnels'], cut, length)
    r['lighting'] = shift_ranges(r['lighting'], cut, length)
    if r.get('tollWon'):
        r['tollWon'] = round((TOLL_BASE_WON + TOLL_PER_KM_WON * length / 1000) / 100) * 100
    drop_rows(r['corridor'], cut, width=r['corridor']['cols'])
    drop_rows(r['scenery'], cut, width=4)
    naz = int(360 / r['horizon']['azStepDeg'])
    drop_rows(r['horizon'], cut, width=naz)
    if 'terrainHorizon' in r:
        drop_rows(r['terrainHorizon'], cut, width=int(360 / r['terrainHorizon']['azStepDeg']))
    if 'buildings' in r:
        raw = base64.b64decode(r['buildings']['data'])
        size = struct.calcsize(BUILDING_RECORD)
        out = bytearray()
        for k in range(0, len(raw) - size + 1, size):
            along, lat, ln, wd, h = struct.unpack_from(BUILDING_RECORD, raw, k)
            if along >= cut:
                out += struct.pack(BUILDING_RECORD, int(along - cut), lat, ln, wd, h)
        r['buildings']['data'] = base64.b64encode(bytes(out)).decode('ascii')
    return r


def trim_navmap(src, cut):
    n = json.load(open(os.path.join(ASSETS, 'navmap', f'{src}.json'), encoding='utf-8'))
    dm = int(round(cut * 10))

    def pairs(key):  # [a, value]
        if key in n:
            n[key] = [[round(a - cut, 1)] + rest for a, *rest in n[key] if a >= cut]

    def spans(key):  # [a0, a1, ...]
        if key in n:
            n[key] = [[round(max(0.0, a0 - cut), 1), round(a1 - cut, 1)] + rest for a0, a1, *rest in n[key] if a1 > cut]

    def poly(p):  # 10 cm 단위 [a, l, a, l, ...]: 출발 앞 점은 버린다
        out = []
        for k in range(0, len(p) - 1, 2):
            if p[k] >= dm:
                out += [p[k] - dm, p[k + 1]]
        return out

    def profile(key):  # [a, value] 이어진 값: 잘린 자리 값을 보간해 첫 점으로
        rows = n.get(key, [])
        if not rows:
            return
        before = [r for r in rows if r[0] < cut]
        after = [r for r in rows if r[0] >= cut]
        out = [[round(a - cut, 1), v] for a, v in after]
        if before and (not after or after[0][0] > cut):
            a0, v0 = before[-1]
            v = v0 if not after else v0 + (after[0][1] - v0) * (cut - a0) / (after[0][0] - a0)
            out.insert(0, [0.0, round(v, 2)])
        n[key] = out

    profile('offset'); profile('elev'); pairs('lamps')
    for key in ('lanes', 'oppLanes', 'maxspeed', 'names', 'bridges', 'tunnels'):
        spans(key)
    for key in ('roads', 'areas'):
        kept = []
        for o in n.get(key, []):
            o['p'] = poly(o['p'])
            if len(o['p']) >= 4:
                kept.append(o)
        n[key] = kept
    for key in ('labels', 'exits'):
        n[key] = [dict(o, a=round(o['a'] - cut, 1)) for o in n.get(key, []) if o['a'] >= cut]
    kept = []
    for b in n.get('buildings', []):
        p = poly(b[1:])
        if len(p) >= 6:
            kept.append([b[0]] + p)
    n['buildings'] = kept
    return n


def main(src, dst, cut, trip, start_name, description=None):
    cut = float(cut)
    assert cut % 600 == 0, '--from must be a multiple of 600 m'
    r = trim_route(src, cut)
    r.update({'id': dst, 'trip': trip, 'startName': start_name, 'direction': f"{start_name} → {r['endName']}"})
    if description:
        r['description'] = description
    r['source'] += f' · {src} 경로 {cut / 1000:g} km 지점부터 잘라냄'
    with open(os.path.join(ASSETS, 'routes', f'{dst}.json'), 'w', encoding='utf-8') as f:
        json.dump(r, f, ensure_ascii=False, separators=(',', ':'))
    n = trim_navmap(src, cut)
    with open(os.path.join(ASSETS, 'navmap', f'{dst}.json'), 'w', encoding='utf-8') as f:
        json.dump(n, f, ensure_ascii=False, separators=(',', ':'))
    print(f"{dst}: {r['lengthM'] / 1000:.1f} km, {r['durationS'] / 60:.1f} min, tunnels {len(r['tunnels'])}, toll {r['tollWon']}")


if __name__ == '__main__':
    main(*sys.argv[1:])
