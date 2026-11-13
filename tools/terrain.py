"""
경로 JSON에 지형 지평선을 덧붙인다: 경로 위 일정 간격마다, 방위별로 "이 각도보다 낮은 해는 산에 가려진다".

지형: Copernicus DEM GLO-30 (30m, 지표면 높이라 큰 숲·건물 단지도 대략 들어감, 무료·가입 없음)
      https://copernicus-dem-30m.s3.amazonaws.com
사용: python terrain.py yangyang_seoul_expressway [다른 경로 id ...]   (인자가 없으면 아직 안 한 경로 전체)
"""
import base64
import json
import math
import os
import sys
import urllib.request

from collections import OrderedDict

import numpy as np
import tifffile

import build_route

ROUTES_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "routes")
CACHE_DIR = os.path.join(os.path.dirname(__file__), ".dem-cache")
TILE_URL = "https://copernicus-dem-30m.s3.amazonaws.com/{name}/{name}.tif"

STEP_M = 200          # 경로를 따라 이 간격마다 지평선을 구한다
AZ_STEP_DEG = 5       # 방위 간격 (72방향)
NEAR_M = 90           # 바로 옆 깎은 비탈·성토는 지형 자료와 실제가 달라서 이보다 가까운 곳은 보지 않는다
FAR_M = 25_000        # 이보다 먼 산은 거의 영향이 없다
EYE_M = 1.2           # 운전자 눈 높이
PROFILE_STEP_M = 30   # 도로 높이를 구하는 간격
MAX_GRADE = 0.07      # 도로 경사 상한. 다리(계곡 위)와 깎은 길(언덕 속)을 지형 높이에서 걸러 낸다
LOCAL_MAX_GRADE = 0.16   # 옛 대관령길 같은 고갯길 (급커브 구간 실제 경사)
EARTH_R = 6_371_000
REFRACTION = 0.13     # 대기 굴절로 먼 곳이 조금 덜 낮아 보인다
# 저장: (각도 + OFFSET) * SCALE 을 0~255 한 바이트로 (0.2° 단위, -2° ~ 49°)
OFFSET_DEG = 2.0
SCALE = 5.0

DISTANCES = np.concatenate([
    np.arange(NEAR_M, 1000, 30),
    np.arange(1000, 5000, 90),
    np.arange(5000, FAR_M + 1, 250),
]).astype(np.float64)
AZIMUTHS = np.arange(0, 360, AZ_STEP_DEG).astype(np.float64)

# 시뮬레이션 배경(차 좌우로 지나가는 산·건물)용: 도로 옆 가까운 곳과 먼 곳의 높이
NEAR_OFFSETS_M = np.array([40, 70, 100, 140, 200], dtype=np.float64)
FAR_OFFSETS_M = np.array([300, 500, 800, 1200, 1500], dtype=np.float64)
SIDE_UNIT_M = 2.0     # 저장 단위 (한 바이트 0~255 → 0~510m)
# 시가지 판단: 이 거리 안에 동네(suburb·quarter)/읍(town)/시(city) 중심이 있으면 건물로 그린다 (그림용)
URBAN_RADIUS_M = {"suburb": 1500, "quarter": 1200, "town": 2500, "city": 4000}
MAX_TILES_IN_MEMORY = 4

# 시뮬레이션 지형 표면: 도로를 곧게 편 좌표(앞뒤 × 좌우)로 높이 격자를 저장한다
CORRIDOR_STEP_M = 60        # 앞뒤 간격
CORRIDOR_LATERAL_M = 1200   # 좌우로 이 거리까지
CORRIDOR_UNIT_M = 4.0       # 저장 단위 (도로보다 높은 정도, 한 바이트)
CORRIDOR_ZERO = 32          # 0m를 나타내는 바이트 값 (도로보다 낮은 골짜기 -128m까지)


