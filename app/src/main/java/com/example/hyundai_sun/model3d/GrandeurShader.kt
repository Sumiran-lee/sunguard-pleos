package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.cabin.VehicleGeometry
import java.util.Locale
import kotlin.math.hypot

/**
 * 그랜저 렌더링 셰이더(GLSL ES 1.00).
 *
 * 조명은 선형 공간에서 계산하고 ACES 근사 톤매핑 후 감마 2.2로 내보낸다.
 * - 도장: 메탈릭/펄 베이스(플레이크 반짝임, 플롭) + 클리어코트(프레넬 반사, 날카로운 해 하이라이트), 매트는 거친 반사.
 * - 유리: 프레넬 반사가 셀수록 불투명. 크롬·새틴 금속은 환경 반사.
 * - 가죽: 미세 결(법선 흔들기), 좌석 가로 퀼팅·타공·스티치. 우드: 결이 길게 흐르는 무늬.
 * - 실내 면은 [cabinSun]이 계산한 "창·루프를 지난 햇빛"만 받는다. CabinSunModel.exitWindow 를 그대로 옮긴 것이다.
 * - 바닥 그림자는 해 방향으로 차를 바닥에 눌러 그린다(스텐실로 한 번만).
 *
 * 테스트의 ShaderPort 가 같은 계산을 JVM에서 그대로 하므로, 이 파일을 고치면 ShaderPort 도 같이 고친다.
 */
object GrandeurShader {

    // uKind 값. 0..11 은 Kind.ordinal.
    const val FLOOR = 20f
    const val SHADOW = 21f
    const val SKY = 22f
    const val TUNNEL = 23f
    /** 촬영용 도심 건물([CityScene]). */
    const val CITY = 24f

    const val VERTEX = """
attribute vec3 aPosition;
attribute vec3 aNormal;
attribute vec2 aUv;
attribute vec2 aAo;
uniform mat4 uVp;
uniform mat4 uModel;
uniform float uFlat;
uniform vec3 uShadowDir;
varying vec3 vPos;
varying vec3 vNormal;
varying vec2 vUv;
varying vec2 vAo;
void main() {
    vec4 p = uModel * vec4(aPosition, 1.0);
    if (uFlat > 0.5) {
        p.xyz = p.xyz - uShadowDir * (p.z / uShadowDir.z);
        p.z = 0.003;
    }
    vPos = p.xyz;
    vNormal = (uModel * vec4(aNormal, 0.0)).xyz;
    vUv = aUv;
    vAo = aAo;
    gl_Position = uVp * p;
}
"""

    private fun f(v: Double) = String.format(Locale.US, "%.5f", v)

    /** 분석 모델과 같은 실내 상자 상수. */
    fun cabinConstants(g: VehicleGeometry = VehicleGeometries.GRANDEUR): String {
        val wb = g.windshieldBottom
        val wt = g.windshieldTop
        val wl = hypot(wt.z - wb.z, wb.x - wt.x)
        val wnx = (wt.z - wb.z) / wl
        val wnz = (wb.x - wt.x) / wl
        val rb = g.rearGlassBottom
        val rt = g.rearGlassTop
        val rl = hypot(rt.z - rb.z, rt.x - rb.x)
        val rnx = -(rt.z - rb.z) / rl
        val rnz = (rt.x - rb.x) / rl
        val roof = g.roofGlass!!
        val glass = g.sideGlass
        require(glass.size == 3) { "셰이더는 옆창 3개(1열, 2열, 오페라)를 가정한다" }
        return buildString {
            appendLine("const float ROOF_Z = ${f(g.roofZ)};")
            appendLine("const float GHW = ${f(g.glassHalfWidth)};")
            appendLine("const float BELT_Z = ${f(g.beltlineZ)};")
            appendLine("const vec2 W_N = vec2(${f(wnx)}, ${f(wnz)});")
            appendLine("const float W_O = ${f(wnx * wb.x + wnz * wb.z)};")
            appendLine("const float W_BOTTOM_Z = ${f(wb.z)};")
            appendLine("const vec2 W_B = vec2(${f(wb.x)}, ${f(wb.z)});")
            appendLine("const vec2 W_T = vec2(${f(wt.x)}, ${f(wt.z)});")
            appendLine("const float A_ON_W = ${f(g.aPillarWidthOnWindshield)};")
            appendLine("const float A_ON_S = ${f(g.aPillarWidthOnSide)};")
            appendLine("const vec2 R_N = vec2(${f(rnx)}, ${f(rnz)});")
            appendLine("const float R_O = ${f(rnx * rb.x + rnz * rb.z)};")
            appendLine("const float R_BOTTOM_Z = ${f(rb.z)};")
            appendLine("const float R_PILLAR = ${f(g.rearPillarWidthOnRearGlass)};")
            appendLine("const vec2 G1 = vec2(${f(glass[0].rearX)}, ${f(glass[0].frontX)});")
            appendLine("const vec2 G2 = vec2(${f(glass[1].rearX)}, ${f(glass[1].frontX)});")
            appendLine("const vec2 G3 = vec2(${f(glass[2].rearX)}, ${f(glass[2].frontX)});")
            appendLine("const vec3 ROOF_G = vec3(${f(roof.frontX)}, ${f(roof.rearX)}, ${f(roof.halfWidth)});")
            // 실내로 볼 상자: 앞 격벽 ~ 뒷좌석 뒤, 옆은 차체 안쪽
            appendLine("const vec3 BOX_MIN = vec3(-1.40, -0.90, 0.28);")
            appendLine("const vec3 BOX_MAX = vec3(1.08, 0.90, 1.42);")
        }
    }

