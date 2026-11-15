"""
경로 데이터(JSON) 생성기.

OSRM 공개 서버(OpenStreetMap 도로망)로 길찾기를 한 뒤, 지정한 도로 구간만 잘라
app/src/main/assets/routes/<id>.json 으로 저장한다. 앱은 이 파일만 읽으므로 실행 중 네트워크가 필요 없다.

사용: python tools/build_route.py
새 도로를 추가하려면 ROUTES에 항목을 하나 더 넣는다.
"""
import hashlib
import json
import sys
import math
import time
import os
import urllib.parse
import urllib.request
from datetime import date

OSRM = "https://router.project-osrm.org/route/v1/driving/{coords}?overview=full&geometries=geojson&steps=true&annotations=distance,duration"
OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "routes")

# 같은 trip(출발 → 도착)의 경로들은 앱에서 대안 경로로 함께 보여준다.
# waypoints: 길찾기 출발·(경유)·도착 (경도, 위도). road가 있으면 그 이름이 붙은 구간만 남긴다.
YANGYANG = (128.6190, 38.0754)
SEOUL_GANGIL = (127.1747, 37.5637)
JAMSIL = (127.0850, 37.5155)
GANGNEUNG = (128.8961, 37.7519)
SEOUL_YANGJAE = (127.0359, 37.4700)
DAEJEON = (127.3845, 36.3504)
YEOUIDO = (126.9330, 37.5225)
CHEONGDAM = (127.04760, 37.52416)  # 압구정로 위, 블록을 한 바퀴 도는 출발 우회가 없게 동쪽을 향한 지점
POHANG = (129.3000, 36.0000)
GANGNEUNG_EAST = (128.8700, 37.7600)
IKSAN = (127.0000, 35.9500)
INCHEON_SEOCHANG = (126.7450, 37.4300)
GANGNEUNG_IC = (128.8617, 37.7458)     # 강릉IC 앞 경강로
HOENGGYE = (128.6959, 37.6862)         # 횡계 대관령IC 앞 회전교차로
OLD_DAEGWALLYEONG = (128.8250, 37.7155)  # 옛 영동고속도로(지방도 456호선) 들머리

