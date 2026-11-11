# cmpref.py out frame [frame...] : 모델(위) / 참고(가운데) / 실루엣 차이(아래: 빨강=참고만, 파랑=모델만)
import sys, numpy as np
from PIL import Image
S = "/private/tmp/claude-501/-Users-minb--m-Desktop-hyundai-sunguard-pleos/f5801a30-4b87-4fff-84ae-9c391225fd61/scratchpad"
W = "/Users/minb__m/Desktop/hyundai/sunguard-pleos/tools/web-preview/shots"
out = sys.argv[1]; cols = []
for f in sys.argv[2:]:
    f = int(f)
    ref = Image.open(f"{S}/ref/T4A/{f:03d}.png").convert("RGBA")
    mod = Image.open(f"{W}/ref-{f}.png").convert("RGBA")
    ra = np.array(ref)[..., 3] > 200; ma = np.array(mod)[..., 3] > 200
    iou = (ra & ma).sum() / max(1, (ra | ma).sum())
    d = np.full(ra.shape + (3,), 236, np.uint8)
    d[ra & ma] = (150, 150, 150); d[ra & ~ma] = (230, 40, 40); d[~ra & ma] = (40, 80, 230)
    bg = lambda im: Image.alpha_composite(Image.new("RGBA", im.size, (236, 237, 240, 255)), im).convert("RGB")
    ys, xs = np.where(ra | ma)
    box = (max(0, xs.min() - 6), max(0, ys.min() - 6), min(940, xs.max() + 6), min(515, ys.max() + 6))
    parts = [bg(mod).crop(box), bg(ref).crop(box), Image.fromarray(d).crop(box)]
    col = Image.new("RGB", (parts[0].width, sum(p.height for p in parts)), "white"); y = 0
    for p in parts: col.paste(p, (0, y)); y += p.height
    cols.append(col); print(f"frame {f}: IoU {iou:.4f} ref-only {int((ra & ~ma).sum())} model-only {int((~ra & ma).sum())}")
sheet = Image.new("RGB", (sum(c.width for c in cols), max(c.height for c in cols)), "white"); x = 0
for c in cols: sheet.paste(c, (x, 0)); x += c.width
k = float(sys.argv[0] and 1)
sheet.save(out)
