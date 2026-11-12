package com.example.hyundai_sun.ui.world

/** 고속도로 세계 셰이더 (GLSL ES 1.00). 차 셰이더와 같은 톤매핑·감마로 밝기를 맞춘다. */
internal object WorldShader {
    /** 공통: 빌보드 나무(재질 16)는 꼭짓점 셰이더에서 카메라(또는 해) 오른쪽 방향으로 펼친다. */
    const val VERTEX = """
attribute vec3 aPos;
attribute vec3 aNrm;
attribute vec2 aUv;
attribute float aMat;
uniform mat4 uVp;
uniform mat4 uModel;
uniform vec3 uCamRight;
uniform vec3 uEye;
varying vec3 vP;
varying vec3 vN;
varying vec2 vUv;
varying float vMat;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    if (aMat > 15.5 && aMat < 16.5) p.xyz += uCamRight * aNrm.x + vec3(0.0, 0.0, aNrm.y);
    if (aMat > 20.5 && aMat < 21.5) {
        // 이름표: 멀수록 키워 화면에서 크기가 거의 같게
        float sc = clamp(length(p.xyz - uEye) / 60.0, 1.0, 34.0);
        p.xyz += (uCamRight * aNrm.x + vec3(0.0, 0.0, aNrm.y)) * sc;
    }
    vN = ((aMat > 15.5 && aMat < 17.5) || (aMat > 20.5 && aMat < 21.5)) ? vec3(0.0, 0.0, 1.0) : mat3(uModel) * aNrm;
    vP = p.xyz;
    vUv = aUv;
    vMat = aMat;
    gl_Position = uVp * p;
}
"""

