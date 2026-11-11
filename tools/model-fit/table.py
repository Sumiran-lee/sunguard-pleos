import sys, json, numpy as np
S = "/private/tmp/claude-501/-Users-minb--m-Desktop-hyundai-sunguard-pleos/f5801a30-4b87-4fff-84ae-9c391225fd61/scratchpad"
zs = [float(v) for v in sys.argv[1:]]
grid = [0.05, 0.1, 0.2, 0.3, 0.45, 0.6, 0.8, 1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 3.5, 3.84, 4.2, 4.4, 4.6, 4.75, 4.85, 4.92, 4.97]
print("z\\n  " + " ".join(f"{g:5.2f}" for g in grid))
for z in zs:
    h = json.load(open(f"{S}/hull_{z:.2f}.json")); hn = np.array(h["n"]); hy = np.array(h["y"])
    row = []
    for g in grid:
        vals = []
        for side in (1, -1):
            mm = side * hy >= 0; o = np.argsort(hn[mm])
            if hn[mm].min() <= g <= hn[mm].max(): vals.append(np.interp(g, hn[mm][o], side * hy[mm][o]))
        row.append(f"{np.mean(vals):5.3f}" if vals else "  .  ")
    print(f"{z:.2f}  " + " ".join(row) + f"   n {hn.min():.3f}..{hn.max():.3f}")
