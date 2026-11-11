import sys, numpy as np
from PIL import Image
S = "/private/tmp/claude-501/-Users-minb--m-Desktop-hyundai-sunguard-pleos/f5801a30-4b87-4fff-84ae-9c391225fd61/scratchpad"
f = int(sys.argv[2]); mod = np.array(Image.open(sys.argv[1]).convert("RGBA"))[..., 3] > 200
ref = np.array(Image.open(f"{S}/ref/T4A/{f:03d}.png").convert("RGBA"))[..., 3] > 200
out = []
for r in (150, 170, 200, 230, 260, 290, 320):
    a = np.where(ref[r])[0]; b = np.where(mod[r])[0]
    if len(a) and len(b): out.append(f"r{r}: L{b.min()-a.min():+d} R{b.max()-a.max():+d}")
top = lambda m: np.where(m.any(axis=1))[0].min()
print(f"frame {f} top {top(mod)-top(ref):+d} | " + "  ".join(out))
