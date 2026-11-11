# 평면 윤곽 복원(원근 정확): 높이 z 의 수평 단면을, 각 시점 카메라에서 실루엣 좌우 끝을 지나는 수직면들의 교집합으로 구한다.
import sys, json, numpy as np
from PIL import Image
S0 = "/private/tmp/claude-501/-Users-minb--m-Desktop-hyundai-sunguard-pleos/f5801a30-4b87-4fff-84ae-9c391225fd61/scratchpad"
R = sys.argv[1]; D = float(sys.argv[2]); f = 156.7 * D; e = 0.029; ht = 0.7293
masks = {}
def mask(k):
    if k not in masks: masks[k] = np.array(Image.open(f"{R}/{k:03d}.png").convert("RGBA"))[..., 3] > 200
    return masks[k]
def clip(poly, nx, ny, c):  # keep p·n <= c
    out = []
    for i in range(len(poly)):
        a = poly[i]; b = poly[(i + 1) % len(poly)]
        da = a[0] * nx + a[1] * ny - c; db = b[0] * nx + b[1] * ny - c
        if da <= 0: out.append(a)
        if (da < 0) != (db < 0) and da != db:
            t = da / (da - db); out.append((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t))
    return out
def outline(z):
    depth = {}
    for it in range(4):
        poly = [(-4, -4), (4, -4), (4, 4), (-4, 4)]
        for k in range(1, 61):
            phi = np.radians((k - 56) * 6.0)
            rx, ry = -np.sin(phi), np.cos(phi); wx, wy = -np.cos(phi), -np.sin(phi)
            Cx, Cy = D * np.cos(phi), D * np.sin(phi)
            for sign in (1, -1):
                a = depth.get((k, sign), 0.0)
                row = 257.5 - f * ((z - ht) - a * e) / (D - a)
                r0 = int(round(row)); cols = []
                for r in (r0 - 1, r0, r0 + 1):
                    xs = np.where(mask(k)[r])[0]
                    if len(xs): cols.append(xs.max() + 0.5 if sign > 0 else xs.min() - 0.5)
                if not cols: continue
                t = (np.median(cols) - 470) / f
                nx, ny = sign * (rx - wx * t), sign * (ry - wy * t)
                poly = clip(poly, nx, ny, Cx * nx + Cy * ny)
        P0 = np.array(poly); Q = []
        for i in range(len(P0)):
            a0 = P0[i]; b0 = P0[(i + 1) % len(P0)]; m = max(2, int(np.hypot(*(b0 - a0)) / 0.02))
            for t in np.linspace(0, 1, m, endpoint=False): Q.append(a0 + (b0 - a0) * t)
        P = np.array(Q)
        for k in range(1, 61):
            phi = np.radians((k - 56) * 6.0)
            rx, ry = -np.sin(phi), np.cos(phi); cx, cy = np.cos(phi), np.sin(phi)
            dep = P[:, 0] * cx + P[:, 1] * cy
            lat = (P[:, 0] * rx + P[:, 1] * ry) / (D - dep)
            for sign in (1, -1):
                near = sign * lat >= (sign * lat).max() - 0.0003
                depth[(k, sign)] = dep[near].max()
    return np.array(poly)
for z in [float(v) for v in sys.argv[3:]]:
    P = outline(z)
    n = 2.5175 - P[:, 0]; y = P[:, 1]
    json.dump({"n": n.tolist(), "y": y.tolist()}, open(f"{S0}/hull_{z:.2f}.json", "w"))
    print(f"== z={z}: n range {n.min():.3f}..{n.max():.3f}, half width {np.abs(y).max():.3f} / {-y.min():.3f}")
    for side, name in ((1, "L"), (-1, "R")):
        m = side * y >= -1e-9
        order = np.argsort(n[m]); nn = n[m][order]; yy = side * y[m][order]
        grid = [0.0, 0.01, 0.02, 0.04, 0.07, 0.1, 0.15, 0.2, 0.3, 0.4, 0.6, 0.8, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 4.4, 4.6, 4.75, 4.85, 4.92, 4.97, 5.0, 5.02]
        print(" ", name, " ".join(f"{g:.2f}:{np.interp(g, nn, yy):.3f}" for g in grid if nn.min() <= g <= nn.max()))
