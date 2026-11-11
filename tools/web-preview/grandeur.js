// 앱 GrandeurView.Renderer 를 WebGL1 로 그대로 옮긴 것. 셰이더·메시·재질 값은 data/ (WebPreviewExportTest 출력)에서 읽는다.
// 카메라 식(CameraRig.rig)과 행렬(Mat4)만 JS로 옮겼고, 내보낸 리그와 같은지 check() 가 확인한다.
(function () {
  'use strict';
  const FLOOR = 20, SHADOW = 21, SKY = 22;
  const data = { ready: null };

  async function load(base) {
    if (data.ready) return data.ready;
    data.ready = (async () => {
      const [index, scenes, vert, frag, bin] = await Promise.all([
        fetch(base + 'data/model.json').then(r => r.json()),
        fetch(base + 'data/scenes.json').then(r => r.json()),
        fetch(base + 'data/grandeur.vert').then(r => r.text()),
        fetch(base + 'data/grandeur.frag').then(r => r.text()),
        fetch(base + 'data/model.bin').then(r => r.arrayBuffer()),
      ]);
      data.index = index; data.scenes = scenes; data.vert = vert; data.frag = frag;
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
  function rig(camera, orbit, road, aspect) {
    let target = [-0.05, 0, 0.62], up = [0, 0, 1], fov = 32, eye;
    const around = (az, r, h, t) => { const a = az * Math.PI / 180; return [t[0] + r * Math.cos(a), t[1] + r * Math.sin(a), h]; };
    switch (camera) {
      case 'EXTERIOR': fov = 25; eye = around(36 + orbit, 9.2, 2.15, target); break;
      case 'CHASE': target = [0.9, 0, 0.7]; eye = around(158 + orbit, 9.4, 3.3, target); break;
      case 'CABIN': fov = 27; target = [-0.15, 0, 0.55]; eye = [-4.6, 5, 7]; break;
      case 'TOP': up = [1, 0, 0]; fov = 36; target = [-0.1, 0, 0.6]; eye = [-0.1, 0, 8.6]; break;
      case 'NAVIGATION': target = [0.2, 0, 0.55]; eye = [-7, 0, 3.6]; break;
      case 'DRIVER': target = [1.3, -0.12, 0.92]; fov = 74; eye = [0.02, 0.37, 1.17]; break;
    }
    const fit = FIT[camera] || 0;
    if (aspect < fit) eye = add(target, mul(sub(eye, target), fit / aspect));
    return { eye, target, up, fov, near: 0.035, far: road ? 320 : 120 };
  }

  /** 내보낸(코틀린) 리그와 JS 리그가 같은지. 다르면 메시지 목록. */
  function check() {
    const bad = [];
    for (const [name, s] of Object.entries(data.scenes)) {
      for (const [aspect, r] of Object.entries(s.rigs)) {
        const j = rig(s.camera, 0, s.road, parseFloat(aspect));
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
      this.opts = Object.assign({ orbit: 0, distance: 0 }, opts);
      const s = data.scenes[this.opts.scene];
      if (!s) throw new Error('장면 없음: ' + this.opts.scene);
      const gl = canvas.getContext('webgl', { stencil: true, antialias: true, alpha: true, premultipliedAlpha: true, preserveDrawingBuffer: true });
      if (!gl) throw new Error('WebGL 없음');
      this.gl = gl;
      this.stencil = (gl.getContextAttributes().stencil === true);
      this.program = link(gl, data.vert, data.frag);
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
      gl.viewport(0, 0, w, h);
      if (s.transparent) gl.clearColor(0, 0, 0, 0); else gl.clearColor(s.backdrop[0], s.backdrop[1], s.backdrop[2], 1);
      gl.clearStencil(0);
      gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT | gl.STENCIL_BUFFER_BIT);
      gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); gl.disable(gl.CULL_FACE);
      gl.useProgram(this.program);
      const aspect = w / h;
      const [L, T, R, B] = this.insetFractions();
      const free = aspect * (1 - L - R) / (1 - T - B);
      const r = this.opts.rig || rig(s.camera, this.opts.orbit, s.road, free);
      this.eye = r.eye;
      this.vp = multiply(frame(L, T, R, B), multiply(perspective(r.fov, free, r.near, r.far), lookAt(r.eye, r.target, r.up)));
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
      if (this.stencil && s.groundShadow) {
        gl.enable(gl.STENCIL_TEST);
        gl.stencilFunc(gl.EQUAL, 0, 0xFF);
        gl.stencilOp(gl.KEEP, gl.KEEP, gl.INCR);
        gl.enable(gl.BLEND);
        gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
        gl.depthMask(false);
        this.set('uFlat', 1); this.set('uKind', SHADOW);
        for (const i of s.shadow) { this.bind(i, this.wheel(i)); gl.drawArrays(gl.TRIANGLES, 0, parts[i].count); }
        this.set('uFlat', 0);
        gl.depthMask(true); gl.disable(gl.BLEND); gl.disable(gl.STENCIL_TEST);
      }
      const opaque = s.parts.filter(p => p.alpha >= 0.99), clear = s.parts.filter(p => p.alpha < 0.99);
      for (const p of opaque) this.drawPart(p);
      gl.enable(gl.BLEND);
      gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
      gl.depthMask(false);
      const d2 = p => { const c = parts[p.i].center; return (c[0] - r.eye[0]) ** 2 + (c[1] - r.eye[1]) ** 2 + (c[2] - r.eye[2]) ** 2; };
      clear.sort((a, b) => d2(b) - d2(a)).forEach(p => this.drawPart(p));
      gl.depthMask(true); gl.disable(gl.BLEND);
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