ROUTES = [
    {
        "id": "yangyang_seoul_expressway",
        "trip": "yangyang_seoul",
        "name": "서울양양고속도로",
        "direction": "양양 → 서울",
        "start_name": "양양",
        "end_name": "서울",
        "description": "인제양양터널(약 11km)을 비롯해 터널이 이어지는 고속도로. 오후에 서쪽으로 달리면 터널을 나설 때마다 해를 정면으로 받는다.",
        "waypoints": [YANGYANG, SEOUL_GANGIL],
    },
    {
        "id": "yangyang_seoul_route44",
        "trip": "yangyang_seoul",
        "name": "국도 44호선",
        "direction": "양양 → 서울",
        "start_name": "양양",
        "end_name": "서울",
        "description": "한계령을 넘어 인제·홍천을 지나는 국도. 굽은 산길이라 해가 좌우로 자주 바뀐다.",
        "waypoints": [YANGYANG, (128.4637, 38.1035), (127.8880, 37.6970), SEOUL_GANGIL],
    },
    {
        "id": "yangyang_seoul_yeongdong",
        "trip": "yangyang_seoul",
        "name": "영동고속도로",
        "direction": "양양 → 서울",
        "start_name": "양양",
        "end_name": "서울",
        "description": "동해고속도로로 강릉까지 내려가 영동고속도로로 대관령을 넘는 길. 멀지만 남쪽으로 돌아 들어간다.",
        "waypoints": [YANGYANG, (128.8300, 37.7600), SEOUL_GANGIL],
    },
    {
        "id": "olympic_daero_westbound",
        "trip": "jamsil_yeouido",
        "name": "올림픽대로",
        "direction": "잠실 → 여의도",
        "start_name": "잠실",
        "end_name": "여의도",
        "description": "한강 남단을 따라 서쪽으로 달리는 퇴근길. 해 질 무렵 석양을 정면으로 받는 대표적인 눈부심 구간.",
        "all_lit": True,  # OpenStreetMap에 조명 표시가 비어 있지만 실제로는 전 구간 가로등이 있는 도시고속도로
        "waypoints": [JAMSIL, YEOUIDO],
    },
    {
        "id": "gangbyeon_westbound",
        "trip": "jamsil_yeouido",
        "name": "강변북로",
        "direction": "잠실 → 여의도",
        "start_name": "잠실",
        "end_name": "여의도",
        "description": "잠실대교로 한강을 건너 북단을 따라 서쪽으로 달리는 길. 마포대교로 여의도에 들어간다.",
        "all_lit": True,  # OpenStreetMap에 조명 표시가 비어 있지만 실제로는 전 구간 가로등이 있는 도시고속도로
        "waypoints": [JAMSIL, (127.0870, 37.5370), (126.9470, 37.5430), YEOUIDO],
    },
    # 아침 동쪽: 해 뜬 직후 해를 정면으로 받는다
    {
        "id": "seoul_gangneung_gwangjuwonju",
        "trip": "seoul_gangneung",
        "name": "광주원주·영동고속도로",
        "direction": "서울 → 강릉",
        "start_name": "서울",
        "end_name": "강릉",
        "description": "광주원주고속도로로 원주까지 가서 영동고속도로로 대관령을 넘는 길. 아침에는 동쪽 해를 정면으로 받는다.",
        "waypoints": [SEOUL_GANGIL, GANGNEUNG],
    },
    {
        "id": "seoul_gangneung_yangyang",
        "trip": "seoul_gangneung",
        "name": "서울양양·동해고속도로",
        "direction": "서울 → 강릉",
        "start_name": "서울",
        "end_name": "강릉",
        "description": "서울양양고속도로로 동해안까지 간 뒤 남쪽으로 내려오는 길. 터널이 많고 마지막은 남쪽으로 달린다.",
        "waypoints": [SEOUL_GANGIL, (128.6650, 37.9900), GANGNEUNG],
    },
    {
        "id": "seoul_gangneung_jungbu",
        "trip": "seoul_gangneung",
        "name": "중부·영동고속도로",
        "direction": "서울 → 강릉",
        "start_name": "서울",
        "end_name": "강릉",
        "description": "중부고속도로로 호법까지 내려가 영동고속도로를 처음부터 끝까지 달리는 길.",
        "waypoints": [SEOUL_GANGIL, (127.4300, 37.2100), GANGNEUNG],
    },
    # 겨울 한낮 남쪽: 해가 남쪽 낮게 떠 정오 무렵에도 정면으로 들어온다
    {
        "id": "seoul_daejeon_gyeongbu",
        "trip": "seoul_daejeon",
        "name": "경부고속도로",
        "direction": "서울 → 대전",
        "start_name": "서울",
        "end_name": "대전",
        "description": "경부고속도로로 곧장 남쪽으로 내려가는 길. 겨울에는 한낮에도 해가 낮아 정면 눈부심이 생긴다.",
        "waypoints": [SEOUL_YANGJAE, (127.4300, 36.6400), DAEJEON],
    },
    {
        "id": "seoul_daejeon_jungbu",
        "trip": "seoul_daejeon",
        "name": "중부고속도로",
        "direction": "서울 → 대전",
        "start_name": "서울",
        "end_name": "대전",
        "description": "중부고속도로로 동쪽에 붙어 내려가는 길.",
        "waypoints": [SEOUL_YANGJAE, (127.4900, 37.0700), DAEJEON],
    },
    {
        "id": "seoul_daejeon_national",
        "trip": "seoul_daejeon",
        "name": "국도 1호선",
        "direction": "서울 → 대전",
        "start_name": "서울",
        "end_name": "대전",
        "description": "수원·평택·천안·세종을 지나는 국도. 신호가 많지만 통행료가 없다.",
        "waypoints": [SEOUL_YANGJAE, (127.0090, 37.2650), (127.0610, 36.9950), (127.1470, 36.8070), (127.2400, 36.6000), DAEJEON],
    },
    # 길을 고르면 눈부심이 줄어드는 예: 시간은 거의 같은데 출발 시각에 따라 눈부심이 크게 다르다 (노선별 1년 조사 결과)
    {
        "id": "pohang_iksan_sangjuyeongcheon",
        "trip": "pohang_iksan",
        "name": "상주영천고속도로",
        "direction": "포항 → 익산",
        "start_name": "포항",
        "end_name": "익산",
        "description": "포항에서 북서쪽 상주로 올라간 뒤 호남지선으로 내려오는 길. 서쪽으로 길게 달려 오후 해를 정면으로 받는다.",
        "waypoints": [POHANG, (128.0232, 36.4291), IKSAN],
    },
    {
        "id": "pohang_iksan_iksanjangsu",
        "trip": "pohang_iksan",
        "name": "광주대구·익산장수고속도로",
        "direction": "포항 → 익산",
        "start_name": "포항",
        "end_name": "익산",
        "description": "대구를 지나 남쪽으로 돌아 장수를 넘는 길. 시간은 거의 같지만 여름 오후에는 정면 해를 훨씬 덜 받는다.",
        "waypoints": [POHANG, (128.1880, 35.6964), IKSAN],
    },
    {
        "id": "pohang_iksan_gyeongbu",
        "trip": "pohang_iksan",
        "name": "경부·호남고속도로",
        "direction": "포항 → 익산",
        "start_name": "포항",
        "end_name": "익산",
        "description": "경부고속도로로 대전까지 올라간 뒤 호남지선으로 내려오는 길.",
        "waypoints": [POHANG, (127.3800, 36.3500), IKSAN],
    },
    {
        "id": "gangneung_incheon_gwangjuwonju",
        "trip": "gangneung_incheon",
        "name": "영동·광주원주고속도로",
        "direction": "강릉 → 인천",
        "start_name": "강릉",
        "end_name": "인천",
        "description": "대관령을 넘어 원주에서 광주원주고속도로로 갈아타는 길. 오후에 서쪽으로 달려 해를 정면으로 받는다.",
        "waypoints": [GANGNEUNG_EAST, (128.1228, 37.4695), INCHEON_SEOCHANG],
    },
    {
        "id": "gangneung_incheon_yeongdong",
        "trip": "gangneung_incheon",
        "name": "영동고속도로",
        "direction": "강릉 → 인천",
        "start_name": "강릉",
        "end_name": "인천",
        "description": "영동고속도로를 끝까지 타는 길. 조금 멀지만 용인 쪽으로 남서진해 늦은 오후 눈부심이 줄 때가 있다.",
        "waypoints": [GANGNEUNG_EAST, (128.1001, 37.4473), (127.2000, 37.2450), INCHEON_SEOCHANG],
    },
    # 짧은 시연: 대관령. 시간은 거의 같은데 한쪽은 터널마다 해 방향이 바뀌고, 한쪽은 굽은 고갯길에서 해가 좌우로 오간다.
    {
        "id": "gangneung_hoenggye_yeongdong",
        "trip": "gangneung_hoenggye",
        "name": "영동고속도로",
        "direction": "강릉 → 횡계",
        "start_name": "강릉",
        "end_name": "횡계",
        "description": "대관령 터널들을 지나는 고속도로. 터널을 지날 때마다 남동에서 남, 다시 북서로 방향이 바뀌어 해가 오른쪽·정면·왼쪽으로 옮겨 간다.",
        "waypoints": [GANGNEUNG_IC, HOENGGYE],
    },
    {
        "id": "gangneung_hoenggye_old_road",
        "trip": "gangneung_hoenggye",
        "name": "옛 대관령길 (지방도 456호선)",
        "direction": "강릉 → 횡계",
        "start_name": "강릉",
        "end_name": "횡계",
        "description": "터널 없이 대관령을 굽이굽이 넘는 옛 영동고속도로. 굽은 길마다 해가 좌우로 오간다.",
        "waypoints": [GANGNEUNG_IC, OLD_DAEGWALLYEONG, HOENGGYE],
    },
    # 출근 동쪽: 퇴근길(잠실 → 여의도)을 거꾸로 달린다. 길찾기 서버가 섞어 내는 길 대신 같은 도로를 반대로 쓴다.
    {
        "id": "olympic_daero_eastbound",
        "trip": "yeouido_jamsil",
        "name": "올림픽대로",
        "direction": "여의도 → 잠실",
        "start_name": "여의도",
        "end_name": "잠실",
        "description": "한강 남단을 따라 동쪽으로 달리는 출근길. 아침 해를 정면으로 받는다.",
        "reverse_of": "olympic_daero_westbound",
    },
    {
        "id": "gangbyeon_eastbound",
        "trip": "yeouido_jamsil",
        "name": "강변북로",
        "direction": "여의도 → 잠실",
        "start_name": "여의도",
        "end_name": "잠실",
        "description": "마포대교로 한강을 건너 북단을 따라 동쪽으로 달리는 출근길.",
        "reverse_of": "gangbyeon_westbound",
    },
    # 청담 → 잠실 (짧은 시연 경로): 강변 도시고속도로 vs 도심 대로
    {
        "id": "olympic_daero_cheongdam",
        "trip": "cheongdam_jamsil",
        "name": "올림픽대로",
        "direction": "청담 → 잠실",
        "start_name": "청담",
        "end_name": "잠실",
        "description": "청담에서 올림픽대로에 올라 한강 남단을 따라 잠실로 가는 길. 청담대교 밑과 종합운동장 지하차도를 지난다.",
        "all_lit": True,
        "waypoints": [CHEONGDAM, JAMSIL],
    },
    {
        "id": "yeongdong_olympicro",
        "trip": "cheongdam_jamsil",
        "name": "영동대로·올림픽로",
        "direction": "청담 → 잠실",
        "start_name": "청담",
        "end_name": "잠실",
        "description": "도산대로·영동대로로 삼성역·코엑스 고층 빌딩 사이를 지나 테헤란로·올림픽로로 잠실에 가는 도심 길.",
        "all_lit": True,
        "waypoints": [CHEONGDAM, (127.0628, 37.5090), (127.0745, 37.5108), JAMSIL],
    },
]