    val FRAGMENT: String by lazy { FRAGMENT_HEAD + cabinConstants() + FRAGMENT_BODY }

    private const val FRAGMENT_HEAD = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec3 vPos;
varying vec3 vNormal;
varying vec2 vUv;
varying vec2 vAo;
uniform vec3 uEye;
uniform vec3 uSun;
uniform float uSunI;
uniform float uShadowFade;
uniform float uShadowAlpha;
uniform float uCabinDim;
uniform float uTunnel;
uniform float uTunnelExit;
uniform vec4 uAmbientFront;
uniform vec4 uAmbientLeft;
uniform vec4 uAmbientRight;
uniform vec4 uAmbientRear;
uniform vec4 uAmbientRoof;
uniform vec3 uColor;
uniform vec3 uInside;
uniform float uInsideKind;
uniform float uAlpha;
uniform float uKind;
uniform float uCoat;
uniform float uCabin;
uniform vec4 uHi;
uniform float uReflect;
uniform float uEmit;
uniform float uOutdoor;
uniform float uRoad;
uniform float uTravel;
uniform float uTex;
uniform float uQuilt;
// 전동 커튼: x = 아직 안 올라온 비율(0 = 다 올라옴), y = 올라오는 방향(0: uv.y, 1: 1 - uv.x)
uniform vec2 uReveal;
uniform vec3 uCenter;
uniform vec3 uBg;
uniform vec3 uRoofA;
uniform vec3 uRoofB;
uniform vec3 uCurtain;
uniform vec4 uVisor;
uniform sampler2D uScreen;
// 해 색(아침·석양은 붉게), 차가 건물 그림자 속이면 0(차에만), 실내를 올린 높이(싼타페), 도심 보도
uniform vec3 uSunTint;
uniform float uCarLit;
uniform float uCabinLift;
uniform float uCity;
"""

    private const val FRAGMENT_BODY = """
float hash(vec3 p) {
    p = fract(p * 0.3183099 + vec3(0.71, 0.113, 0.419));
    p *= 17.0;
    return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
}

float vnoise(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    float a = mix(hash(i), hash(i + vec3(1.0, 0.0, 0.0)), f.x);
    float b = mix(hash(i + vec3(0.0, 1.0, 0.0)), hash(i + vec3(1.0, 1.0, 0.0)), f.x);
    float c = mix(hash(i + vec3(0.0, 0.0, 1.0)), hash(i + vec3(1.0, 0.0, 1.0)), f.x);
    float d = mix(hash(i + vec3(0.0, 1.0, 1.0)), hash(i + vec3(1.0, 1.0, 1.0)), f.x);
    return mix(mix(a, b, f.y), mix(c, d, f.y), f.z);
}

// 가장자리가 w 만큼 흐린 구간 [lo, hi]
float band(float v, float lo, float hi, float w) {
    return smoothstep(lo - w, lo + w, v) * (1.0 - smoothstep(hi - w, hi + w, v));
}

// 환경: 스튜디오 또는 야외(하늘, 아스팔트).
// 스튜디오는 흰 바닥과 벽, 차 길이로 긴 천장 소프트박스, 양옆 벽의 긴 띠 조명. 차 옆면에 긴 하이라이트가 흐르게 하는 배치다.
vec3 env(vec3 r, float rough) {
    float w = 0.02 + rough * 0.45;
    vec3 c;
    if (uOutdoor > 0.5) {
        vec3 sky = mix(vec3(0.86, 0.90, 0.95), vec3(0.36, 0.54, 0.84), smoothstep(0.0, 0.75, r.z));
        vec3 ground = vec3(0.075, 0.08, 0.085);
        c = mix(ground, sky, smoothstep(-w, w, r.z));
        c += vec3(0.25) * (1.0 - smoothstep(0.0, 0.12 + rough, abs(r.z - 0.02)));
    } else {
        // 아래: 멀리 보이는 바닥은 밝고, 차 밑을 내려다보는 방향은 어둡다
        vec3 ground = vec3(mix(0.50, 0.12, smoothstep(0.02, 0.75, -r.z)));
        // 위: 벽은 수평선에서 밝고 위로 갈수록 조금 어둡다
        vec3 wall = vec3(mix(0.62, 0.34, smoothstep(0.0, 0.75, r.z)));
        c = mix(ground, wall, smoothstep(-w, w, r.z + 0.01));
        float e = 0.04 + rough * 0.55;
        // 천장 소프트박스: 천장면 좌표 (x/z, y/z)
        float up = max(r.z, 0.05);
        float top = band(r.x / up, -2.6, 2.6, e * 2.0) * band(r.y / up, -0.62, 0.62, e) * smoothstep(0.05, 0.25, r.z);
        // 옆 벽 띠 조명: 벽면 좌표 (x/|y|, z/|y|)
        float sy = max(abs(r.y), 0.05);
        float strip = band(r.z / sy, 0.20, 0.50, e * 0.6) * band(r.x / sy, -3.2, 3.2, e * 2.0) * smoothstep(0.05, 0.30, abs(r.y));
        // 앞·뒤 낮은 채움 조명
        float sx = max(abs(r.x), 0.05);
        float fill = band(r.z / sx, 0.10, 0.34, e * 0.6) * band(r.y / sx, -1.3, 1.3, e * 2.0) * smoothstep(0.10, 0.40, abs(r.x));
        float soft = 1.0 - rough * 0.55;
        c += (vec3(3.2) * top + vec3(2.3) * strip + vec3(1.2) * fill) * soft;
        c += vec3(0.20) * rough;
    }
    if (uTunnel > 0.5) c = mix(c, vec3(0.035, 0.035, 0.04), 0.88);
    return c;
}

// Soft local illumination from the real cabin strips. Coordinates are in vehicle metres.
vec3 ambientLight(vec3 p) {
    float front = exp(-pow((p.x - 0.62) / 0.36, 2.0) - pow((p.z - 0.945) / 0.34, 2.0));
    float span = 1.0 - smoothstep(1.3, 1.8, abs(p.x + 0.25));
    float left = exp(-pow((p.y - 0.79) / 0.33, 2.0) - pow((p.z - 0.845) / 0.36, 2.0)) * span;
    float right = exp(-pow((p.y + 0.79) / 0.33, 2.0) - pow((p.z - 0.845) / 0.36, 2.0)) * span;
    float rear = exp(-pow((p.x + 1.35) / 0.32, 2.0) - pow((p.z - 1.015) / 0.30, 2.0));
    float roof = exp(-pow((p.z - 1.37) / 0.32, 2.0)) * (1.0 - smoothstep(0.7, 1.2, abs(p.x + 0.5)));
    return (uAmbientFront.rgb * uAmbientFront.a * front + uAmbientLeft.rgb * uAmbientLeft.a * left +
        uAmbientRight.rgb * uAmbientRight.a * right + uAmbientRear.rgb * uAmbientRear.a * rear +
        uAmbientRoof.rgb * uAmbientRoof.a * roof) * 1.8;
}

// CabinSunModel.exitWindow 와 같은 판정. 1: 창·투명 루프를 지난 햇빛, 0: 차체·커튼·불투명 루프·선바이저에 가림.
float cabinSun(vec3 p, vec3 l) {
    if (l.z <= 0.0) return 0.0;
    float best = 1e9;
    float face = -1.0;
    float t = (ROOF_Z - p.z) / l.z;
    if (t >= 0.0 && t < best) { best = t; face = 0.0; }
    if (l.y > 1e-6) {
        t = (GHW - p.y) / l.y;
        if (t >= 0.0 && t < best) { best = t; face = 1.0; }
    }
    if (l.y < -1e-6) {
        t = (GHW + p.y) / -l.y;
        if (t >= 0.0 && t < best) { best = t; face = 2.0; }
    }
    float aw = W_N.x * l.x + W_N.y * l.z;
    if (aw > 1e-6) {
        t = (W_O - (W_N.x * p.x + W_N.y * p.z)) / aw;
        if (t >= 0.0 && t < best) { best = t; face = 3.0; }
    }
    float ar = R_N.x * l.x + R_N.y * l.z;
    if (ar > 1e-6) {
        t = (R_O - (R_N.x * p.x + R_N.y * p.z)) / ar;
        if (t >= 0.0 && t < best) { best = t; face = 4.0; }
    }
    if (face < 0.0) return 0.0;
    vec3 h = p + l * best;

    // 선바이저(실내에서 먼저 만난다)
    if (l.x > 1e-6) {
        float tv = (0.39 - p.x) / l.x;
        vec3 v = p + l * tv;
        if (tv > 0.0 && tv < best && v.z > 1.205 && v.z < ROOF_Z) {
            if (uVisor.x > 0.5 && v.y > 0.17 && v.y < 0.57) return 0.0;
            if (uVisor.z > 0.5 && v.y < -0.17 && v.y > -0.57) return 0.0;
        }
    }
    if (abs(l.y) > 1e-6) {
        float side = sign(l.y);
        float tv = (side * 0.60 - p.y) / l.y;
        vec3 v = p + l * tv;
        if (tv > 0.0 && tv < best && v.z > 1.195 && v.z < ROOF_Z && v.x > -0.06 && v.x < 0.34) {
            if (side > 0.0 && uVisor.y > 0.5) return 0.0;
            if (side < 0.0 && uVisor.w > 0.5) return 0.0;
        }
    }

    if (face < 0.5) {
        if (h.x > ROOF_G.x || h.x < ROOF_G.y || abs(h.y) > ROOF_G.z) return 0.0;
        float row = clamp(floor((ROOF_G.x - h.x) / (ROOF_G.x - ROOF_G.y) * 6.0), 0.0, 5.0);
        vec3 zones = row < 2.5 ? uRoofA : uRoofB;
        float r3 = row < 2.5 ? row : row - 3.0;
        float clear = r3 < 0.5 ? zones.x : (r3 < 1.5 ? zones.y : zones.z);
        return clear;
    }
    if (face > 2.5 && face < 3.5) {
        if (h.z < W_BOTTOM_Z) return 0.0;
        if (abs(h.y) > GHW - A_ON_W) return 0.0;
        return 1.0;
    }
    if (face > 3.5) {
        if (h.z < R_BOTTOM_Z) return 0.0;
        if (abs(h.y) > GHW - R_PILLAR) return 0.0;
        return 1.0 - uCurtain.z;
    }
    // 옆창
    if (h.z < BELT_Z) return 0.0;
    float wx = W_B.x + (h.z - W_B.y) * (W_T.x - W_B.x) / (W_T.y - W_B.y);
    if (h.x > wx - A_ON_S) return 0.0;
    bool left = face < 1.5;
    if (h.x >= G1.x && h.x <= G1.y) return 1.0;
    if (h.x >= G2.x && h.x <= G2.y) return 1.0 - (left ? uCurtain.x : uCurtain.y);
    if (h.x >= G3.x && h.x <= G3.y) return 1.0;
    return 0.0;
}

bool inCabin(vec3 p) {
    return p.x > BOX_MIN.x && p.x < BOX_MAX.x && p.y > BOX_MIN.y && p.y < BOX_MAX.y && p.z > BOX_MIN.z && p.z < BOX_MAX.z;
}

vec3 tonemap(vec3 x) {
    x *= 0.62;
    vec3 m = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
    return pow(clamp(m, 0.0, 1.0), vec3(1.0 / 2.2));
}

float fresnel(float ndv, float f0) {
    float k = 1.0 - ndv;
    float k2 = k * k;
    return f0 + (1.0 - f0) * k2 * k2 * k;
}

void main() {
    vec3 v = normalize(uEye - vPos);
    if (uKind > 23.5) {
        // 도심 건물: 콘크리트·석재·유리 커튼월. 창 격자(층 3.4 m, 간격 2.4 m), 해 쪽 면은 밝고 창은 해를 반사, 멀면 배경색으로 녹는다.
        vec3 n = normalize(vNormal);
        float tone = vAo.x;
        bool tower = tone > 0.8;
        vec3 wallC = tower ? vec3(0.20, 0.27, 0.34) : mix(vec3(0.42, 0.43, 0.45), vec3(0.70, 0.64, 0.56), tone / 0.8);
        vec2 cell = fract(vUv / vec2(tower ? 1.6 : 2.4, 3.4));
        float win = vAo.y > 0.5 || vUv.y < 3.6 ? 0.0 : step(0.14, cell.x) * step(cell.x, 0.86) * step(0.30, cell.y) * step(cell.y, 0.86);
        vec3 l = normalize(uSun);
        vec3 sunColor = vec3(1.0, 0.95, 0.86) * 1.9 * uSunTint;
        float ndl = max(dot(n, l), 0.0);
        vec3 glassC = mix(vec3(0.10, 0.13, 0.17), vec3(0.42, 0.52, 0.64), 0.5 + 0.5 * vnoise(floor(vec3(vUv / vec2(2.4, 3.4), tone * 9.0))));
        vec3 base = vAo.y > 0.5 ? vec3(0.36, 0.37, 0.38) : mix(wallC, glassC, win * (tower ? 0.35 : 0.9));
        vec3 amb = mix(vec3(0.16, 0.17, 0.19), vec3(0.42, 0.45, 0.50), n.z * 0.5 + 0.5) * mix(vec3(1.0), uSunTint, 0.35);
        vec3 col = base * (amb + sunColor * ndl * uSunI * 0.85);
        vec3 hh = normalize(l + v);
        col += sunColor * pow(max(dot(n, hh), 0.0), 220.0) * (win + (tower ? 0.6 : 0.0)) * uSunI * 1.4;
        col = mix(col, uBg, smoothstep(70.0, 230.0, length(vPos.xy - vec2(25.0, 0.0))));
        gl_FragColor = vec4(tonemap(col), 1.0);
        return;
    }
    if (uKind > 22.5) {
        if (vPos.x > uTunnelExit) discard;
        float stripe = 1.0 - smoothstep(0.32, 0.40, abs(mod(vPos.x + uTravel + 6.0, 12.0) - 6.0));
        float lamps = stripe * smoothstep(4.8, 5.65, vPos.z) * (1.0 - smoothstep(2.3, 2.8, abs(vPos.y)));
        float grain = vnoise(vPos * 9.0);
        vec3 wall = vec3(0.035, 0.038, 0.043) * (0.85 + 0.3 * grain) + vec3(0.16, 0.14, 0.10) * stripe;
        gl_FragColor = vec4(tonemap(mix(wall, vec3(2.2, 1.8, 1.2), lamps)), 1.0);
        return;
    }
    if (uKind > 21.5) {
        // 하늘: 지평선은 배경색(바닥이 녹아드는 색), 위로 갈수록 맑은 하늘색. 톤매핑 없이 그대로.
        float t = smoothstep(0.0, 0.45, -v.z);
        vec3 sky = mix(tonemap(uBg), vec3(0.60, 0.73, 0.88) * mix(vec3(1.0), uSunTint, 0.3), t);
        // 실제 해 위치의 해 원반과 번짐(운전석에서 보면 앞유리 너머 눈부심)
        float s = max(dot(-v, normalize(uSun)), 0.0);
        sky += vec3(1.0, 0.93, 0.78) * uSunTint * (smoothstep(0.99955, 0.99975, s) + 0.35 * pow(s, 300.0) + 0.12 * pow(s, 12.0)) * uSunI;
        gl_FragColor = vec4(min(sky, vec3(1.0)), 1.0);
        return;
    }
    if (uKind > 20.5) {
        // 투명 배경(작은 뷰)에서는 그림자를 차 주변에서 흐려 뷰 가장자리에서 잘리지 않게 한다.
        float fade = uShadowFade > 0.0 ? 1.0 - smoothstep(uShadowFade * 0.45, uShadowFade, length(vPos.xy)) : 1.0;
        gl_FragColor = vec4(0.0, 0.0, 0.0, uShadowAlpha * uSunI * fade);
        return;
    }
    if (uKind > 19.5) {
        // 바닥: 배경색 그대로, 차 밑 접지 그림자. 도로 모드면 아스팔트와 차선.
        vec2 q = vPos.xy;
        // 접지 그림자: 차 밑은 짙고(코어) 둘레로 부드럽게 번진다
        vec2 sq = vec2(abs(q.x + 0.07) / 2.50, abs(q.y) / 0.93);
        float sd = pow(pow(sq.x, 4.0) + pow(sq.y, 4.0), 0.25);
        float contact = 0.72 * (1.0 - smoothstep(0.70, 1.06, sd)) + 0.28 * exp(-pow(sd / 1.22, 6.0));
        vec3 c = uBg;
        if (uRoad > 0.5) {
            float asphaltN = vnoise(vec3(q * 7.0, 0.0)) * 0.5 + vnoise(vec3(q * 31.0, 1.0)) * 0.5;
            vec3 asphalt = vec3(0.115, 0.12, 0.13) * (0.88 + 0.24 * asphaltN);
            float roadMask = 1.0 - smoothstep(5.3, 5.6, abs(q.y));
            vec3 shoulder = vec3(0.62, 0.66, 0.62);
            if (uCity > 0.5) {
                // 보도블록(0.5 m) + 연석
                vec2 qs = vec2(q.x + uTravel, q.y);
                vec2 tile = abs(fract(qs / 0.5) - 0.5);
                float joint = smoothstep(0.46, 0.49, max(tile.x, tile.y));
                shoulder = vec3(0.50, 0.50, 0.49) * (0.92 + 0.12 * vnoise(vec3(floor(qs / 0.5), 3.0))) * (1.0 - 0.18 * joint);
                shoulder = mix(shoulder, vec3(0.70, 0.70, 0.68), 1.0 - smoothstep(0.08, 0.14, abs(abs(q.y) - 5.45)));
            }
            c = mix(shoulder, asphalt, roadMask);
            float dash = step(5.0, mod(q.x + uTravel, 11.0));
            float lane = (1.0 - smoothstep(0.05, 0.08, abs(abs(q.y) - 1.8))) * dash;
            float edge = 1.0 - smoothstep(0.06, 0.09, abs(abs(q.y) - 5.0));
            c = mix(c, vec3(0.86, 0.86, 0.82), max(lane, edge) * 0.9);
            if (uTunnel > 0.5 && q.x < uTunnelExit) {
                float lamp = 1.0 - smoothstep(0.4, 3.0, abs(mod(q.x + uTravel + 6.0, 12.0) - 6.0));
                c *= 0.16 + 0.16 * lamp;
            }
            c *= 1.0 - 0.55 * contact;
            c = mix(c, uBg, smoothstep(40.0, 150.0, length(q - vec2(25.0, 0.0))));
        } else {
            c *= 1.0 - 0.62 * contact;
            c = mix(c, uBg, smoothstep(6.0, 14.0, length(q)));
        }
        gl_FragColor = vec4(tonemap(c), 1.0);
        return;
    }

    vec3 n = normalize(vNormal);
    bool back = dot(n, v) < 0.0;
    if (back) n = -n;
    float kind = uKind;
    vec3 base = uColor;
    float ao = vAo.x;
    if (back && uCabin > 1.5) {
        base = uInside;
        kind = uInsideKind;
        ao = vAo.y;
    }
    float ndv = max(dot(n, v), 0.001);
    vec3 l = normalize(uSun);

    // 이 면에 닿는 햇빛: 바깥 면은 그대로, 실내 면은 창·루프를 지난 빛만.
    float lit = uSunI * uCarLit;
    vec3 cp = vPos - vec3(0.0, 0.0, uCabinLift);
    bool interior = (uCabin > 0.5 && uCabin < 1.5) || (uCabin > 1.5 && back);
    if (interior && inCabin(cp)) lit *= cabinSun(cp, l);

    // 가죽 결: 법선을 미세하게 흔든다
    if (abs(kind - 7.0) < 0.1) {
        vec3 g = vPos * 620.0;
        float n0 = vnoise(g);
        vec3 grad = vec3(vnoise(g + vec3(0.37, 0.0, 0.0)) - n0, vnoise(g + vec3(0.0, 0.37, 0.0)) - n0, vnoise(g + vec3(0.0, 0.0, 0.37)) - n0);
        n = normalize(n - grad * 0.22);
    }

    // 좌석 퀼팅·타공·스티치
    float seam = 0.0;
    float perf = 0.0;
    float stitch = 0.0;
    if (uQuilt > 0.5 && uQuilt < 2.5) {
        float dy = abs(vPos.y - uCenter.y);
        float insert = uQuilt > 1.5 ? 0.075 : 0.125;
        float s = abs(n.z) > 0.6 ? vPos.x : vPos.z;
        bool front = n.z > 0.6 || n.x > 0.35;
        if (dy < insert && front) {
            float ch = fract(s / 0.072);
            seam = 1.0 - smoothstep(0.0, 0.07, min(ch, 1.0 - ch));
            float bulge = (ch - 0.5) * 0.35;
            if (abs(n.z) > 0.6) n = normalize(n + vec3(-bulge, 0.0, 0.0)); else n = normalize(n + vec3(0.0, 0.0, -bulge));
            vec2 cell = fract(vec2(s, vPos.y) / 0.0075) - 0.5;
            float near = 1.0 - smoothstep(0.7, 1.6, length(uEye - vPos));
            perf = (1.0 - smoothstep(0.16, 0.24, length(cell))) * near;
        }
        stitch = front ? 1.0 - smoothstep(0.0015, 0.003, abs(dy - insert)) : 0.0;
    }

    float ndl = max(dot(n, l), 0.0);
    vec3 h = normalize(l + v);
    float ndh = max(dot(n, h), 0.0);
    vec3 r = reflect(-v, n);
    vec3 sunColor = vec3(1.0, 0.95, 0.86) * 1.9 * uSunTint;
    vec3 ambient = uOutdoor > 0.5 ? mix(vec3(0.15, 0.15, 0.16), vec3(0.50, 0.52, 0.56), n.z * 0.5 + 0.5)
        : mix(vec3(0.30, 0.30, 0.31), vec3(0.62, 0.63, 0.65), n.z * 0.5 + 0.5);
    if (interior) ambient = mix(vec3(0.27, 0.27, 0.275), vec3(0.40, 0.405, 0.41), n.z * 0.5 + 0.5);
    ambient *= mix(1.0, 0.14, uCabinDim);
    // 실내 면은 굽힌 AO(3 cm 복셀)가 넓은 패널에 얼룩처럼 보이므로 대비를 줄인다
    if (interior) ao = 0.45 + 0.55 * ao;
    ambient *= ao;
    vec3 diffuseLight = ambient + sunColor * ndl * lit;
    if (interior) diffuseLight += ambientLight(cp) * ao;
    vec3 col;
    float alpha = uAlpha;

    if (kind < 0.5) {
        // 도장: 메탈릭 베이스(거친 금속 반사 + 플롭) 위에 클리어코트(프레넬로 선명한 환경 반사)
        float metal = uCoat < 0.5 ? 1.0 : (uCoat < 1.5 ? 0.70 : 0.40);
        bool matte = uCoat > 1.5;
        vec3 flop = base * mix(1.0, 0.55 + 0.60 * pow(ndv, 0.7), metal);
        col = flop * diffuseLight * mix(1.0, 0.55, metal);
        col += base * env(r, 0.42) * 0.80 * metal * ao;
        col += base * pow(ndh, 24.0) * ndl * lit * 1.4 * metal;
        if (uCoat > 0.5 && uCoat < 1.5) col += vec3(0.020, 0.018, 0.030) * pow(1.0 - ndv, 2.0) * ao;
        float glint = step(0.986, hash(floor(vPos * 900.0))) * pow(ndh, 60.0) * ndl * lit * metal * (matte ? 0.0 : 4.0);
        col += vec3(glint);
        float F = fresnel(ndv, 0.045) * (matte ? 0.35 : 1.0);
        // 밝은 도장(흰색)은 환경 반사가 흰 바탕에 묻혀 광택이 안 보인다. 실차 사진처럼 반사(지평선·조명 띠·땅)가 보이게
        // 클리어코트 비중을 바탕 밝기만큼 올린다. 은색·짙은 색은 그대로.
        float light = smoothstep(0.45, 0.80, dot(base, vec3(0.333)));
        F = mix(F, min(1.0, F * 2.6 + 0.04), light * (matte ? 0.25 : 1.0));
        vec3 coat = env(r, matte ? 0.55 : 0.0) * mix(0.35, 1.0, ao);
        col = col * (1.0 - F) + coat * F;
        col += sunColor * pow(ndh, matte ? 30.0 : 900.0) * ndl * lit * (matte ? 0.05 : 3.0);
    } else if (kind < 1.5) {
        // 유리: 짙은 틴트. 프레넬 반사가 셀수록 불투명
        float F = fresnel(ndv, 0.05) * uReflect;
        vec3 refl = env(r, 0.0) * 0.85;
        vec3 tint = base * (0.10 + 0.20 * ambient);
        float a = clamp(alpha + F * (1.0 - alpha), 0.0, 1.0);
        col = (tint * alpha * (1.0 - F) + refl * F) / max(a, 0.001);
        col += sunColor * pow(ndh, 600.0) * ndl * lit * 2.0 * uReflect / max(a, 0.001);
        alpha = a;
    } else if (kind < 2.5) {
        // 피아노 블랙·광택 플라스틱
        float F = fresnel(ndv, 0.045);
        col = base * diffuseLight * (1.0 - F) + env(r, 0.03) * F * mix(0.4, 1.0, ao);
        col += sunColor * pow(ndh, 400.0) * ndl * lit * 1.2;
    } else if (kind < 3.5) {
        // 무광 플라스틱
        col = base * diffuseLight + sunColor * pow(ndh, 16.0) * ndl * lit * 0.03;
    } else if (kind < 4.5) {
        // 크롬
        float F = fresnel(ndv, 0.6);
        col = env(r, 0.03) * mix(base, vec3(1.0), F) * mix(0.45, 1.0, ao) * 0.95;
        col += sunColor * pow(ndh, 500.0) * ndl * lit * 3.0;
    } else if (kind < 5.5) {
        // 램프·앰비언트: 켜지면 발광, 꺼지면 투명 커버 속 금속 반사
        vec3 off = base * diffuseLight * 0.25 + env(r, 0.05) * fresnel(ndv, 0.06);
        col = mix(off, base * 2.6, uEmit);
    } else if (kind < 6.5) {
        // 디스플레이: 켜진 화면은 자체 발광, 위에 유리 반사
        vec3 screen = uTex > 0.5 ? pow(texture2D(uScreen, vUv).rgb, vec3(2.2)) * 1.05 : base * 0.6;
        col = screen + env(r, 0.02) * fresnel(ndv, 0.04) * 0.5;
    } else if (kind < 7.5) {
        // 가죽
        vec3 b = base * (0.97 + 0.06 * vnoise(vPos * 160.0));
        b *= 1.0 - 0.35 * seam;
        b *= 1.0 - 0.45 * perf;
        b = mix(b, vec3(0.55) * (b + 0.1), stitch * 0.5);
        col = b * diffuseLight;
        col += sunColor * pow(ndh, 14.0) * ndl * lit * 0.07;
        col += env(r, 0.6) * fresnel(ndv, 0.035) * 0.55 * ao;
    } else if (kind < 8.5) {
        // 우드: 결이 y(가로)로 길게 흐른다
        float grain = vnoise(vec3(vPos.x * 160.0, vPos.y * 5.0, vPos.z * 160.0));
        float fine = vnoise(vec3(vPos.x * 900.0, vPos.y * 22.0, vPos.z * 900.0));
        vec3 b = base * (0.68 + 0.55 * grain) * (0.9 + 0.2 * fine);
        float F = fresnel(ndv, 0.04);
        col = b * diffuseLight * (1.0 - F) + env(r, 0.18) * F * ao;
        col += sunColor * pow(ndh, 80.0) * ndl * lit * 0.25;
    } else if (kind < 9.5) {
        // 타이어 고무
        col = base * diffuseLight + sunColor * pow(ndh, 10.0) * ndl * lit * 0.025 + env(r, 0.7) * fresnel(ndv, 0.03) * 0.25 * ao;
    } else if (kind < 10.5) {
        // 직물(천장·카펫·커튼)
        vec3 b = base * (0.965 + 0.07 * vnoise(vPos * 420.0));
        if (uQuilt > 2.5) {
            // 망사: 가는 올 사이로 살짝 비친다. 올라오는 끝에는 짙은 가로 막대.
            float rise = uReveal.y > 0.5 ? 1.0 - vUv.x : vUv.y;
            float top = 1.0 - uReveal.x;
            if (rise > top) discard;
            vec2 cell = abs(fract(vUv * vec2(260.0, 150.0)) - 0.5);
            float weave = smoothstep(0.10, 0.24, cell.x) * smoothstep(0.10, 0.24, cell.y);
            b *= 0.60 + 0.40 * weave;
            alpha *= 0.86 + 0.14 * weave;
            float bar = smoothstep(top - 0.034, top - 0.026, rise);
            b = mix(b, vec3(0.018, 0.019, 0.021), bar);
            alpha = mix(alpha, 1.0, bar);
        }
        col = b * diffuseLight + b * pow(1.0 - ndv, 3.0) * 0.25 * ao;
    } else {
        // 헤어라인 알루미늄
        float lines = vnoise(vec3(vPos.x * 6.0, vPos.y * 1400.0, vPos.z * 6.0));
        vec3 b = base * (0.88 + 0.22 * lines);
        col = b * env(r, 0.22) * 0.95 * mix(0.5, 1.0, ao) + b * diffuseLight * 0.30;
        col += sunColor * pow(ndh, 60.0) * ndl * lit * 0.6;
    }

    if (uHi.w > 0.0) {
        vec3 hiCol = uHi.rgb * (0.70 + 0.30 * n.z) * 1.15;
        col = mix(col, hiCol, uHi.w);
    }
    gl_FragColor = vec4(tonemap(col), alpha);
}
"""
}
