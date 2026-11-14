package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3

/**
 * 렌즈 후처리: 장면을 한 번 그린 뒤 화면 공간에서
 * - 해: 실제 광원처럼 뜨거운 원반, 넓게 퍼지는 헤일로, 별빛 갈래, 가로 줄무늬, 렌즈 고스트(보케 원반)
 * - 빛줄기: 해 쪽으로 번지는 산란광. 차체·필러 실루엣 사이로 새어 나온다
 * - 블룸: 밝은 반사·앰비언트 띠가 퍼진다
 * - 심도: 초점 거리 밖은 원형 보케로 흐려진다(밝은 점일수록 또렷한 원반)
 * 앱(GrandeurView)과 웹 미리보기(grandeur.js)가 같은 GLSL 을 쓴다.
 */
object PostFx {

    /** 해 기준점. w=0 이면 무한히 먼 방향(도로 장면), w=1 이면 스튜디오 카드의 차 둘레 돔 위 점. */
    data class Params(
        val sun: FloatArray,
        val sunStrength: Float,
        /** 초점에서 벗어난 비율이 이만큼은 선명하게 둔다. */
        val focusTolerance: Float,
        /** 흐림 세기(0~1). 화면 높이 대비 최대 반경은 [MAX_BLUR]. */
        val aperture: Float,
        val bloom: Float,
        val vignette: Float,
        /** 초점 거리(m). 0 이면 카메라에서 바라보는 점까지. */
        val focusM: Float = 0f,
        /** 초점보다 가까운 쪽 흐림 배율(실내는 앞 좌석이 너무 흐려지지 않게 낮춘다). */
        val nearBlur: Float = 1f,
        /** 밝은 스튜디오 배경: 흰 빛이 묻히지 않게 금빛으로 덮어 그린다. */
        val warm: Float = 0f,
    )

    /** 스튜디오 카드에서 해를 차 중심에서 이 거리(m)의 돔 위에 둔다. 지면 원(3.2 m)보다 바깥. */
    const val STUDIO_SUN_RADIUS = 3.7
    const val MAX_BLUR = 0.012

    /** 스튜디오 카드의 해 위치(차 좌표). 해가 없으면 null. 오버레이 라벨도 같은 점을 쓴다. */
    fun studioSun(scene: VehicleScene): Vec3? {
        if (!scene.sunVisible || scene.sunElevationDeg <= 0.0) return null
        val d = scene.sunDirection
        return Vec3(-0.07 + d.x * STUDIO_SUN_RADIUS, d.y * STUDIO_SUN_RADIUS, d.z * STUDIO_SUN_RADIUS)
    }

    fun params(scene: VehicleScene): Params {
        val up = scene.sunVisible && scene.sunElevationDeg > 0.0 && !scene.inTunnel
        val d = scene.sunDirection
        // 낮은 해일수록 따뜻하고 강한 눈부심. 머리 위 해는 화면에 거의 들어오지 않는다.
        val strength = if (!up) 0f else (0.75 + 0.25 * (1.0 - (scene.sunElevationDeg / 70.0).coerceIn(0.0, 1.0))).toFloat()
        val sun = if (scene.road) floatArrayOf(d.x.toFloat(), d.y.toFloat(), d.z.toFloat(), 0f)
        else studioSun(scene)?.let { floatArrayOf(it.x.toFloat(), it.y.toFloat(), it.z.toFloat(), 1f) } ?: floatArrayOf(0f, 0f, 1f, 0f)
        val inside = scene.camera == Camera.DRIVER || scene.camera == Camera.LOUNGE || scene.camera == Camera.REAR_SEAT
        return when {
            // 실내: 실내는 또렷하게, 창밖 도로·하늘은 크게 흐린다
            inside -> Params(sun, strength, 0.30f, 0.80f, if (scene.inTunnel) 0.9f else 0.6f, 0.22f, focusM = 1.15f, nearBlur = 0.12f)
            // 도로 위 외관: 차는 선명하게, 먼 도로·하늘은 보케
            scene.road -> Params(sun, strength, 0.16f, 0.75f, 0.55f, 0.18f)
            // 투명 카드: 차 앞뒤 끝만 살짝, 해는 크고 부드럽게
            else -> Params(sun, strength, 0.22f, 0.45f, 0.45f, 0f, warm = 1f)
        }
    }

