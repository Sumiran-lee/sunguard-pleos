# 각 스테이션의 단면을 "돔" 모델로 맞춘다: y(z) = W - R*(1 - (1 - v^p)^(1/p)), v = 1 - (T0 - z)/H  (z > T0-H)
import json, numpy as np, itertools
S = "/private/tmp/claude-501/-Users-minb--m-Desktop-hyundai-sunguard-pleos/f5801a30-4b87-4fff-84ae-9c391225fd61/scratchpad"
zs = [0.60, 0.70, 0.80, 0.85, 0.90, 0.95, 1.00, 1.03, 1.06]
def ref(n, z):
    h = json.load(open(f"{S}/hull_{z:.2f}.json")); hn = np.array(h["n"]); hy = np.array(h["y"]); vals = []
    for side in (1, -1):
        mm = side * hy >= 0; o = np.argsort(hn[mm])
        if hn[mm].min() <= n <= hn[mm].max(): vals.append(np.interp(n, hn[mm][o], side * hy[mm][o]))
    return np.mean(vals) if vals else np.nan
def model(W, T0, H, z, R=0.9, p=3.0):
    v = np.clip(1 - (T0 - z) / H, 0, 1)
    return W - R * (1 - (1 - v ** p) ** (1 / p))
for n, zmax in ((0.3, 0.9), (0.45, 0.9), (0.6, 0.96), (0.8, 1.0), (1.0, 1.0), (1.25, 1.03), (1.5, 0.96), (3.5, 0.96), (3.84, 0.96), (4.2, 1.0), (4.4, 1.0), (4.6, 1.0), (4.75, 1.0), (4.85, 1.0), (4.92, 1.0)):
    use = [z for z in zs if z <= zmax + 1e-9]
    r = np.array([ref(n, z) for z in use])
    best = None
    for W in np.arange(0.70, 0.96, 0.005):
        for T0 in np.arange(0.95, 1.40, 0.01):
            for H in np.arange(0.20, 0.90, 0.02):
                m = model(W, T0, H, np.array(use)); e = np.nanmax(np.abs(m - r))
                if best is None or e < best[0]: best = (e, W, T0, H)
    e, W, T0, H = best
    print(f"n={n:.2f}: W={W:.3f} T0={T0:.2f} H={H:.2f} equator={T0-H:.2f} maxerr={e*100:.1f}cm   ref " + " ".join(f"{z:.2f}:{v:.3f}" for z, v in zip(use, r)))
