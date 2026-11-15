#!/usr/bin/env python3
"""
Real map data around a route for the navigation-style 3D world (ui/world/), stored as
app/src/main/assets/navmap/<route id>.json.

Everything is in the road-straightened frame used by the terrain corridor and the water grid:
  a = metres from the route start, l = metres to the right of travel (+) / left (-).
Coordinates are stored as integer decimetres to keep the asset small.

Sources (all real positions; nothing is placed on a fixed interval):
  OpenStreetMap (ODbL) via Overpass:
    self      lanes / bridge / layer / maxspeed / name of the route's own carriageway, per 10 m
    opp       lanes of the opposite carriageway, per 10 m
    roads     every other road within reach (links, crossing bridges, local streets, cycleways, railways)
    areas     parks, grass, sports pitches, woods (green ground)
    exits     motorway_junction nodes on the route with link destinations
    labels    names of crossing bridges, roads, landmarks (shown as floating nav labels)
  MOLIT GIS building footprints (cached by tools/buildings.py in tools/.bldg-cache):
    buildings real footprint polygons + height

Usage: python tools/navmap_osm.py olympic_daero_eastbound [more route ids]
       python tools/navmap_osm.py --terrain gangneung_hoenggye_yeongdong   (mountain highway)
       python tools/navmap_osm.py --terrain --local gangneung_hoenggye_old_road   (two-way mountain road)
"""
import datetime
import glob
import json
import math
import os
import sys
import time
import urllib.parse
import urllib.request

import numpy as np

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROUTES = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'routes')
OUT = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'navmap')
CACHE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '.osm-cache')
BLDG_CACHE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '.bldg-cache')
OVERPASS = 'https://overpass-api.de/api/interpreter'

REACH_MAJOR = 1100.0   # motorway / trunk / primary roads and tall buildings
REACH = 650.0          # other roads, areas, buildings
REACH_MINOR = 260.0    # residential streets, cycleways
SUBDIV = 12.0          # max edge length (m) after projection, so straight edges follow curves
SELF_STEP = 10.0
LAYER_H = 7.0          # height (m) of one bridge layer above the ground road


MIRRORS = [OVERPASS, 'https://overpass.kumi.systems/api/interpreter', 'https://overpass.private.coffee/api/interpreter']


