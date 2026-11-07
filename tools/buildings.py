"""
경로 JSON에 도로 양옆 실제 건물(위치·크기·높이)을 덧붙이고, 건물에 가리는 해를 지평선에 반영한다.

건물: 국토교통부 GIS건물통합정보 (브이월드 2D데이터 API, 레이어 LT_C_BLDGINFO)
      높이(height, m)가 있으면 그대로, 없으면 지상 층수(grnd_flr) × FLOOR_M
키:   local.properties 의 vworldKey (화면에 출력하지 않는다)
사용: python buildings.py [경로 id ...]   (인자가 없으면 아직 안 한 경로 전체)
"""
import base64
import json
import math
import os
import sys
import time
import urllib.parse
import urllib.request

from concurrent.futures import ThreadPoolExecutor

import numpy as np

import terrain

ROOT = os.path.join(os.path.dirname(__file__), "..")
CACHE_DIR = os.path.join(os.path.dirname(__file__), ".bldg-cache")
API_URL = "https://api.vworld.kr/req/data"
TILE_DEG = 0.01            # 받는 단위 (약 1km 사각형)
PAGE_SIZE = 1000
WORKERS = 6

LATERAL_M = terrain.CORRIDOR_LATERAL_M  # 도로에서 이 거리 안의 건물만
FLOOR_M = 3.3              # 높이가 비어 있으면 층수 × 이 값
MIN_HEIGHT_M = 6.0         # 이보다 낮은 건물(단층 창고·주택)은 그림에도 해 가림에도 거의 영향이 없어 뺀다
SHADE_NEAR_M = 25          # 해 가림: 바로 옆(방음벽 높이 안쪽)은 보지 않는다
SHADE_FAR_M = 600          # 해 가림: 이보다 먼 건물은 지형 자료(지표면 높이)로 충분하다
ROUTE_STEP_M = 20          # 건물을 경로에 맞출 때 경로 점 간격
# 높이 입력 오류 거르기 (예: 9×7m 건물이 366m, 17×18m 건물이 1112m):
# 바닥 긴 변의 SLENDER_RATIO 배보다 높으면(작은 건물은 SLENDER_MIN_M 까지 봐준다) 뺀다. 파크원 284m/51m ≈ 5.6
SLENDER_RATIO = 6
SLENDER_MIN_M = 40
MAX_HEIGHT_M = 560         # 롯데월드타워 555m


def api_key():
    with open(os.path.join(ROOT, "local.properties"), encoding="utf-8") as fp:
        for line in fp:
            if line.startswith("vworldKey="):
                return line.split("=", 1)[1].strip()
    sys.exit("local.properties 에 vworldKey 가 없습니다")


def fetch_tile(key, ti, tj):
    """타일 (ti, tj) 안의 건물 → [[lon, lat, 높이m, [[lon, lat], ...]], ...] (디스크에 저장해 두고 다시 쓴다)."""
    path = os.path.join(CACHE_DIR, f"{ti}_{tj}.json")
    if os.path.exists(path):
        with open(path, encoding="utf-8") as fp:
            return json.load(fp)
    lat0, lon0 = ti * TILE_DEG, tj * TILE_DEG
    box = f"BOX({lon0:.5f},{lat0:.5f},{lon0 + TILE_DEG:.5f},{lat0 + TILE_DEG:.5f})"
    out, seen, page = [], set(), 1
    while True:
        query = urllib.parse.urlencode({
            "service": "data", "request": "GetFeature", "data": "LT_C_BLDGINFO", "key": key,
            "domain": "http://localhost", "geomFilter": box, "size": PAGE_SIZE, "page": page,
            "format": "json", "geometry": "true", "attribute": "true", "crs": "EPSG:4326",
            "columns": "height,grnd_flr,ag_geom",
        })
        for attempt in range(5):
            try:
                with urllib.request.urlopen(f"{API_URL}?{query}", timeout=60) as r:
                    res = json.load(r)["response"]
                break
            except Exception:
                if attempt == 4:
                    raise
                time.sleep(2 + attempt * 3)
        if res["status"] == "NOT_FOUND":
            break
        if res["status"] != "OK":
            raise RuntimeError(f"브이월드 오류: {res.get('status')} {res.get('error', {}).get('text', '')}")
        for f in res["result"]["featureCollection"]["features"]:
            if f["id"] in seen:
                continue
            seen.add(f["id"])
            p = f["properties"]
            h = float(p.get("height") or 0)
            if h <= 0:
                h = int(p.get("grnd_flr") or 0) * FLOOR_M
            if h < MIN_HEIGHT_M:
                continue
            ring = f["geometry"]["coordinates"][0][0]
            cx = sum(q[0] for q in ring[:-1]) / max(len(ring) - 1, 1)
            cy = sum(q[1] for q in ring[:-1]) / max(len(ring) - 1, 1)
            # 경계 타일 중복을 막으려고 중심이 이 타일 안인 건물만
            if not (lon0 <= cx < lon0 + TILE_DEG and lat0 <= cy < lat0 + TILE_DEG):
                continue
            out.append([round(cx, 6), round(cy, 6), round(h, 1), [[round(q[0], 6), round(q[1], 6)] for q in ring[:-1]]])
        if page >= int(res["page"]["total"]):
            break
        page += 1
    os.makedirs(CACHE_DIR, exist_ok=True)
    with open(path + ".part", "w", encoding="utf-8") as fp:
        json.dump(out, fp, separators=(",", ":"))
    os.replace(path + ".part", path)
    return out


