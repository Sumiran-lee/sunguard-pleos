"""
경로선의 각진 모퉁이를 곡선으로 다듬는다 (OSRM 경로는 교차로 모서리 점을 그대로 이어서 90° 꺾임이 생긴다).

2 m 간격으로 다시 찍은 뒤 가우스 평균(시그마 SIGMA_M)으로 위치를 고르게 하고, 다시 점을 줄인다.
곧은 길과 완만한 곡선은 거의 바뀌지 않고, 교차로 모서리만 회전 반경 10~20 m 정도의 곡선이 된다.
거리·시간·터널·가로등 구간은 새 선형에 맞춰 다시 매긴다.

이후 terrain.py → buildings.py → water_osm.py → navmap_osm.py 를 다시 돌려야 한다.
사용: python smooth_route.py olympic_daero_cheongdam yeongdong_olympicro
"""
import bisect
import json
import math
import os
import sys

ROUTES_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "routes")
STEP_M = 2.0
SIGMA_M = 15.0
SIMPLIFY_M = 0.25


def smooth(route):
    pts = route["points"]
    lat0, lon0 = pts[0][0], pts[0][1]
    k = 111320.0 * math.cos(math.radians(lat0))
    xy = [((p[1] - lon0) * k, (p[0] - lat0) * 111320.0) for p in pts]
    d_old = [p[2] for p in pts]
    t_old = [p[3] for p in pts]

    def interp(xs, ys, x):
        i = min(max(bisect.bisect_right(xs, x) - 1, 0), len(xs) - 2)
        span = xs[i + 1] - xs[i]
        u = 0.0 if span <= 0 else min(max((x - xs[i]) / span, 0.0), 1.0)
        return ys[i] + (ys[i + 1] - ys[i]) * u

    # 실제 기하 거리로 2 m 재표본 (원래 거리 값과 함께)
    geo = [0.0]
    for i in range(1, len(xy)):
        geo.append(geo[-1] + math.dist(xy[i - 1], xy[i]))
    n = int(geo[-1] / STEP_M) + 1
    ss = [min(i * STEP_M, geo[-1]) for i in range(n)]
    if ss[-1] < geo[-1]:
        ss.append(geo[-1])
    xs = [interp(geo, [p[0] for p in xy], s) for s in ss]
    ys = [interp(geo, [p[1] for p in xy], s) for s in ss]
    old_d = [interp(geo, d_old, s) for s in ss]

    # 가우스 평균. 양 끝은 고정 (가까울수록 창을 줄인다)
    half = int(3 * SIGMA_M / STEP_M)
    w = [math.exp(-0.5 * (j * STEP_M / SIGMA_M) ** 2) for j in range(-half, half + 1)]
    sx, sy = [], []
    for i in range(len(xs)):
        h = min(half, i, len(xs) - 1 - i)
        ws = w[half - h: half + h + 1]
        tot = sum(ws)
        sx.append(sum(ws[j] * xs[i - h + j] for j in range(len(ws))) / tot)
        sy.append(sum(ws[j] * ys[i - h + j] for j in range(len(ws))) / tot)

    # 점 줄이기 (Douglas-Peucker)
    keep = [False] * len(sx)
    keep[0] = keep[-1] = True
    stack = [(0, len(sx) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay, bx, by = sx[a], sy[a], sx[b], sy[b]
        L = math.hypot(bx - ax, by - ay) or 1e-9
        best, bi = 0.0, -1
        for i in range(a + 1, b):
            dd = abs((bx - ax) * (ay - sy[i]) - (ax - sx[i]) * (by - ay)) / L
            if dd > best:
                best, bi = dd, i
        if best > SIMPLIFY_M:
            keep[bi] = True
            stack += [(a, bi), (bi, b)]
    idx = [i for i in range(len(sx)) if keep[i]]

    # 새 거리, 원래 거리 → 새 거리 대응, 시간
    nodes, new_d = [], 0.0
    map_old, map_new = [], []
    for j, i in enumerate(idx):
        if j:
            p = idx[j - 1]
            new_d += math.hypot(sx[i] - sx[p], sy[i] - sy[p])
        lat = lat0 + sy[i] / 111320.0
        lon = lon0 + sx[i] / k
        t = interp(d_old, t_old, old_d[i])
        nodes.append([round(lat, 6), round(lon, 6), round(new_d, 1), round(t, 1)])
        map_old.append(old_d[i]); map_new.append(new_d)

    def remap(ranges):
        return [[round(interp(map_old, map_new, r[0]), 1), round(interp(map_old, map_new, r[1]), 1)] + list(r[2:]) for r in ranges]

    route["points"] = nodes
    route["lengthM"] = round(new_d, 1)
    for key in ("tunnels", "lighting"):
        if key in route:
            route[key] = remap(route[key])
    return route


if __name__ == "__main__":
    for rid in sys.argv[1:]:
        path = os.path.join(ROUTES_DIR, f"{rid}.json")
        with open(path, encoding="utf-8") as f:
            r = json.load(f)
        before = (len(r["points"]), r["lengthM"])
        smooth(r)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(r, f, ensure_ascii=False, separators=(",", ":"))
        print(f"{rid}: {before[0]} pts {before[1]} m -> {len(r['points'])} pts {r['lengthM']} m")