    const val FRAGMENT = """
precision highp float;
uniform mat4 uShadowVp;
uniform vec3 uEye;
uniform vec3 uSun;
uniform float uSunI;
uniform float uShadowOn;
uniform float uTexel;
uniform float uTime;
uniform sampler2D uAtlas;
uniform sampler2D uShadow;
uniform sampler2D uFoliage;
uniform float uFade;
varying vec3 vP;
varying vec3 vN;
varying vec2 vUv;
varying float vMat;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float vnoise(vec2 p) {
    vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}
float fbm(vec2 p) { return vnoise(p) * 0.55 + vnoise(p * 2.3 + 1.7) * 0.3 + vnoise(p * 5.1 + 4.2) * 0.15; }

vec3 tonemap(vec3 x) {
    x *= 0.62;
    vec3 m = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
    return pow(clamp(m, 0.0, 1.0), vec3(1.0 / 2.2));
}

float unpack(vec4 c) { return dot(c, vec4(1.0, 1.0 / 255.0, 1.0 / 65025.0, 1.0 / 16581375.0)); }
float tap(vec2 uv, float z) { return unpack(texture2D(uShadow, uv)) < z ? 0.0 : 1.0; }

/** 노멀 방향으로 조금 띄운 위치(normal offset)로 섀도맵을 8탭 읽는다: 계단 모양 자기 그림자와 톱니를 줄인다. */
float shadow(vec3 n, float ndl) {
    if (uShadowOn < 0.5) return 1.0;
    vec3 off = vP + n * (0.05 + 0.35 * (1.0 - ndl));
    vec4 sh = uShadowVp * vec4(off, 1.0);
    vec3 s = sh.xyz / sh.w * 0.5 + 0.5;
    vec2 edge = smoothstep(0.0, 0.06, s.xy) * (1.0 - smoothstep(0.94, 1.0, s.xy));
    float inside = edge.x * edge.y;
    if (inside <= 0.0 || s.z > 1.0) return 1.0;
    float z = s.z - 0.00004;  // 깊이 범위(3.6 km)가 넓어 바이어스를 줄인다
    float r = uTexel * 1.7;
    // 회전시킨 포아송 탭 (픽셀마다 조금 다른 각도)
    float a = hash(floor(vP.xy * 7.0)) * 6.2831;
    float c = cos(a), sn = sin(a);
    mat2 rot = mat2(c, sn, -sn, c);
    float sum = 0.0;
    sum += tap(s.xy + rot * vec2(-0.94, -0.40) * r, z);
    sum += tap(s.xy + rot * vec2( 0.94,  0.35) * r, z);
    sum += tap(s.xy + rot * vec2(-0.09,  0.92) * r, z);
    sum += tap(s.xy + rot * vec2( 0.34, -0.93) * r, z);
    sum += tap(s.xy + rot * vec2(-0.65,  0.45) * r, z);
    sum += tap(s.xy + rot * vec2( 0.60, -0.30) * r, z);
    sum += tap(s.xy + rot * vec2( 0.05,  0.15) * r, z);
    sum += tap(s.xy + rot * vec2(-0.30, -0.70) * r, z);
    return mix(1.0, sum * 0.125, inside);
}

void main() {
    vec3 n = normalize(vN);
    vec3 v = normalize(uEye - vP);
    if (uFade > 0.5) {
        // 내비 시점: 카메라 가까이(차 주변) 머리 위 다리·고가는 망사처럼 비워 차와 길이 보이게 (그림자는 그대로)
        float near = 1.0 - smoothstep(75.0, 120.0, length(vP - uEye));
        vec2 c = floor(mod(gl_FragCoord.xy, 4.0));
        float bayer = fract((c.x * 4.0 + c.y * 2.0 + mod(c.x + c.y, 2.0) * 8.0) / 16.0 + c.y * 0.3125);
        if (bayer < near * 0.9) discard;
    }
    if (dot(n, v) < 0.0) n = -n;
    float m = vMat;
    vec3 albedo;
    float spec = 0.0;
    float shin = 16.0;
    float emit = 0.0;
    float translucent = 0.0;
    float dist = length(vP - uEye);
    vec3 haze = vec3(0.70, 0.78, 0.94);
    vec3 zenith = vec3(0.22, 0.38, 0.78);
    if (m < 0.5) {
        // 자연 지형: 풀·낙엽 바닥, 가파르면 바위, 멀면 숲 지붕색
        float n1 = fbm(vUv * 0.05);
        float n2 = vnoise(vUv * 0.6);
        float n3 = vnoise(vUv * 2.3);
        vec3 grass = mix(vec3(0.10, 0.13, 0.05), vec3(0.19, 0.21, 0.09), n1) * (0.85 + 0.3 * n3);
        vec3 forest = mix(vec3(0.045, 0.085, 0.035), vec3(0.08, 0.13, 0.05), n2);
        float far = smoothstep(120.0, 320.0, dist);
        albedo = mix(grass, forest, far * 0.85 + 0.15 * step(0.5, n1));
        vec3 rock = vec3(0.26, 0.25, 0.23) * (0.8 + 0.4 * n2);
        albedo = mix(albedo, rock, smoothstep(0.80, 0.55, n.z));
        // 소수부 = 도시 포장 비율 (0 자연·녹지 ~ 0.38 포장된 땅)
        float paved = clamp(m / 0.38, 0.0, 1.0);
        // 도시 땅: 어두운 회색 포장에 잔디·화단 얼룩 (밝은 회색 평면이 텅 비어 보이지 않게)
        vec3 urban = mix(vec3(0.16, 0.165, 0.16), vec3(0.24, 0.24, 0.23), n2) * (0.9 + 0.15 * n3);
        float patchy = smoothstep(0.45, 0.75, fbm(vUv * 0.03 + 11.0));
        albedo = mix(albedo, urban, paved * (1.0 - 0.55 * patchy));
    } else if (m < 1.5) {
        // 절개면: 암반·숏크리트 — 가로 층리, 얼룩, 식생 패치, 요철(가짜 범프)
        vec2 q = vec2(vUv.x * 0.35, vP.z * 0.9);
        float f0 = fbm(q);
        float dx = fbm(q + vec2(0.25, 0.0)) - f0;
        float dy = fbm(q + vec2(0.0, 0.25)) - f0;
        n = normalize(n + vec3(dx * 2.2, dx * 2.2, dy * 2.6));
        float strata = smoothstep(0.35, 0.65, abs(fract(vP.z * 0.55 + f0 * 0.8) - 0.5));
        float crack = smoothstep(0.08, 0.0, abs(vnoise(vec2(vUv.x * 1.3, vP.z * 0.3)) - 0.5));
        albedo = mix(vec3(0.32, 0.30, 0.27), vec3(0.19, 0.19, 0.17), f0) * (0.82 + 0.18 * strata) * (1.0 - 0.45 * crack);
        albedo = mix(albedo, vec3(0.13, 0.18, 0.07), smoothstep(0.5, 0.8, vnoise(vUv * 0.14 + 3.0)) * 0.6);
    } else if (m < 2.5) {
        // 성토 비탈: 풀
        float n1 = fbm(vUv * 0.08);
        float n3 = vnoise(vUv * 2.1);
        albedo = mix(vec3(0.13, 0.18, 0.07), vec3(0.22, 0.24, 0.10), n1) * (0.85 + 0.3 * n3);
    } else if (m < 3.5) {
        // 아스팔트: 거친 잡음 + 바퀴 자국 (차로 폭 3.6 m)
        float g = vnoise(vUv * 1.3) * 0.45 + vnoise(vUv * 6.0) * 0.35 + vnoise(vUv * 23.0) * 0.2;
        float lane = fract(vUv.y / 3.6);
        float tracks = exp(-pow((lane - 0.26) / 0.10, 2.0)) + exp(-pow((lane - 0.74) / 0.10, 2.0));
        albedo = vec3(0.085, 0.086, 0.090) * (0.86 + 0.28 * g) * (1.0 - 0.18 * tracks);
        // 차 밑 접촉 그림자 (차는 원점, 길이 약 5 m, 폭 약 1.9 m)
        float cx = max(abs(vP.x - 0.1) - 2.1, 0.0) / 0.9;
        float cy = max(abs(vP.y) - 0.85, 0.0) / 0.5;
        albedo *= 1.0 - 0.55 * exp(-(cx * cx + cy * cy));
        spec = 0.10; shin = 24.0;
    } else if (m < 4.5) {
        albedo = vec3(0.62, 0.62, 0.60) * (0.85 + 0.15 * vnoise(vUv * 3.0));
    } else if (m < 5.5) {
        albedo = vec3(0.70, 0.50, 0.06) * (0.85 + 0.15 * vnoise(vUv * 3.0));
    } else if (m < 6.5) {
        // 콘크리트
        float n1 = fbm(vec2(vUv.x * 0.7, vP.z * 1.3));
        float streak = vnoise(vec2(vUv.x * 2.5, vP.z * 0.15));
        albedo = vec3(0.40, 0.39, 0.37) * (0.84 + 0.2 * n1) * (0.92 + 0.08 * streak);
        spec = 0.04; shin = 10.0;
    } else if (m < 7.5) {
        albedo = vec3(0.36, 0.37, 0.39) * (0.9 + 0.1 * vnoise(vUv * 4.0));
        spec = 0.35; shin = 40.0;
    } else if (m < 8.5) {
        vec3 a = mix(vec3(0.035, 0.095, 0.03), vec3(0.08, 0.15, 0.045), vUv.x);
        albedo = a * (0.75 + 0.35 * vUv.y);
    } else if (m < 9.5) {
        albedo = vec3(0.14, 0.10, 0.07);
    } else if (m < 10.5) {
        albedo = vec3(0.95, 0.95, 0.85); emit = 1.2;
    } else if (m < 11.5) {
        // 카메라가 표지판 바로 옆을 지날 때 화면을 가리지 않게
        if (dist < 26.0) discard;
        vec4 t = texture2D(uAtlas, vUv);
        albedo = pow(t.rgb, vec3(2.2));
        emit = 0.25;
    } else if (m < 12.5) {
        // 건물 (uv = 가로 m, 높이 m). 소수부: 0~0.27 아파트·상가(밝은 벽, 층마다 발코니 띠), 0.30~ 고층 유리벽
        float tint = fract(vMat) * 2.5;
        if (n.z > 0.7) {
            albedo = vec3(0.30, 0.30, 0.31) * (0.9 + 0.2 * vnoise(vUv * 0.3));
        } else if (tint > 0.72) {
            vec2 cell = vec2(vUv.x / 1.6, vUv.y / 4.0);
            vec2 fc = fract(cell);
            float frame = clamp(step(fc.x, 0.06) + step(fc.y, 0.08), 0.0, 1.0);
            vec3 glass = mix(vec3(0.10, 0.15, 0.22), vec3(0.22, 0.30, 0.40), hash(floor(cell)) * 0.5 + (tint - 0.72));
            vec3 rf = reflect(-v, n);
            glass += mix(haze, zenith, clamp(rf.z, 0.0, 1.0)) * 0.25;
            albedo = mix(glass, vec3(0.40, 0.42, 0.45), frame);
            spec = 0.7 * (1.0 - frame); shin = 90.0;
        } else {
            vec3 wall = mix(vec3(0.62, 0.60, 0.56), vec3(0.74, 0.73, 0.70), tint / 0.7) * (0.92 + 0.08 * vnoise(vUv * 0.2));
            vec2 cell = vec2(vUv.x / 3.0, vUv.y / 2.8);
            vec2 fc = fract(cell);
            float win = step(0.10, fc.x) * step(fc.x, 0.90) * step(0.30, fc.y) * step(fc.y, 0.86);
            float band = step(0.86, fc.y);
            float lit = hash(floor(cell) + tint * 7.0);
            vec3 glass = mix(vec3(0.08, 0.10, 0.13), vec3(0.30, 0.35, 0.42), lit * lit);
            albedo = mix(wall, glass, win * 0.85);
            albedo = mix(albedo, wall * 1.08, band);
            spec = win * 0.4; shin = 60.0;
        }
    } else if (m < 13.5) {
        albedo = vec3(0.30, 0.29, 0.28) * (0.9 + 0.1 * fbm(vUv * 0.5));
    } else if (m < 14.5) {
        albedo = vec3(0.60, 0.60, 0.58); spec = 0.2; shin = 30.0;
    } else if (m < 15.5) {
        if (dist < 26.0) discard;
        albedo = vec3(0.32, 0.33, 0.34); spec = 0.1; shin = 20.0;
    } else if (m < 17.5) {
        // 나무 카드 (알파 테스트). 비트맵은 알파가 미리 곱해져 있다.
        vec4 t = texture2D(uFoliage, vUv);
        if (t.a < 0.42) discard;
        vec3 c = pow(t.rgb / max(t.a, 0.001), vec3(2.2));
        float var = fract(vMat) * 2.5;
        c *= mix(vec3(0.85, 1.0, 0.75), vec3(1.15, 1.05, 1.0), var);
        float gray = dot(c, vec3(0.3, 0.5, 0.2));
        c = mix(vec3(gray), c, 0.6) * 0.75;  // 채도·밝기를 낮춰 장난감 같은 초록을 피한다
        albedo = c;
        n = normalize(v * 0.55 + vec3(0.0, 0.0, 0.85));
        translucent = 0.25;
    } else if (m < 18.5) {
        // 물: 잔물결 노멀 + 하늘 반사(프레넬) + 해 반짝임
        // 잔물결은 가까이만: 멀면 무늬가 깨져 반짝이는 잡음(눈 내린 듯)이 되므로 거리에 따라 줄인다
        vec2 w = vUv * 0.05 + uTime * vec2(0.02, 0.011);
        float h0 = vnoise(w * 3.0) + 0.5 * vnoise(w * 7.3 + 5.0);
        float hx = vnoise((w + vec2(0.02, 0.0)) * 3.0) + 0.5 * vnoise((w + vec2(0.02, 0.0)) * 7.3 + 5.0);
        float hy = vnoise((w + vec2(0.0, 0.02)) * 3.0) + 0.5 * vnoise((w + vec2(0.0, 0.02)) * 7.3 + 5.0);
        float amp = 1.6 * (1.0 - smoothstep(40.0, 260.0, dist));
        n = normalize(vec3((h0 - hx) * amp, (h0 - hy) * amp, 1.0));
        vec3 r = reflect(-v, n);
        float fres = 0.04 + 0.96 * pow(1.0 - max(dot(n, v), 0.0), 5.0);
        vec3 skyRef = mix(haze, zenith, pow(clamp(r.z, 0.0, 1.0), 0.6));
        // 한강: 탁한 청록 + 하늘 반사, 해 반짝임은 가까운 물에만
        vec3 deep = vec3(0.05, 0.10, 0.11) * (0.9 + 0.2 * vnoise(vUv * 0.004));
        vec3 col = mix(deep * (0.5 + 0.7 * uSunI), skyRef * 0.85, clamp(fres * 0.8 + 0.10, 0.0, 0.85));
        col += vec3(1.0, 0.95, 0.85) * pow(max(dot(r, uSun), 0.0), 220.0) * 1.6 * uSunI * (1.0 - smoothstep(150.0, 600.0, dist));
        float fog = 1.0 - exp(-dist * 0.00040);
        gl_FragColor = vec4(tonemap(mix(col, haze, fog)), 1.0);
        return;
    } else if (m < 19.5) {
        albedo = vec3(0.30, 0.29, 0.28);
    } else if (m < 20.5) {
        // 보도·연석 블록
        float blk = step(0.92, fract(vUv.x * 2.0)) + step(0.92, fract(vUv.y * 2.0));
        albedo = vec3(0.42, 0.41, 0.39) * (0.9 + 0.1 * vnoise(vUv * 3.0)) * (1.0 - 0.25 * clamp(blk, 0.0, 1.0));
    } else if (m < 21.5) {
        // 떠 있는 이름표: 조명·안개 없이 그대로
        if (dist < 18.0) discard;
        vec4 t = texture2D(uAtlas, vUv);
        if (t.a < 0.5) discard;
        gl_FragColor = vec4(t.rgb / max(t.a, 0.001), 1.0);
        return;
    } else if (m < 22.5) {
        // 자전거도로 (적갈색 포장)
        albedo = vec3(0.30, 0.12, 0.09) * (0.85 + 0.25 * vnoise(vUv * 2.0));
        spec = 0.05;
    } else {
        // 철도: 자갈 바닥 + 침목
        float sleeper = step(0.62, fract(vUv.x / 0.6));
        albedo = mix(vec3(0.22, 0.20, 0.18), vec3(0.16, 0.13, 0.11), sleeper) * (0.8 + 0.4 * vnoise(vUv * 9.0));
    }

    float ndl = max(dot(n, uSun), 0.0);
    float sh = shadow(n, ndl);
    vec3 sunC = vec3(1.0, 0.95, 0.86) * 2.0 * uSunI;
    vec3 amb = mix(vec3(0.16, 0.17, 0.18), vec3(0.42, 0.50, 0.64), n.z * 0.5 + 0.5);
    amb *= mix(1.3, 1.0, uSunI);
    float light = ndl + translucent * max(dot(-v, uSun), 0.0);
    vec3 col = albedo * (amb + sunC * light * sh);
    vec3 h = normalize(uSun + v);
    col += pow(max(dot(n, h), 0.0), shin) * spec * sunC * sh;
    col += albedo * emit;
    // 대기 원근 (푸르스름한 안개)
    float fog = 1.0 - exp(-dist * 0.00040);
    fog = max(fog, (1.0 - exp(-dist * 0.0022)) * 0.10);
    col = mix(col, haze, fog);
    gl_FragColor = vec4(tonemap(col), 1.0);
}
"""

