#!/usr/bin/env python3
"""
Fetch real roadside features for a route from OpenStreetMap (Overpass API) and store them
as app/src/main/assets/roadside/<route id>.json for the 3D highway world (ui/world/).

Only real positions are stored; the renderer never invents lamps or signs:
  lamps    [[alongM, lateralM(right+)]]       highway=street_lamp within 30 m of the carriageway
  exits    [{alongM, ref, name, dest, destRef}] highway=motorway_junction nodes on the route (+ link destinations)
  bridges  [[startM, endM]]                   bridge=* ways of the route carriageway
  lanes    [[startM, endM, lanes]]            lanes tag of the route carriageway
  oppLanes [[startM, endM, lanes]]            lanes tag of the opposite carriageway

Usage: python tools/roadside_osm.py gangneung_incheon_yeongdong [more route ids]
"""
import json, math, sys, time, urllib.request, urllib.parse, datetime, os
import numpy as np

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROUTES = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'routes')
OUT = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'roadside')
OVERPASS = 'https://overpass-api.de/api/interpreter'


def overpass(query, tries=4):
    for i in range(tries):
        try:
            req = urllib.request.Request(OVERPASS, data=urllib.parse.urlencode({'data': query}).encode(),
                                         headers={'User-Agent': 'hyundai-sun-roadside/1.0'})
            with urllib.request.urlopen(req, timeout=300) as r:
                return json.load(r)
        except Exception as e:  # rate limit / timeout: back off
            print('  overpass retry', i, e, file=sys.stderr)
            time.sleep(20 * (i + 1))
    raise SystemExit('overpass failed')


class Projector:
    """Route polyline in local metres; projects any lat/lon onto it (along m, lateral m right+)."""

    def __init__(self, pts):
        self.lat0 = pts[0][0]; self.lon0 = pts[0][1]
        self.k = 111320.0 * math.cos(math.radians(self.lat0))
        self.xy = np.array([self.to_xy(p[0], p[1]) for p in pts])
        self.along = np.array([p[2] for p in pts])
        d = self.xy[1:] - self.xy[:-1]
        self.len = np.hypot(d[:, 0], d[:, 1]) + 1e-9
        self.dir = d / self.len[:, None]

    def to_xy(self, lat, lon):
        return ((lon - self.lon0) * self.k, (lat - self.lat0) * 111320.0)

    def project(self, lat, lon):
        p = np.array(self.to_xy(lat, lon))
        rel = p - self.xy[:-1]
        t = np.clip((rel * self.dir).sum(1) / self.len, 0, 1)
        foot = self.xy[:-1] + self.dir * t[:, None]
        dist = np.hypot(*(p - foot).T)
        i = int(dist.argmin())
        tangent = self.dir[i]
        off = p - foot[i]
        lateral = off[0] * tangent[1] - off[1] * tangent[0]  # right of travel = +
        return self.along[i] + t[i] * self.len[i], float(lateral), tangent


def merge(intervals, gap=15.0):
    out = []
    for a, b in sorted(intervals):
        if out and a <= out[-1][1] + gap:
            out[-1][1] = max(out[-1][1], b)
        else:
            out.append([a, b])
    return out


