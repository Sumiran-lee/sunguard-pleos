# slice.py z [z...] : 내보낸 모델(body*)의 수평 단면 윤곽을 참고 사진 복원 윤곽(hull_z.json)과 비교해 출력
import sys, json, numpy as np
W = "/Users/minb__m/Desktop/hyundai/sunguard-pleos/tools/web-preview/data"
S = "/private/tmp/claude-501/-Users-minb--m-Desktop-hyundai-sunguard-pleos/f5801a30-4b87-4fff-84ae-9c391225fd61/scratchpad"
idx = json.load(open(W + "/model.json")); fl = np.fromfile(W + "/model.bin", dtype="<f4")
st = idx["stride"]
def tris(pred):
    out = []
    for p in idx["parts"]:
        if pred(p["name"]):
            a = fl[p["offset"]:p["offset"] + p["count"] * st].reshape(-1, st)[:, :3]
            out.append(a.reshape(-1, 3, 3))
    return np.concatenate(out)
T = tris(lambda n: n.startswith("body") or n in ("trim", "grille", "under") or n.startswith("lamp"))
def section(z):
    d = T[:, :, 2] - z
    pts = []
    for i, j in ((0, 1), (1, 2), (2, 0)):
        m = (d[:, i] < 0) != (d[:, j] < 0)
        t = d[m, i] / (d[m, i] - d[m, j])
        pts.append(T[m, i, :2] + (T[m, j, :2] - T[m, i, :2]) * t[:, None])
    return np.concatenate(pts)
grid = [0.1, 0.2, 0.3, 0.45, 0.6, 0.8, 1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 3.5, 3.84, 4.2, 4.4, 4.6, 4.75, 4.85, 4.92, 4.97]
for z in [float(v) for v in sys.argv[1:]]:
    P = section(z); n = 2.45 - P[:, 0]; y = np.abs(P[:, 1])
    h = json.load(open(f"{S}/hull_{z:.2f}.json")); hn = np.array(h["n"]); hy = np.array(h["y"])
    print(f"== z={z}  model n {n.min():.3f}..{n.max():.3f} ymax {y.max():.3f} | ref n {hn.min():.3f}..{hn.max():.3f}")
    line = []
    for g in grid:
        m = np.abs(n - g) < 0.012
        my = y[m].max() if m.any() else float("nan")
        # 참고: 좌우 평균
        vals = []
        for side in (1, -1):
            mm = side * hy >= 0; o = np.argsort(hn[mm]); 
            if hn[mm].min() <= g <= hn[mm].max(): vals.append(np.interp(g, hn[mm][o], side * hy[mm][o]))
        ry = np.mean(vals) if vals else float("nan")
        line.append(f"{g:.2f}:{(my-ry)*100:+.1f}" if not (np.isnan(my) or np.isnan(ry)) else f"{g:.2f}: .")
    print("  model-ref cm  " + " ".join(line))