    const val SHADOW_VERTEX = """
attribute vec3 aPos;
attribute vec3 aNrm;
attribute vec2 aUv;
attribute float aMat;
uniform mat4 uVp;
uniform mat4 uModel;
uniform vec3 uCamRight;
varying vec2 vUv;
varying float vMat;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    if (aMat > 15.5 && aMat < 16.5) p.xyz += uCamRight * aNrm.x + vec3(0.0, 0.0, aNrm.y);
    vUv = aUv;
    vMat = aMat;
    gl_Position = uVp * p;
}
"""

    const val SHADOW_FRAGMENT = """
precision highp float;
uniform sampler2D uFoliage;
varying vec2 vUv;
varying float vMat;
void main() {
    if (vMat > 15.5 && vMat < 17.5 && texture2D(uFoliage, vUv).a < 0.45) discard;
    vec4 enc = fract(gl_FragCoord.z * vec4(1.0, 255.0, 65025.0, 16581375.0));
    enc -= enc.yzww * vec4(1.0 / 255.0, 1.0 / 255.0, 1.0 / 255.0, 0.0);
    gl_FragColor = enc;
}
"""

    const val SKY_VERTEX = """
attribute vec3 aPos;
uniform mat4 uVp;
uniform vec3 uEye;
varying vec3 vDir;
void main() {
    vDir = aPos;
    gl_Position = uVp * vec4(uEye + aPos * 4500.0, 1.0);
}
"""