# 승용차(1종) 고속도로 통행료 추정: 기본요금 + km당 요금. 민자 구간은 더 비싸서 실제와 차이가 날 수 있다.
TOLL_BASE_WON = 900
TOLL_PER_KM_WON = 44.3

# 공용 Overpass 서버는 자주 과부하라 미러를 차례로 시도한다.
OVERPASS_SERVERS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
]
TUNNEL_MATCH_M = 15  # 경로 점이 터널 길에서 이 거리 안이면 터널 안. 반대 방향 터널(보통 30m 이상 떨어짐)과 섞이지 않게 작게.


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "HyundaiSun-route-builder/1.0"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def build(spec):
    coords = ";".join(f"{lon},{lat}" for lon, lat in spec["waypoints"])
    data = fetch(OSRM.format(coords=coords))
    if data.get("code") != "Ok":
        raise RuntimeError(data)
    route = data["routes"][0]

    # 전체 경로의 점과 구간별 거리·시간 (여러 leg를 이어 붙인다)
    points = route["geometry"]["coordinates"]
    seg_distance, seg_duration = [], []
    for leg in route["legs"]:
        seg_distance += leg["annotation"]["distance"]
        seg_duration += leg["annotation"]["duration"]

    steps = [s for leg in route["legs"] for s in leg["steps"]]
    if spec.get("road"):
        # 지정한 도로 이름이 붙은 단계들의 시작~끝 위치를 찾아 그 사이만 남긴다
        road_steps = [s for s in steps if s["name"] == spec["road"] and s["distance"] > 0]
        if not road_steps:
            raise RuntimeError(f"{spec['road']} 구간을 찾지 못함")
        start = index_of(points, road_steps[0]["geometry"]["coordinates"][0])
        end = index_of(points, road_steps[-1]["geometry"]["coordinates"][-1], start)
        steps = road_steps
    else:
        start, end = 0, len(points) - 1
    expressway_m = sum(s["distance"] for s in steps if "고속도로" in s["name"])
    toll = 0 if expressway_m < 1000 else round((TOLL_BASE_WON + TOLL_PER_KM_WON * expressway_m / 1000) / 100) * 100

    nodes = []
    distance = duration = 0.0
    for i in range(start, end + 1):
        lon, lat = points[i]
        nodes.append([round(lat, 6), round(lon, 6), round(distance, 1), round(duration, 1)])
        if i < end:
            distance += seg_distance[i]
            duration += seg_duration[i]

    tunnels = matched_ranges(nodes, '["tunnel"="yes"]', min_length_m=50)
    # 가로등: OpenStreetMap lit=yes 도로. 터널 안은 늘 조명이 있다.
    if spec.get("all_lit"):
        lighting = [[0.0, round(distance, 1)]]
    else:
        lighting = merge_ranges(matched_ranges(nodes, '["lit"="yes"]', min_length_m=200) + tunnels)

    return {
        "id": spec["id"],
        "trip": spec["trip"],
        "name": spec["name"],
        "direction": spec["direction"],
        "startName": spec["start_name"],
        "endName": spec["end_name"],
        "description": spec["description"],
        "source": f"OpenStreetMap 도로망, OSRM 길찾기 (router.project-osrm.org), 생성 {date.today().isoformat()}",
        "durationNote": "소요 시간은 OSRM 기준 정체 없는 주행 시간",
        "tollNote": "통행료는 고속도로 거리로 추정한 승용차 요금",
        "lengthM": round(distance, 1),
        "durationS": round(duration, 1),
        "tollWon": toll,
        # [위도, 경도, 출발부터 거리(m), 출발부터 시간(s)]
        "points": nodes,
        # [시작 거리, 끝 거리] (m)
        "tunnels": tunnels,
        # 가로등이 있는 구간 [시작 거리, 끝 거리] (m)
        "lighting": lighting,
    }


