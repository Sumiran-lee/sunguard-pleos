// 앱 GrandeurView.Renderer 를 WebGL1 로 그대로 옮긴 것. 셰이더·메시·재질 값은 data/ (WebPreviewExportTest 출력)에서 읽는다.
// 카메라 식(CameraRig.rig)과 행렬(Mat4)만 JS로 옮겼고, 내보낸 리그와 같은지 check() 가 확인한다.
(function () {
  'use strict';
  const FLOOR = 20, SHADOW = 21, SKY = 22, TUNNEL = 23, CITY = 24, CITY_PERIOD = 264;
  const data = { ready: null };

  async function load(base, vehicle) {
    if (data.ready) return data.ready;
    data.ready = (async () => {
      // ?vehicle=santafe: 싼타페(촬영용) 메시·장면은 data/santafe/ 에 있다. 셰이더는 같다.
      const dir = base + ((vehicle || new URLSearchParams(location.search).get('vehicle')) === 'santafe' ? 'data/santafe/' : 'data/');
      const [index, scenes, vert, frag, bin, post] = await Promise.all([
        fetch(dir + 'model.json').then(r => r.json()),
        fetch(dir + 'scenes.json').then(r => r.json()),
        fetch(base + 'data/grandeur.vert').then(r => r.text()),
        fetch(base + 'data/grandeur.frag').then(r => r.text()),
        fetch(dir + 'model.bin').then(r => r.arrayBuffer()),
        fetch(base + 'data/post.json').then(r => r.ok ? r.json() : null).catch(() => null),
      ]);
      data.index = index; data.scenes = scenes; data.vert = vert; data.frag = frag; data.post = post;
      data.floats = new Float32Array(bin);
      return data;
    })();
    return data.ready;
  }

  // ---- Mat4 (열 우선, android.opengl.Matrix 와 같은 배치)
  const sub = (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
  const add = (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
  const mul = (a, k) => [a[0] * k, a[1] * k, a[2] * k];
  const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
  const cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
  const norm = a => mul(a, 1 / Math.hypot(a[0], a[1], a[2]));
  function identity() { const m = new Float32Array(16); m[0] = m[5] = m[10] = m[15] = 1; return m; }
  function multiply(a, b) {
    const o = new Float32Array(16);
    for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) {
      let s = 0; for (let k = 0; k < 4; k++) s += a[k * 4 + r] * b[c * 4 + k]; o[c * 4 + r] = s;
    }
    return o;
  }
  function lookAt(eye, target, up) {
    const f = norm(sub(target, eye)), s = norm(cross(f, up)), u = cross(s, f), m = identity();
    m[0] = s[0]; m[4] = s[1]; m[8] = s[2];
    m[1] = u[0]; m[5] = u[1]; m[9] = u[2];
    m[2] = -f[0]; m[6] = -f[1]; m[10] = -f[2];
    m[12] = -dot(s, eye); m[13] = -dot(u, eye); m[14] = dot(f, eye);
    return m;
  }
  function perspective(fov, aspect, near, far) {
    const f = 1 / Math.tan(fov * Math.PI / 360), m = new Float32Array(16);
    m[0] = f / aspect; m[5] = f; m[10] = (far + near) / (near - far); m[11] = -1; m[14] = 2 * far * near / (near - far);
    return m;
  }
  function rotateYAbout(c, angle) {
    const m = identity(), co = Math.cos(angle), si = Math.sin(angle);
    m[0] = co; m[8] = si; m[2] = -si; m[10] = co;
    m[12] = c[0] - (co * c[0] + si * c[2]);
    m[14] = c[2] - (-si * c[0] + co * c[2]);
    return m;
  }

  /** CameraRig.frame: NDC [-1,1] 을 여백을 뺀 영역으로 옮기는 클립 공간 행렬. */
  function frame(L, T, R, B) {
    const m = identity();
    m[0] = 1 - L - R; m[5] = 1 - T - B; m[12] = L - R; m[13] = B - T;
    return m;
  }

  // 카메라별로 이 화면비보다 좁으면 물러선다(차 전체가 들어오게)
  const FIT = { EXTERIOR: 1.75, CABIN: 1.8, CHASE: 1.45, NAVIGATION: 1.45, TOP: 0.44 };

  // ---- CameraRig.rig
  function rig(camera, orbit, road, aspect, pitch = 0, zoom = 1, lift = 0) {
    let target = [-0.05, 0, 0.62], up = [0, 0, 1], fov = 32, eye;
    const around = (az, r, h, t) => { const a = az * Math.PI / 180; return [t[0] + r * Math.cos(a), t[1] + r * Math.sin(a), h]; };
    switch (camera) {
      case 'EXTERIOR': fov = 25; eye = around(34 + orbit, 8.4, 1.95, target); break;
      case 'CHASE': { target = [0.9, 0, 0.7]; const az=(158+orbit)*Math.PI/180, el=Math.max(1.5,Math.min(78,15.46+pitch))*Math.PI/180, R=9.753;
        eye=[target[0]+R*Math.cos(el)*Math.cos(az), target[1]+R*Math.cos(el)*Math.sin(az), Math.max(.22, target[2]+R*Math.sin(el))]; break; }
      case 'REAR_SEAT': target = [1.2, 0, 1.10]; fov = 70; eye = [-0.93, 0, 1.14]; break;
      case 'CABIN': {
        fov = 27; target = [-0.15, 0, 0.55]; const base = sub([-3.9,5.3,7.4],target), r=Math.hypot(...base);
        const az=Math.atan2(base[1],base[0])+orbit*Math.PI/180, el=Math.max(12,Math.min(82,Math.atan2(base[2],Math.hypot(base[0],base[1]))*180/Math.PI+pitch))*Math.PI/180;
        eye=add(target,[r*Math.cos(el)*Math.cos(az),r*Math.cos(el)*Math.sin(az),r*Math.sin(el)]);break;
      }
      case 'LOUNGE': { // 실내 거울: CameraRig.kt 와 같다. 확대 1→1.9 에서 앞좌석→뒷좌석으로 이동
        const t=Math.max(0,Math.min(1,(zoom-1)/.9)), s=t*t*(3-2*t), lerp=(a,b)=>a.map((v,k)=>v+(b[k]-v)*s);
        fov = zoom<1 ? 80/Math.max(.7,zoom) : 80+(62-80)*s; target=lerp([-.8,0,.82],[-1.6,0,.98]); eye=lerp([.4,0,1.25],[-.25,0,1.16]); break;
      }
      case 'WINDSHIELD': { fov=34; target=[-.35,0,.92]; const az=Math.max(-55,Math.min(55,orbit))*Math.PI/180, el=Math.max(4,Math.min(40,17+pitch))*Math.PI/180;
        eye=add(target,[3.5*Math.cos(el)*Math.cos(az),3.5*Math.cos(el)*Math.sin(az),3.5*Math.sin(el)]); break; }
      case 'TOP': up = [1, 0, 0]; fov = 36; target = [-0.1, 0, 0.6]; eye = [-0.1, 0, 8.6]; break;
      case 'NAVIGATION': target = [0.2, 0, 0.55]; eye = [-7, 0, 3.6]; break;
      case 'DRIVER': target = [1.3, -0.10, 1.00]; fov = 74; eye = [0.02, 0.37, 1.17]; break;
    }
    { // CameraRig.kt: 싼타페는 실내 카메라를 실내를 올린 만큼, 바깥은 0.6배
      const l = ['DRIVER','LOUNGE','WINDSHIELD','REAR_SEAT'].includes(camera) ? lift : camera === 'TOP' ? 0 : lift * .6;
      if (l) { eye = add(eye, [0, 0, l]); target = add(target, [0, 0, l]); } }
    if(camera==='DRIVER'||camera==='LOUNGE'||camera==='REAR_SEAT') {
      const d=sub(target,eye), r=Math.hypot(...d), az=Math.atan2(d[1],d[0])+Math.max(-110,Math.min(110,orbit))*(camera==='LOUNGE'?-1:1)*Math.PI/180;
      const el=Math.max(-55,Math.min(78,Math.atan2(d[2],Math.hypot(d[0],d[1]))*180/Math.PI+pitch))*Math.PI/180;
      target=add(eye,[r*Math.cos(el)*Math.cos(az),r*Math.cos(el)*Math.sin(az),r*Math.sin(el)]);
    }
    if(camera!=='LOUNGE') fov=Math.max(14,Math.min(100,fov/Math.max(.7,Math.min(1.9,zoom))));
    const fit = FIT[camera] || 0;
    if (aspect < fit) eye = add(target, mul(sub(eye, target), fit / aspect));
    return { eye, target, up, fov, near: 0.035, far: road ? 320 : 120, mirror: camera === 'LOUNGE' };
  }

  /** 내보낸(코틀린) 리그와 JS 리그가 같은지. 다르면 메시지 목록. */
  function check() {
    const bad = [];
    for (const [name, s] of Object.entries(data.scenes)) {
      for (const [aspect, r] of Object.entries(s.rigs)) {
        const j = rig(s.camera, 0, s.road, parseFloat(aspect), 0, 1, s.lift || 0);
        const d = Math.max(...[0, 1, 2].map(k => Math.abs(j.eye[k] - r.eye[k])), ...[0, 1, 2].map(k => Math.abs(j.target[k] - r.target[k])), Math.abs(j.fov - r.fov), Math.abs(j.far - r.far));
        if (d > 1e-3) bad.push(`${name}@${aspect}: ${d}`);
      }
    }
    return bad;
  }

  // ---- 렌더러
  class View {
    /**
     * @param canvas 캔버스
     * @param opts {scene: 장면 이름, orbit, distance, screen: 이미지/캔버스(17인치), cluster: 캔버스(9.9인치)}
     */
    constructor(canvas, opts) {
      this.canvas = canvas;
      canvas.grandeurView = this;
      this.opts = Object.assign({ orbit: 0, distance: 0 }, opts);
      const s = data.scenes[this.opts.scene];
      if (!s) throw new Error('장면 없음: ' + this.opts.scene);
      const gl = canvas.getContext('webgl', { stencil: true, antialias: true, alpha: true, premultipliedAlpha: true, preserveDrawingBuffer: true });
      if (!gl) throw new Error('WebGL 없음');
      this.gl = gl;
      this.stencil = (gl.getContextAttributes().stencil === true);
      this.program = link(gl, data.vert, data.frag);
      this.post = data.post && this.opts.lens !== false ? new Post(gl, data.post) : null;
      if (this.post && !this.post.ok) this.post = null;
      this.loc = {};
      this.attr = {};
      for (const a of ['aPosition', 'aNormal', 'aUv', 'aAo']) this.attr[a] = gl.getAttribLocation(this.program, a);
      const parts = data.index.parts;
      this.buffers = parts.map(p => {
        const b = gl.createBuffer();
        gl.bindBuffer(gl.ARRAY_BUFFER, b);
        gl.bufferData(gl.ARRAY_BUFFER, data.floats.subarray(p.offset, p.offset + p.count * data.index.stride), gl.STATIC_DRAW);
        return b;
      });
      this.textures = [0, 1].map(() => {
        const t = gl.createTexture();
        gl.bindTexture(gl.TEXTURE_2D, t);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, 1, 1, 0, gl.RGBA, gl.UNSIGNED_BYTE, new Uint8Array([11, 13, 16, 255]));
        return t;
      });
      // GLUtils.texImage2D 는 비트맵 첫 줄을 텍스처 v=0 에 둔다. 브라우저도 기본(뒤집지 않음)이 같다.
      gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
      if (this.opts.screen) this.upload(this.opts.screen, false);
      if (this.opts.cluster) this.upload(this.opts.cluster, true);
    }
    interactive(onChange) {
      const c=this.canvas, pointers=new Map(); let x=0,y=0,pinch=0;
      c.style.touchAction='none';
      const move=()=>{this.draw();onChange?.();};
      c.addEventListener('pointerdown',e=>{c.setPointerCapture(e.pointerId);pointers.set(e.pointerId,[e.clientX,e.clientY]);x=e.clientX;y=e.clientY;pinch=0;if(pointers.size===2){const p=[...pointers.values()];pinch=Math.hypot(p[0][0]-p[1][0],p[0][1]-p[1][1]);}});
      c.addEventListener('pointermove',e=>{
        if(!pointers.has(e.pointerId))return; pointers.set(e.pointerId,[e.clientX,e.clientY]);
        if(pointers.size===2){const p=[...pointers.values()],d=Math.hypot(p[0][0]-p[1][0],p[0][1]-p[1][1]);if(pinch)this.opts.zoom=Math.max(.7,Math.min(1.9,(this.opts.zoom||1)*d/pinch));pinch=d;move();}
        else {const camera=data.scenes[this.opts.scene].camera,inside=camera==='DRIVER'||camera==='LOUNGE'||camera==='REAR_SEAT';if(camera!=='TOP'){
          // CameraMotion.kt 와 같다: 실내는 잡아 끌기(화각/화면높이), 외관은 차를 잡고 돌리기.
          const dx=e.clientX-x,dy=e.clientY-y;
          if(inside){const k=((camera==='LOUNGE'?80:camera==='REAR_SEAT'?70:74)/Math.max(.7,Math.min(1.9,this.opts.zoom||1)))/Math.max(1,c.clientHeight);
            this.opts.orbit=Math.max(-110,Math.min(110,(this.opts.orbit||0)+dx*k));this.opts.pitch=Math.max(-45,Math.min(65,(this.opts.pitch||0)+dy*k));}
          else if(camera==='WINDSHIELD'){this.opts.orbit=Math.max(-55,Math.min(55,(this.opts.orbit||0)-dx*.2));this.opts.pitch=Math.max(-13,Math.min(23,(this.opts.pitch||0)+dy*.15));}
          else{const yaw=(this.opts.orbit||0)-dx*.25;this.opts.orbit=((yaw+540)%360)-180;const lim=camera==='CHASE'?[-14,60]:[-28,35];this.opts.pitch=Math.max(lim[0],Math.min(lim[1],(this.opts.pitch||0)+dy*.2));}
          move();}}
        x=e.clientX;y=e.clientY;
      });
      for(const event of ['pointerup','pointercancel'])c.addEventListener(event,e=>{pointers.delete(e.pointerId);pinch=0;});
      c.addEventListener('wheel',e=>{e.preventDefault();this.opts.zoom=Math.max(.7,Math.min(1.9,(this.opts.zoom||1)*Math.exp(-e.deltaY*.002)));move();},{passive:false});
    }
    u(name) { if (!(name in this.loc)) this.loc[name] = this.gl.getUniformLocation(this.program, name); return this.loc[name]; }
    set(name, v) {
      const gl = this.gl, l = this.u(name);
      if (l === null) return;
      if (typeof v === 'number') gl.uniform1f(l, v);
      else if (v.length === 3) gl.uniform3f(l, v[0], v[1], v[2]);
      else if (v.length === 4) gl.uniform4f(l, v[0], v[1], v[2], v[3]);
    }
    upload(source, cluster) {
      const gl = this.gl;
      gl.bindTexture(gl.TEXTURE_2D, this.textures[cluster ? 1 : 0]);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, source);
    }
    resize() {
      const dpr = Math.min(window.devicePixelRatio || 1, 2);
      const w = Math.max(1, Math.round(this.canvas.clientWidth * dpr)), h = Math.max(1, Math.round(this.canvas.clientHeight * dpr));
      if (this.canvas.width !== w || this.canvas.height !== h) { this.canvas.width = w; this.canvas.height = h; }
      return [w, h];
    }
    insetFractions() {
      const i = this.opts.inset; if (!i) return [0, 0, 0, 0];
      const cw = this.canvas.clientWidth || 1, ch = this.canvas.clientHeight || 1;
      return [i[0] / cw, i[1] / ch, i[2] / cw, i[3] / ch];
    }
    wheel(i) {
      const name = data.index.parts[i].name;
      if (!name.startsWith('wheel:')) return identity();
      const c = data.index.wheels[name.substring(0, name.lastIndexOf(':'))];
      const turns = this.opts.distance / data.index.wheelRadius;
      return rotateYAbout(c, turns % (2 * Math.PI));
    }
    bind(i, transform) {
      const gl = this.gl, stride = data.index.stride * 4;
      gl.uniformMatrix4fv(this.u('uModel'), false, transform);
      gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers[i]);
      gl.vertexAttribPointer(this.attr.aPosition, 3, gl.FLOAT, false, stride, 0);
      gl.vertexAttribPointer(this.attr.aNormal, 3, gl.FLOAT, false, stride, 12);
      gl.vertexAttribPointer(this.attr.aUv, 2, gl.FLOAT, false, stride, 24);
      gl.vertexAttribPointer(this.attr.aAo, 2, gl.FLOAT, false, stride, data.index.ao * 4);
    }
    /** GrandeurView.Renderer.draw 와 같은 순서. */
    draw() {
      const gl = this.gl, s = data.scenes[this.opts.scene], parts = data.index.parts;
      const [w, h] = this.resize();
      const toPost = !!this.post;
      gl.viewport(0, 0, w, h);
      if (s.transparent) gl.clearColor(0, 0, 0, 0); else gl.clearColor(s.backdrop[0], s.backdrop[1], s.backdrop[2], 1);
      gl.clearStencil(0);
      gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT | gl.STENCIL_BUFFER_BIT);
      gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); gl.disable(gl.CULL_FACE);
      gl.useProgram(this.program);
      const aspect = w / h;
      const [L, T, R, B] = this.insetFractions();
      const free = aspect * (1 - L - R) / (1 - T - B);
      const r = this.opts.rig || rig(s.camera, this.opts.orbit, s.road, free, this.opts.pitch || 0, this.opts.zoom || 1, s.lift || 0);
      this.eye = r.eye; this.rigNow = r;
      this.vp = multiply(frame(L, T, R, B), multiply((p => { if (r.mirror) p[0] = -p[0]; return p; })(perspective(r.fov, free, r.near, r.far)), lookAt(r.eye, r.target, r.up)));
      gl.uniformMatrix4fv(this.u('uVp'), false, this.vp);
      this.set('uEye', r.eye);
      for (const [k, v] of Object.entries(s.globals)) this.set(k, v);
      this.set('uTravel', this.opts.distance % 11000);
      gl.uniform1i(this.u('uScreen'), 0);
      this.set('uFlat', 0);
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, this.textures[0]);
      for (const a of Object.values(this.attr)) gl.enableVertexAttribArray(a);
      gl.disable(gl.BLEND); gl.depthMask(true);
      const id = identity();
      if (!s.transparent && s.road) {
        gl.depthMask(false); this.set('uKind', SKY); this.bind(data.index.sky, id);
        gl.drawArrays(gl.TRIANGLES, 0, parts[data.index.sky].count); gl.depthMask(true);
      }
      if (!s.transparent) {
        this.set('uKind', FLOOR); this.bind(data.index.floor, id);
        gl.drawArrays(gl.TRIANGLES, 0, parts[data.index.floor].count);
      }
      // 촬영용 도심(CityScene.kt): 한 주기 건물 줄을 앞뒤로 옮겨 세 번
      const cityOn = !s.transparent && s.road && s.city && !s.tunnel && data.index.city !== undefined;
      const cityAt = () => { const b = -((this.opts.distance || 0) % CITY_PERIOD); return [b - CITY_PERIOD, b, b + CITY_PERIOD].map(o => { const m = identity(); m[12] = o; return m; }); };
      if (cityOn) { this.set('uKind', CITY); for (const m of cityAt()) { this.bind(data.index.city, m); gl.drawArrays(gl.TRIANGLES, 0, parts[data.index.city].count); } }
      if (this.stencil && s.groundShadow) {
        gl.enable(gl.STENCIL_TEST);
        gl.stencilFunc(gl.EQUAL, 0, 0xFF);
        gl.stencilOp(gl.KEEP, gl.KEEP, gl.INCR);
        gl.enable(gl.BLEND);
        gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
        gl.depthMask(false);
        this.set('uFlat', 1); this.set('uKind', SHADOW);
        if (cityOn) for (const m of cityAt()) { this.bind(data.index.city, m); gl.drawArrays(gl.TRIANGLES, 0, parts[data.index.city].count); }
        for (const i of s.shadow) { this.bind(i, this.wheel(i)); gl.drawArrays(gl.TRIANGLES, 0, parts[i].count); }
        this.set('uFlat', 0);
        gl.depthMask(true); gl.disable(gl.BLEND); gl.disable(gl.STENCIL_TEST);
      }
      if (!s.transparent && s.road && s.tunnel) {
        this.set('uKind', TUNNEL); this.bind(data.index.tunnel,id); gl.drawArrays(gl.TRIANGLES,0,parts[data.index.tunnel].count);
      }
      const opaque = s.parts.filter(p => p.visible !== false && p.alpha >= 0.99), clear = s.parts.filter(p => p.visible !== false && p.alpha < 0.99);
      for (const p of opaque) this.drawPart(p);
      gl.enable(gl.BLEND);
      gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
      gl.depthMask(false);
      const d2 = p => { const c = parts[p.i].center; return (c[0] - r.eye[0]) ** 2 + (c[1] - r.eye[1]) ** 2 + (c[2] - r.eye[2]) ** 2; };
      // 거의 불투명한 부품은 깊이를 남긴다(GrandeurView 와 같다): 해 눈부심·심도가 그 뒤를 보지 않게
      clear.sort((a, b) => d2(b) - d2(a)).forEach(p => { gl.depthMask(p.alpha >= 0.9); this.drawPart(p); });
      gl.depthMask(true); gl.disable(gl.BLEND);
      if (toPost) {
        const pp = s.post, on = pp.strength > 0 ? sunScreen(this.vp, pp.sun, r.far) : null;
        const focus = pp.focus > 0 ? pp.focus : Math.hypot(r.target[0] - r.eye[0], r.target[1] - r.eye[1], r.target[2] - r.eye[2]);
        const stride = data.index.stride * 4;
        this.post.finish(w, h, r.far, D => {
          gl.uniformMatrix4fv(D.u('uVp'), false, this.vp);
          const one = (i, m) => { gl.uniformMatrix4fv(D.u('uModel'), false, m); gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers[i]); gl.vertexAttribPointer(D.aPos, 3, gl.FLOAT, false, stride, 0); gl.drawArrays(gl.TRIANGLES, 0, parts[i].count); };
          if (!s.transparent) one(data.index.floor, id);
          if (!s.transparent && s.road && s.tunnel) one(data.index.tunnel, id);
          if (cityOn) for (const m of cityAt()) one(data.index.city, m);
          for (const p of s.parts) if (p.visible !== false && p.alpha >= 0.9) one(p.i, this.wheel(p.i));
        }, pp, on, focus, !s.transparent);
        // 다시 장면 프로그램을 쓰도록(다음 draw 에서 uniform 캐시가 맞게)
        gl.useProgram(this.program);
      }
      const err = gl.getError();
      if (err) console.warn('GL error', err);
    }
    drawPart(p) {
      const gl = this.gl, part = data.index.parts[p.i];
      gl.bindTexture(gl.TEXTURE_2D, this.textures[part.name === 'cluster' ? 1 : 0]);
      for (const [k, v] of Object.entries(p.u)) this.set(k, v);
      const tex = (part.name === 'screen' && this.opts.screen) || (part.name === 'cluster' && this.opts.cluster) ? 1 : 0;
      this.set('uTex', tex);
      this.set('uCenter', part.center);
      this.bind(p.i, this.wheel(p.i));
      gl.drawArrays(gl.TRIANGLES, 0, part.count);
    }
    /** 차량 좌표 점 → 캔버스 CSS 픽셀(오버레이용). */
    project(x, y, z) {
      const m = this.vp; if (!m) return null;
      const cx = m[0] * x + m[4] * y + m[8] * z + m[12], cy = m[1] * x + m[5] * y + m[9] * z + m[13], cw = m[3] * x + m[7] * y + m[11] * z + m[15];
      if (cw <= 0) return null;
      return [(cx / cw * 0.5 + 0.5) * this.canvas.clientWidth, (0.5 - cy / cw * 0.5) * this.canvas.clientHeight];
    }
  }

  /** PostFx.sunScreen 과 같다. */
  function sunScreen(m, p, far) {
    const c = [0, 1, 2, 3].map(r => m[r] * p[0] + m[4 + r] * p[1] + m[8 + r] * p[2] + m[12 + r] * p[3]);
    if (c[3] <= 1e-4) return null;
    return [c[0] / c[3] * .5 + .5, c[1] / c[3] * .5 + .5, p[3] === 0 ? 1 : Math.max(0, Math.min(1, c[3] / far))];
  }

  /** ui/PostPipeline.kt 와 같은 순서: 장면(MSAA 캔버스) 색 복사 → 1/2 깊이 패스 → 밝은 부분 1/4 → 빛줄기 → 블룸 2회 → 합성. */
  class Post {
    constructor(gl, src) {
      this.gl = gl; this.src = src; this.ok = true;
      this.progs = {};
      for (const k of ['bright', 'blur', 'rays', 'composite']) {
        const p = link(gl, src.quad, src[k]);
        this.progs[k] = { p, loc: {}, aPos: gl.getAttribLocation(p, 'aPos') };
      }
      const dp = link(gl, src.depthVert, src.depthFrag), dl = {};
      this.depth = { p: dp, aPos: gl.getAttribLocation(dp, 'aPosition'), u: n => (n in dl) ? dl[n] : (dl[n] = gl.getUniformLocation(dp, n)) };
      this.quad = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, this.quad);
      gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
      this.w = 0; this.h = 0;
    }
    alloc(w, h) {
      const gl = this.gl;
      if (this.tex) { this.tex.forEach(t => gl.deleteTexture(t)); this.fbo.forEach(f => gl.deleteFramebuffer(f)); gl.deleteRenderbuffer(this.rb); }
      this.w = w; this.h = h;
      const dw = Math.max(1, w >> 1), dh = Math.max(1, h >> 1), qw = Math.max(1, w >> 2), qh = Math.max(1, h >> 2);
      const mk = (tw, th, filter) => {
        const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, filter); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, filter);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, tw, th, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
        return t;
      };
      this.tex = [mk(w, h, gl.LINEAR), mk(dw, dh, gl.NEAREST), mk(qw, qh, gl.LINEAR), mk(qw, qh, gl.LINEAR), mk(qw, qh, gl.LINEAR)];
      this.rb = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, this.rb); gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT16, dw, dh);
      this.fbo = [0, 1, 2, 3].map(() => gl.createFramebuffer());
      gl.bindFramebuffer(gl.FRAMEBUFFER, this.fbo[0]);
      gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, this.tex[1], 0);
      gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, this.rb);
      [[1, 2], [2, 3], [3, 4]].forEach(([f, t]) => { gl.bindFramebuffer(gl.FRAMEBUFFER, this.fbo[f]); gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, this.tex[t], 0); });
      gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    }
    run(name, fb, w, h, setup) {
      const gl = this.gl, P = this.progs[name];
      gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.viewport(0, 0, w, h);
      gl.useProgram(P.p);
      let unit = 0;
      const u = n => (n in P.loc) ? P.loc[n] : (P.loc[n] = gl.getUniformLocation(P.p, n));
      const api = {
        tex: (n, t) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, t); gl.uniform1i(u(n), unit); unit++; },
        f: (n, ...v) => { const l = u(n); if (l === null) return; [, gl.uniform1f, gl.uniform2f, gl.uniform3f, gl.uniform4f][v.length].call(gl, l, ...v); },
      };
      setup(api);
      gl.bindBuffer(gl.ARRAY_BUFFER, this.quad);
      gl.enableVertexAttribArray(P.aPos);
      gl.vertexAttribPointer(P.aPos, 2, gl.FLOAT, false, 8, 0);
      gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
      gl.disableVertexAttribArray(P.aPos);
    }
    finish(width, height, far, drawDepth, p, sunPos, focus, opaque) {
      const gl = this.gl;
      if (width !== this.w || height !== this.h) this.alloc(width, height);
      const w = this.w, h = this.h, dw = Math.max(1, w >> 1), dh = Math.max(1, h >> 1), qw = Math.max(1, w >> 2), qh = Math.max(1, h >> 2), T = this.tex, F = this.fbo;
      for (let i = 0; i < 8; i++) gl.disableVertexAttribArray(i);
      // 장면 색 복사(WebGL 은 안티앨리어싱 캔버스를 풀어서 복사한다)
      gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, T[0]); gl.copyTexSubImage2D(gl.TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
      // 깊이 패스
      gl.bindFramebuffer(gl.FRAMEBUFFER, F[0]); gl.viewport(0, 0, dw, dh);
      gl.clearColor(1, 1, 1, 1); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
      gl.enable(gl.DEPTH_TEST); gl.depthMask(true); gl.disable(gl.BLEND); gl.disable(gl.STENCIL_TEST);
      const D = this.depth; gl.useProgram(D.p); gl.uniform1f(D.u('uFar'), far);
      gl.enableVertexAttribArray(D.aPos); drawDepth(D); gl.disableVertexAttribArray(D.aPos);
      const sun = sunPos || [-10, -10, 1], on = sunPos ? p.strength : 0, aspect = w / h;
      gl.disable(gl.DEPTH_TEST); gl.depthMask(false);
      this.run('bright', F[1], qw, qh, a => { a.tex('uColor', T[0]); a.tex('uDepth', T[1]); a.f('uTexel', 1 / w, 1 / h); a.f('uSunPos', ...sun); a.f('uSunOn', on); a.f('uAspect', aspect); });
      this.run('rays', F[3], qw, qh, a => { a.tex('uSrc', T[2]); a.f('uSunPos', ...sun); });
      for (let k = 0; k < 2; k++) {
        this.run('blur', F[2], qw, qh, a => { a.tex('uSrc', T[2]); a.f('uStep', (1.6 + k) / qw, 0); });
        this.run('blur', F[1], qw, qh, a => { a.tex('uSrc', T[3]); a.f('uStep', 0, (1.6 + k) / qh); });
      }
      this.run('composite', null, w, h, a => {
        a.tex('uColor', T[0]); a.tex('uDepth', T[1]); a.tex('uBloom', T[2]); a.tex('uRays', T[4]);
        a.f('uTexel', 1 / w, 1 / h); a.f('uAspect', aspect); a.f('uClip', 0, far); a.f('uFocus', focus);
        a.f('uDof', p.tol, p.aperture, this.src.maxBlur, p.near); a.f('uSunPos', ...sun); a.f('uSunOn', on);
        a.f('uBloomK', p.bloom); a.f('uVignette', p.vignette); a.f('uOpaque', opaque ? 1 : 0); a.f('uWarm', p.warm || 0);
      });
      gl.activeTexture(gl.TEXTURE0); gl.depthMask(true); gl.enable(gl.DEPTH_TEST);
    }
  }

  function link(gl, vs, fs) {
    const compile = (type, src) => {
      const sh = gl.createShader(type); gl.shaderSource(sh, src); gl.compileShader(sh);
      if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) throw new Error('셰이더 컴파일 실패: ' + gl.getShaderInfoLog(sh));
      return sh;
    };
    const p = gl.createProgram();
    gl.attachShader(p, compile(gl.VERTEX_SHADER, vs));
    gl.attachShader(p, compile(gl.FRAGMENT_SHADER, fs));
    gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error('링크 실패: ' + gl.getProgramInfoLog(p));
    return p;
  }

  window.Grandeur = { load, View, check, rig, get data() { return data; } };
})();