def main(route_id):
    with open(os.path.join(ROUTES, route_id + '.json'), encoding='utf-8') as f:
        route = json.load(f)
    pts = route['points']
    proj = Projector(pts)
    elements = {}
    osm_base = None
    step = 30000.0
    a = 0.0
    while a < pts[-1][2]:
        chunk = [p for p in pts if a - 200 <= p[2] <= a + step + 200]
        sampled, last = [], -1e9
        for p in chunk:
            if p[2] - last >= 50:
                sampled.append(p); last = p[2]
        poly = ','.join('%.5f,%.5f' % (p[0], p[1]) for p in sampled)
        q = ('[out:json][timeout:240];('
             'node(around:40,%s)["highway"="street_lamp"];'
             'node(around:40,%s)["highway"="motorway_junction"];'
             'way(around:40,%s)["highway"~"^(motorway|trunk|motorway_link|trunk_link)$"];'
             ');out body geom;') % (poly, poly, poly)
        print('chunk %.0f km: %d sample points' % (a / 1000, len(sampled)), file=sys.stderr)
        res = overpass(q)
        osm_base = res.get('osm3s', {}).get('timestamp_osm_base', osm_base)
        for e in res['elements']:
            elements[(e['type'], e['id'])] = e
        a += step
        time.sleep(3)

    lamps, exits, bridges, lanes, opp = [], [], [], [], []
    links = {}
    for e in elements.values():
        if e['type'] == 'way' and e['tags'].get('highway', '').endswith('_link') and e.get('nodes'):
            links.setdefault(e['nodes'][0], []).append(e['tags'])
    for e in elements.values():
        t = e.get('tags', {})
        if e['type'] == 'node':
            along, lateral, _ = proj.project(e['lat'], e['lon'])
            if t.get('highway') == 'street_lamp' and abs(lateral) <= 30:
                lamps.append([round(along, 1), round(lateral, 1)])
            elif t.get('highway') == 'motorway_junction' and abs(lateral) <= 25:
                link = (links.get(e['id']) or [{}])[0]
                exits.append({'alongM': round(along, 1), 'ref': t.get('ref', ''), 'name': t.get('name', ''),
                              'nameEn': t.get('name:en', ''), 'dest': link.get('destination', ''),
                              'destEn': link.get('destination:lang:en', ''), 'destRef': link.get('destination:ref', '')})
        elif e['type'] == 'way' and t.get('highway') in ('motorway', 'trunk') and e.get('geometry'):
            # direction check: way node order vs route direction
            if len(e['geometry']) >= 2:
                g0, g1 = e['geometry'][0], e['geometry'][-1]
                a0, _, _ = proj.project(g0['lat'], g0['lon']); a1, _, _ = proj.project(g1['lat'], g1['lon'])
                forward = a1 > a0
            else:
                forward = True
            same, other = [], []
            for g in e['geometry']:
                along, lateral, tangent = proj.project(g['lat'], g['lon'])
                if forward and abs(lateral) <= 20:
                    same.append(along)
                elif not forward and -60 <= lateral <= 0:  # opposite carriageway lies to the left (right-hand traffic)
                    other.append(along)
            if len(same) >= 2 and forward and len(same) >= 0.6 * len(e['geometry']):
                lo, hi = min(same), max(same)
                if t.get('bridge') in ('yes', 'viaduct'):
                    bridges.append([lo, hi])
                if t.get('lanes', '').isdigit():
                    lanes.append([lo, hi, int(t['lanes'])])
            elif len(other) >= 2 and not forward and len(other) >= 0.6 * len(e['geometry']):
                if t.get('lanes', '').isdigit():
                    opp.append([min(other), max(other), int(t['lanes'])])
    bridges = [[round(a, 1), round(b, 1)] for a, b in merge(bridges) if b - a >= 15]
    lanes.sort(); opp.sort()
    exits.sort(key=lambda x: x['alongM']); lamps.sort()
    out = {
        'source': 'OpenStreetMap contributors (ODbL), Overpass API',
        'fetched': datetime.date.today().isoformat(),
        'osmBase': osm_base,
        'lamps': lamps, 'exits': exits, 'bridges': bridges,
        'lanes': [[round(a, 1), round(b, 1), n] for a, b, n in lanes],
        'oppLanes': [[round(a, 1), round(b, 1), n] for a, b, n in opp],
    }
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, route_id + '.json'), 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
    print('%s: lamps=%d exits=%d bridges=%d lanes=%d oppLanes=%d' % (route_id, len(lamps), len(exits), len(bridges), len(lanes), len(opp)))


if __name__ == '__main__':
    for rid in sys.argv[1:] or ['gangneung_incheon_yeongdong']:
        main(rid)
