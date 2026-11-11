# 카메라 모델 일관성: 높이 z 의 볼록 윤곽에 대해, 각 프레임의 실루엣 선이 다른 프레임들로 만든 다각형에 접하는지(여유 px) 본다.
import sys, numpy as np
from PIL import Image
R = sys.argv[1]; e = 0.029; ht = 0.729
masks = {k: np.array(Image.open(f"{R}/{k:03d}.png").convert("RGBA"))[..., 3] > 200 for k in range(1, 61)}
def clip(poly, nx, ny, c):
    out = []
    for i in range(len(poly)):
        a = poly[i]; b = poly[(i + 1) % len(poly)]
        da = a[0] * nx + a[1] * ny - c; db = b[0] * nx + b[1] * ny - c
        if da <= 0: out.append(a)
        if (da < 0) != (db < 0) and da != db:
            t = da / (da - db); out.append((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t))
    return out
def run(D, z, s0=156.7, cx0=470.0, step=6.0, off=0.0, verbose=False):
    f = s0 * D; depth = {}
    for it in range(4):
        lines = []
        for k in range(1, 61):
            phi = np.radians((k - 56) * step + off)
            rx, ry = -np.sin(phi), np.cos(phi); wx, wy = -np.cos(phi), -np.sin(phi); Cx, Cy = D * np.cos(phi), D * np.sin(phi)
            for sign in (1, -1):
                a = depth.get((k, sign), 0.0)
                row = 257.5 - f * ((z - ht) - a * e) / (D - a); r0 = int(round(row)); cols = []
                for r in (r0 - 1, r0, r0 + 1):
                    xs = np.where(masks[k][r])[0]
                    if len(xs): cols.append(xs.max() + 0.5 if sign > 0 else xs.min() - 0.5)
                t = (np.median(cols) - cx0) / f
                nx, ny = sign * (rx - wx * t), sign * (ry - wy * t)
                lines.append((k, sign, nx, ny, Cx * nx + Cy * ny, phi))
        poly = [(-4, -4), (4, -4), (4, 4), (-4, 4)]
        for _, _, nx, ny, c, _ in lines: poly = clip(poly, nx, ny, c)
        P = np.array(poly)
        slack = []
        for k, sign, nx, ny, c, phi in lines:
            d = P[:, 0] * nx + P[:, 1] * ny - c          # <= 0; 0 이면 접함
            i = np.argmax(d); ln = np.hypot(nx, ny)
            dep = P[i, 0] * np.cos(phi) + P[i, 1] * np.sin(phi)
            depth[(k, sign)] = dep
            slack.append(-d[i] / ln * f / (D - dep))      # px
    slack = np.array(slack)
    if verbose:
        for (k, sign, *_), sl in zip(lines, slack):
            if sl > 2.5: print(f"   frame {k} {'R' if sign>0 else 'L'} slack {sl:.1f}px")
    return slack.mean(), slack.max()
z = 0.6
for D in (14, 17, 20, 25, 30, 40, 60):
    print("D", D, "mean/max slack px %.2f %.2f" % run(D, z))
print("--- fine")
for D in (18.5, 19.5, 20.5, 21.5, 22.5):
    print("D", D, " ".join("z%.2f: %.2f/%.2f" % ((zz,) + run(D, zz)) for zz in (0.45, 0.6, 0.75)))
for s0 in (155.0, 156.0, 157.5, 158.5):
    print("s0", s0, "D20.5 z.6: %.2f/%.2f" % run(20.5, 0.6, s0=s0))