    /** 화면에서 해 위치 (u, v, 시선 깊이/far). 무한히 먼 해는 1. 카메라 뒤면 null. */
    fun sunScreen(vp: FloatArray, sun: FloatArray, far: Float): FloatArray? {
        val c = DoubleArray(4) { r -> (vp[r] * sun[0] + vp[4 + r] * sun[1] + vp[8 + r] * sun[2] + vp[12 + r] * sun[3]).toDouble() }
        if (c[3] <= 1e-4) return null
        val u = c[0] / c[3] * 0.5 + 0.5
        val v = c[1] / c[3] * 0.5 + 0.5
        val depth = if (sun[3] == 0f) 1.0 else (c[3] / far).coerceIn(0.0, 1.0)
        return floatArrayOf(u.toFloat(), v.toFloat(), depth.toFloat())
    }

    /** 깊이 패스(1/2 해상도): 시선 깊이/far 를 RG 두 바이트에 담는다. 깊이 텍스처 확장 없이 동작. */
    const val DEPTH_VERTEX = """
attribute vec3 aPosition;
uniform mat4 uVp;
uniform mat4 uModel;
varying float vW;
void main() {
    gl_Position = uVp * uModel * vec4(aPosition, 1.0);
    vW = gl_Position.w;
}
"""
    const val DEPTH_FRAGMENT = """
precision highp float;
uniform float uFar;
varying float vW;
void main() {
    float v = clamp(vW / uFar, 0.0, 0.99998) * 255.0;
    gl_FragColor = vec4(floor(v) / 255.0, fract(v), 0.0, 1.0);
}
"""