def overpass(query, tries=9):
    for i in range(tries):
        try:
            req = urllib.request.Request(MIRRORS[i % len(MIRRORS)], data=urllib.parse.urlencode({'data': query}).encode(),
                                         headers={'User-Agent': 'hyundai-sun-navmap/1.0'})
            with urllib.request.urlopen(req, timeout=400) as r:
                return json.load(r)
        except Exception as e:  # rate limit / timeout: back off
            print('  overpass retry', i, e, file=sys.stderr)
            time.sleep(10 + 10 * (i // len(MIRRORS)))
    raise SystemExit('overpass failed')


class Frame:
    """Route polyline in local metres. project(): lat/lon -> (along, lateral right+)."""

    def __init__(self, pts):
        self.lat0 = pts[0][0]; self.lon0 = pts[0][1]
        self.k = 111320.0 * math.cos(math.radians(self.lat0))
        self.xy = np.array([self.to_xy(p[0], p[1]) for p in pts])
        self.along = np.array([p[2] for p in pts])
        d = self.xy[1:] - self.xy[:-1]
        self.len = np.hypot(d[:, 0], d[:, 1]) + 1e-9
        self.dir = d / self.len[:, None]
        self.length = float(self.along[-1])

    def to_xy(self, lat, lon):
        return ((lon - self.lon0) * self.k, (lat - self.lat0) * 111320.0)

    def project_xy(self, x, y):
        p = np.array((x, y))
        rel = p - self.xy[:-1]
        t = np.clip((rel * self.dir).sum(1) / self.len, 0, 1)
        foot = self.xy[:-1] + self.dir * t[:, None]
        dist = np.hypot(*(p - foot).T)
        i = int(dist.argmin())
        off = p - foot[i]
        tan = self.dir[i]
        lateral = off[0] * tan[1] - off[1] * tan[0]
        return float(self.along[i] + t[i] * self.len[i]), float(lateral), tan, float(dist[i])

    def project(self, lat, lon):
        return self.project_xy(*self.to_xy(lat, lon))

    def project_many(self, lats, lons):
        """Vectorised nearest-segment projection (returns along, lateral, segment index)."""
        X = (np.asarray(lons) - self.lon0) * self.k
        Y = (np.asarray(lats) - self.lat0) * 111320.0
        P = np.stack([X, Y], 1)
        best = np.full(len(P), 1e18); A = np.zeros(len(P)); L = np.zeros(len(P)); S = np.zeros(len(P), int)
        for i in range(len(self.dir)):
            rel = P - self.xy[i]
            t = np.clip(rel @ self.dir[i] / self.len[i], 0, 1)
            foot = self.xy[i] + self.dir[i] * t[:, None]
            off = P - foot
            dist = np.hypot(off[:, 0], off[:, 1])
            m = dist < best
            best[m] = dist[m]
            A[m] = self.along[i] + t[m] * self.len[i]
            L[m] = off[m, 0] * self.dir[i][1] - off[m, 1] * self.dir[i][0]
            S[m] = i
        return A, L, S, best


def sample_poly(pts, a0, a1, every):
    out, last = [], -1e9
    for p in pts:
        if a0 <= p[2] <= a1 and p[2] - last >= every:
            out.append(p); last = p[2]
    return ','.join('%.5f,%.5f' % (p[0], p[1]) for p in out)


def fetch(route_id, pts):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, route_id + '.json')
    if os.path.exists(path):
        with open(path, encoding='utf-8') as f:
            return json.load(f)
    elements, base = {}, None
    step = 2500.0
    a = 0.0
    length = pts[-1][2]
    queries = [
        'way["highway"~"^(motorway|trunk|primary|secondary|tertiary|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$"]({b});'
        'way["railway"~"^(rail|subway|light_rail)$"]({b});',
        'way["highway"~"^(residential|unclassified|cycleway|living_street)$"]({bn});',
        'way["leisure"~"^(park|pitch|garden|playground|golf_course)$"]({b});'
        'way["landuse"~"^(grass|recreation_ground|forest|meadow|village_green)$"]({b});'
        'way["natural"~"^(wood|scrub|grassland|sand|beach)$"]({b});'
        'relation["leisure"="park"]({b});',
        'node["highway"~"^(motorway_junction|street_lamp)$"]({bn});'
        'nwr["building"]["name"]["height"]({bw});nwr["building"]["name"]["building:levels"]({bw});',
        'way["highway"~"^(motorway|trunk|primary|motorway_link|trunk_link|primary_link)$"]({b});way["railway"~"^(rail|subway|light_rail)$"]({b});',
        'way["highway"~"^(secondary|tertiary|secondary_link|tertiary_link)$"]({b});',
    ]
    while a < length:
        seg = [p for p in pts if a - 100 <= p[2] <= a + step + 100]

        def bbox(m):
            dlat = m / 111320.0; dlon = m / (111320.0 * math.cos(math.radians(seg[0][0])))
            return '%.5f,%.5f,%.5f,%.5f' % (min(p[0] for p in seg) - dlat, min(p[1] for p in seg) - dlon,
                                            max(p[0] for p in seg) + dlat, max(p[1] for p in seg) + dlon)
        for qi, body in enumerate(queries):
            if qi == 0 and not os.path.exists(os.path.join(CACHE, '%s.%05d.0.json' % (route_id, int(a)))):
                qi_list = [(4, queries[4]), (5, queries[5])]  # heavy road query split in two
            elif qi >= 4:
                continue
            else:
                qi_list = [(qi, body)]
            for qi, body in qi_list:
              q = '[out:json][timeout:200];(' + body.replace('{bn}', bbox(REACH_MINOR + 50)).replace('{bw}', bbox(2600)).replace('{b}', bbox(REACH_MAJOR)) + ');out body geom;'
              part = os.path.join(CACHE, '%s.%05d.%d.json' % (route_id, int(a), qi))
              if qi == 3 and os.environ.get('NAVMAP_SKIP_LANDMARKS') and not os.path.exists(part):
                  continue  # distant named tall buildings: optional, skip when Overpass keeps timing out
              if os.path.exists(part):  # resume: chunks already downloaded are kept on disk
                  with open(part, encoding='utf-8') as f:
                      res = json.load(f)
              else:
                  print('chunk %.1f km query %d' % (a / 1000, qi), file=sys.stderr)
                  res = overpass(q)
                  with open(part, 'w', encoding='utf-8') as f:
                      json.dump(res, f)
              base = res.get('osm3s', {}).get('timestamp_osm_base', base)
              for e in res['elements']:
                  elements['%s/%d' % (e['type'], e['id'])] = e
              time.sleep(2)
        a += step
    data = {'base': base, 'elements': list(elements.values())}
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(data, f)
    return data


# ---------------------------------------------------------------- own carriageway
def self_profile(frame, ways, local=False):
    """Per SELF_STEP along the route: tags of the matching same-direction / opposite carriageway segments."""
    n = int(frame.length / SELF_STEP) + 1
    best_same = [None] * n; dist_same = [1e9] * n
    best_opp = [None] * n; dist_opp = [1e9] * n
    lat_same = [None] * n
    for w in ways:
        t = w.get('tags', {})
        hw = t.get('highway', '')
        if local:
            # 왕복 2차로 지방도: 경로선이 도로 가운데 위에 있다. 방향과 상관없이 가까운 같은 길을 쓴다
            if hw not in ('primary', 'secondary', 'tertiary', 'unclassified'):
                continue
        elif hw not in ('motorway', 'trunk', 'primary', 'secondary', 'tertiary'):
            continue
        g = w['geometry']
        oneway = t.get('oneway') in ('yes', '1') or hw == 'motorway'
        # quick reject: way far from the route
        A0, L0, _, D0 = frame.project_many([p['lat'] for p in g], [p['lon'] for p in g])
        if np.min(D0) > 80:
            continue
        xs, ys, dxs, dys = [], [], [], []
        for i in range(len(g) - 1):
            x0, y0 = frame.to_xy(g[i]['lat'], g[i]['lon'])
            x1, y1 = frame.to_xy(g[i + 1]['lat'], g[i + 1]['lon'])
            seg = math.hypot(x1 - x0, y1 - y0)
            if seg < 0.5:
                continue
            ksteps = max(1, int(seg / 5))
            for k in range(ksteps + 1):
                f = k / ksteps
                xs.append(x0 + (x1 - x0) * f); ys.append(y0 + (y1 - y0) * f)
                dxs.append((x1 - x0) / seg); dys.append((y1 - y0) / seg)
        if not xs:
            continue
        xs = np.array(xs); ys = np.array(ys)
        A, L, S, _ = frame.project_many(ys / 111320.0 + frame.lat0, xs / frame.k + frame.lon0)
        for j in range(len(xs)):
            tan = frame.dir[S[j]]
            dot = dxs[j] * tan[0] + dys[j] * tan[1]
            a, l = A[j], L[j]
            idx = int(round(a / SELF_STEP))
            if not 0 <= idx < n:
                continue
            # 경로선이 반대 차도 위에 있는 구간이 있다(OSRM): 같은 방향 차도를 좌우 45 m 안에서 가장 가까운 것으로
            if local:
                if abs(dot) > 0.94 and abs(l) < 12 and abs(l) < dist_same[idx]:
                    dist_same[idx] = abs(l); best_same[idx] = t; lat_same[idx] = 0.0
                continue
            two_way = not oneway
            if two_way and abs(dot) > 0.94 and abs(l) < 12 and abs(l) < dist_same[idx]:
                # 양방향 일반도로(한 줄로 그려진 길): 우리 차로들의 가운데는 길 가운데선에서 오른쪽으로 반 폭
                dist_same[idx] = abs(l); best_same[idx] = t
                half = int(t['lanes']) // 2 if t.get('lanes', '').isdigit() else 2
                lat_same[idx] = float(l) + max(1, half) * 3.3 / 2 + 0.17
            elif dot > 0.94 and -5 < l < 45 and abs(l) < dist_same[idx]:
                dist_same[idx] = abs(l); best_same[idx] = t
                # 차도 보정은 고속화도로(trunk/motorway)에서만: 경로선이 일반 도로 위면 그대로
                lat_same[idx] = float(l) if hw in ('trunk', 'motorway') else 0.0
            elif oneway and dot < -0.94 and -50 < l < -4 and -l < dist_opp[idx]:
                dist_opp[idx] = -l; best_opp[idx] = t

    def fill(arr):  # carry nearest known value over short gaps
        last = None
        out = list(arr)
        for i in range(n):
            if out[i] is not None: last = out[i]
            elif last is not None: out[i] = last
        last = None
        for i in reversed(range(n)):
            if out[i] is not None: last = out[i]
            elif last is not None: out[i] = last
        return out

    same = fill(best_same); opp = fill(best_opp)
    # offset of the real same-direction carriageway from the route line: median filter, then moving average
    raw = np.array([v if v is not None else np.nan for v in lat_same])
    idx_ok = np.where(~np.isnan(raw))[0]
    if len(idx_ok):
        filled = np.interp(np.arange(n), idx_ok, raw[idx_ok])
        # 자료 사이 빈 곳이 800 m 넘으면 메우지 않고 0 (경로선 그대로)
        gap = np.full(n, 1e9)
        last = -1e9
        for i in range(n):
            if not np.isnan(raw[i]): last = i
            gap[i] = i - last
        last = 1e9
        for i in reversed(range(n)):
            if not np.isnan(raw[i]): last = i
            gap[i] = max(gap[i], last - i) if np.isnan(raw[i]) else 0
        raw = np.where(gap * SELF_STEP > 800, 0.0, filled)  # 고속화도로 안의 짧은 빈 곳은 앞뒤 값으로 잇는다
    else:
        raw = np.zeros(n)
    med = np.array([np.median(raw[max(0, i - 7):i + 8]) for i in range(n)])
    k = 9
    sm = np.convolve(np.pad(med, k, mode='edge'), np.ones(2 * k + 1) / (2 * k + 1), mode='same')[k:-k]
    # 옆으로 옮기는 속도 제한: 100 m 에 6 m 넘게 바뀌지 않게 (분기점에서 S자로 꺾여 보이지 않게)
    rate = 0.06 * SELF_STEP
    for i in range(1, n): sm[i] = min(max(sm[i], sm[i - 1] - rate), sm[i - 1] + rate)
    for i in reversed(range(n - 1)): sm[i] = min(max(sm[i], sm[i + 1] - rate), sm[i + 1] + rate)
    # 급하게 꺾이는 곳(램프·지하차도로 90° 도는 곳)에서는 옆으로 옮긴 거리가 회전 반경보다 크면 도로가 뒤집혀 접힌다.
    # 상한 = 회전 반경의 절반. 상한도 같은 속도로만 늘어나게 다듬어서, 앞뒤에서 천천히 줄어들었다 돌아온다.
    seg_mid = (frame.along[:-1] + frame.along[1:]) / 2
    head = np.unwrap(np.arctan2(frame.dir[:, 1], frame.dir[:, 0]))
    # 접히는 건 회전 안쪽뿐: 오른쪽으로 돌면 오른쪽(+) 옮김을, 왼쪽으로 돌면 왼쪽(-) 옮김을 반경의 60 %로 제한한다.
    cap_r = np.full(n, 1e9); cap_l = np.full(n, 1e9)
    for i in range(n):
        a = i * SELF_STEP
        turn = np.interp(a + 15, seg_mid, head) - np.interp(a - 15, seg_mid, head)  # + = 왼쪽(반시계)
        if abs(turn) > 1e-3:
            c = max(0.0, 0.6 * 30.0 / abs(turn) - 8.0)  # 도로 반폭만큼 더 여유
            if turn < 0: cap_r[i] = c
            else: cap_l[i] = c
    for cap in (cap_r, cap_l):
        for i in range(1, n): cap[i] = min(cap[i], cap[i - 1] + rate)
        for i in reversed(range(n - 1)): cap[i] = min(cap[i], cap[i + 1] + rate)
    sm = np.clip(sm, -cap_l, cap_r)
    offset = []
    for i in range(0, n, 2):
        offset.append([round(i * SELF_STEP, 1), round(float(sm[i]), 2)])

    def runs(values):
        out = []
        for i, v in enumerate(values):
            a = i * SELF_STEP
            if out and out[-1][2] == v:
                out[-1][1] = a + SELF_STEP
            else:
                out.append([a, a + SELF_STEP, v])
        return [[round(a, 1), round(min(b, frame.length), 1), v] for a, b, v in out if v is not None]

    def lanes_of(t):
        if not t: return None
        v = t.get('lanes', '')
        if not v.isdigit(): return None
        n_ = int(v)
        if t.get('oneway') not in ('yes', '1') and t.get('highway') != 'motorway':
            n_ = max(1, n_ // 2)
        return n_

    def two_way(t):
        return bool(t) and t.get('oneway') not in ('yes', '1') and t.get('highway') != 'motorway'
    # lanes 태그가 없는 양방향 길은 한쪽 2차로로 본다
    # 차로 수 태그가 없는 일방 대로(서울 강남 대로는 방향별로 따로 그려져 있고 lanes 가 비어 있다): 주간선 4, 보조간선 3
    default_oneway = {'primary': 4, 'secondary': 3, 'tertiary': 2, 'trunk': 4, 'motorway': 4}
    lanes = runs([lanes_of(t) or (2 if two_way(t) else default_oneway.get(t.get('highway')) if t else None) for t in same])
    city = sum(1 for t in same if t and t.get('highway') not in ('trunk', 'motorway')) > 0.5 * len(same)
    # 반대 차로는 양방향 일반도로에서만 (고속화도로의 반대 차도는 따로 떨어져 있어 그리지 않는다)
    opp_lanes = runs([(lanes_of(t) or 2) if two_way(t) else None for t in same])
    bridge = runs([1 if t and t.get('bridge') in ('yes', 'viaduct') else 0 for t in same])
    layer = runs([int(t.get('layer', '0')) if t and t.get('layer', '0').lstrip('-').isdigit() else 0 for t in same])
    tunnel = runs([1 if t and t.get('tunnel') in ('yes', 'building_passage') else 0 for t in same])
    speed = runs([int(t['maxspeed']) if t and t.get('maxspeed', '').isdigit() else None for t in same])
    name = runs([t.get('name') if t else None for t in same])
    return lanes, opp_lanes, bridge, layer, tunnel, speed, name, offset, city


def elevation_profile(frame, bridge_runs, layer_runs, tunnel_runs):
    """Our road height (m) per SELF_STEP: layer x LAYER_H on bridges, ramps of 1:20 into and out of them."""
    n = int(frame.length / SELF_STEP) + 1
    target = np.zeros(n)

    def val(runs, a):
        for r in runs:
            if r[0] <= a < r[1]: return r[2]
        return 0
    for i in range(n):
        a = i * SELF_STEP
        if val(bridge_runs, a):
            target[i] = max(1, val(layer_runs, a)) * LAYER_H
        elif val(tunnel_runs, a) or val(layer_runs, a) < 0:
            target[i] = 0.0
    # ramp: height can change at most 1 m per 20 m (5 % grade), both directions
    z = target.copy()
    rate = SELF_STEP / 20.0
    for i in range(1, n): z[i] = max(z[i], z[i - 1] - rate)
    for i in reversed(range(n - 1)): z[i] = max(z[i], z[i + 1] - rate)
    # keep only points where the slope changes
    out = []
    for i in range(n):
        if i == 0 or i == n - 1 or abs((z[i + 1] - z[i]) - (z[i] - z[i - 1])) > 1e-6:
            out.append([round(i * SELF_STEP, 1), round(float(z[i]), 2)])
    return out


# ---------------------------------------------------------------- other features
def is_self(frame, w, off_a, off_v):
    """True when most of the way is our own carriageway (same direction, on the matched offset line)."""
    t = w.get('tags', {})
    if t.get('highway') not in ('motorway', 'trunk', 'primary', 'secondary'):
        return False
    g = w['geometry']
    if len(g) < 2:
        return False
    lats = [p['lat'] for p in g]; lons = [p['lon'] for p in g]
    A, L, S, D = frame.project_many(lats, lons)
    hit = 0
    for i in range(len(g)):
        if not (0 <= A[i] <= frame.length):
            continue
        off = float(np.interp(A[i], off_a, off_v))
        j = min(i + 1, len(g) - 1); h = max(i - 1, 0)
        x0, y0 = frame.to_xy(lats[h], lons[h]); x1, y1 = frame.to_xy(lats[j], lons[j])
        d = math.hypot(x1 - x0, y1 - y0) or 1.0
        tan = frame.dir[S[i]]
        dot = ((x1 - x0) * tan[0] + (y1 - y0) * tan[1]) / d
        if abs(L[i] - off) < 9 and dot > 0.9:
            hit += 1
    return hit >= 0.6 * len(g)


def subdivide_ll(lats, lons, frame):
    """Split long edges so the straightened projection follows curves; returns metres xy lists."""
    xs, ys = [], []
    for i in range(len(lats)):
        x, y = frame.to_xy(lats[i], lons[i])
        if xs:
            px, py = xs[-1], ys[-1]
            d = math.hypot(x - px, y - py)
            k = int(d / SUBDIV)
            for j in range(1, k + 1):
                f = j / (k + 1)
                xs.append(px + (x - px) * f); ys.append(py + (y - py) * f)
        xs.append(x); ys.append(y)
    return np.array(xs), np.array(ys)


def to_frame(frame, xs, ys):
    lat = ys / 111320.0 + frame.lat0
    lon = xs / frame.k + frame.lon0
    A, L, S, D = frame.project_many(lat, lon)
    # points past either end of the route project onto the end segment: keep only real ones
    ok = (A > 0.5) & (A < frame.length - 0.5) | (D < np.abs(L) + 1.0)
    return A, L, ok


def road_kind(t):
    hw = t.get('highway', '')
    if t.get('railway') in ('rail', 'subway', 'light_rail'):
        return 'rail'
    if hw in ('motorway', 'trunk'): return 'major'
    if hw.endswith('_link'): return 'link'
    if hw in ('primary', 'secondary'): return 'arterial'
    if hw == 'tertiary': return 'local'
    if hw == 'cycleway': return 'cycle'
    return 'street'


def width_of(t, kind):
    lanes = t.get('lanes', '')
    n = int(lanes) if lanes.isdigit() else {'major': 4, 'link': 1, 'arterial': 4, 'local': 2, 'street': 2, 'cycle': 1, 'rail': 2}[kind]
    if kind == 'cycle':
        return 3.0, 1
    if kind == 'rail':
        return 4.5 * max(1, n // 2) if lanes.isdigit() else 9.0, n
    oneway = t.get('oneway') in ('yes', '1') or t.get('highway') in ('motorway',) or kind == 'link'
    if not oneway and n == 1: n = 2
    w = n * (3.4 if kind in ('major', 'link', 'arterial') else 3.0)
    w += 2.0 if kind in ('major', 'link') else 0.6
    return w, n


def polygon_area(xs, ys):
    return 0.5 * abs(np.dot(xs, np.roll(ys, 1)) - np.dot(ys, np.roll(xs, 1)))


def enc(v):
    return int(round(v * 10))


def main(route_id, terrain=False, local=False):
    with open(os.path.join(ROUTES, route_id + '.json'), encoding='utf-8') as f:
        route = json.load(f)
    pts = route['points']
    frame = Frame(pts)
    data = fetch(route_id, pts)
    ways = [e for e in data['elements'] if e['type'] == 'way' and e.get('geometry')]
    rels = [e for e in data['elements'] if e['type'] == 'relation']
    nodes = [e for e in data['elements'] if e['type'] == 'node']

    lanes, opp_lanes, bridge, layer, tunnel, speed, name, offset, city = self_profile(frame, ways, local)
    if local:
        # 왕복 도로: 우리 차로는 가운데 선 오른쪽, 반대 차로는 왼쪽 (차는 오른쪽 차로 가운데)
        offset = [[a, 1.8] for a, _ in offset]
        opp_lanes = [[a, b, n] for a, b, n in lanes]
        city = False
    off_a = np.array([o[0] for o in offset]); off_v = np.array([o[1] for o in offset])
    # terrain: mountain highway. The road height already follows the real DEM road profile (terrain.py corridor is relative
    # to it, bridges span real valleys), so no extra layer lift.
    elev = [[0.0, 0.0], [round(frame.length, 1), 0.0]] if terrain else elevation_profile(frame, bridge, layer, tunnel)
    print('self: lanes', lanes[:12], '\n bridge', bridge, '\n layer', layer, '\n tunnel', tunnel, '\n speed', speed[:8], file=sys.stderr)

    # ---- roads
    roads = []
    labels = []
    link_by_start = {}
    for w in ways:
        t = w.get('tags', {})
        if t.get('highway', '').endswith('_link') and w.get('nodes'):
            link_by_start.setdefault(w['nodes'][0], []).append(t)
    for w in ways:
        t = w.get('tags', {})
        if 'highway' not in t and 'railway' not in t:
            continue
        if t.get('area') == 'yes' or t.get('tunnel') in ('yes', 'building_passage') or t.get('layer', '0').startswith('-'):
            continue
        if t.get('railway') and t.get('tunnel'):
            continue
        if t.get('highway') in ('motorway', 'trunk', 'primary', 'secondary') and is_self(frame, w, off_a, off_v):
            continue
        kind = road_kind(t)
        g = w['geometry']
        xs, ys = subdivide_ll([p['lat'] for p in g], [p['lon'] for p in g], frame)
        A, L, ok = to_frame(frame, xs, ys)
        reach = REACH_MAJOR if kind in ('major', 'rail') else REACH_MINOR if kind in ('street', 'cycle') else REACH
        keep = ok & (np.abs(L) < reach)
        if keep.sum() < 2:
            continue
        w_m, n_l = width_of(t, kind)
        br = t.get('bridge') in ('yes', 'viaduct') or kind == 'rail' and t.get('bridge')
        lay = int(t['layer']) if t.get('layer', '').isdigit() else (1 if br else 0)
        oneway = t.get('oneway') in ('yes', '1') or t.get('highway') == 'motorway' or kind == 'link'
        # split into runs of kept points
        run = []
        def flush():
            if len(run) >= 2:
                flat = []
                for i in run: flat += [enc(A[i]), enc(L[i])]
                roads.append({'k': kind, 'w': round(w_m, 1), 'n': n_l, 'o': 1 if oneway else 0, 'b': 1 if br else 0,
                              'y': lay if br else 0, 'nm': t.get('name', ''), 'p': flat, 'id': w['id'], 'ends': [w['nodes'][0], w['nodes'][-1]]})
        for i in range(len(A)):
            if keep[i]: run.append(i)
            else: flush(); run = []
        flush()

    # bridge ramps: a ground way connected to a bridge way climbs to the bridge height over 140 m from the shared node
    end_height = {}
    for r in roads:
        if r['b']:
            for nd in r['ends']: end_height[nd] = max(end_height.get(nd, 0), r['y'] * LAYER_H)
    for r in roads:
        r['z0'] = 0.0 if r['b'] else end_height.get(r['ends'][0], 0.0)
        r['z1'] = 0.0 if r['b'] else end_height.get(r['ends'][1], 0.0)
        del r['ends']; del r['id']
        r['z0'] = round(r['z0'], 1); r['z1'] = round(r['z1'], 1)

    # ---- green areas
    areas = []
    def add_area(ring, kind):
        xs, ys = subdivide_ll([p[0] for p in ring], [p[1] for p in ring], frame)
        if len(xs) < 4 or polygon_area(xs, ys) < 150:
            return
        A, L, ok = to_frame(frame, xs, ys)
        if not ok.all() and ok.sum() < 0.8 * len(A):
            return
        if np.min(np.abs(L)) > REACH or np.max(A) < 0 or np.min(A) > frame.length:
            return
        L = np.clip(L, -1150, 1150)
        flat = []
        for i in range(len(A) - 1):  # drop closing duplicate
            flat += [enc(A[i]), enc(L[i])]
        areas.append({'k': kind, 'p': flat})
    def area_kind(t):
        if t.get('leisure') in ('pitch',): return 'pitch'
        if t.get('natural') in ('sand', 'beach'): return 'sand'
        if t.get('landuse') == 'forest' or t.get('natural') in ('wood', 'scrub'): return 'wood'
        return 'park'
    for w in ways:
        t = w.get('tags', {})
        if not (t.get('leisure') or t.get('landuse') or t.get('natural')) or 'highway' in t:
            continue
        g = w['geometry']
        if len(g) < 4 or (g[0]['lat'], g[0]['lon']) != (g[-1]['lat'], g[-1]['lon']):
            continue
        add_area([(p['lat'], p['lon']) for p in g], area_kind(t))
    for r in rels:
        t = r.get('tags', {})
        outer = [[(g['lat'], g['lon']) for g in m['geometry']] for m in r.get('members', []) if m.get('role') == 'outer' and m.get('geometry')]
        sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
        from water_osm import assemble_rings
        for ring in assemble_rings(outer):
            add_area(ring, area_kind(t))
    # pitches drawn last (on top of parks)
    areas.sort(key=lambda a: {'wood': 0, 'park': 1, 'sand': 2, 'pitch': 3}[a['k']])

    # ---- exits (junctions on our road) with link destinations
    exits = []
    for e in nodes:
        t = e.get('tags', {})
        if t.get('highway') != 'motorway_junction':
            continue
        a, l, _, _ = frame.project(e['lat'], e['lon'])
        if abs(l) > 25:
            continue
        link = (link_by_start.get(e['id']) or [{}])[0]
        exits.append({'a': round(a, 1), 'ref': t.get('ref', ''), 'name': t.get('name', ''), 'nameEn': t.get('name:en', ''),
                      'dest': link.get('destination', '').replace(';', ' · '), 'destRef': link.get('destination:ref', ''),
                      'side': 'L' if l < -2 else 'R'})
    exits.sort(key=lambda x: x['a'])
    lamps = []
    for e in nodes:
        if e.get('tags', {}).get('highway') == 'street_lamp':
            a, l, _, _ = frame.project(e['lat'], e['lon'])
            if abs(l) <= 30: lamps.append([round(a, 1), round(l, 1)])

    # ---- labels: crossing / nearby named bridges and roads, landmark buildings
    seen_names = {}
    for w in ways:
        t = w.get('tags', {})
        nm = t.get('bridge:name') if t.get('bridge') in ('yes', 'viaduct') and t.get('bridge:name') else t.get('name', '')
        if not nm or 'highway' not in t or nm == route.get('name') or nm.endswith('길') or is_self(frame, w, off_a, off_v):
            continue
        hw = t['highway']
        if hw.endswith('_link') or hw in ('cycleway', 'residential', 'unclassified', 'living_street'):
            continue
        g = w['geometry']
        A, L, S, D = frame.project_many([p['lat'] for p in g], [p['lon'] for p in g])
        # where does it come closest to us / cross us?
        best = None
        for i in range(len(g)):
            if 0 < A[i] < frame.length and abs(L[i]) < 700:
                score = abs(L[i])
                if best is None or score < best[0]:
                    best = (score, A[i], L[i])
        if best is None:
            continue
        key = nm
        kind = 'bridge' if t.get('bridge') in ('yes', 'viaduct') else 'road'
        if key in seen_names and seen_names[key]['d'] <= best[0] + 1:
            continue
        seen_names[key] = {'d': best[0], 'a': round(best[1], 1), 'l': round(best[2], 1), 'k': kind, 't': nm,
                           'z': (int(t['layer']) if t.get('layer', '').isdigit() else 1) * LAYER_H if kind == 'bridge' else 0}
    for v in seen_names.values():
        if v['k'] == 'road' and v['d'] > 250:
            continue
        labels.append({'k': v['k'], 't': v['t'], 'a': v['a'], 'l': v['l'], 'z': v['z']})
    # landmark buildings with real names and heights
    for e in data['elements']:
        t = e.get('tags', {})
        if 'building' not in t or 'name' not in t:
            continue
        h = None
        try:
            h = float(t.get('height', '').replace('m', '').strip())
        except ValueError:
            pass
        if h is None and t.get('building:levels', '').isdigit():
            h = int(t['building:levels']) * 3.6
        if not h or h < 120:
            continue
        import re
        if re.fullmatch(r'[0-9A-Za-z가-힣]{0,4}동|[A-Z0-9]+', t['name'].strip()):  # apartment block numbers
            continue
        if e['type'] == 'node':
            lat, lon = e['lat'], e['lon']
        elif e.get('geometry'):
            lat = sum(p['lat'] for p in e['geometry']) / len(e['geometry']); lon = sum(p['lon'] for p in e['geometry']) / len(e['geometry'])
        elif e.get('bounds'):
            b = e['bounds']; lat = (b['minlat'] + b['maxlat']) / 2; lon = (b['minlon'] + b['maxlon']) / 2
        else:
            continue
        a, l, _, d = frame.project(lat, lon)
        if d > 2700:
            continue
        labels.append({'k': 'landmark', 't': t['name'], 'a': round(a, 1), 'l': round(l, 1), 'z': round(h + 12, 1)})
    # landmarks: the tallest one per 700 m, roads/bridges unchanged
    lm = sorted([x for x in labels if x['k'] == 'landmark'], key=lambda x: -x['z'])
    keep = []
    for x in lm:
        if all(abs(x['a'] - y['a']) > 700 or abs(x['l'] - y['l']) > 900 for y in keep):
            keep.append(x)
    labels = [x for x in labels if x['k'] != 'landmark'] + keep
    labels.sort(key=lambda x: x['a'])

    # ---- buildings: MOLIT footprints from the buildings.py cache
    buildings = []
    lat_min = min(p[0] for p in pts) - 0.012; lat_max = max(p[0] for p in pts) + 0.012
    lon_min = min(p[1] for p in pts) - 0.015; lon_max = max(p[1] for p in pts) + 0.015
    cand = []
    for ti in range(int(math.floor(lat_min / 0.01)), int(math.floor(lat_max / 0.01)) + 1):
        for tj in range(int(math.floor(lon_min / 0.01)), int(math.floor(lon_max / 0.01)) + 1):
            p = os.path.join(BLDG_CACHE, '%d_%d.json' % (ti, tj))
            if os.path.exists(p):
                with open(p, encoding='utf-8') as f:
                    cand += json.load(f)
            else:
                print('  no building tile', ti, tj, file=sys.stderr)
    seen_b = set()
    if cand:
        cl = np.array([c[1] for c in cand]); co = np.array([c[0] for c in cand])
        A, L, S, D = frame.project_many(cl, co)
        for i, c in enumerate(cand):
            h = c[2]
            key = (round(c[0], 6), round(c[1], 6))
            if key in seen_b or h is None:
                continue
            seen_b.add(key)
            reach = REACH_MAJOR if h >= 25 else REACH
            if not (0 < A[i] < frame.length) or abs(L[i]) > reach or D[i] > reach + 5:
                continue
            if h < 4 or h > 560:
                continue
            ring = c[3]
            if len(ring) < 3:
                continue
            if ring[0] == ring[-1]: ring = ring[:-1]
            xs = np.array([frame.to_xy(q[1], q[0])[0] for q in ring]); ys = np.array([frame.to_xy(q[1], q[0])[1] for q in ring])
            area = polygon_area(xs, ys)
            if area < 40:
                continue
            span = max(np.ptp(xs), np.ptp(ys))
            if h > max(40, 6 * span):  # height typo (see buildings.py)
                continue
            # simplify very detailed rings (keep up to 24 points)
            if len(ring) > 24:
                idx = np.linspace(0, len(ring) - 1, 24).astype(int)
                xs = xs[idx]; ys = ys[idx]
            fa, fl, ok = to_frame(frame, xs, ys)
            if not ok.all():
                continue
            # rings must be counter-clockwise in (along, lateral) frame -> normalise
            s = np.dot(fa, np.roll(fl, 1)) - np.dot(fl, np.roll(fa, 1))
            if s < 0:
                fa = fa[::-1]; fl = fl[::-1]
            flat = []
            for j in range(len(fa)): flat += [enc(fa[j]), enc(fl[j])]
            buildings.append([round(h, 1)] + flat)
    buildings.sort(key=lambda b: b[1])

    out = {
        'source': 'OpenStreetMap contributors (ODbL), Overpass API; MOLIT GIS building footprints (V-World LT_C_BLDGINFO)',
        'fetched': datetime.date.today().isoformat(),
        'osmBase': data.get('base'),
        'note': 'a = metres from route start, l = metres right(+) of travel; road/area/building points are decimetres [a, l, a, l, ...]',
        'city': city, 'style': ('mountain' if terrain else 'city') + ('_local' if local else ''),
        'offset': offset, 'elev': elev, 'lanes': lanes, 'oppLanes': opp_lanes, 'bridges': [[a, b] for a, b, v in bridge if v],
        'tunnels': [[a, b] for a, b, v in tunnel if v], 'maxspeed': speed, 'names': name,
        'exits': exits, 'lamps': lamps, 'labels': labels, 'roads': roads, 'areas': areas, 'buildings': buildings,
    }
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, route_id + '.json'), 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
    print('%s: roads=%d areas=%d buildings=%d labels=%d exits=%d lamps=%d' % (
        route_id, len(roads), len(areas), len(buildings), len(labels), len(exits), len(lamps)))


if __name__ == '__main__':
    # --terrain: mountain/rural highway (forest, real-height bridges and tunnels from the DEM profile)
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    for rid in args or ['olympic_daero_eastbound']:
        main(rid, terrain='--terrain' in sys.argv, local='--local' in sys.argv)
