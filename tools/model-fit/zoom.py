# zoom.py in out x0 y0 x1 y1 scale grid [gamma_contrast]
import sys, numpy as np
from PIL import Image, ImageDraw, ImageOps
im = Image.open(sys.argv[1]).convert("RGBA")
x0, y0, x1, y1 = map(int, sys.argv[3:7]); k = float(sys.argv[7]); g = int(sys.argv[8])
bg = Image.new("RGBA", im.size, (236, 237, 240, 255)); bg.alpha_composite(im)
c = bg.convert("RGB").crop((x0, y0, x1, y1))
if len(sys.argv) > 9: c = ImageOps.autocontrast(c, cutoff=float(sys.argv[9]))
c = c.resize((int(c.width * k), int(c.height * k)), Image.BICUBIC)
d = ImageDraw.Draw(c)
for x in range((x0 // g + 1) * g, x1, g):
    X = (x - x0) * k; d.line([(X, 0), (X, 6)], fill=(255, 0, 0), width=1); d.line([(X, c.height - 6), (X, c.height)], fill=(255, 0, 0)); d.text((X + 2, 6), str(x), fill=(220, 0, 0))
for y in range((y0 // g + 1) * g, y1, g):
    Y = (y - y0) * k; d.line([(0, Y), (6, Y)], fill=(255, 0, 0), width=1); d.line([(c.width - 6, Y), (c.width, Y)], fill=(255, 0, 0)); d.text((8, Y - 5), str(y), fill=(220, 0, 0))
c.save(sys.argv[2])
