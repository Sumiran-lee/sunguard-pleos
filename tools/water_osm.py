#!/usr/bin/env python3
"""
Fetch real water bodies (rivers, lakes: OSM natural=water / waterway=riverbank) around a route and store
them as app/src/main/assets/water/<route id>.json for the 3D world (ui/world/).

The water is rasterised onto the same road-straightened grid as the terrain corridor:
  stepM (along, 20 m) x lateralStepM (20 m) over +-lateralM (1200 m).
  rows: flat triples [rowIndex, colStart, colEnd] (inclusive) where water covers the grid cell centres.
  col 0 = lateral -1200 m (left), col 120 = +1200 m (right).

Usage: python tools/water_osm.py olympic_daero_eastbound [more route ids]
"""
import json, math, sys, time, urllib.request, urllib.parse, datetime, os
import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROUTES = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'routes')
OUT = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'water')
OVERPASS = 'https://overpass-api.de/api/interpreter'
STEP = 20.0
LAT_STEP = 20.0
LATERAL = 1200.0
RES = 8.0  # raster metres per pixel


def overpass(query, tries=4):
    for i in range(tries):
        try:
            req = urllib.request.Request(OVERPASS, data=urllib.parse.urlencode({'data': query}).encode(),
                                         headers={'User-Agent': 'hyundai-sun-water/1.0'})
            with urllib.request.urlopen(req, timeout=300) as r:
                return json.load(r)
        except Exception as e:
            print('  overpass retry', i, e, file=sys.stderr)
            time.sleep(20 * (i + 1))
    raise SystemExit('overpass failed')


def assemble_rings(ways):
    """Join way geometries (lists of (lat, lon)) into closed rings by matching end points."""
    ways = [list(w) for w in ways if len(w) >= 2]
    rings = []
    while ways:
        ring = ways.pop()
        changed = True
        while changed and ring[0] != ring[-1]:
            changed = False
            for i, w in enumerate(ways):
                if w[0] == ring[-1]:
                    ring += w[1:]; ways.pop(i); changed = True; break
                if w[-1] == ring[-1]:
                    ring += list(reversed(w))[1:]; ways.pop(i); changed = True; break
                if w[-1] == ring[0]:
                    ring = w[:-1] + ring; ways.pop(i); changed = True; break
                if w[0] == ring[0]:
                    ring = list(reversed(w))[:-1] + ring; ways.pop(i); changed = True; break
        if len(ring) >= 4:
            rings.append(ring)
    return rings


