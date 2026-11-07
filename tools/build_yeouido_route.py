"""Build a short, real road route near Yeouido from OSRM/OpenStreetMap geometry."""
import json
import pathlib
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'design-previews/yeouido-route-source.json'
URL = ('https://router.project-osrm.org/route/v1/driving/'
       '126.9245,37.5211;126.9291,37.5239;126.9327,37.5260'
       '?overview=full&geometries=geojson&steps=true&annotations=distance,duration')
if '--refresh' in sys.argv or not SOURCE.exists():
    SOURCE.write_bytes(urllib.request.urlopen(URL, timeout=35).read())
raw = json.loads(SOURCE.read_text(encoding='utf-8'))['routes'][0]
distances = [v for leg in raw['legs'] for v in leg['annotation']['distance']]
durations = [v for leg in raw['legs'] for v in leg['annotation']['duration']]
coords = raw['geometry']['coordinates']
assert len(coords) == len(distances) + 1 == len(durations) + 1
points = []
distance = elapsed = 0.0
for i, (lon, lat) in enumerate(coords):
    if i:
        distance += distances[i - 1]
        elapsed += durations[i - 1]
    points.append([lat, lon, round(distance, 3), round(elapsed, 3)])
route = dict(id='yeouido_local', trip='yeouido_local', name='여의도 도심 주행',
             direction='여의도역 인근 → 여의나루역 인근', startName='여의도역 인근',
             endName='여의나루역 인근', points=points, tunnels=[], lighting=[],
             source='OSRM / OpenStreetMap contributors', sourceUrl=URL,
             description='의사당대로·국제금융로·여의나루로를 지나는 속도 연동 시뮬레이션 경로. GPS 측정 위치가 아님.')
out = ROOT / 'app/src/main/assets/routes/yeouido_local.json'
out.write_text(json.dumps(route, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
print(f'{out.name}: {distance:.1f} m, {len(points)} points')