def reversed_route(spec, base):
    """같은 도로를 반대 방향으로: 점 순서를 뒤집고 거리·시간을 끝에서부터 다시 센다."""
    length, duration = base["lengthM"], base["durationS"]
    nodes = [[lat, lon, round(length - d, 1), round(duration - t, 1)] for lat, lon, d, t in reversed(base["points"])]
    flip = lambda ranges: sorted([round(length - b, 1), round(length - a, 1)] for a, b in ranges)
    result = dict(base)
    result.update({
        "id": spec["id"], "trip": spec["trip"], "name": spec["name"], "direction": spec["direction"],
        "startName": spec["start_name"], "endName": spec["end_name"], "description": spec["description"],
        "points": nodes, "tunnels": flip(base["tunnels"]), "lighting": flip(base["lighting"]),
    })
    return result


def matched_ranges(nodes, tag_filter, min_length_m):
    """태그가 붙은 OpenStreetMap 도로를 받아, 경로 점이 그 위에 있는 연속 구간을 [시작 거리, 끝 거리]로 만든다."""
    segments = []
    for line in chunk_lines(nodes):
        # 경로 선 주변(around)만 물어서 결과가 작고 빠르다
        query = f'[out:json][timeout:120];way["highway"~"motorway|trunk|primary|secondary"]{tag_filter}(around:30,{line});out geom;'
        ways = overpass(query)
        segments += [(w["geometry"][i], w["geometry"][i + 1]) for w in ways for i in range(len(w["geometry"]) - 1)]

    # 점마다 모든 선분을 보면 느려서, 선분을 작은 격자 칸에 나눠 담고 주변 칸만 본다
    cell = 0.002
    grid = {}
    for a, b in segments:
        for gx in range(int(min(a["lon"], b["lon"]) / cell) - 1, int(max(a["lon"], b["lon"]) / cell) + 2):
            for gy in range(int(min(a["lat"], b["lat"]) / cell) - 1, int(max(a["lat"], b["lat"]) / cell) + 2):
                grid.setdefault((gx, gy), []).append((a, b))

    def on_way(lat, lon):
        near = grid.get((int(lon / cell), int(lat / cell)), [])
        return any(distance_to_segment_m(lat, lon, a, b) < TUNNEL_MATCH_M for a, b in near)

    ranges, start, previous = [], None, 0.0
    for n in nodes:
        inside = on_way(n[0], n[1])
        if inside and start is None:
            start = n[2]
        elif not inside and start is not None:
            ranges.append([start, previous])
            start = None
        previous = n[2]
    if start is not None:
        ranges.append([start, nodes[-1][2]])
    return [r for r in ranges if r[1] - r[0] > min_length_m]  # 다리 밑 같은 아주 짧은 구간은 버린다