class Dem:
    """1°×1° 타일을 필요할 때 받아서 읽는다. 메모리를 아끼려고 float16으로 둔다."""

    def __init__(self):
        self.tiles = OrderedDict()  # 최근에 쓴 타일 몇 개만 메모리에 둔다

    def tile(self, lat0, lon0):
        key = (lat0, lon0)
        if key in self.tiles:
            self.tiles.move_to_end(key)
        else:
            while len(self.tiles) >= MAX_TILES_IN_MEMORY:
                self.tiles.popitem(last=False)
            ns = "N" if lat0 >= 0 else "S"
            ew = "E" if lon0 >= 0 else "W"
            name = f"Copernicus_DSM_COG_10_{ns}{abs(lat0):02d}_00_{ew}{abs(lon0):03d}_00_DEM"
            path = os.path.join(CACHE_DIR, name + ".tif")
            if not os.path.exists(path):
                os.makedirs(CACHE_DIR, exist_ok=True)
                try:
                    urllib.request.urlretrieve(TILE_URL.format(name=name), path + ".part")
                    os.replace(path + ".part", path)
                    print(f"  받음 {name}", flush=True)
                except Exception:
                    # 바다만 있는 타일은 없다 → 높이 0
                    self.tiles[key] = None
                    return None
            self.tiles[key] = tifffile.imread(path).astype(np.float16)
        return self.tiles[key]

    def height(self, lat, lon):
        """lat, lon 배열 → 높이(m) 배열. 가장 가까운 격자값."""
        out = np.zeros(lat.shape, dtype=np.float32)
        lat0 = np.floor(lat).astype(int)
        lon0 = np.floor(lon).astype(int)
        for a, b in set(zip(lat0.ravel().tolist(), lon0.ravel().tolist())):
            grid = self.tile(a, b)
            if grid is None:
                continue
            mask = (lat0 == a) & (lon0 == b)
            rows, cols = grid.shape
            # 타일 위쪽 가장자리가 위도 a+1, 왼쪽 가장자리가 경도 b
            r = np.clip(((a + 1 - lat[mask]) * rows).astype(int), 0, rows - 1)
            c = np.clip(((lon[mask] - b) * cols).astype(int), 0, cols - 1)
            out[mask] = grid[r, c]
        return out


def point_at(points, d):
    """경로 점 목록에서 출발부터 d(m) 지점의 위경도."""
    lo, hi = 0, len(points) - 1
    while hi - lo > 1:
        mid = (lo + hi) // 2
        if points[mid][2] <= d:
            lo = mid
        else:
            hi = mid
    a, b = points[lo], points[hi]
    span = b[2] - a[2]
    t = (d - a[2]) / span if span > 0 else 0.0
    return a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t


def road_profile(route, dem):
    """도로 높이. 지형 높이를 그대로 쓰면 다리 위는 계곡 바닥, 깎은 길은 언덕 꼭대기가 되므로
    도로 경사가 MAX_GRADE를 넘지 않게 계곡은 메우고(앞뒤로 두 번) 언덕은 깎는다."""
    length = route["lengthM"]
    ds = np.arange(0, length + PROFILE_STEP_M, PROFILE_STEP_M)
    ll = np.array([point_at(route["points"], min(d, length)) for d in ds])
    z = dem.height(ll[:, 0], ll[:, 1]).astype(np.float64)
    # 터널(산 속)과 다리(계곡 위)는 지형 높이가 도로가 아니다: 양 끝(입구 밖 60 m) 높이를 곧게 잇는다.
    # 다리 구간은 내비 지도(navmap/<id>.json, OSM bridge)가 있을 때만 안다.
    spans = [(t[0], t[1]) for t in route.get("tunnels", []) if len(t) == 2]
    navmap = os.path.join(ROUTES_DIR, "..", "navmap", route["id"] + ".json")
    grade = MAX_GRADE
    if os.path.exists(navmap):
        with open(navmap, encoding="utf-8") as fp:
            nav = json.load(fp)
        spans += [(b[0], b[1]) for b in nav.get("bridges", []) if b[1] - b[0] >= 60]
        # 고갯길 지방도(navmap --local): 고속도로보다 훨씬 가파르다. 고속도로 경사 제한을 쓰면 길이 지형 위로 수십 m 뜬다
        if str(nav.get("style", "")).endswith("_local"):
            grade = LOCAL_MAX_GRADE
    for a, b in spans:
        i0 = int(np.searchsorted(ds, a - 60)) - 1
        i1 = int(np.searchsorted(ds, b + 60))
        if i0 < 0 or i1 >= len(z) or i1 - i0 < 2:
            continue
        z[i0:i1 + 1] = np.linspace(z[i0], z[i1], i1 - i0 + 1)
    rise = grade * PROFILE_STEP_M
    for i in range(1, len(z)):          # 메우기
        z[i] = max(z[i], z[i - 1] - rise)
    for i in range(len(z) - 2, -1, -1):
        z[i] = max(z[i], z[i + 1] - rise)
    for i in range(1, len(z)):          # 깎기
        z[i] = min(z[i], z[i - 1] + rise)
    for i in range(len(z) - 2, -1, -1):
        z[i] = min(z[i], z[i + 1] + rise)
    return ds, z


