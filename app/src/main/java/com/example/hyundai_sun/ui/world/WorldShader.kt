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
uniform vec2 uWorldOff;
varying vec2 vW;
varying vec3 vNl;
uniform float uDig;
void main() {
    vec4 p = uModel * vec4(aPos, 1.0);
    if (uDig > 0.5 && (aMat < 2.5 || (aMat > 15.5 && aMat < 17.5))) {
        // 굽은 고갯길 내비 시점: 차 뒤 카메라가 커브 안쪽 산비탈 속에 들어가지 않게, 카메라 둘레 땅만 깔때기 모양으로 낮춘다
        // (예전처럼 카메라 둘레를 비우면 산에 하늘색 뾰족한 구멍이 뚫려 보였다)
        float dxy = length(p.xy - uEye.xy);
        // 가까운 면(8 m) 안으로 들어오지 않게 카메라보다 9 m 아래까지, 노면(차 높이 0) 아래로는 파지 않는다
        float allow = max(uEye.z - 7.0 + 0.45 * max(0.0, dxy - 14.0), 0.5);
        p.z = min(p.z, allow);
    }
    if (aMat > 15.5 && aMat < 16.5) p.xyz += uCamRight * aNrm.x + vec3(0.0, 0.0, aNrm.y);
    if (aMat > 20.5 && aMat < 21.5) {
        // 이름표: 멀수록 키워 화면에서 크기가 거의 같게
        float sc = clamp(length(p.xyz - uEye) / 60.0, 1.0, 34.0);
        p.xyz += (uCamRight * aNrm.x + vec3(0.0, 0.0, aNrm.y)) * sc;
    }
    vN = ((aMat > 15.5 && aMat < 17.5) || (aMat > 20.5 && aMat < 21.5)) ? vec3(0.0, 0.0, 1.0) : mat3(uModel) * aNrm;
    vP = p.xyz;
    vUv = aUv;
    vW = aPos.xy + uWorldOff;
    vNl = aNrm;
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
uniform vec3 uHaze;
uniform vec3 uZenith;
uniform vec3 uSunCol;
uniform float uAmbK;
uniform float uNightK;
uniform float uHeadlight;
uniform vec3 uLamps[12];
uniform float uShadowOn;
uniform float uTexel;
uniform float uTime;
uniform sampler2D uAtlas;
uniform sampler2D uShadow;
uniform sampler2D uFoliage;
uniform float uFade;
uniform float uStyle;
uniform float uZBase;
varying vec3 vP;
varying vec3 vN;
varying vec2 vW;
varying vec3 vNl;
uniform float uWorldUv;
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
    if (uFade > 1.5) {
        // 내비 시점: 고갯길 급커브에서 차 뒤 카메라가 산비탈 속에 들어가면 카메라 가까이 카메라 높이까지 솟은 땅·나무는 비운다
        float mm = vMat;
        bool natural = mm < 2.5 || (mm > 7.5 && mm < 9.5) || (mm > 15.5 && mm < 17.5);
        if (uWorldUv > 0.5) {
            // 굽은 고갯길: 카메라 둘레 땅은 꼭짓점 셰이더가 낮춘다. 카메라와 차 사이 시선 통로만 비운다
            vec3 toCar = vec3(0.0, 0.0, 1.0) - uEye;
            float tt = clamp(dot(vP - uEye, toCar) / dot(toCar, toCar), 0.0, 1.0);
            float rr = length(vP - (uEye + toCar * tt));
            if (natural && tt < 0.85 && rr < 2.5 + 1.5 * (1.0 - tt) && vP.z > 0.4) discard;
            // 카메라 코앞 나무 카드는 화면 한쪽을 하얗게 덮는다: 예전처럼 비운다 (땅이 아니라 구멍이 생기지 않는다)
            if (mm > 2.5 && natural && length(vP - uEye) < 30.0 && vP.z > uEye.z - 2.5) discard;
        } else if (natural && length(vP - uEye) < 30.0 && vP.z > uEye.z - 2.5) discard;
    } else if (uFade > 0.5) {
        // 내비 시점: 카메라 가까이(차 주변) 머리 위 다리·고가는 망사처럼 비워 차와 길이 보이게 (그림자는 그대로)
        float near = 1.0 - smoothstep(95.0, 150.0, length(vP - uEye));
        vec2 c = floor(mod(gl_FragCoord.xy, 4.0));
        float bayer = fract((c.x * 4.0 + c.y * 2.0 + mod(c.x + c.y, 2.0) * 8.0) / 16.0 + c.y * 0.3125);
        if (bayer < near) discard;  // 가까이는 완전히 비운다 (도로 위에 회색 막이 깔리지 않게)
    }
    if (dot(n, v) < 0.0) n = -n;
    float m = vMat;
    // 문형 표지 철골(27)은 강철로 그리되, 카메라와 차 사이(차 뒤)에 있으면 비운다: 방금 지나친 표지가 화면 아래를 가로막지 않게
    if (abs(m - 27.0) < 0.5) {
        if (vP.x < -1.0 && uEye.x < vP.x) discard;
        m = 7.0;
    }
    // 맨 지형 시안: 길가 절개·성토 비탈도 같은 산 질감으로 (회색 판이 따로 놀지 않게)
    if (uStyle > 6.5 && m > 0.5 && m < 2.5) m = 0.0;
    vec3 albedo;
    float spec = 0.0;
    float shin = 16.0;
    float emit = 0.0;
    float translucent = 0.0;
    float dist = length(vP - uEye);
    if (m > 15.5 && m < 17.5) {
        // 먼 나무는 거리에 따라 점점 나타난다 (덩어리를 새로 만들 때 한꺼번에 생기거나 사라지지 않게)
        float far = smoothstep(1050.0, 1350.0, dist);
        // 화면 픽셀마다 무작위 문턱 (규칙 격자 디더는 세로 줄무늬처럼 보인다)
        if (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) < far) discard;
    }
    vec3 haze = uHaze;      // 시간대별 지평선색 (낮 푸른 안개 ~ 노을 주황 ~ 밤 남색)
    vec3 zenith = uZenith;
    if (m > 29.5) {
        // 먼 산 능선: 겹겹이 푸르스름하게 옅어지는 실루엣 (가까운 고리가 더 진하고, 아래로 갈수록 안개에 묻힌다)
        vec3 deep = mix(vec3(0.22, 0.30, 0.36), vec3(0.36, 0.44, 0.54), vUv.x) * mix(uAmbK, 1.0, 0.3);
        vec3 c = mix(haze, deep, smoothstep(0.0, 0.85, vUv.y) * (0.85 - 0.2 * vUv.x));
        gl_FragColor = vec4(tonemap(c * mix(0.75, 1.0, uSunI)), 1.0);
        return;
    }
    if (m > 27.5 && m < 28.5) {
        // 켜진 신호등 (초록)
        albedo = vec3(0.10, 0.95, 0.55); emit = 1.6;
    } else if (m < 0.5) {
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
        // 소수부 = 도시 포장 비율 (0 자연·녹지 ~ 0.38 포장된 땅). 0.45 는 도심 경로 안의 산 (대관령 산 질감)
        bool mtn = m > 0.42;
        float paved = mtn ? 0.0 : clamp(m / 0.38, 0.0, 1.0);
        // 도시 땅: 어두운 회색 포장에 잔디·화단 얼룩 (밝은 회색 평면이 텅 비어 보이지 않게)
        // 밝은 보도블록·광장 포장 (아스팔트와 헷갈리지 않게 따뜻한 밝은 회색 + 3 m 줄눈, 멀면 줄눈은 녹인다)
        vec3 urban = mix(vec3(0.34, 0.33, 0.31), vec3(0.42, 0.41, 0.38), n2) * (0.92 + 0.12 * n3);
        vec2 jt = abs(fract(vUv / 3.0) - 0.5);
        urban *= 1.0 - 0.18 * smoothstep(0.47, 0.49, max(jt.x, jt.y)) * (1.0 - smoothstep(40.0, 120.0, dist));
        float patchy = smoothstep(0.45, 0.75, fbm(vUv * 0.03 + 11.0));
        albedo = mix(albedo, urban, paved * (1.0 - 0.55 * patchy));
        if ((uStyle > 6.5 || mtn) && paved < 0.01) {
            // H·I 실사 지형: 가파르면 푸르스름한 회색 암반, 완만하면 노란빛 초록 풀·이끼, 비탈 따라 흘러내린 침식 줄기,
            // 잔 요철(가짜 범프)로 능선·골짜기 명암을 또렷하게. 무늬는 도로 기준 (진행, 가로) + 실제 높이로 고정
            float off = smoothstep(10.0, 26.0, abs(vUv.y));
            float fine = 1.0 - smoothstep(250.0, 900.0, dist);
            float wz = vP.z + uZBase;
            vec3 n0 = n;
            float slope = 1.0 - n0.z;
            // 절벽처럼 가파른 면은 (진행, 가로) 좌표가 위아래로 같아 무늬가 세로로 늘어진다: 높이를 섞는다
            // 굽은 고갯길(uWorldUv): (진행, 가로) 좌표는 커브마다 접혀 무늬가 늘어진다 → 실제 위치(동, 북) 좌표
            bool wuv = uWorldUv > 0.5;
            vec2 T = wuv ? vW : vUv;
            vec2 tuv = T + vec2(wz, -wz) * 0.8 * smoothstep(0.30, 0.80, slope);
            // 내리막 방향 → 무늬 좌표 축. 도로 좌표: 차 x 앞 = 진행, y 왼쪽 = -가로 / 실제 좌표: 꼭짓점 법선 (동, 북)
            vec2 down = wuv ? vec2(-vNl.x, -vNl.y) : vec2(-n0.x, n0.y);
            float dl = length(down);
            down = dl > 1e-4 ? down / dl : vec2(1.0, 0.0);
            // 줄기 방향을 픽셀마다 돌리면 소용돌이처럼 번진다: 두 고정 방향 무늬를 내리막 방향 비율로 섞는다
            float wA = down.x * down.x;
            vec2 qa = vec2(T.y * 0.22, T.x * 0.018 + wz * 0.01);
            vec2 qb = vec2(T.x * 0.22, T.y * 0.018 + wz * 0.01);
            float slopeK = smoothstep(0.02, 0.10, slope);
            float streak = mix(fbm(qb), fbm(qa), wA) * slopeK;
            float lines = smoothstep(0.52, 0.72, mix(fbm(qb * vec2(2.3, 1.0) + 5.0), fbm(qa * vec2(2.3, 1.0) + 5.0), wA)) * smoothstep(0.03, 0.12, slope);
            float big = fbm(tuv * 0.012 + 3.0);
            float mid = fbm(tuv * 0.06);
            // 잔 요철: 두 크기 (가까울수록 또렷)
            float h0 = fbm(tuv * 0.09);
            float hx = fbm(tuv * 0.09 + vec2(0.15, 0.0)) - h0;
            float hy = fbm(tuv * 0.09 + vec2(0.0, 0.15)) - h0;
            float k0 = vnoise(tuv * 0.5);
            float kx = vnoise(tuv * 0.5 + vec2(0.2, 0.0)) - k0;
            float ky = vnoise(tuv * 0.5 + vec2(0.0, 0.2)) - k0;
            n = normalize(n + (vec3(hx, -hy, 0.0) * 9.0 + vec3(kx, -ky, 0.0) * 3.0 * fine) * off);
            // 이 산들은 비탈이 20~35° (slope 0.06~0.18): 그 범위에서 바위가 드러나게
            // 바위: 가파르고 볼록 솟은 곳(요철 높은 곳)에만, 가장자리는 또렷하게
            float rockIdx = slope * 2.4 + 0.40 * (big - 0.5) + 0.30 * (mid - 0.5) + 0.20 * (streak - 0.5)
                + 0.25 * (h0 - 0.5) + 0.12 * smoothstep(600.0, 1000.0, wz);
            float rockAmt = smoothstep(0.50, 0.58, rockIdx);
            float rim = smoothstep(0.44, 0.50, rockIdx) * (1.0 - rockAmt);             // 바위 둘레 흙·자갈
            // 풀밭: 큰 얼룩(수백 m)으로 노란빛 초원 ↔ 짙은 초록, 잔결은 약하게 (카펫처럼 자글거리지 않게)
            float meadow = fbm(T * 0.004 + 9.0);
            vec3 grassLo = mix(vec3(0.15, 0.18, 0.055), vec3(0.085, 0.13, 0.04), smoothstep(0.35, 0.65, meadow));
            vec3 grassHi = vec3(0.045, 0.085, 0.035);                                  // 비탈 이끼 초록
            vec3 grass = mix(grassLo, grassHi, smoothstep(0.03, 0.16, slope) * 0.7) * (0.92 + 0.12 * k0 * fine);
            // 해를 받는 비탈은 따뜻하게, 그늘 비탈은 푸르게
            float sunF = clamp(dot(n0, uSun), 0.0, 1.0);
            grass *= mix(vec3(0.88, 0.96, 1.08), vec3(1.06, 1.02, 0.90), sunF);
            grass = mix(grass, vec3(0.08, 0.115, 0.105), lines * 0.6);                 // 흘러내린 침식 줄기(푸르스름)
            vec3 rock = mix(vec3(0.20, 0.22, 0.25), vec3(0.34, 0.36, 0.38), streak);
            rock *= 0.72 + 0.28 * smoothstep(0.30, 0.62, fbm(tuv * 0.22 + 2.0));       // 갈라진 틈 그늘
            rock = mix(rock, grassHi, smoothstep(0.66, 0.82, mid) * 0.55);              // 바위 틈 이끼
            vec3 terr = mix(grass, vec3(0.16, 0.15, 0.12), rim * 0.5);
            terr = mix(terr, rock, rockAmt);
            albedo = mix(albedo, terr, off);
            spec = 0.05 * rockAmt; shin = 20.0;
        } else if (uStyle > 3.5 && paved < 0.01) {
            // 실사 시안: 산비탈 전체가 나무 꼭대기로 빽빽이 덮인 숲 지붕. 큰 얼룩(100 m 남짓)으로 상록수·활엽수 군락이 갈리고,
            // 작은 무늬(3 m)는 나무 한 그루씩의 수관 (가까울수록 또렷, 멀면 고르게 — 깜빡이지 않게)
            float off = smoothstep(12.0, 30.0, abs(vUv.y));
            float fine = 1.0 - smoothstep(180.0, 650.0, dist);
            float macro = fbm(vUv * 0.009 + 7.0);
            float cr = vnoise(vUv * 0.33);
            float cr2 = vnoise(vUv * 0.9 + 4.0);
            float bx = vnoise(vUv * 0.33 + vec2(0.25, 0.0)) - cr;
            float by = vnoise(vUv * 0.33 + vec2(0.0, 0.25)) - cr;
            n = normalize(n + vec3(bx, by, 0.0) * 3.0 * off * fine);
            vec3 ever; vec3 decid;
            if (uStyle < 4.5) {        // E 늦가을 대관령: 잎 진 활엽수(회갈색 가지) + 소나무·잣나무·낙엽송
                ever = vec3(0.028, 0.050, 0.026);
                decid = mix(vec3(0.115, 0.095, 0.075), vec3(0.16, 0.12, 0.07), cr2);
            } else if (uStyle < 5.5) { // F 한여름: 짙은 침엽수 + 밝은 활엽수
                ever = vec3(0.022, 0.048, 0.022);
                decid = mix(vec3(0.060, 0.110, 0.035), vec3(0.090, 0.140, 0.045), cr2);
            } else {                   // G 단풍 절정: 붉은·주황·노란 군락 + 상록수
                ever = vec3(0.030, 0.055, 0.028);
                decid = mix(mix(vec3(0.26, 0.06, 0.025), vec3(0.32, 0.15, 0.03), cr2), vec3(0.30, 0.24, 0.05), smoothstep(0.55, 0.8, macro));
            }
            float evergreen = smoothstep(0.40, 0.60, macro + 0.18 * (cr2 - 0.5) * fine);
            vec3 can = mix(decid, ever, evergreen);
            can *= mix(1.0, 0.70 + 0.55 * cr, fine);   // 수관 사이 그늘·꼭대기 밝음
            float rocky = smoothstep(0.80, 0.55, n.z);
            albedo = mix(albedo, can, off * (1.0 - rocky * 0.6));
        } else if (uStyle > 0.5 && paved < 0.01) {
            // 산 꾸밈 시안: 도로에서 떨어진 땅은 풀밭 대신 숲 바닥·숲 지붕 (나무 사이 맨땅이 '탈모'처럼 보이지 않게)
            float off = smoothstep(12.0, 30.0, abs(vUv.y));
            vec3 floorC;
            if (uStyle < 1.5) {
                floorC = mix(vec3(0.035, 0.065, 0.028), vec3(0.07, 0.10, 0.04), n2) * (0.85 + 0.3 * n3);
            } else if (uStyle < 2.5) {
                // 늦가을: 낙엽 깔린 갈색 바닥에 상록수 짙은 초록 얼룩
                vec3 leaves = mix(vec3(0.11, 0.075, 0.04), vec3(0.16, 0.11, 0.05), n2) * (0.85 + 0.3 * n3);
                vec3 ever = vec3(0.035, 0.06, 0.03);
                floorC = mix(leaves, ever, smoothstep(0.45, 0.65, fbm(vUv * 0.04 + 3.0)));
            } else {
                // 숲 지붕: 나무 꼭대기가 빽빽이 맞붙은 울퉁불퉁한 초록 (가짜 범프로 그늘)
                float c1 = fbm(vUv * 0.11);
                float c2 = vnoise(vUv * 0.42);
                float bx = vnoise(vUv * 0.42 + vec2(0.3, 0.0)) - c2;
                float by = vnoise(vUv * 0.42 + vec2(0.0, 0.3)) - c2;
                n = normalize(n + vec3(bx, by, 0.0) * 2.2 * off);
                floorC = mix(vec3(0.025, 0.05, 0.022), vec3(0.085, 0.13, 0.05), 0.55 * c1 + 0.45 * c2);
            }
            float rocky = smoothstep(0.80, 0.55, n.z);
            albedo = mix(albedo, floorC, off * (1.0 - rocky));
        }
        // 아주 먼 산(능선 고리 2.6 km 너머): 잔무늬가 화면 픽셀보다 잘아 세로 빗금처럼 깜빡이므로 고른 숲 색으로
        if (uStyle < 3.5) albedo = mix(albedo, vec3(0.065, 0.10, 0.045), smoothstep(1300.0, 2000.0, dist));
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
        spec = 0.025; shin = 16.0;  // 해를 마주 볼 때 도로 전체가 은빛으로 번들거리지 않게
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
        // 건물 (uv = 가로 m, 높이 m). 소수부 x 2.5 x 7 = 외관: 0 짙은 벽돌 상가, 1 라임스톤, 2 웜 화이트 아파트, 3 차콜 사무동,
        // 4 그레이지 아파트, 5 슬레이트 유리, 6 브론즈 유리. 그 소수부(sub)는 같은 외관 안의 색 차이.
        // 차분한 무채·웜톤 위주. 창은 칸마다 밝기를 크게 흔들지 않고, 멀어질수록 무늬를 평균색으로 녹인다
        // (작은 칸이 촘촘히 반짝이면 멀리서 구멍 뚫린 것처럼 보여 거북하다).
        float tint = clamp(fract(vMat) * 2.5, 0.0, 0.9999);
        float style = floor(tint * 7.0);
        float sub = fract(tint * 7.0);
        vec2 uv = vUv;
        vec3 rf = reflect(-v, n);
        vec3 skyRf = mix(haze, zenith, clamp(rf.z, 0.0, 1.0));
        float detail = 1.0 - smoothstep(110.0, 360.0, dist);   // 1 가까이 무늬 그대로 ~ 0 멀리 평균색
        if (n.z > 0.7) {
            albedo = mix(vec3(0.30, 0.30, 0.30), vec3(0.40, 0.39, 0.37), sub) * (0.94 + 0.08 * vnoise(uv * 0.3));
        } else if (style > 4.5) {
            // 유리 커튼월: 큰 판(3 m x 층), 가는 멀리언, 층 띠. 칸마다 무작위 밝기 없음 — 하늘 반사로만 결이 생긴다
            bool bronze = style > 5.5;
            vec2 cell = vec2(uv.x / 3.0, uv.y / 4.0);
            vec2 fc = fract(cell);
            float mull = step(fc.x, 0.03) * detail;
            float spand = step(fc.y, 0.07) * detail;
            vec3 g0 = bronze ? mix(vec3(0.19, 0.16, 0.12), vec3(0.25, 0.22, 0.17), sub)
                             : mix(vec3(0.10, 0.13, 0.17), vec3(0.14, 0.18, 0.23), sub);
            vec3 glass = g0 * (0.95 + 0.08 * vnoise(vec2(uv.x * 0.05, uv.y * 0.02))) + mix(vec3(dot(skyRf, vec3(0.3, 0.5, 0.2))), skyRf, 0.45) * (bronze ? 0.18 : 0.22);
            vec3 frameC = bronze ? vec3(0.50, 0.45, 0.37) : vec3(0.24, 0.25, 0.27);
            albedo = mix(glass, frameC, clamp(mull + spand * 0.8, 0.0, 1.0));
            spec = 0.7; shin = 110.0;
            // 밤: 유리 건물은 층마다 몇 칸씩 사무실 불이 켜져 있다 (은은한 흰빛)
            if (uNightK > 0.01) {
                // 층 단위로 한 줄씩: 켜진 층은 그 층 유리 전체가 가로로 길게 빛난다 (칸마다 따로 켜면 모자이크처럼 보였다)
                float fl = floor(cell.y);
                float on = step(0.68, hash(vec2(fl, sub * 17.0 + 3.0))) * (1.0 - spand) * (0.75 + 0.25 * vnoise(vec2(uv.x * 0.08, fl)));
                float litM = mix(0.10, on, detail) * step(1.5, fl);   // 1·2층은 끈다 (3층부터)
                albedo = mix(albedo, vec3(0.80, 0.68, 0.46), litM * uNightK * 0.7);
                emit += litM * uNightK * 0.45;
            }
        } else {
            vec3 wall; vec3 trim; vec2 cs; vec4 wr;   // 벽색, 테두리색, 창 칸 크기(m), 창 범위(x0, x1, y0, y1)
            if (style < 0.5) {        // 짙은 벽돌 (갈색 계열, 칸 잡음 없이)
                wall = mix(vec3(0.33, 0.21, 0.16), vec3(0.40, 0.27, 0.21), sub) * (0.95 + 0.07 * vnoise(uv * 0.8));
                trim = vec3(0.78, 0.76, 0.71); cs = vec2(3.4, 3.3); wr = vec4(0.22, 0.78, 0.26, 0.80);
            } else if (style < 1.5) { // 라임스톤 + 기둥
                wall = mix(vec3(0.70, 0.66, 0.58), vec3(0.79, 0.76, 0.69), sub) * (0.96 + 0.05 * vnoise(uv * 0.6));
                trim = wall * 0.86; cs = vec2(2.8, 3.5); wr = vec4(0.18, 0.82, 0.24, 0.84);
            } else if (style < 2.5) { // 웜 화이트 아파트
                wall = mix(vec3(0.76, 0.75, 0.72), vec3(0.85, 0.84, 0.81), sub) * (0.96 + 0.05 * vnoise(uv * 0.2));
                trim = wall * 1.05; cs = vec2(3.4, 2.9); wr = vec4(0.10, 0.90, 0.30, 0.86);
            } else if (style < 3.5) { // 차콜 사무동 (가로 띠창)
                wall = mix(vec3(0.20, 0.21, 0.22), vec3(0.29, 0.29, 0.30), sub) * (0.96 + 0.05 * vnoise(uv * 0.4));
                trim = vec3(0.15, 0.15, 0.16); cs = vec2(3.0, 3.8); wr = vec4(0.0, 1.0, 0.30, 0.88);
            } else {                  // 그레이지 아파트
                wall = mix(vec3(0.60, 0.56, 0.51), vec3(0.69, 0.65, 0.59), sub) * (0.96 + 0.05 * vnoise(uv * 0.2));
                trim = vec3(0.82, 0.80, 0.76); cs = vec2(3.4, 2.9); wr = vec4(0.12, 0.88, 0.30, 0.84);
            }
            vec2 cell = uv / cs;
            vec2 fc = fract(cell);
            float win = step(wr.x, fc.x) * step(fc.x, wr.y) * step(wr.z, fc.y) * step(fc.y, wr.w);
            float frac = (wr.y - wr.x) * (wr.w - wr.z);          // 창 면적 비율 (멀리서 쓸 평균)
            float lit = hash(floor(cell) + sub * 13.0);
            vec3 glass = vec3(0.10, 0.12, 0.14) * (0.92 + 0.16 * lit * detail) + skyRf * 0.12;
            albedo = mix(wall, glass, mix(frac, win, detail));
            spec = mix(frac, win, detail) * 0.4; shin = 70.0;
            // 밤: 창문 셋에 하나꼴로 따뜻한 집 불빛 (멀리서는 고르게 반짝이는 도시 불빛)
            if (uNightK > 0.01) {
                // 층 단위로 한 줄씩: 켜진 층은 그 층 창문이 가로로 쭉 이어서 빛난다
                float fl = floor(cell.y);
                float on = step(0.66, hash(vec2(fl, sub * 23.0 + 11.0))) * (0.75 + 0.25 * vnoise(vec2(uv.x * 0.1, fl * 1.7)));
                float warm = hash(vec2(fl, sub * 5.3));
                vec3 litC = mix(vec3(0.90, 0.66, 0.40), vec3(0.85, 0.80, 0.68), warm);
                float litM = mix(frac * 0.30, win * on, detail) * step(1.5, fl);   // 1·2층은 끈다 (3층부터)
                albedo = mix(albedo, litC, litM * uNightK * 0.8);
                emit += litM * uNightK * 0.6;
            }
            if (style < 0.5) {
                float lintel = step(wr.x - 0.03, fc.x) * step(fc.x, wr.y + 0.03) * step(wr.w, fc.y) * step(fc.y, wr.w + 0.06);
                albedo = mix(albedo, trim, lintel * detail);
            } else if (style < 1.5) {
                float pil = step(fract(uv.x / (cs.x * 2.0)), 0.12);
                float cor = step(0.94, fc.y) * detail;
                albedo = mix(albedo, trim, max(pil, cor));
            } else if (style < 2.5 || style > 3.5) {
                float band = step(0.86, fc.y);
                albedo = mix(albedo, trim, band * mix(0.4, 1.0, detail));
                float core = step(fract(uv.x / 14.0 + sub), 0.08);
                albedo = mix(albedo, wall * 0.9, core * (1.0 - band));
            } else {
                albedo = mix(albedo, glass + skyRf * 0.10, win * 0.5);
                albedo = mix(albedo, trim, win * step(fc.x, 0.04) * detail);
                spec = win * 0.55; shin = 90.0;
            }
            if (style < 1.5 && uv.y < 4.9) {
                // 1층 상가: 큰 유리 진열창 + 차분한 색 차양 (짙은 초록·남색·차콜·버건디·샌드)
                float shop = floor(uv.x / 8.0);
                float hs = hash(vec2(shop, sub * 31.0));
                vec3 aw = hs < 0.2 ? vec3(0.12, 0.22, 0.17) : hs < 0.4 ? vec3(0.11, 0.14, 0.24) : hs < 0.6 ? vec3(0.17, 0.17, 0.18)
                        : hs < 0.8 ? vec3(0.34, 0.12, 0.13) : vec3(0.66, 0.60, 0.50);
                float fx = fract(uv.x / 8.0);
                float pane = step(0.03, fx) * step(fx, 0.97) * step(0.9, uv.y) * step(uv.y, 3.6);
                vec3 front = mix(trim * 0.55, vec3(0.10, 0.11, 0.12) + skyRf * 0.16 + vec3(0.12, 0.10, 0.07) * hs, pane);
                front = mix(front, aw, step(3.75, uv.y) * step(uv.y, 4.5));
                albedo = front;
                spec = pane * 0.5; shin = 80.0;
            }
        }
    } else if (m < 13.5) {
        albedo = vec3(0.30, 0.29, 0.28) * (0.9 + 0.1 * fbm(vUv * 0.5));
    } else if (m < 14.5) {
        // 가로등 머리: 밤에는 따뜻한 빛으로 켜진다
        albedo = vec3(0.60, 0.60, 0.58); spec = 0.2; shin = 30.0;
        albedo = mix(albedo, vec3(1.0, 0.86, 0.62), uNightK);
        emit = 2.2 * uNightK;
    } else if (m < 15.5) {
        if (dist < 26.0) discard;
        albedo = vec3(0.32, 0.33, 0.34); spec = 0.1; shin = 20.0;
    } else if (m < 17.5) {
        // 나무 카드 (알파 테스트). 비트맵은 알파가 미리 곱해져 있다.
        vec4 t = texture2D(uFoliage, vUv);
        if (t.a < 0.42) discard;
        // 멀어지면 스르르 사라지게 (덩어리 끝에서 뚝 끊기지 않게): 디더로 점점 비운다
        float gone = smoothstep(650.0, 1150.0, dist);
        if (hash(floor(gl_FragCoord.xy)) < gone) discard;
        vec3 c = pow(t.rgb / max(t.a, 0.001), vec3(2.2));
        float var = fract(vMat) * 2.5;
        float gray = dot(c, vec3(0.3, 0.5, 0.2));
        if (vUv.y < 0.5) {
            c *= mix(vec3(0.85, 1.0, 0.75), vec3(1.15, 1.05, 1.0), var);
            gray = dot(c, vec3(0.3, 0.5, 0.2));
            c = mix(vec3(gray), c, 0.6) * 0.75;  // 채도·밝기를 낮춰 장난감 같은 초록을 피한다
        } else {
            // 느티나무 단풍·은행나무 노랑·소나무: 색이 종을 알려 주므로 채도를 덜 낮춘다
            c = mix(vec3(gray), c, 0.85) * (0.78 + 0.12 * var);
        }
        if (uStyle > 3.5 && uStyle < 6.5 && vUv.y > 0.5) {
            // 실사 시안의 활엽수 카드: 숲 지붕 색과 맞춘다
            float g2 = dot(c, vec3(0.3, 0.5, 0.2));
            if (uStyle < 4.5) c = g2 * vec3(1.25, 1.0, 0.75);                       // 잎 진 회갈색
            else if (uStyle > 5.5) c = g2 * mix(vec3(2.0, 0.55, 0.25), vec3(1.8, 1.4, 0.4), var * 0.4);  // 단풍
        }
        if (uStyle > 1.5 && uStyle < 2.5) {
            // 늦가을 시안: 활엽수는 갈색·주황 단풍, 상록수 일부(낙엽송)는 누렇게
            float g2 = dot(c, vec3(0.3, 0.5, 0.2));
            if (vUv.y > 0.5) c = g2 * mix(vec3(1.9, 1.0, 0.45), vec3(1.5, 1.1, 0.6), var * 0.4);
            else if (var > 0.75) c = g2 * vec3(1.7, 1.35, 0.55);
        }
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
        float fog = 1.0 - exp(-dist * 0.00022);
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
    } else if (m < 23.5) {
        // 철도: 자갈 바닥 + 침목
        float sleeper = step(0.62, fract(vUv.x / 0.6));
        albedo = mix(vec3(0.22, 0.20, 0.18), vec3(0.16, 0.13, 0.11), sleeper) * (0.8 + 0.4 * vnoise(vUv * 9.0));
    } else if (m < 24.5) {
        // 지하차도 흡음판: 짙은 바탕에 엇갈린 오돌토돌 돌기 (uv = 미터)
        vec2 q = vUv * 5.0; q.x += 0.5 * floor(q.y);
        float d = length(fract(q) - 0.5);
        float bump = smoothstep(0.42, 0.12, d);
        albedo = mix(vec3(0.05, 0.05, 0.055), vec3(0.17, 0.17, 0.18), bump) * (0.9 + 0.2 * vnoise(vUv * 0.7));
        n = normalize(n + 0.35 * bump * normalize(vec3(fract(q) - 0.5, 0.0)));
        spec = 0.08; shin = 20.0;
    } else if (m < 25.5) {
        // 입구 벽면 타일: 베이지 바탕, 육각으로 엇갈린 오목한 무늬 (uv = 미터)
        vec2 q = vUv * vec2(3.2, 3.6); q.x += 0.5 * floor(q.y);
        float d = length(fract(q) - 0.5);
        float dimple = smoothstep(0.40, 0.18, d);
        albedo = vec3(0.56, 0.52, 0.43) * (1.0 - 0.28 * dimple) * (0.88 + 0.2 * vnoise(vUv * 1.3));
        albedo *= 1.0 - 0.15 * smoothstep(0.5, 1.0, vnoise(vUv * vec2(0.4, 1.5)));  // 빗물 얼룩
        spec = 0.03; shin = 10.0;
    } else if (m < 26.5) {
        // 흰 콘크리트 옹벽 (이음매 4 m)
        float joint = smoothstep(0.015, 0.0, abs(fract(vUv.x / 4.0) - 0.5) - 0.48);
        albedo = vec3(0.66, 0.66, 0.64) * (0.88 + 0.14 * fbm(vec2(vUv.x * 0.6, vP.z * 1.1))) * (1.0 - 0.25 * joint);
        spec = 0.03; shin = 10.0;
    } else {
        // 산 터널 라이닝 (uv = 진행 m, 높이 m): 아래 3 m 밝은 타일 패널, 위는 숏크리트. 조명 줄 빛으로 스스로 밝다
        float panel = 1.0 - step(3.0, vUv.y);
        vec2 tile = fract(vec2(vUv.x / 1.2, vUv.y / 0.6));
        float joint = clamp(step(tile.x, 0.03) + step(tile.y, 0.05), 0.0, 1.0);
        vec3 tiles = vec3(0.62, 0.62, 0.58) * (0.94 + 0.06 * vnoise(vUv * 3.0)) * (1.0 - 0.25 * joint);
        vec3 crete = vec3(0.30, 0.30, 0.29) * (0.8 + 0.3 * fbm(vec2(vUv.x * 0.3, vUv.y * 0.8)));
        albedo = mix(crete, tiles, panel);
        // 8 m 간격 조명 아래가 조금 더 밝다
        float pool = 0.6 + 0.4 * pow(abs(cos(3.14159 * vUv.x / 8.0)), 6.0);
        emit = 0.55 * pool;
        spec = 0.12 * panel; shin = 30.0;
    }

    float ndl = max(dot(n, uSun), 0.0);
    float sh = shadow(n, ndl);
    // 산 그늘: 하늘빛·반사광이 많아 검게 죽지 않는다 (산비탈 전체가 시커먼 판처럼 보이지 않게)
    if ((uStyle > 0.5 && m < 2.5) || (m > 0.42 && m < 0.5)) sh = mix(0.42, 1.0, sh);
    vec3 sunC = uSunCol * 2.3 * uSunI;
    vec3 amb = mix(vec3(0.16, 0.17, 0.18), mix(vec3(0.42, 0.50, 0.64), uZenith * 0.9 + uHaze * 0.2, 0.35), n.z * 0.5 + 0.5);
    amb *= mix(1.3, 1.0, uSunI) * uAmbK;
    float light = ndl + translucent * max(dot(-v, uSun), 0.0);
    // 자연 땅: 해 반대쪽 비탈도 하늘·주변 반사로 초록이 살아 있게 (감싸는 확산광)
    if (m < 2.5) { light = clamp((dot(n, uSun) + 0.45) / 1.45, 0.0, 1.0); amb *= 1.25; }
    vec3 col = albedo * (amb + sunC * light * sh);
    // 밤: 가까운 가로등 빛 웅덩이 (따뜻한 나트륨빛, 바닥 쪽으로 퍼짐)
    if (uNightK > 0.01) {
        vec3 lampL = vec3(0.0);
        for (int i = 0; i < 12; i++) {
            vec3 dl = uLamps[i] - vP;
            float dz = max(dl.z, 0.5);
            float r2 = dot(dl.xy, dl.xy);
            float fall = dz * dz / pow(r2 + dz * dz, 1.5) * 13.0;                 // 아래로 비추는 점광원 (코사인·거리 감쇠)
            lampL += vec3(1.0, 0.80, 0.52) * fall * max(dot(n, normalize(dl)), 0.0);
        }
        col += albedo * lampL * uNightK;
    }
    // 전조등(로우빔): 차 앞 도로에 하얀 부채꼴 불빛, 미등: 차 뒤에 옅은 빨간빛 (차 좌표: x 앞, y 왼쪽)
    if (uHeadlight > 0.01) {
        float fx = vP.x;
        float cone = 1.0 - smoothstep(1.0 + fx * 0.30, 2.2 + fx * 0.42, abs(vP.y));
        float reach = smoothstep(2.0, 6.0, fx) * (1.0 - smoothstep(28.0, 55.0, fx));
        float low = 1.0 - smoothstep(1.2, 3.5, vP.z);
        vec3 headL = vec3(1.0, 0.97, 0.90) * cone * reach * low * 1.6 * (14.0 / (fx + 8.0));
        // 미등: 차 뒤 범퍼(x ≈ -2.0) 바로 뒤에 차 폭(±0.95 m)만큼 납작한 띠 (둥근 빨간 웅덩이처럼 퍼지지 않게)
        // 미등: 뒤 범퍼(x ≈ -2.0) 뒤로 은은하게 번지는 빨간빛 (가장자리 없이 부드럽게 사라짐)
        float bx = max(-fx - 2.0, 0.0);
        float tail = smoothstep(-1.6, -2.2, fx) * exp(-bx * bx / 3.2) * exp(-vP.y * vP.y / 1.1) * low;
        col += albedo * (headL + vec3(1.0, 0.10, 0.07) * tail * 0.32) * uHeadlight;
    }
    vec3 h = normalize(uSun + v);
    col += pow(max(dot(n, h), 0.0), shin) * spec * sunC * sh;
    col += albedo * emit;
    // 대기 원근 (푸르스름한 안개)
    float fog = 1.0 - exp(-dist * 0.00022);
    fog = max(fog, (1.0 - exp(-dist * 0.0022)) * 0.05);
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
uniform vec3 uHor;
uniform vec3 uZen;
uniform vec3 uSunCol;
uniform vec3 uSkySun;
uniform float uSunset;
uniform float uNight;
uniform float uAmbK;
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
    float ch = cos(uHeading), sh = sin(uHeading);
    vec2 w = vec2(d.x * ch - d.y * sh, d.x * sh + d.y * ch);   // 세계 기준 방향 (구름·별이 차와 함께 돌지 않게)
    // 바탕: 지평선 → 천정
    vec3 sky = mix(uHor, uZen, pow(clamp(e, 0.0, 1.0), 0.45));
    if (e < 0.0) sky = uHor * (1.0 - 0.35 * clamp(-e * 6.0, 0.0, 1.0));
    // 해 질 녘: 해 쪽 지평선이 주황으로 타오르고, 반대쪽은 분홍·보랏빛 띠 (지구 그림자 위 '비너스 띠')
    vec2 dh = normalize(d.xy + vec2(1e-5));
    vec2 sh2 = normalize(uSkySun.xy + vec2(1e-5));
    float toward = dot(dh, sh2) * 0.5 + 0.5;                        // 0 반대쪽 ~ 1 해 쪽
    float low = exp(-max(e, 0.0) * 5.0);                            // 지평선 가까이
    vec3 glowC = vec3(1.45, 0.55, 0.22);
    vec3 beltC = vec3(0.80, 0.48, 0.62);
    sky += glowC * pow(toward, 3.0) * low * uSunset * 0.9;
    sky += beltC * pow(1.0 - toward, 2.0) * exp(-abs(e - 0.08) * 9.0) * uSunset * 0.35;
    float cosA = dot(d, uSkySun);
    sky += uSunCol * (0.35 * pow(max(cosA, 0.0), 12.0) + 0.9 * pow(max(cosA, 0.0), 260.0)) * (uSunI + uSunset * 0.6);
    // 해 원반 (지평선 위일 때)
    sky += uSunCol * vec3(9.0, 8.0, 6.5) * smoothstep(0.99955, 0.99985, cosA) * smoothstep(-0.01, 0.01, uSkySun.z) * max(uSunI, uSunset);
    // 별 (밤): 세계 고정 격자에 드문드문, 크기·밝기 제각각
    if (uNight > 0.01 && e > 0.0) {
        vec2 sp = vec2(atan(w.y, w.x) * 140.0, asin(clamp(e, 0.0, 1.0)) * 140.0);
        vec2 cell = floor(sp);
        float hs = hash(cell);
        if (hs > 0.985) {
            vec2 c = vec2(hash(cell + 3.1), hash(cell + 7.7));
            float dd = length(fract(sp) - c);
            float b = (hs - 0.985) / 0.015;
            float star = smoothstep(0.16 + 0.12 * b, 0.0, dd) * (0.4 + 1.6 * b * b);
            sky += vec3(0.9, 0.93, 1.0) * star * uNight * smoothstep(0.02, 0.15, e);
        }
        // 은은한 은하수 띠
        float mw = exp(-pow((w.y * 0.8 + e - 0.35) * 3.0, 2.0)) * fbm(w / max(e, 0.1) * 0.6 + 4.0);
        sky += vec3(0.05, 0.055, 0.08) * mw * uNight;
    }
    // 구름: 낮에는 흰색, 노을에는 아래가 주황·분홍으로 물들고, 밤에는 어두운 그림자처럼
    float ez = max(e, 0.03);
    vec2 uv = w / ez * 1800.0 / 3200.0 + vec2(uTravel * 0.0002, 0.0);
    float c = fbm(uv);
    float cover = smoothstep(0.64, 0.80, c) * smoothstep(0.0, 0.10, e);
    float shade = smoothstep(0.55, 0.85, fbm(uv * 1.7 + 9.0));
    vec3 dayCloud = mix(vec3(1.25, 1.26, 1.28), vec3(0.85, 0.88, 0.95), shade * 0.4);
    vec3 setCloud = mix(vec3(1.35, 0.62, 0.40), vec3(0.62, 0.36, 0.48), shade) * (0.55 + 0.6 * pow(toward, 1.5));
    vec3 cloud = mix(dayCloud * max(uAmbK, 0.15), setCloud, uSunset);
    cloud = mix(cloud, vec3(0.025, 0.03, 0.05), uNight);
    sky = mix(sky, cloud, cover * mix(0.8, 0.55, uNight));
    gl_FragColor = vec4(tonemap(sky), 1.0);
}
"""
}