def chunk_lines(nodes, step_m=150, chunk=400):
    """경로를 약 150m 간격으로 솎아 "위도,경도,위도,경도..." 선으로 만든다. 길면 여러 조각."""
    picked, last = [], None
    for n in nodes:
        if last is None or n[2] - last >= step_m:
            picked.append(n)
            last = n[2]
    picked.append(nodes[-1])
    for i in range(0, len(picked), chunk):
        part = picked[max(0, i - 1):i + chunk]
        yield ",".join(f"{n[0]},{n[1]}" for n in part)


def chunk_bboxes(nodes, chunk=250):
    """긴 경로는 한 번에 물으면 서버가 시간 초과라 경로를 잘라 작은 상자 여러 개로 묻는다."""
    for i in range(0, len(nodes), chunk):
        part = nodes[max(0, i - 1):i + chunk + 1]
        lats = [n[0] for n in part]
        lons = [n[1] for n in part]
        yield f"{min(lats) - 0.005},{min(lons) - 0.005},{max(lats) + 0.005},{max(lons) + 0.005}"


def merge_ranges(ranges):
    merged = []
    for r in sorted(ranges):
        if merged and r[0] <= merged[-1][1] + 100:
            merged[-1][1] = max(merged[-1][1], r[1])
        else:
            merged.append(list(r))
    return merged


