#!/usr/bin/env python3
"""
World-aligned terrain height grid around a route (Copernicus DEM GLO-30, native 1" cells), stored as
routes/<id>.json "heightmap".

The older "corridor" grid is sampled in the road-straightened frame (rows across the road every 60 m).
On a winding mountain road those rows fan out and cross on every hairpin, so the same hillside is drawn
at different heights from different road legs (floating sheets, stretched cliffs). This grid is plain
latitude/longitude, so every point of the 3D world reads one real height wherever the road is.

Also stores the road height profile (the same one the corridor uses: valleys filled and crests cut to the
road's grade) so the app can turn absolute heights into heights relative to the road.

Usage: python tools/heightmap.py gangneung_hoenggye_old_road daegwallyeong_hoenggye_old_road
"""
import base64
import json
import math
import os
import sys

import numpy as np

from terrain import Dem, ROUTES_DIR, road_profile, PROFILE_STEP_M

ARCSEC = 1.0 / 3600.0
MARGIN_M = 3800.0      # 3D 세계는 도로 옆 1180 m 는 촘촘히, 3600 m 까지 성기게 그린다
UNIT_M = 0.1           # uint16 → 0 ~ 6553.5 m


def build(route, dem):
    pts = np.array([[p[0], p[1]] for p in route["points"]])
    lat_mid = float(pts[:, 0].mean())
    dlat = MARGIN_M / 111_320
    dlon = MARGIN_M / (111_320 * math.cos(math.radians(lat_mid)))
    # DEM 격자(1초)에 맞춘다: 칸 가운데를 그대로 읽어 다시 보간하지 않는다
    lat0 = math.floor((pts[:, 0].min() - dlat) * 3600) / 3600
    lon0 = math.floor((pts[:, 1].min() - dlon) * 3600) / 3600
    rows = int(math.ceil((pts[:, 0].max() + dlat - lat0) * 3600)) + 1
    cols = int(math.ceil((pts[:, 1].max() + dlon - lon0) * 3600)) + 1
    lats = lat0 + (np.arange(rows) + 0.5) * ARCSEC
    lons = lon0 + (np.arange(cols) + 0.5) * ARCSEC
    grid = np.zeros((rows, cols), dtype=np.float32)
    for r in range(rows):
        grid[r] = dem.height(np.full(cols, lats[r]), lons)
    data = np.clip(np.round(grid / UNIT_M), 0, 65535).astype('<u2')
    ds, z = road_profile(route, dem)
    road = np.clip(np.round(z / UNIT_M), 0, 65535).astype('<u2')
    return {
        "source": "Copernicus DEM GLO-30 (지표면 높이, 1초 격자 그대로)",
        # 점 (r, c) = 위도 lat0 + r*cellDeg, 경도 lon0 + c*cellDeg (칸 가운데)
        "lat0": round(lat0 + 0.5 * ARCSEC, 7),
        "lon0": round(lon0 + 0.5 * ARCSEC, 7),
        "cellDeg": ARCSEC,
        "rows": rows,
        "cols": cols,
        "unitM": UNIT_M,
        "data": base64.b64encode(data.tobytes()).decode("ascii"),
        # 도로 높이 (절대, unitM 단위): 출발부터 i*roadStepM
        "roadStepM": PROFILE_STEP_M,
        "road": base64.b64encode(road.tobytes()).decode("ascii"),
    }


def main(ids):
    dem = Dem()
    for rid in ids:
        path = os.path.join(ROUTES_DIR, f"{rid}.json")
        with open(path, encoding="utf-8") as fp:
            route = json.load(fp)
        route["heightmap"] = build(route, dem)
        with open(path, "w", encoding="utf-8") as fp:
            json.dump(route, fp, ensure_ascii=False, separators=(",", ":"))
        h = route["heightmap"]
        print(f"{rid}: {h['rows']}x{h['cols']} cells, {len(h['data']) // 1024} KB", flush=True)


if __name__ == "__main__":
    main(sys.argv[1:])