def main(route_id):
    with open(os.path.join(ROUTES, route_id + '.json'), encoding='utf-8') as f:
        route = json.load(f)
    pts = route['points']
    lat0, lon0 = pts[0][0], pts[0][1]
    k = 111320.0 * math.cos(math.radians(lat0))

    def xy(lat, lon):
        return ((lon - lon0) * k, (lat - lat0) * 111320.0)

    # route polyline in metres, interpolated per 'along'
    P = np.array([xy(p[0], p[1]) for p in pts])
    A = np.array([p[2] for p in pts])

    def pose(a):
        i = int(np.searchsorted(A, a, side='right') - 1)
        i = max(0, min(i, len(A) - 2))
        t = (a - A[i]) / max(A[i + 1] - A[i], 1e-6)
        p = P[i] * (1 - t) + P[i + 1] * t
        j0, j1 = max(0, i - 1), min(len(A) - 1, i + 2)
        d = P[j1] - P[j0]
        n = np.hypot(*d) or 1.0
        return p, d / n

    outers, inners = [], []
    osm_base = None
    chunk = 12000.0
    a = 0.0
    seen = set()
    while a < A[-1]:
        sampled, last = [], -1e9
        for p in pts:
            if a - 300 <= p[2] <= a + chunk + 300 and p[2] - last >= 120:
                sampled.append(p); last = p[2]
        poly = ','.join('%.5f,%.5f' % (p[0], p[1]) for p in sampled)
        q = ('[out:json][timeout:240];('
             'way(around:1350,%s)["natural"="water"];'
             'way(around:1350,%s)["waterway"="riverbank"];'
             'relation(around:1350,%s)["natural"="water"];'
             ');out body geom;') % (poly, poly, poly)
        print('chunk %.0f km: %d sample points' % (a / 1000, len(sampled)), file=sys.stderr)
        res = overpass(q)
        osm_base = res.get('osm3s', {}).get('timestamp_osm_base', osm_base)
        for e in res['elements']:
            key = (e['type'], e['id'])
            if key in seen:
                continue
            seen.add(key)
            if e['type'] == 'way' and e.get('geometry'):
                ring = [(g['lat'], g['lon']) for g in e['geometry']]
                if ring[0] == ring[-1]:
                    outers.append(ring)
            elif e['type'] == 'relation':
                outer_ways = [[(g['lat'], g['lon']) for g in m['geometry']] for m in e.get('members', []) if m.get('role') == 'outer' and m.get('geometry')]
                inner_ways = [[(g['lat'], g['lon']) for g in m['geometry']] for m in e.get('members', []) if m.get('role') == 'inner' and m.get('geometry')]
                outers += assemble_rings(outer_ways)
                inners += assemble_rings(inner_ways)
        a += chunk
        time.sleep(3)
    print('rings: %d outer, %d inner' % (len(outers), len(inners)), file=sys.stderr)

    # raster over the whole route bbox (+ lateral margin)
    allxy = np.array([xy(la, lo) for r in outers for la, lo in r] + list(P)) if outers else P
    minx, miny = P[:, 0].min() - LATERAL - 100, P[:, 1].min() - LATERAL - 100
    maxx, maxy = P[:, 0].max() + LATERAL + 100, P[:, 1].max() + LATERAL + 100
    W, H = int((maxx - minx) / RES) + 1, int((maxy - miny) / RES) + 1
    img = Image.new('L', (W, H), 0)
    draw = ImageDraw.Draw(img)

    def px(ring):
        return [((x - minx) / RES, (maxy - y) / RES) for x, y in (xy(la, lo) for la, lo in ring)]

    for r in outers:
        draw.polygon(px(r), fill=255)
    for r in inners:
        draw.polygon(px(r), fill=0)
    raster = np.array(img)

    cols = int(2 * LATERAL / LAT_STEP) + 1
    rows_out = []
    n_rows = int(A[-1] / STEP) + 1
    water_cells = 0
    for i in range(n_rows):
        p, t = pose(i * STEP)
        right = np.array([t[1], -t[0]])
        lat = -LATERAL + np.arange(cols) * LAT_STEP
        pts_xy = p[None, :] + right[None, :] * lat[:, None]
        cx = ((pts_xy[:, 0] - minx) / RES).astype(int).clip(0, W - 1)
        cy = ((maxy - pts_xy[:, 1]) / RES).astype(int).clip(0, H - 1)
        wet = raster[cy, cx] > 127
        c = 0
        while c < cols:
            if wet[c]:
                c0 = c
                while c < cols and wet[c]:
                    c += 1
                rows_out += [i, c0, c - 1]
                water_cells += c - c0
            else:
                c += 1
    out = {
        'source': 'OpenStreetMap contributors (ODbL), Overpass API (natural=water, waterway=riverbank)',
        'fetched': datetime.date.today().isoformat(),
        'osmBase': osm_base,
        'stepM': STEP, 'lateralStepM': LAT_STEP, 'lateralM': LATERAL,
        'rows': rows_out,
    }
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, route_id + '.json'), 'w', encoding='utf-8') as f:
        json.dump(out, f, separators=(',', ':'))
    print('%s: %d water cells in %d rows' % (route_id, water_cells, len(rows_out) // 3))


if __name__ == '__main__':
    for rid in sys.argv[1:] or ['olympic_daero_eastbound']:
        main(rid)