CACHE_DIR = os.path.join(os.path.dirname(__file__), ".overpass-cache")


def overpass(query):
    """받은 결과는 캐시해 두어, 서버가 중간에 실패해도 다시 돌리면 이어서 진행된다."""
    os.makedirs(CACHE_DIR, exist_ok=True)
    cache = os.path.join(CACHE_DIR, hashlib.sha1(query.encode()).hexdigest() + ".json")
    if os.path.exists(cache):
        with open(cache, encoding="utf-8") as f:
            return json.load(f)
    errors = []
    for attempt in range(4):
        for server in OVERPASS_SERVERS:
            request = urllib.request.Request(
                server, data=urllib.parse.urlencode({"data": query}).encode(),
                headers={"User-Agent": "HyundaiSun-route-builder/1.0", "Accept": "application/json"},
            )
            try:
                with urllib.request.urlopen(request, timeout=90) as response:
                    elements = json.load(response)["elements"]
                with open(cache, "w", encoding="utf-8") as f:
                    json.dump(elements, f)
                return elements
            except Exception as e:  # 다음 미러로
                errors.append(f"{server}: {e}")
        time.sleep(15 * (attempt + 1))  # 서버가 바쁘면 잠시 쉬었다가 다시
    raise RuntimeError("모든 Overpass 서버 실패\n" + "\n".join(errors[-4:]))


def distance_to_segment_m(lat, lon, a, b):
    """점과 선분 사이 거리(m). 짧은 거리라 평면으로 근사한다."""
    k = math.cos(math.radians(lat)) * 111_320
    ax, ay = (a["lon"] - lon) * k, (a["lat"] - lat) * 110_540
    bx, by = (b["lon"] - lon) * k, (b["lat"] - lat) * 110_540
    dx, dy = bx - ax, by - ay
    t = 0.0 if dx == dy == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / (dx * dx + dy * dy)))
    return math.hypot(ax + t * dx, ay + t * dy)


def index_of(points, target, start=0):
    best, best_d = start, float("inf")
    for i in range(start, len(points)):
        d = (points[i][0] - target[0]) ** 2 + (points[i][1] - target[1]) ** 2
        if d < best_d:
            best, best_d = i, d
    return best



if __name__ == "__main__":
    os.makedirs(OUT_DIR, exist_ok=True)
    built = {}
    # 인자로 id를 주면 그 경로만 만든다 (예: python build_route.py pohang_iksan_gyeongbu)
    only = set(sys.argv[1:])
    for spec in ROUTES:
        if only and spec["id"] not in only:
            continue
        if "reverse_of" in spec:
            base = built.get(spec["reverse_of"])
            if base is None:
                with open(os.path.join(OUT_DIR, f"{spec['reverse_of']}.json"), encoding="utf-8") as f:
                    base = json.load(f)
            result = reversed_route(spec, base)
        else:
            result = build(spec)
        built[spec["id"]] = result
        path = os.path.join(OUT_DIR, f"{spec['id']}.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump(result, f, ensure_ascii=False, separators=(",", ":"))
        lit = sum(b - a for a, b in result["lighting"]) / max(1.0, result["lengthM"])
        print(f"{path}: {result['lengthM'] / 1000:.1f} km, {result['durationS'] / 60:.1f} min, "
              f"{len(result['points'])} points, tunnels {len(result['tunnels'])}, lit {lit:.0%}, toll {result['tollWon']}")