def horizon(route, dem):
    length = route["lengthM"]
    profile_d, profile_z = road_profile(route, dem)
    count = int(length // STEP_M) + 1
    az = np.radians(AZIMUTHS)[:, None]
    dist = DISTANCES[None, :]
    drop = (1 - REFRACTION) * dist ** 2 / (2 * EARTH_R)
    result = np.zeros((count, len(AZIMUTHS)), dtype=np.uint8)
    for i in range(count):
        lat0, lon0 = point_at(route["points"], min(i * STEP_M, length))
        h0 = float(np.interp(min(i * STEP_M, length), profile_d, profile_z)) + EYE_M
        lat = lat0 + dist * np.cos(az) / 111_320
        lon = lon0 + dist * np.sin(az) / (111_320 * math.cos(math.radians(lat0)))
        h = dem.height(lat, lon).astype(np.float64)
        angle = np.degrees(np.arctan2(h - h0 - drop, dist)).max(axis=1)
        result[i] = np.clip(np.round((angle + OFFSET_DEG) * SCALE), 0, 255).astype(np.uint8)
    return result


def heading_at(points, d, length):
    a = point_at(points, max(d - 50, 0))
    b = point_at(points, min(d + 50, length))
    return math.radians(bearing(a, b))


def bearing(a, b):
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dl = math.radians(b[1] - a[1])
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return math.degrees(math.atan2(y, x)) % 360


def sides(route, dem):
    """점마다 [왼쪽 가까이, 왼쪽 멀리, 오른쪽 가까이, 오른쪽 멀리] 도로보다 높은 정도(최댓값, SIDE_UNIT_M 단위)."""
    length = route["lengthM"]
    profile_d, profile_z = road_profile(route, dem)
    count = int(length // STEP_M) + 1
    out = np.zeros((count, 4), dtype=np.uint8)
    for i in range(count):
        d = min(i * STEP_M, length)
        lat0, lon0 = point_at(route["points"], d)
        road = float(np.interp(d, profile_d, profile_z))
        heading = heading_at(route["points"], d, length)
        for k, (side, offsets) in enumerate([(-1, NEAR_OFFSETS_M), (-1, FAR_OFFSETS_M), (1, NEAR_OFFSETS_M), (1, FAR_OFFSETS_M)]):
            az = heading + side * math.pi / 2  # 왼쪽 -90°, 오른쪽 +90°
            lat = lat0 + offsets * math.cos(az) / 111_320
            lon = lon0 + offsets * math.sin(az) / (111_320 * math.cos(math.radians(lat0)))
            rise = float((dem.height(lat, lon) - road).max())
            out[i, k] = int(np.clip(round(max(rise, 0) / SIDE_UNIT_M), 0, 255))
    return out


def corridor(route, dem):
    """도로를 따라 [앞뒤 점][왼쪽 → 오른쪽] 높이 격자. 값은 도로 높이보다 높은 정도(m)."""
    length = route["lengthM"]
    profile_d, profile_z = road_profile(route, dem)
    rows = int(length // CORRIDOR_STEP_M) + 1
    offsets = np.arange(-CORRIDOR_LATERAL_M, CORRIDOR_LATERAL_M + 1, CORRIDOR_STEP_M, dtype=np.float64)
    out = np.zeros((rows, len(offsets)), dtype=np.uint8)
    for i in range(rows):
        d = min(i * CORRIDOR_STEP_M, length)
        lat0, lon0 = point_at(route["points"], d)
        road = float(np.interp(d, profile_d, profile_z))
        right = heading_at(route["points"], d, length) + math.pi / 2  # 양수 offset = 오른쪽
        lat = lat0 + offsets * math.cos(right) / 111_320
        lon = lon0 + offsets * math.sin(right) / (111_320 * math.cos(math.radians(lat0)))
        rise = dem.height(lat, lon) - road
        out[i] = np.clip(np.round(rise / CORRIDOR_UNIT_M) + CORRIDOR_ZERO, 0, 255).astype(np.uint8)
    return out


def urban(route):
    """점마다 시가지인지 (OpenStreetMap 동네·읍·시 중심점과의 거리로). 시뮬레이션에서 산 대신 건물로 그리는 데만 쓴다."""
    pts = route["points"]
    lats = [p[0] for p in pts]
    lons = [p[1] for p in pts]
    pad = 0.05
    bbox = f"{min(lats) - pad},{min(lons) - pad},{max(lats) + pad},{max(lons) + pad}"
    places = build_route.overpass(f'[out:json][timeout:90];node["place"~"^(suburb|quarter|town|city)$"]({bbox});out;')
    centers = [(e["lat"], e["lon"], URBAN_RADIUS_M[e["tags"]["place"]]) for e in places if e.get("tags", {}).get("place") in URBAN_RADIUS_M]
    length = route["lengthM"]
    count = int(length // STEP_M) + 1
    flags = np.zeros(count, dtype=np.uint8)
    for i in range(count):
        lat0, lon0 = point_at(pts, min(i * STEP_M, length))
        k = 111_320 * math.cos(math.radians(lat0))
        for lat, lon, radius in centers:
            if ((lat - lat0) * 111_320) ** 2 + ((lon - lon0) * k) ** 2 < radius ** 2:
                flags[i] = 1
                break
    return flags


def main(ids):
    dem = Dem()
    files = sorted(f for f in os.listdir(ROUTES_DIR) if f.endswith(".json"))
    if ids:
        files = [f for f in files if f[:-5] in ids]
    for f in files:
        path = os.path.join(ROUTES_DIR, f)
        with open(path, encoding="utf-8") as fp:
            route = json.load(fp)
        if not ids and "corridor" in route:
            continue  # 전체를 돌릴 때는 이미 한 경로를 건너뛴다 (중간에 끊겨도 이어서)
        grid = horizon(route, dem)
        side = sides(route, dem)
        city = urban(route)
        grid_c = corridor(route, dem)
        route["corridor"] = {
            "source": "Copernicus DEM GLO-30 (지표면 높이)",
            "stepM": CORRIDOR_STEP_M,
            "lateralM": CORRIDOR_LATERAL_M,
            "cols": grid_c.shape[1],
            "unitM": CORRIDOR_UNIT_M,
            "zero": CORRIDOR_ZERO,
            # 앞뒤 점 i, 왼쪽부터 j → data[i * cols + j] (가운데 열이 도로)
            "data": base64.b64encode(grid_c.tobytes()).decode("ascii"),
        }
        route["scenery"] = {
            "source": "Copernicus DEM GLO-30, OpenStreetMap 동네·읍·시 중심 (그림용)",
            "stepM": STEP_M,
            "unitM": SIDE_UNIT_M,
            # 점 i → data[i*4 : i*4+4] = 왼쪽 가까이, 왼쪽 멀리, 오른쪽 가까이, 오른쪽 멀리
            "data": base64.b64encode(side.tobytes()).decode("ascii"),
            # 점 i → urban[i] = 1이면 시가지
            "urban": base64.b64encode(city.tobytes()).decode("ascii"),
        }
        route["horizon"] = {
            "source": "Copernicus DEM GLO-30 (지표면 높이)",
            "stepM": STEP_M,
            "azStepDeg": AZ_STEP_DEG,
            "offsetDeg": OFFSET_DEG,
            "scale": SCALE,
            # 점 i, 방위 j → data[i * (360 / azStepDeg) + j]
            "data": base64.b64encode(grid.tobytes()).decode("ascii"),
        }
        with open(path, "w", encoding="utf-8") as fp:
            json.dump(route, fp, ensure_ascii=False, separators=(",", ":"))
        deg = grid.astype(float) / SCALE - OFFSET_DEG
        print(f"{f}: {grid.shape[0]} 지점, 지평선 평균 {deg.mean():.1f}° 최대 {deg.max():.1f}°, "
              f"옆 높이(가까이) 평균 {side[:, [0, 2]].mean() * SIDE_UNIT_M:.0f}m, 시가지 {city.mean():.0%}", flush=True)


if __name__ == "__main__":
    main(set(sys.argv[1:]))