    const val QUAD_VERTEX = """
attribute vec2 aPos;
varying vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    /** 1/4 해상도: 밝은 부분(블룸 재료)과, 해 주변의 열린 하늘(빛줄기 재료). */
    const val BRIGHT = """
precision mediump float;
varying vec2 vUv;
uniform sampler2D uColor;
uniform sampler2D uDepth;
uniform vec2 uTexel;
uniform vec3 uSunPos;
uniform float uSunOn;
uniform float uAspect;
float depthAt(vec2 uv) { vec4 d = texture2D(uDepth, uv); return d.r + d.g / 255.0; }
float sky(vec2 uv) { return step(uSunPos.z - 0.002, depthAt(uv)); }
void main() {
    vec4 c = 0.25 * (texture2D(uColor, vUv + uTexel * vec2(-1.0, -1.0)) + texture2D(uColor, vUv + uTexel * vec2(1.0, -1.0))
        + texture2D(uColor, vUv + uTexel * vec2(-1.0, 1.0)) + texture2D(uColor, vUv + uTexel * vec2(1.0, 1.0)));
    float m = max(c.r, max(c.g, c.b));
    float knee = smoothstep(0.62, 0.98, m);
    vec3 bright = c.rgb * knee * knee;
    // 빛줄기 재료: 해에서 가까운 열린 하늘(가려지지 않은 곳)일수록 밝다
    vec2 p = (vUv - uSunPos.xy) * vec2(uAspect, 1.0);
    float near = exp(-length(p) / 0.16);
    float open = 0.25 * (sky(vUv + uTexel * vec2(-1.0, -1.0)) + sky(vUv + uTexel * vec2(1.0, -1.0)) + sky(vUv + uTexel * vec2(-1.0, 1.0)) + sky(vUv + uTexel * vec2(1.0, 1.0)));
    gl_FragColor = vec4(bright, open * near * uSunOn);
}
"""

    /** 분리형 가우시안(9탭, 선형 보간으로 17화소 폭). 블룸용. 알파(빛줄기 재료)는 그대로 둔다. */
    const val BLUR = """
precision mediump float;
varying vec2 vUv;
uniform sampler2D uSrc;
uniform vec2 uStep;
void main() {
    vec4 c = texture2D(uSrc, vUv) * 0.2270270270;
    c += (texture2D(uSrc, vUv + uStep * 1.3846153846) + texture2D(uSrc, vUv - uStep * 1.3846153846)) * 0.3162162162;
    c += (texture2D(uSrc, vUv + uStep * 3.2307692308) + texture2D(uSrc, vUv - uStep * 3.2307692308)) * 0.0702702703;
    gl_FragColor = vec4(c.rgb, texture2D(uSrc, vUv).a);
}
"""

    /** 해 쪽으로 모이는 방사형 흐림(산란광). 차·필러 사이로 빛이 새어 나온다. */
    const val RAYS = """
precision mediump float;
varying vec2 vUv;
uniform sampler2D uSrc;
uniform vec3 uSunPos;
void main() {
    vec2 delta = (vUv - uSunPos.xy) * (0.92 / 28.0);
    vec2 uv = vUv;
    float decay = 1.0;
    float sum = 0.0;
    for (int i = 0; i < 28; i++) {
        uv -= delta;
        sum += texture2D(uSrc, uv).a * decay;
        decay *= 0.955;
    }
    gl_FragColor = vec4(vec3(sum / 14.0), 1.0);
}
"""

    /** 최종 합성: 심도(보케) → 블룸 → 빛줄기 → 해 광원과 렌즈 고스트 → 비네트. 결과는 premultiplied. */
    const val COMPOSITE = """
precision highp float;
varying vec2 vUv;
uniform sampler2D uColor;
uniform sampler2D uDepth;
uniform sampler2D uBloom;
uniform sampler2D uRays;
uniform vec2 uTexel;
uniform float uAspect;
uniform vec2 uClip;       // near, far
uniform float uFocus;     // 초점 거리 m
uniform vec4 uDof;        // 허용 비율, 세기, 최대 반경(화면 높이 비), 가까운 쪽 배율
uniform vec3 uSunPos;     // u, v, 깊이
uniform float uSunOn;
uniform float uBloomK;
uniform float uVignette;
uniform float uOpaque;
uniform float uWarm;

float depthAt(vec2 uv) { vec4 d = texture2D(uDepth, uv); return d.r + d.g / 255.0; }
float coc(vec2 uv) {
    float d = depthAt(uv);
    if (d >= 0.999) return uOpaque > 0.5 ? uDof.y : 0.0;
    float z = max(d * uClip.y, 0.05);
    // 렌즈 흐림 원 ∝ |1 - 초점/거리|. 먼 쪽은 (1 - 허용)까지, 가까운 쪽은 배율을 곱한다.
    float off = z > uFocus ? (z - uFocus) / z : (uFocus - z) / z * uDof.w;
    return clamp((off - uDof.x) * 1.6, 0.0, 1.0) * uDof.y;
}
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

// 원형 보케: 황금각 나선 24탭. 밝은 점에 무게를 줘 또렷한 빛망울이 생긴다.
vec4 bokeh(vec2 uv, float c0) {
    float radius = c0 * uDof.z;
    vec4 sum = vec4(0.0);
    float wsum = 0.0;
    for (int i = 0; i < 24; i++) {
        float fi = float(i) + 0.5;
        float r = sqrt(fi / 24.0);
        float a = fi * 2.39996323;
        vec2 o = vec2(cos(a), sin(a)) * r * radius;
        vec2 q = uv + vec2(o.x / uAspect, o.y);
        vec4 s = texture2D(uColor, q);
        float cq = coc(q);
        // 앞의 또렷한 물체가 뒤 흐림에 번지지 않게: 그 점의 흐림 반경이 거리보다 커야 섞는다
        float reach = smoothstep(r * c0 - 0.15 * uDof.y, r * c0, cq + 0.02);
        float hot = 1.0 + 6.0 * pow(max(luma(s.rgb) - 0.55, 0.0) / 0.45, 2.0);
        float w = max(reach, 0.015) * hot;
        sum += s * w;
        wsum += w;
    }
    return sum / wsum;
}

void main() {
    // 깊이는 1/2 해상도: 실루엣 경계에서 배경 흐림이 차 가장자리로 번지지 않게 이웃 중 가장 선명한 값
    vec2 dt = uTexel * 2.0;
    float c0 = min(min(coc(vUv), min(coc(vUv + vec2(dt.x, 0.0)), coc(vUv - vec2(dt.x, 0.0)))), min(coc(vUv + vec2(0.0, dt.y)), coc(vUv - vec2(0.0, dt.y))));
    vec4 base = texture2D(uColor, vUv);
    vec4 col = c0 > 0.04 * uDof.y ? mix(base, bokeh(vUv, c0), smoothstep(0.04, 0.2, c0 / max(uDof.y, 0.001))) : base;

    // 블룸: 반사광이 번진다(스크린 합성으로 하얗게 날아가지 않게)
    vec3 bloom = texture2D(uBloom, vUv).rgb * uBloomK;
    col.rgb = 1.0 - (1.0 - col.rgb) * (1.0 - bloom);
    float glow = max(bloom.r, max(bloom.g, bloom.b));

    // 해 광원
    vec3 light = vec3(0.0);
    if (uSunOn > 0.0) {
        vec2 p = (vUv - uSunPos.xy) * vec2(uAspect, 1.0);
        float r = length(p);
        // 가림: 해 원반 둘레 12곳의 깊이로 부드럽게
        float vis = 0.0;
        for (int i = 0; i < 12; i++) {
            float a = float(i) * 0.5235988;
            vec2 q = uSunPos.xy + vec2(cos(a) / uAspect, sin(a)) * 0.02 * (0.4 + 0.6 * mod(float(i), 2.0));
            bool inside = q.x > 0.0 && q.x < 1.0 && q.y > 0.0 && q.y < 1.0;
            vis += inside ? step(uSunPos.z - 0.002, depthAt(q)) : 1.0;
        }
        vis /= 12.0;
        float s = uSunOn * vis;
        float ang = atan(p.y, p.x);
        float core = 1.0 - smoothstep(0.022, 0.030, r);
        float corona = exp(-r / 0.045);
        float halo = exp(-r / 0.16) * mix(0.50, 0.42, uWarm) + exp(-r / 0.48) * mix(0.14, 0.06, uWarm);
        float spikes = (pow(abs(cos(ang * 3.0 + 0.35)), 90.0) + 0.6 * pow(abs(cos(ang * 3.0 + 1.4)), 140.0)) * exp(-r / 0.22) * mix(0.55, 0.16, uWarm);
        float streak = exp(-abs(p.y) / 0.0035) * exp(-abs(p.x) / 0.55) * 0.28;
        light += vec3(1.0, 0.985, 0.95) * core * 1.2;
        light += vec3(1.0, 0.90, 0.70) * corona * 0.85;
        light += vec3(1.0, 0.80, 0.55) * halo;
        light += vec3(1.0, 0.92, 0.80) * spikes;
        light += vec3(0.75, 0.85, 1.0) * streak;
        // 지평선 둘레의 고리(대기 무리) 아주 옅게
        light += vec3(1.0, 0.86, 0.66) * exp(-pow((r - 0.30) / 0.05, 2.0)) * 0.035;
        light *= s;
        // 렌즈 고스트: 해에서 화면 가운데를 지나는 선 위의 빛망울
        vec2 toC = vec2(0.5) - uSunPos.xy;
        for (int i = 0; i < 5; i++) {
            float fi = float(i);
            float t = 0.62 + fi * 0.36 + fi * fi * 0.035;
            float size = 0.018 + mod(fi * 0.037, 0.06);
            vec2 g = uSunPos.xy + toC * t;
            float d = length((vUv - g) * vec2(uAspect, 1.0)) / size;
            float disc = (1.0 - smoothstep(0.86, 1.0, d)) * (0.45 + 0.55 * smoothstep(0.55, 0.98, d));
            vec3 tint = i == 0 ? vec3(0.55, 0.85, 1.0) : (i == 1 ? vec3(1.0, 0.75, 0.45) : (i == 2 ? vec3(0.70, 0.60, 1.0) : (i == 3 ? vec3(0.55, 1.0, 0.80) : vec3(1.0, 0.85, 0.65))));
            light += tint * disc * (0.075 - fi * 0.009) * s;
        }
        // 빛줄기(가려진 실루엣 사이로 새는 산란광)
        float rays = texture2D(uRays, vUv).r;
        light += vec3(1.0, 0.86, 0.62) * rays * mix(0.42, 0.18, uWarm) * uSunOn * exp(-r / 0.55);
    }
    float added = max(max(light.r, light.g), light.b);
    if (uWarm > 0.5) {
        // 밝은 카드: 더하면 하얗게 묻힌다. 금빛을 덮어 그리고, 가운데만 크림색으로 뜨겁게
        float a = clamp(added, 0.0, 1.0);
        vec2 p = (vUv - uSunPos.xy) * vec2(uAspect, 1.0);
        float hot = 1.0 - smoothstep(0.004, 0.02, length(p));
        vec3 gold = mix(vec3(1.0, 0.62, 0.20), vec3(1.0, 0.93, 0.74), hot);
        col.rgb = mix(col.rgb, gold, a * (0.55 + 0.4 * hot));
        col.a = max(col.a, a * (0.55 + 0.4 * hot));
    } else {
        col.rgb = 1.0 - (1.0 - col.rgb) * (1.0 - min(light, vec3(1.0)));
    }
    col.a = max(col.a, clamp(max(added, glow) * (1.0 - uOpaque), 0.0, 1.0));
    if (uOpaque > 0.5) {
        col.a = 1.0;
        vec2 q = (vUv - 0.5) * vec2(uAspect, 1.0);
        col.rgb *= 1.0 - uVignette * smoothstep(0.35, 1.05, length(q));
    } else {
        // premultiplied 유지
        col.rgb = min(col.rgb, vec3(col.a));
    }
    gl_FragColor = col;
}
"""
}