def route_axes(route):
    """경로를 ROUTE_STEP_M 간격으로: 거리, 위경도, 진행 방향(라디안)."""
    length = route["lengthM"]
    ds = np.arange(0, length + ROUTE_STEP_M, ROUTE_STEP_M, dtype=np.float64)
    ds[-1] = min(ds[-1], length)
    ll = np.array([terrain.point_at(route["points"], d) for d in ds])
    hd = np.array([terrain.heading_at(route["points"], d, length) for d in ds])
    return ds, ll, hd


def tiles_for(ll):
    pad = LATERAL_M / 111_320 * 1.5
    tiles = set()
    for lat, lon in ll[::5]:
        for a in np.arange(lat - pad, lat + pad + TILE_DEG, TILE_DEG):
            for b in np.arange(lon - pad * 1.3, lon + pad * 1.3 + TILE_DEG, TILE_DEG):
                tiles.add((int(math.floor(a / TILE_DEG)), int(math.floor(b / TILE_DEG))))
    return sorted(tiles)


def place(route, buildings):
    """건물을 도로를 곧게 편 좌표로: [앞뒤 m, 좌우 m(오른쪽 +), 앞뒤 길이, 좌우 폭, 높이]."""
    ds, ll, hd = route_axes(route)
    lat_ref = float(ll[:, 0].mean())
    kx = 111_320 * math.cos(math.radians(lat_ref))
    rx = (ll[:, 1] * kx)
    ry = (ll[:, 0] * 111_320)
    out = []
    # 경로 점을 격자에 담아 가까운 점만 찾는다
    cell = 1500.0
    grid = {}
    for i, (x, y) in enumerate(zip(rx, ry)):
        grid.setdefault((int(x // cell), int(y // cell)), []).append(i)
    for cx, cy, h, ring in buildings:
        bx, by = cx * kx, cy * 111_320
        gx, gy = int(bx // cell), int(by // cell)
        near = [i for dx in (-1, 0, 1) for dy in (-1, 0, 1) for i in grid.get((gx + dx, gy + dy), ())]
        if not near:
            continue
        near = np.array(near)
        d2 = (rx[near] - bx) ** 2 + (ry[near] - by) ** 2
        i = int(near[np.argmin(d2)])
        if d2.min() > (LATERAL_M + 100) ** 2:
            continue
        # 경로 점 i의 진행 방향 기준 앞(f)·오른쪽(r) 좌표
        fwd = (math.sin(hd[i]), math.cos(hd[i]))  # (동, 북)
        right = (fwd[1], -fwd[0])
        px = np.array([q[0] * kx - rx[i] for q in ring])
        py = np.array([q[1] * 111_320 - ry[i] for q in ring])
        f = px * fwd[0] + py * fwd[1]
        r = px * right[0] + py * right[1]
        lateral = float((r.max() + r.min()) / 2)
        if abs(lateral) > LATERAL_M:
            continue
        side = max(f.max() - f.min(), r.max() - r.min())
        if h > MAX_HEIGHT_M or h > max(SLENDER_MIN_M, SLENDER_RATIO * side):
            continue
        out.append([ds[i] + float((f.max() + f.min()) / 2), lateral,
                    float(f.max() - f.min()), float(r.max() - r.min()), h])
    out.sort(key=lambda b: b[0])
    return out


def shade_horizon(route, placed):
    """지평선(방위별 가림 각도)에 건물을 더한다. 건물 바닥은 도로 높이로 본다."""
    hz = route["horizon"]
    step, az_step = hz["stepM"], hz["azStepDeg"]
    n_az = int(360 // az_step)
    grid = np.frombuffer(base64.b64decode(hz["data"]), dtype=np.uint8).reshape(-1, n_az).copy()
    deg = grid.astype(np.float64) / hz["scale"] - hz["offsetDeg"]
    length = route["lengthM"]
    arr = np.array(placed) if placed else np.zeros((0, 5))
    changed = 0
    for i in range(grid.shape[0]):
        d = min(i * step, length)
        heading = math.degrees(terrain.heading_at(route["points"], d, length))
        sel = arr[(arr[:, 0] > d - SHADE_FAR_M) & (arr[:, 0] < d + SHADE_FAR_M)] if len(arr) else arr
        for along, lateral, blen, bwid, h in sel:
            f = along - d
            dist = math.hypot(f, lateral)
            radius = max(blen, bwid) / 2
            if dist - radius < SHADE_NEAR_M or dist > SHADE_FAR_M:
                continue
            ang = math.degrees(math.atan2(h - terrain.EYE_M, dist - radius * 0.5))
            if ang <= 0:
                continue
            center = (heading + math.degrees(math.atan2(lateral, f))) % 360
            half = math.degrees(math.atan2(radius, dist))
            for j in range(n_az):
                diff = abs((j * az_step - center + 180) % 360 - 180)
                if diff <= half and ang > deg[i, j]:
                    deg[i, j] = ang
                    changed += 1
    new = np.clip(np.round((deg + hz["offsetDeg"]) * hz["scale"]), 0, 255).astype(np.uint8)
    hz["data"] = base64.b64encode(new.tobytes()).decode("ascii")
    hz["source"] = "Copernicus DEM GLO-30 (지표면 높이) + 국토교통부 GIS건물통합정보"
    return changed


def encode(placed):
    """건물마다 10바이트: 앞뒤 m(uint32), 좌우 m(int16), 앞뒤 길이 2m 단위(uint8), 폭 2m 단위(uint8), 높이 m(uint16)."""
    dt = np.dtype([("a", "<u4"), ("l", "<i2"), ("bl", "u1"), ("bw", "u1"), ("h", "<u2")])
    out = np.zeros(len(placed), dtype=dt)
    for k, (a, l, bl, bw, h) in enumerate(placed):
        out[k] = (max(0, round(a)), round(l), min(255, max(1, round(bl / 2))), min(255, max(1, round(bw / 2))), min(65535, round(h)))
    return base64.b64encode(out.tobytes()).decode("ascii")


def main(ids):
    key = api_key()
    files = sorted(f for f in os.listdir(terrain.ROUTES_DIR) if f.endswith(".json"))
    if ids:
        files = [f for f in files if f[:-5] in ids]
    for f in files:
        path = os.path.join(terrain.ROUTES_DIR, f)
        with open(path, encoding="utf-8") as fp:
            route = json.load(fp)
        if "buildings" in route and not ids:
            continue
        if "buildings" in route:
            if "terrainHorizon" not in route:
                sys.exit(f"{f}: 이미 건물이 들어 있고 산만 반영한 지평선이 없습니다 (terrain.py 로 지평선을 다시 만든 뒤 실행)")
            # 다시 만들기: 건물을 더하기 전 지평선으로 되돌린다
            route["horizon"] = dict(route["terrainHorizon"])
        _, ll, _ = route_axes(route)
        tiles = tiles_for(ll)
        t0 = time.time()
        with ThreadPoolExecutor(WORKERS) as pool:
            parts = list(pool.map(lambda t: fetch_tile(key, *t), tiles))
        buildings = [b for p in parts for b in p]
        placed = place(route, buildings)
        # 산만 반영한 지평선은 따로 남겨 둔다 (앱에서 "산 그늘"과 "건물 그늘"을 구분)
        route["terrainHorizon"] = dict(route["horizon"])
        changed = shade_horizon(route, placed)
        route["buildings"] = {
            "source": "국토교통부 GIS건물통합정보 (브이월드), 높이 없으면 층수×3.3m",
            "minHeightM": MIN_HEIGHT_M,
            # 건물 k → 10바이트: 앞뒤 m(uint32 LE), 좌우 m(int16 LE, 오른쪽 +), 앞뒤 길이·폭(2m 단위 uint8), 높이 m(uint16 LE)
            "data": encode(placed),
        }
        with open(path, "w", encoding="utf-8") as fp:
            json.dump(route, fp, ensure_ascii=False, separators=(",", ":"))
        hs = [b[4] for b in placed]
        print(f"{f}: 타일 {len(tiles)}, 건물 {len(placed)} (최고 {max(hs, default=0):.0f}m), "
              f"지평선 바뀐 칸 {changed}, {time.time() - t0:.0f}s", flush=True)


if __name__ == "__main__":
    main(set(sys.argv[1:]))
