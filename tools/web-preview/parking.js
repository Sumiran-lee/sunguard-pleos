// 주차 모드 미리보기. ParkingActivity + ParkingLotView 를 그대로 옮김. 데이터(주차장·추천·경로·그림자 모양)는 앱 코드가 계산한 data/parking.json.
// 쿼리: lot=mart|park|downtown, state=overview|parking|done, t=자동 주차 경과(초, parking), w,h
(function () {
  const q = new URLSearchParams(location.search);
  const W = +(q.get('w') || 1280), H = +(q.get('h') || 800);
  document.documentElement.style.setProperty('--h', H + 'px');
  let STATE = q.get('state') || 'overview';
  const C = {
    street: '#E3E6EA', asphalt: '#CBD0D6', line: '#FFFFFF', curb: '#BCC3CB', sidewalk: '#F0F1F3', plaza: '#F3EEE4', grass: '#D3E2C5', water: '#C6DAEA',
    roof: '#FBFBFC', roofGlass: '#D9E2EC', roofWarm: '#EFE5D8', roofEdge: '#C9D0D8', shadow: '#25324A',
    tree: '#7FAA6C', treeDark: '#55804B', treeLight: '#A9CC93', ev: '#1E9E5A', accessible: '#3E6AE1',
    accent: '#3E6AE1', sun: '#F5A524', shade: '#1E9E5A', reverse: '#F5A524', t1: '#15181D', t2: '#6B7079', divider: '#ECEEF1',
    far: '#F2C230', mid: '#F2872F', near: '#E5484D',
  };
  const PPM = 8;
  const el = (tag, cls, html) => { const e = document.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; };
  const dir = d => { const r = d * Math.PI / 180; return [Math.sin(r), Math.cos(r)]; };
  const right = v => [v[1], -v[0]];
  const add = (a, b, k = 1) => [a[0] + b[0] * k, a[1] + b[1] * k];
  const carOutline = (c, h, L = 4.95, Wd = 1.86) => { const f = dir(h), r = right(f); return [add(add(c, f, L / 2), r, Wd / 2), add(add(c, f, L / 2), r, -Wd / 2), add(add(c, f, -L / 2), r, -Wd / 2), add(add(c, f, -L / 2), r, Wd / 2)]; };
  const angle = d => ((d + 540) % 360) - 180;

  function cellColor(v) {
    if (v == null) return '#E3E6EA';
    if (v < 0.15) return 'rgba(30,158,90,.59)';
    const t = Math.min(1, (v - .15) / .85), a = [0xF6, 0xD9, 0xA6], b = [0xF5, 0xA5, 0x24];
    return `rgb(${a.map((x, i) => Math.round(x + (b[i] - x) * t)).join(',')})`;
  }
  const cellsHtml = cells => '<div class="cells">' + cells.map(v => `<i style="background:${cellColor(v)}"></i>`).join('') + '</div>';

  const ICON = {
    back: '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="#15181D" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 5l-7 7 7 7"/></svg>',
    shade: '<svg viewBox="0 0 24 24" fill="none" stroke="#1E9E5A" stroke-width="1.8" stroke-linecap="round"><path d="M4 8h16M6 8v10M18 8v10M6 13h12"/></svg>',
    roof: '<svg viewBox="0 0 24 24" fill="none" stroke="#15181D" stroke-width="1.8" stroke-linecap="round"><path d="M4 7h16M4 11h16M4 15h16M4 19h16"/></svg>',
    visor: '<svg viewBox="0 0 24 24" fill="none" stroke="#15181D" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M4,4h16M7,4v2.5M17,4v2.5M4.5,6.5h15a1,1 0 0 1 1,1V12a3,3 0 0 1 -3,3h-11a3,3 0 0 1 -3,-3V7.5a1,1 0 0 1 1,-1z"/></svg>',
    seat: '<svg viewBox="0 0 24 24" fill="none" stroke="#15181D" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M8 3h5a2 2 0 0 1 2 2v8H8a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM6 13l-1 8M15 13h3a1 1 0 0 1 1 1v2H7"/></svg>',
  };
  const TIP_ICON = { NONE: ICON.shade, ROOF: ICON.roof, VISOR: ICON.visor, SIDE: ICON.seat, REAR: ICON.roof };

  // ---------- 질감·나무 그림 (ParkingArt, assets/parking)
  const TILE_M = { asphalt: 4, street: 4, grass: 4, sidewalk: 3, plaza: 4.8, water: 8, roof: 6, roof_warm: 6, roof_glass: 12, macro: 37 };
  const CROWN_FRACTION = 0.86;
  const ART = {};
  async function loadArt() {
    const names = Object.keys(TILE_M).concat(...['tree_zelkova', 'tree_ginkgo', 'tree_pine'].map(n => [n, n + '_2', n + '_3']));
    await Promise.all(names.map(n => new Promise((ok, fail) => { const i = new Image(); i.onload = () => { ART[n] = i; ok(); }; i.onerror = fail; i.src = 'data/parking/' + n + '.png'; })));
  }
  /** ParkingArt.treeAsset 과 같다: 같은 종도 나무마다 3가지 그림 중 하나. */
  function treeAsset(t) { const v = ((Math.round(t.c[0] * 7 + t.c[1] * 13) % 3) + 3) % 3; return t.kind + ['', '_2', '_3'][v]; }
  function pattern(g, name) { const img = ART[name]; if (!img) return null; const p = g.createPattern(img, 'repeat'); const k = TILE_M[name] / img.width; p.setTransform(new DOMMatrix([k, 0, 0, k, 0, 0])); return p; }
  const GROUND = { ASPHALT: 'asphalt', STREET: 'street', GRASS: 'grass', SIDEWALK: 'sidewalk', PLAZA: 'plaza', WATER: 'water' };
  const ROOF = { GLASS: 'roof_glass', WARM: 'roof_warm', WHITE: 'roof' };
  const silhouettes = {};
  function silhouette(name) {
    if (silhouettes[name]) return silhouettes[name];
    const img = ART[name], c = document.createElement('canvas'); c.width = img.width; c.height = img.height;
    const x = c.getContext('2d'); x.drawImage(img, 0, 0); x.globalCompositeOperation = 'source-in'; x.fillStyle = C.shadow; x.fillRect(0, 0, c.width, c.height);
    return (silhouettes[name] = c);
  }
  function javaHash(s) { let h = 0; for (const ch of s) h = (Math.imul(31, h) + ch.charCodeAt(0)) | 0; return h; }
  function prism(outline, h, sun) {
    const el = Math.max(sun.el, 5), k = h / Math.tan(el * Math.PI / 180), d = dir(sun.az), v = [-d[0] * k, -d[1] * k];
    return hull(outline.concat(outline.map(p => add(p, v))));
  }

  // ---------- 경로 (ParkPlan.at / ahead / remaining)
  function planOf(raw) {
    const pts = raw.points.map(p => ({ axle: [p[0], p[1]], center: [p[2], p[3]], heading: p[4], gear: p[5], steer: p[6], s: p[7], t: p[8], v: p[9] }));
    const duration = pts[pts.length - 1].t;
    function at(t) {
      if (t <= 0) return pts[0]; if (t >= duration) return pts[pts.length - 1];
      let lo = 0, hi = pts.length - 1;
      while (hi - lo > 1) { const m = (lo + hi) >> 1; if (pts[m].t <= t) lo = m; else hi = m; }
      const a = pts[lo], b = pts[hi], k = b.t > a.t ? (t - a.t) / (b.t - a.t) : 0;
      const L = (x, y) => x + (y - x) * k;
      const axle = [L(a.axle[0], b.axle[0]), L(a.axle[1], b.axle[1])], heading = a.heading + angle(b.heading - a.heading) * k;
      return { axle, heading, center: add(axle, dir(heading), 5.035 / 2 - 1.10), gear: k < .5 ? a.gear : b.gear, steer: L(a.steer, b.steer), s: L(a.s, b.s), t, v: L(a.v, b.v) };
    }
    function ahead(t, maxM) { const now = at(t), out = [now]; for (const p of pts) { if (p.t <= t) continue; if (p.gear !== now.gear || p.s - now.s > maxM) break; out.push(p); } return out; }
    const phaseIndex = t => Math.max(0, raw.phases.map(p => p.t <= t).lastIndexOf(true));
    return { pts, duration, at, ahead, phaseIndex, phases: raw.phases, final: pts[pts.length - 1], remaining: t => pts[pts.length - 1].s - at(t).s };
  }

  // ---------- 차 그림(우리 그랜저 모델, 위에서)
  const sprites = {};
  function sprite(code) {
    if (sprites[code]) return sprites[code];
    const c = document.createElement('canvas'); c.style.cssText = 'position:fixed;left:-9999px;width:180px;height:360px'; document.body.appendChild(c);
    const Cc = [-0.05, 0, 0.62], fov = 2 * Math.atan(2.75 / 60) * 180 / Math.PI;
    const v = new Grandeur.View(c, { scene: 'park-' + code, lens: false, rig: { eye: [Cc[0], 0, Cc[2] + 60], target: Cc, up: [1, 0, 0], fov, near: 40, far: 90 } });
    v.draw();
    const img = document.createElement('canvas'); img.width = c.width; img.height = c.height; img.getContext('2d').drawImage(c, 0, 0);
    c.remove();
    sprites[code] = img;
    return img;
  }

  // ---------- 지도 (ParkingLotView.onDraw 와 같은 순서)
  function drawLot(canvas, lot, sc, plan, mode, t, myPaint, insets) {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const w = canvas.clientWidth, h = canvas.clientHeight;
    canvas.width = w * dpr; canvas.height = h * dpr;
    const g = canvas.getContext('2d');
    const sun = sc.sun;
    // 카메라
    let cam;
    const top = insets.top, bottom = insets.bottom;
    if (mode === 'parking') {
      const p = plan.at(t), ahead = p.gear === 'R' ? -2.4 : 3.2, f = add(p.center, dir(p.heading), ahead);
      cam = { x: f[0], y: f[1], s: (h - top - bottom) / 24, rot: -p.heading, cy: top + (h - top - bottom) / 2 };
    } else if (mode === 'done') {
      const p = plan.final; cam = { x: p.center[0], y: p.center[1], s: (h - top - bottom) / 34, rot: 0, cy: top + (h - top - bottom) / 2 };
    } else {
      const pad = 18, hh = h - top - bottom - 2 * pad, dx = lot.max[0] - lot.min[0], dy = lot.max[1] - lot.min[1];
      const s = Math.min((w - 2 * pad) / dx, hh / dy), spare = (w - 2 * pad - dx * s) / 2;
      const shift = Math.max(0, Math.min(Math.max(0, spare), insets.left + 8 - (w / 2 - dx * s / 2)));
      cam = { x: (lot.min[0] + lot.max[0]) / 2 - shift / s, y: (lot.min[1] + lot.max[1]) / 2, s, rot: 0, cy: top + pad + hh / 2 };
    }
    const th = cam.rot * Math.PI / 180, a = cam.s * Math.cos(th), b = cam.s * Math.sin(th), c = cam.s * Math.sin(th), d = -cam.s * Math.cos(th);
    const e = w / 2 - (a * cam.x + c * cam.y), f = cam.cy - (b * cam.x + d * cam.y);
    const world = () => g.setTransform(dpr * a, dpr * b, dpr * c, dpr * d, dpr * e, dpr * f);
    const screenT = () => g.setTransform(dpr, 0, 0, dpr, 0, 0);
    const scr = p => [a * p[0] + c * p[1] + e, b * p[0] + d * p[1] + f];
    const poly = pts => { g.beginPath(); pts.forEach((p, i) => i ? g.lineTo(p[0], p[1]) : g.moveTo(p[0], p[1])); g.closePath(); };

    screenT(); g.fillStyle = C.street; g.fillRect(0, 0, w, h);
    world();
    // 바닥
    for (const area of lot.areas) {
      if (area.kind === 'CROSSWALK') {
        const xs = area.pts.map(p => p[0]), ys = area.pts.map(p => p[1]);
        const x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys), wide = x1 - x0 > y1 - y0;
        g.fillStyle = 'rgba(255,255,255,.9)';
        for (let u = (wide ? x0 : y0) + .25; u + .45 <= (wide ? x1 : y1); u += .9) wide ? g.fillRect(u, y0, .45, y1 - y0) : g.fillRect(x0, u, x1 - x0, .45);
        continue;
      }
      g.fillStyle = pattern(g, GROUND[area.kind]) || { ASPHALT: C.asphalt, GRASS: C.grass, SIDEWALK: C.sidewalk, WATER: C.water, PLAZA: C.plaza }[area.kind] || C.street;
      poly(area.pts); g.fill();
      if (['ASPHALT', 'STREET', 'GRASS'].includes(area.kind) && ART.macro) { g.fillStyle = pattern(g, 'macro'); g.fill(); }
      if (['SIDEWALK', 'GRASS', 'PLAZA', 'WATER'].includes(area.kind)) {
        g.strokeStyle = 'rgba(0,0,0,.2)'; g.lineWidth = .34; g.stroke();
        g.strokeStyle = area.kind === 'WATER' ? '#B9B4A8' : '#DCDFE3'; g.lineWidth = .18; g.stroke();
      }
    }
    g.strokeStyle = 'rgba(0,0,0,.051)'; g.lineWidth = .9; g.lineJoin = 'round';
    const circ = lot.circulation;
    for (const side of [.8, -.8]) {
      g.beginPath();
      circ.forEach((p, i) => { const dd = i + 1 < circ.length ? [circ[i + 1][0] - p[0], circ[i + 1][1] - p[1]] : [p[0] - circ[i - 1][0], p[1] - circ[i - 1][1]], l = Math.hypot(...dd), q = add(p, right([dd[0] / l, dd[1] / l]), side); i ? g.lineTo(...q) : g.moveTo(...q); });
      g.stroke();
    }
    g.fillStyle = 'rgba(255,255,255,.82)';
    for (const ar of lot.arrows) {
      const fw = dir(ar.h), r = right(fw), tail = add(ar.at, fw, -1.6), neck = add(ar.at, fw, .5), tip = add(ar.at, fw, 1.6);
      poly([add(tail, r, .18), add(neck, r, .18), add(neck, r, .6), tip, add(neck, r, -.6), add(neck, r, -.18), add(tail, r, -.18)]); g.fill();
    }
    // 칸
    const picked = sc.picks.map(p => p.id), selected = sc.picks[0] && sc.picks[0].id;
    g.lineJoin = 'round';
    for (const s of lot.slots) {
      const o = dir(s.out), r = right(o);
      const cr = [add(add(s.c, o, s.depth / 2), r, s.width / 2), add(add(s.c, o, s.depth / 2), r, -s.width / 2), add(add(s.c, o, -s.depth / 2), r, -s.width / 2), add(add(s.c, o, -s.depth / 2), r, s.width / 2)];
      const stain = Number(((BigInt(javaHash(s.id)) * 2654435761n) >> 8n) & 255n);
      if (stain > 60) {
        const at = add(s.c, o, stain % 2 === 0 ? 1.1 : -1.1), gr = g.createRadialGradient(at[0], at[1], 0, at[0], at[1], .9);
        gr.addColorStop(0, `rgba(20,22,26,${(20 + Math.trunc(stain / 8)) / 255})`); gr.addColorStop(1, 'rgba(20,22,26,0)');
        g.fillStyle = gr; g.beginPath(); g.arc(at[0], at[1], .9, 0, 7); g.fill();
      }
      let tint = null;
      if (s.kind === 'EV') tint = [C.ev, .16];
      else if (s.id === selected) tint = [C.accent, mode === 'overview' ? .34 : .22];
      else if (picked.includes(s.id) && mode === 'overview') tint = [C.accent, .18];
      else if (!s.occ && mode === 'overview') tint = [C.sun, .05 + .30 * (sc.lit[s.id] || 0)];
      if (tint) { g.globalAlpha = tint[1]; g.fillStyle = tint[0]; poly(carOutline(s.c, s.out, s.depth - .24, s.width - .24)); g.fill(); g.globalAlpha = 1; }
      g.strokeStyle = s.kind === 'EV' ? C.ev : s.kind === 'ACCESSIBLE' ? C.accessible : C.line; g.lineWidth = .13; g.lineCap = 'butt';
      g.beginPath(); g.moveTo(...cr[0]); g.lineTo(...cr[3]); g.lineTo(...cr[2]); g.lineTo(...cr[1]); g.stroke(); g.lineCap = 'round';
      if (s.id === selected || (picked.includes(s.id) && mode === 'overview')) { g.strokeStyle = C.accent; g.lineWidth = s.id === selected ? .22 : .14; poly(carOutline(s.c, s.out, s.depth - .4, s.width - .4)); g.stroke(); }
    }
    { const p = pattern(g, 'asphalt'); if (p) { g.fillStyle = p; g.globalAlpha = 52 / 255; for (const s of lot.slots) { poly(carOutline(s.c, s.out, s.depth + .2, s.width + .2)); g.fill(); } g.globalAlpha = 1; } }
    // 그림자 마스크: 흐린 다각형(앱은 ALPHA_8 + BlurMaskFilter, sigma = r*0.57735+0.5)
    const mw = Math.round((lot.max[0] - lot.min[0]) * PPM), mh = Math.round((lot.max[1] - lot.min[1]) * PPM);
    function mask(draw, radiusM) {
      const m = document.createElement('canvas'); m.width = mw; m.height = mh;
      const x = m.getContext('2d'); x.filter = `blur(${(radiusM * PPM * .57735 + .5).toFixed(2)}px)`; x.fillStyle = C.shadow;
      const px = p => [(p[0] - lot.min[0]) * PPM, (lot.max[1] - p[1]) * PPM];
      draw(x, px);
      return m;
    }
    const drawMask = (m, alpha) => { world(); g.save(); g.transform(1 / PPM, 0, 0, -1 / PPM, lot.min[0], lot.max[1]); g.globalAlpha = alpha; g.drawImage(m, 0, 0); g.restore(); g.globalAlpha = 1; };
    const fillPx = (x, px, pts) => { x.beginPath(); pts.forEach((p, i) => { const q = px(p); i ? x.lineTo(q[0], q[1]) : x.moveTo(q[0], q[1]); }); x.closePath(); x.fill(); };
    const sunUp = sun.up, alpha = sc.shadowAlpha;
    drawMask(mask((x, px) => {
      x.filter = `blur(${(.40 * PPM * .57735 + .5).toFixed(2)}px)`;
      lot.slots.forEach(s => s.occ && fillPx(x, px, carOutline(s.c, s.occ.heading, 4.7, 1.75)));
      lot.trees.forEach(t2 => fillPx(x, px, [...Array(10).keys()].map(i => add(t2.c, dir(i * 36), .7))));
      // 건물 밑동: 바깥쪽만 흐린 그늘(OUTER)
      const b = document.createElement('canvas'); b.width = mw; b.height = mh; const y = b.getContext('2d');
      y.filter = `blur(${(1.1 * PPM * .57735 + .5).toFixed(2)}px)`; y.fillStyle = C.shadow; lot.buildings.forEach(bd => fillPx(y, px, bd.pts));
      y.filter = 'none'; y.globalCompositeOperation = 'destination-out'; lot.buildings.forEach(bd => fillPx(y, px, bd.pts));
      x.filter = 'none'; x.drawImage(b, 0, 0);
    }, .4), .34);
    if (sunUp) drawMask(mask((x, px) => sc.shadows.cars.forEach(p => fillPx(x, px, p)), .22), alpha * 1.25);
    // 내 차 그림자 + 차들
    const my = plan ? (mode === 'overview' ? plan.pts[0] : mode === 'done' ? plan.final : plan.at(t)) : null;
    if (sunUp && my) {
      screenT(); g.save(); g.filter = `blur(${Math.max(1, .2 * cam.s) * .57735 + .5}px)`; g.globalAlpha = alpha * 1.25; g.fillStyle = C.shadow;
      for (const p of carShadow(my.center, my.heading, sun)) { g.beginPath(); p.forEach((q, i) => { const s2 = scr(q); i ? g.lineTo(...s2) : g.moveTo(...s2); }); g.closePath(); g.fill(); }
      g.restore();
    }
    const drawCar = (center, heading, code, mine) => {
      screenT(); const at = scr(center), size = cam.s, img = sprite(code);
      g.save(); g.translate(at[0], at[1]); g.rotate((heading + cam.rot) * Math.PI / 180);
      if (mine && mode === 'overview') { g.fillStyle = 'rgba(62,106,225,.16)'; g.beginPath(); g.arc(0, 0, 4.2 * size, 0, 7); g.fill(); }
      const k = size / (360 / 5.5), ww = 180 * k, hh = 360 * k; g.drawImage(img, -ww / 2, -hh / 2, ww, hh);
      g.restore();
    };
    for (const s of lot.slots) if (s.occ) drawCar(s.c, s.occ.heading, s.occ.paint, false);
    if (my) drawCar(my.center, my.heading, myPaint, true);
    if (sunUp) drawMask(mask((x, px) => {
      sc.shadows.buildings.forEach(p => fillPx(x, px, p));
      sc.shadows.trunks.forEach(p => fillPx(x, px, p));
      sc.shadows.trees.forEach((t2, i) => {
        const sil = silhouette(treeAsset(lot.trees[i])), crownPx = CROWN_FRACTION * sil.width / 2, q = px(t2.c);
        x.save(); x.translate(q[0], q[1]); x.rotate(t2.axis * Math.PI / 180); x.scale(t2.minor * PPM / crownPx, t2.major * PPM / crownPx);
        x.drawImage(sil, -sil.width / 2, -sil.height / 2); x.restore();
      });
    }, .45), alpha);
    // 건물 지붕
    world();
    for (const bd of lot.buildings) {
      g.fillStyle = pattern(g, ROOF[bd.tone]) || C.roof; poly(bd.pts); g.fill();
      const xs = bd.pts.map(p => p[0]), ys = bd.pts.map(p => p[1]);
      const x0 = Math.min(...xs) + .6, x1 = Math.max(...xs) - .6, y0 = Math.min(...ys) + .6, y1 = Math.max(...ys) - .6;
      g.strokeStyle = '#F7F8FA'; g.lineWidth = 1; g.strokeRect(x0 - .1, y0 - .1, x1 - x0 + .2, y1 - y0 + .2);
      g.strokeStyle = 'rgba(0,0,0,.19)'; g.lineWidth = .35; g.strokeRect(x0 + .55, y0 + .55, x1 - x0 - 1.1, y1 - y0 - 1.1);
      g.strokeStyle = C.roofEdge; g.lineWidth = .2; poly(bd.pts); g.stroke();
      if (x1 - x0 < 8 || y1 - y0 < 5) continue;
      for (const [u, v, hh] of [[.2, .3, 1.6], [.55, .62, 2.4], [.78, .25, 1.2], [.35, .78, 1]]) {
        const cx = x0 + (x1 - x0) * u, cy = y0 + (y1 - y0) * v, box = [[cx - 1.6, cy - 1], [cx + 1.6, cy - 1], [cx + 1.6, cy + 1], [cx - 1.6, cy + 1]];
        if (sunUp) { g.fillStyle = C.shadow; g.globalAlpha = 70 / 255; poly(prism(box, hh, sun)); g.fill(); g.globalAlpha = 1; }
        g.fillStyle = '#F1F3F5'; poly(box); g.fill(); g.strokeStyle = '#B8C0CA'; g.lineWidth = .08; g.stroke();
        g.strokeStyle = 'rgba(48,56,68,.33)'; g.lineWidth = .06;
        for (const dx of [-.75, .75]) { g.beginPath(); g.arc(cx + dx, cy, .55, 0, 7); g.stroke(); }
      }
    }
    // 나무: 위에서 본 수관 그림, 그림 위쪽(빛)을 해 방위로
    screenT();
    const lightDeg = sunUp ? sun.az : 180;
    for (const tr of lot.trees) {
      const img = ART[treeAsset(tr)] || ART[tr.kind], at = scr(tr.c), k = tr.r * cam.s / (CROWN_FRACTION * img.width / 2);
      const jitter = Math.trunc(tr.c[0] * 37 + tr.c[1] * 11) % 24 - 12;
      g.save(); g.translate(at[0], at[1]); g.rotate(((lightDeg + cam.rot) + jitter) * Math.PI / 180); g.scale(k, k);
      g.globalAlpha = sunUp ? 1 : 225 / 255; g.drawImage(img, -img.width / 2, -img.height / 2); g.restore();
    }
    world();
    // 둘러보기: 갈 길 점선 / 주차 중: 궤적선
    if (plan && mode === 'overview') {
      g.lineWidth = .28; g.setLineDash([.01, .75]); g.lineCap = 'round';
      for (const gear of ['D', 'R']) {
        g.strokeStyle = gear === 'R' ? C.reverse : C.accent; g.beginPath(); let open = false;
        for (const p of plan.pts) { if (p.gear !== gear) { open = false; continue; } if (!open) { g.moveTo(...p.center); open = true; } else g.lineTo(...p.center); }
        g.stroke();
      }
      g.setLineDash([]);
    }
    if (plan && mode === 'parking') {
      const fn = plan.final; g.strokeStyle = C.accent; g.lineWidth = .1; g.setLineDash([.4, .3]); poly(carOutline(fn.center, fn.heading, 5.035, 1.88)); g.stroke(); g.setLineDash([]);
      const ahead = plan.ahead(t, 7.5);
      if (ahead.length > 1) {
        const rev = ahead[0].gear === 'R', col = rev ? C.reverse : C.accent, half = .94;
        const edge = (side, p) => { const f2 = dir(p.heading), end = rev ? add(p.axle, f2, -1.10) : add(p.axle, f2, 5.035 - 1.10); return add(end, right(f2), side); };
        g.fillStyle = col; g.globalAlpha = 34 / 255; g.beginPath();
        ahead.forEach((p, i) => { const q = edge(half, p); i ? g.lineTo(...q) : g.moveTo(...q); }); [...ahead].reverse().forEach(p => g.lineTo(...edge(-half, p))); g.closePath(); g.fill(); g.globalAlpha = 1;
        g.strokeStyle = col; g.lineWidth = .12;
        for (const side of [half, -half]) { g.beginPath(); ahead.forEach((p, i) => { const q = edge(side, p); i ? g.lineTo(...q) : g.moveTo(...q); }); g.stroke(); }
        let next = ahead[0].s + 1; g.lineWidth = .07; g.globalAlpha = 150 / 255;
        for (const p of ahead) { if (p.s < next) continue; g.beginPath(); g.moveTo(...edge(half, p)); g.lineTo(...edge(-half, p)); g.stroke(); next += 1; }
        g.globalAlpha = 1;
      }
    }
    // 글자
    screenT();
    g.textAlign = 'center'; g.font = '500 13px Roboto, "Noto Sans KR"';
    for (const bd of lot.buildings) { const p = scr(bd.center); g.fillStyle = C.t2; g.fillText(bd.name, Math.min(Math.max(p[0], 50), w - 50), Math.min(Math.max(p[1], top + 20), h - bottom - 10) + 4); }
    const door = scr(lot.door);
    g.fillStyle = C.t1; g.beginPath(); g.arc(door[0], door[1], 5, 0, 7); g.fill(); g.fillStyle = '#fff'; g.beginPath(); g.arc(door[0], door[1], 2.2, 0, 7); g.fill();
    pill(g, lot.doorLabel, door[0], door[1] - 18, 'dark');
    if (mode === 'overview') {
      const c0 = lot.circulation0, fw = dir(Math.atan2(c0[1][0] - c0[0][0], c0[1][1] - c0[0][1]) * 180 / Math.PI);
      const en = scr(add(add(lot.entrance, fw, 5.035 / 2 - 1.10), right(fw), 3.6)); pill(g, '입구', en[0], en[1], 'light');
      sc.picks.forEach((p, i) => {
        const s = lot.slots.find(x => x.id === p.id), cc = scr(s.c), on = p.id === selected;
        g.fillStyle = on ? C.accent : '#fff'; g.beginPath(); g.arc(cc[0], cc[1], 13, 0, 7); g.fill(); g.strokeStyle = C.accent; g.lineWidth = 2; g.stroke();
        g.font = '500 14px Roboto'; g.fillStyle = on ? '#fff' : C.accent; g.fillText(String(i + 1), cc[0], cc[1] + 5);
      });
      if (selected) { const s = lot.slots.find(x => x.id === selected), m = add(s.mouth, dir(s.out), 1.4), p = scr(m); pill(g, selected, p[0], p[1], 'accent'); }
    }
    if (mode === 'parking' && my) sensors(g, scr, cam, lot, my);
    compass(g, w, top, sun, cam.rot);
  }

  function carShadow(center, heading, sun) {
    const off = hgt => { const el = Math.max(sun.el, 5), k = hgt / Math.tan(el * Math.PI / 180), d = dir(sun.az); return [-d[0] * k, -d[1] * k]; };
    const f = dir(heading), body = carOutline(center, heading, 4.9, 1.82), cabin = carOutline(add(center, f, -.2), heading, 2.7, 1.42);
    return [[body, .85], [cabin, 1.47]].map(([o, hh]) => hull(o.concat(o.map(p => add(p, off(hh))))));
  }
  function hull(pts) {
    const p = pts.slice().sort((a, b) => a[0] - b[0] || a[1] - b[1]), cr = (o, a, b) => (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    const lo = [], up = [];
    for (const q of p) { while (lo.length >= 2 && cr(lo[lo.length - 2], lo[lo.length - 1], q) <= 0) lo.pop(); lo.push(q); }
    for (const q of p.reverse()) { while (up.length >= 2 && cr(up[up.length - 2], up[up.length - 1], q) <= 0) up.pop(); up.push(q); }
    return lo.slice(0, -1).concat(up.slice(0, -1));
  }

  function pill(g, label, x, y, kind) {
    g.font = '500 12px Roboto, "Noto Sans KR"'; const w = g.measureText(label).width + 16, h = 22;
    g.save(); g.shadowColor = 'rgba(0,0,0,.2)'; g.shadowBlur = 3; g.shadowOffsetY = 1;
    g.fillStyle = kind === 'accent' ? C.accent : kind === 'dark' ? C.t1 : '#fff';
    g.beginPath(); g.roundRect(x - w / 2, y - h / 2, w, h, h / 2); g.fill(); g.restore();
    g.fillStyle = kind === 'light' ? C.t1 : '#fff'; g.textAlign = 'center'; g.fillText(label, x, y + 4.2);
  }

  function sensors(g, scr, cam, lot, p) {
    const f = dir(p.heading), r = right(f), frontD = 5.035 - 1.10;
    const obstacles = lot.slots.filter(s => s.occ).map(s => carOutline(s.c, s.occ.heading)).concat(lot.buildings.map(b => b.pts));
    const dist = (q, poly) => { let best = 1e9; for (let i = 0; i < poly.length; i++) { const a = poly[i], b = poly[(i + 1) % poly.length], e = [b[0] - a[0], b[1] - a[1]]; const t = Math.max(0, Math.min(1, ((q[0] - a[0]) * e[0] + (q[1] - a[1]) * e[1]) / (e[0] * e[0] + e[1] * e[1]))); best = Math.min(best, Math.hypot(q[0] - a[0] - e[0] * t, q[1] - a[1] - e[1] * t)); } return best; };
    for (const [end, side] of [[1, -.6], [1, 0], [1, .6], [-1, -.6], [-1, 0], [-1, .6]]) {
      const base = add(add(p.axle, f, end > 0 ? frontD + .05 : -1.15), r, side * .94 * .9);
      const d = Math.min(...obstacles.filter(o => o.some(q => Math.hypot(q[0] - p.center[0], q[1] - p.center[1]) < 9)).map(o => dist(base, o)), 1e9);
      if (d > 1.2) continue;
      const out = [f[0] * end * .32, f[1] * end * .32], A = scr(add(add(base, out), r, -.28)), B = scr(add(add(base, out), r, .28));
      g.strokeStyle = d < .4 ? C.near : d < .75 ? C.mid : C.far; g.lineWidth = .16 * cam.s; g.lineCap = 'round';
      g.beginPath(); g.moveTo(...A); g.lineTo(...B); g.stroke();
    }
  }

  function compass(g, w, top, sun, rot) {
    const r = 30, cx = w - 20 - r, cy = top + 20 + r;
    g.save(); g.shadowColor = 'rgba(0,0,0,.15)'; g.shadowBlur = 6; g.shadowOffsetY = 2; g.fillStyle = '#fff'; g.beginPath(); g.arc(cx, cy, r, 0, 7); g.fill(); g.restore();
    g.strokeStyle = C.divider; g.lineWidth = 1; g.beginPath(); g.arc(cx, cy, r - 7, 0, 7); g.stroke();
    const at = (deg, rr) => { const a = (deg + rot) * Math.PI / 180; return [cx + Math.sin(a) * rr, cy - Math.cos(a) * rr]; };
    const n = at(0, r - 7); g.font = '500 10px Roboto'; g.fillStyle = C.t2; g.textAlign = 'center'; g.fillText('N', n[0], n[1] + 3.5);
    if (sun.up) { const s = at(sun.az, r - 7); g.fillStyle = C.sun; g.beginPath(); g.arc(s[0], s[1], 6, 0, 7); g.fill(); g.font = '500 13px Roboto'; g.fillStyle = C.t1; g.fillText(Math.trunc(sun.el) + '°', cx, cy + 5); }
    else { g.font = '500 11px "Noto Sans KR"'; g.fillStyle = C.t2; g.fillText('밤', cx, cy + 4); }
  }

  // ---------- 화면 (activity_parking.xml)
  let DATA = null;
  async function main() {
    await Grandeur.load('');
    await loadArt();
    DATA = await (await fetch('data/parking.json')).json();
    render(q.get('lot') || 'mart', STATE, +(q.get('t') || 12));
    if (q.get('tools') === '1') toolbar();
    document.title = 'done';
  }

  // 확인용 조작 막대(tools=1): 화면 아래에. 캡처에는 나오지 않는다.
  let current = { lot: 'mart', state: 'overview', t: 12 }, playing = null;
  function toolbar() {
    const bar = el('div', 'devbar'); document.body.appendChild(bar);
    const lots = DATA.lots.map(l => `<button data-lot="${l.id}">${l.short}</button>`).join('');
    const states = [['overview', '둘러보기'], ['parking', '자동 주차 중'], ['done', '주차 완료']].map(([k, l]) => `<button data-state="${k}">${l}</button>`).join('');
    bar.innerHTML = `<div>${lots}</div><div>${states}</div><div><button data-play>재생</button><input type="range" min="0" max="1000" value="0" data-t style="width:320px"><span data-tl class="tnum"></span></div>`;
    const sync = () => {
      bar.querySelectorAll('[data-lot]').forEach(b => b.classList.toggle('on', b.dataset.lot === current.lot));
      bar.querySelectorAll('[data-state]').forEach(b => b.classList.toggle('on', b.dataset.state === current.state));
      const plan = planOf(DATA.lots.find(l => l.id === current.lot).scenario.plan);
      bar.querySelector('[data-t]').value = Math.round(current.t / plan.duration * 1000);
      bar.querySelector('[data-tl]').textContent = ` ${current.t.toFixed(1)} / ${plan.duration.toFixed(1)} 초`;
      bar.querySelector('[data-play]').textContent = playing ? '정지' : '재생';
    };
    bar.addEventListener('click', e => {
      const b = e.target.closest('button'); if (!b) return;
      if (b.dataset.lot) render(b.dataset.lot, current.state, current.t);
      if (b.dataset.state) render(current.lot, b.dataset.state, current.t);
      if ('play' in b.dataset) {
        if (playing) { cancelAnimationFrame(playing); playing = null; }
        else {
          const plan = planOf(DATA.lots.find(l => l.id === current.lot).scenario.plan);
          let last = performance.now(); if (current.t >= plan.duration) current.t = 0;
          const step = now => {
            const t = current.t + (now - last) / 1000 * 2; last = now;
            if (t >= plan.duration) { playing = null; render(current.lot, 'done', plan.duration); sync(); return; }
            render(current.lot, 'parking', t); sync(); playing = requestAnimationFrame(step);
          };
          playing = requestAnimationFrame(step);
        }
      }
      sync();
    });
    bar.querySelector('[data-t]').addEventListener('input', e => {
      const plan = planOf(DATA.lots.find(l => l.id === current.lot).scenario.plan);
      render(current.lot, 'parking', e.target.value / 1000 * plan.duration); sync();
    });
    sync();
  }

  function render(lotId, state, tIn) {
    STATE = state;
    const data = DATA;
    const lotIndex = Math.max(0, data.lots.findIndex(l => l.id === lotId));
    const lot = data.lots[lotIndex], sc = lot.scenario, plan = sc.plan ? planOf(sc.plan) : null;
    current = { lot: lot.id, state, t: tIn };
    const myPaint = q.get('paint') || 'T4A';
    const t = STATE === 'parking' ? Math.min(tIn, plan.duration) : 0;
    const root = document.getElementById('root');
    root.innerHTML = '';
    const scr = el('div', 'screen pk'); Object.assign(scr.style, { width: W + 'px', height: H + 'px' }); root.appendChild(scr);
    const panel = el('div', 'panel'); scr.appendChild(panel); scr.appendChild(el('div', 'vdivider'));
    panel.appendChild(el('div', 'head', `<div class="back">${ICON.back}</div><div class="title">${STATE === 'parking' ? '자동 주차' : '주차 모드'}</div><div class="clock tnum">${sc.clock}</div>`));
    panel.appendChild(el('div', 'sunline', sc.sunText));
    const pick = sc.picks[0];
    if (STATE === 'overview') {
      const grow = el('div', 'grow'); panel.appendChild(grow);
      const tabs = (labels, on, small) => `<div class="tabs ${small ? 'small' : ''}">` + labels.map((l, i) => `<span class="${i === on ? 'on' : ''}">${l}</span>`).join('') + '</div>';
      grow.innerHTML = `<div style="margin-top:14px">${tabs(data.lots.map(l => l.short), lotIndex)}</div>
        <div class="label" style="margin-top:14px">머무는 시간</div>${tabs(['30분', '1시간', '2시간', '4시간'], 2, true)}
        <div class="label" style="margin-top:10px">도착 시각</div>${tabs(['지금', '09:00', '12:00', '15:00'], 0, true)}
        <div class="picktitle" style="margin-top:16px">그늘이 오래 가는 자리</div>` +
        sc.picks.map((p, i) => `<div class="card ${i === 0 ? 'on' : ''}"><div class="row"><div class="rank">${p.rank}</div><div class="slotid">${p.id}</div><div class="small">${p.styleLabel}</div></div>
          <div class="headline ${p.shade ? 'shade' : ''}">${p.headline}</div><div class="reason">${p.reason}\n${p.detail}</div>${cellsHtml(p.cells)}</div>`).join('');
      panel.appendChild(el('div', 'primary', pick ? `${pick.id} · ${pick.styleLabel}로 자동 주차` : '빈자리가 없어요'));
      panel.appendChild(el('div', 'note', '화면 시뮬레이션이에요 · 실제 차량을 움직이지 않아요'));
    } else if (STATE === 'parking') {
      const now = plan.at(t), ph = plan.phaseIndex(t);
      panel.innerHTML += `<div class="big">자동 주차 중</div><div class="body t2" style="margin-top:2px">${pick.id} · ${pick.styleLabel}</div>
        <div class="gears">${['P', 'R', 'N', 'D'].map(x => `<span class="${x === now.gear ? 'on' : ''}">${x}</span>`).join('')}</div>
        <div class="stats"><div><div class="small">속도</div><div class="value tnum">${Math.round(now.v * 3.6)} km/h</div></div>
          <div><div class="small">남은 거리</div><div class="value tnum">${plan.remaining(t).toFixed(1)} m</div></div>
          <div style="flex:none;text-align:center">${wheel(now.steer)}<div class="small" style="margin-top:2px">${Math.abs(now.steer) < 1 ? '직진' : now.steer > 0 ? '오른쪽' : '왼쪽'}</div></div></div>
        <div style="margin-top:20px">${plan.phases.map((p, i) => `<div class="phase ${i < ph ? 'done' : i === ph ? 'now' : ''}"><i></i>${p.label}</div>`).join('')}</div>
        <div style="flex:1"></div><div class="progress"><i style="width:${(t / plan.duration * 100).toFixed(1)}%"></i></div>
        <div style="display:flex;gap:8px;margin-top:12px"><div class="second">일시정지</div><div class="second" style="color:#E5484D">취소</div></div>`;
      panel.style.display = 'flex';
    } else {
      panel.innerHTML += `<div class="big">주차 완료</div><div class="body t2" style="margin-top:2px">${pick.id} · ${pick.styleLabel} · ${sc.leave} 출차</div>
        <div class="card" style="margin-top:16px"><div class="body medium">${pick.headline}</div>${cellsHtml(pick.cells).replace('class="cells"', 'class="cells" style="height:10px"')}
          <div style="display:flex;margin-top:4px" class="small"><div style="flex:1">${sc.clock}</div><div>${sc.leave}</div></div></div>
        <div class="picktitle">내리기 전에</div>${sc.tips.map(x => `<div class="tip">${TIP_ICON[x.kind]}<div><div>${x.title}</div><div class="small">${x.detail}</div></div></div>`).join('')}
        <div style="flex:1"></div><div style="display:flex;gap:8px"><div class="second">다른 자리 보기</div><div class="primary" style="flex:1;margin-top:0">완료</div></div>`;
    }
    const map = el('div', 'map'); scr.appendChild(map);
    const canvas = el('canvas'); map.appendChild(canvas);
    let insets = { top: 0, bottom: 0, left: 0 };
    if (STATE !== 'parking') {
      const chip = el('div', 'lotchip', `<div class="medium" style="font-size:16px">${lot.name}</div><div class="small" style="margin-top:1px">${lot.place} · 빈자리 ${lot.free}</div>
        <div class="legend">${[['rgba(245,165,36,.4)', '햇빛 드는 빈자리'], ['rgba(62,106,225,.34)', '추천'], ['rgba(30,158,90,.3)', '전기차 충전']].map(([c, l]) => `<i style="background:${c}"></i><span>${l}</span>`).join('')}</div>`);
      map.appendChild(chip); insets.left = chip.offsetLeft + chip.offsetWidth;
    }
    if (STATE === 'overview') {
      const cells = pick ? pick.cells : [];
      const sb = el('div', 'scrub', `<div><div class="small">그림자 미리보기</div><div class="medium tnum" style="font-size:18px">${sc.clock}</div></div>
        <div class="small" style="margin-left:18px">${sc.clock}&nbsp;&nbsp;</div><div class="track"></div><div class="small">&nbsp;&nbsp;${sc.leave}</div>`);
      map.appendChild(sb);
      const tr = sb.querySelector('.track'); tr.innerHTML = `<div style="position:absolute;left:12px;right:12px;top:17px;height:6px;border-radius:3px;background:#E3E6EA;display:flex;overflow:hidden">${cells.map(v => `<i style="flex:1;background:${v == null ? 'transparent' : v < .15 ? 'rgba(30,158,90,.47)' : `rgba(245,165,36,${Math.min(1, (110 + 145 * v) / 255)})`}"></i>`).join('')}</div>
        <div style="position:absolute;left:1px;top:9px;width:22px;height:22px;border-radius:50%;background:#fff;box-shadow:0 1px 4px rgba(0,0,0,.25)"><i style="position:absolute;left:7px;top:7px;width:8px;height:8px;border-radius:50%;background:${C.accent}"></i></div>`;
      insets.bottom = map.clientHeight - sb.offsetTop;
    }
    if (STATE === 'parking') { map.appendChild(el('div', 'phasechip', plan.phases[plan.phaseIndex(t)].label)); insets.top = 70; }
    drawLot(canvas, lot, sc, plan, STATE, t, myPaint, insets);
  }

  function wheel(steer) {
    const rot = Math.max(-540, Math.min(540, steer * 14));
    return `<svg width="40" height="40" viewBox="0 0 40 40" style="transform:rotate(${rot}deg)"><g fill="none" stroke="#15181D" stroke-linecap="round"><circle cx="20" cy="20" r="17" stroke-width="3.2"/><circle cx="20" cy="20" r="4.8" stroke-width="2.6"/><path d="M15.2 20H3M24.8 20H37M20 24.8V37" stroke-width="2.6"/></g><path d="M20 2v5" stroke="#3E6AE1" stroke-width="3.2" stroke-linecap="round"/></svg>`;
  }

  main().catch(err => { document.body.insertAdjacentHTML('beforeend', `<pre style="position:fixed;left:8px;bottom:8px;color:#c00">${err.stack || err}</pre>`); document.title = 'error'; });
})();
