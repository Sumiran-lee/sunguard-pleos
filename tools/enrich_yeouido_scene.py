"""Add cached/official DEM and building geometry to the local Yeouido driving route."""
import base64
import json
import pathlib
import numpy as np
import terrain
import buildings

p = pathlib.Path(terrain.ROUTES_DIR) / 'yeouido_local.json'
r = json.loads(p.read_text(encoding='utf-8'))
r['lengthM'] = r['points'][-1][2]
r['durationS'] = r['points'][-1][3]
dem = terrain.Dem()
grid = terrain.corridor(r, dem)
hz = terrain.horizon(r, dem)
side = terrain.sides(r, dem)
r['corridor'] = dict(source='Copernicus DEM GLO-30', stepM=terrain.CORRIDOR_STEP_M,
                     lateralM=terrain.CORRIDOR_LATERAL_M, cols=grid.shape[1],
                     unitM=terrain.CORRIDOR_UNIT_M, zero=terrain.CORRIDOR_ZERO,
                     data=base64.b64encode(grid.tobytes()).decode())
r['horizon'] = dict(source='Copernicus DEM GLO-30', stepM=terrain.STEP_M,
                    azStepDeg=terrain.AZ_STEP_DEG, offsetDeg=terrain.OFFSET_DEG,
                    scale=terrain.SCALE, data=base64.b64encode(hz.tobytes()).decode())
r['scenery'] = dict(source='Copernicus DEM GLO-30; Yeouido urban route',
                    stepM=terrain.STEP_M, unitM=terrain.SIDE_UNIT_M,
                    data=base64.b64encode(side.tobytes()).decode(),
                    urban=base64.b64encode(np.ones(side.shape[0], dtype=np.uint8).tobytes()).decode())
p.write_text(json.dumps(r, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
buildings.main({'yeouido_local'})
print('Yeouido driving scene ready', flush=True)