    const val SKY_FRAGMENT = """
precision highp float;
uniform vec3 uSun;
uniform float uSunI;
uniform float uHeading;
uniform float uTravel;
varying vec3 vDir;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float vnoise(vec2 p) {
    vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}
float fbm(vec2 p) {
    float s = 0.0, a = 0.5;
    for (int i = 0; i < 5; i++) { s += vnoise(p) * a; p = p * 2.1 + vec2(3.1, 1.7); a *= 0.5; }
    return s;
}
vec3 tonemap(vec3 x) {
    x *= 0.62;
    vec3 m = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
    return pow(clamp(m, 0.0, 1.0), vec3(1.0 / 2.2));
}

void main() {
    vec3 d = normalize(vDir);
    float e = d.z;
    vec3 hor = vec3(0.70, 0.78, 0.94);
    vec3 zen = vec3(0.22, 0.38, 0.78);
    vec3 sky = mix(hor, zen, pow(clamp(e, 0.0, 1.0), 0.6));
    if (e < 0.0) sky = hor * (1.0 - 0.25 * clamp(-e * 6.0, 0.0, 1.0));
    float cosA = dot(d, uSun);
    sky += vec3(1.0, 0.92, 0.75) * (0.30 * pow(max(cosA, 0.0), 24.0) + 0.9 * pow(max(cosA, 0.0), 300.0)) * uSunI;
    sky += vec3(9.0, 8.5, 7.5) * smoothstep(0.99955, 0.99985, cosA) * uSunI;
    float ch = cos(uHeading), sh = sin(uHeading);
    vec2 w = vec2(d.x * ch - d.y * sh, d.x * sh + d.y * ch);
    float ez = max(e, 0.03);
    vec2 uv = w / ez * 1800.0 / 3200.0 + vec2(uTravel * 0.0002, 0.0);
    float c = fbm(uv);
    float cover = smoothstep(0.50, 0.68, c) * smoothstep(0.0, 0.10, e);
    float shade = smoothstep(0.55, 0.85, fbm(uv * 1.7 + 9.0));
    vec3 cloud = mix(vec3(1.05, 1.07, 1.10), vec3(0.62, 0.64, 0.70), shade * 0.7);
    cloud += vec3(0.5, 0.42, 0.3) * pow(max(cosA, 0.0), 6.0) * uSunI * 0.4;
    sky = mix(sky, cloud, cover * 0.85);
    gl_FragColor = vec4(tonemap(sky), 1.0);
}
"""
}
