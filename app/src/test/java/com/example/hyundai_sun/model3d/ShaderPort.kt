package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.AmbientZone
import com.example.hyundai_sun.cabin.VehicleGeometries
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/** GLSL 흉내용 작은 벡터. */
data class V(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V) = V(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V) = V(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = V(x * k, y * k, z * k)
    operator fun times(o: V) = V(x * o.x, y * o.y, z * o.z)
    operator fun div(k: Double) = V(x / k, y / k, z / k)
    operator fun unaryMinus() = V(-x, -y, -z)
    infix fun dot(o: V) = x * o.x + y * o.y + z * o.z
    fun length() = sqrt(this dot this)
    fun norm(): V { val l = length(); return if (l < 1e-12) V(0.0, 0.0, 1.0) else this / l }
    companion object {
        fun of(a: FloatArray) = V(a[0].toDouble(), a[1].toDouble(), a[2].toDouble())
        fun all(k: Double) = V(k, k, k)
    }
}

/**
 * [GrandeurShader.FRAGMENT] 를 줄 단위로 그대로 옮긴 JVM 구현. 미리보기 그림을 만들 때 쓴다.
 * 셰이더를 고치면 이 파일도 같이 고친다.
 */
class ShaderPort(private val look: SceneLook, private val eye: V, private val screen: ((Double, Double) -> V)?) {

    private val g = VehicleGeometries.GRANDEUR
    // cabinConstants 와 같은 값
    private val roofZ = g.roofZ
    private val ghw = g.glassHalfWidth
    private val beltZ = g.beltlineZ
    private val wb = g.windshieldBottom
    private val wt = g.windshieldTop
    private val wl = Math.hypot(wt.z - wb.z, wb.x - wt.x)
    private val wnx = (wt.z - wb.z) / wl
    private val wnz = (wb.x - wt.x) / wl
    private val wo = wnx * wb.x + wnz * wb.z
    private val rb = g.rearGlassBottom
    private val rt = g.rearGlassTop
    private val rl = Math.hypot(rt.z - rb.z, rt.x - rb.x)
    private val rnx = -(rt.z - rb.z) / rl
    private val rnz = (rt.x - rb.x) / rl
    private val ro = rnx * rb.x + rnz * rb.z
    private val roof = g.roofGlass!!
    private val glass = g.sideGlass

    // 프레임 유니폼
    private val sun = V.of(look.sun).norm()
    private val sunI = look.sunIntensity.toDouble()
    private val outdoor = if (look.scene.road) 1.0 else 0.0
    private val road = outdoor
    private val travel = look.scene.distanceM % 11000.0
    private val bg = V.of(look.floorLinear)

    class PartUniforms(
        val color: V, val inside: V, val insideKind: Double, val alpha: Double, val kind: Double, val coat: Double,
        val cabin: Double, val hi: V, val hiAmount: Double, val reflect: Double, val emit: Double, val tex: Double,
        val quilt: Double, val center: V,
    )

    companion object {
        fun fract(x: Double) = x - floor(x)
        fun clamp(x: Double, a: Double, b: Double) = min(max(x, a), b)
        fun mix(a: Double, b: Double, t: Double) = a + (b - a) * t
        fun mix(a: V, b: V, t: Double) = a + (b - a) * t
        fun smoothstep(e0: Double, e1: Double, x: Double): Double {
            val t = clamp((x - e0) / (e1 - e0), 0.0, 1.0)
            return t * t * (3 - 2 * t)
        }
        fun step(e: Double, x: Double) = if (x < e) 0.0 else 1.0
        fun reflect(i: V, n: V) = i - n * (2 * (n dot i))

        fun hash(p0: V): Double {
            var px = fract(p0.x * 0.3183099 + 0.71)
            var py = fract(p0.y * 0.3183099 + 0.113)
            var pz = fract(p0.z * 0.3183099 + 0.419)
            px *= 17; py *= 17; pz *= 17
            return fract(px * py * pz * (px + py + pz))
        }

        fun vnoise(x: V): Double {
            val i = V(floor(x.x), floor(x.y), floor(x.z))
            var fx = fract(x.x); var fy = fract(x.y); var fz = fract(x.z)
            fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy); fz = fz * fz * (3 - 2 * fz)
            val a = mix(hash(i), hash(i + V(1.0, 0.0, 0.0)), fx)
            val b = mix(hash(i + V(0.0, 1.0, 0.0)), hash(i + V(1.0, 1.0, 0.0)), fx)
            val c = mix(hash(i + V(0.0, 0.0, 1.0)), hash(i + V(1.0, 0.0, 1.0)), fx)
            val d = mix(hash(i + V(0.0, 1.0, 1.0)), hash(i + V(1.0, 1.0, 1.0)), fx)
            return mix(mix(a, b, fy), mix(c, d, fy), fz)
        }

        fun tonemap(x0: V): V {
            fun t(v: Double): Double {
                val x = v * 0.62
                val m = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)
                return clamp(m, 0.0, 1.0).pow(1 / 2.2)
            }
            return V(t(x0.x), t(x0.y), t(x0.z))
        }

        fun fresnel(ndv: Double, f0: Double): Double {
            val k = 1 - ndv
            val k2 = k * k
            return f0 + (1 - f0) * k2 * k2 * k
        }
    }

    fun env(r: V, rough: Double): V {
        val w = 0.02 + rough * 0.45
        var c: V
        if (outdoor > 0.5) {
            val sky = mix(V(0.86, 0.90, 0.95), V(0.36, 0.54, 0.84), smoothstep(0.0, 0.75, r.z))
            val ground = V(0.075, 0.08, 0.085)
            c = mix(ground, sky, smoothstep(-w, w, r.z))
            c = c + V.all(0.25) * (1 - smoothstep(0.0, 0.12 + rough, abs(r.z - 0.02)))
        } else {
            fun band(v: Double, lo: Double, hi: Double, edge: Double) =
                smoothstep(lo - edge, lo + edge, v) * (1 - smoothstep(hi - edge, hi + edge, v))
            val ground = V.all(mix(0.50, 0.12, smoothstep(0.02, 0.75, -r.z)))
            val wall = V.all(mix(0.62, 0.34, smoothstep(0.0, 0.75, r.z)))
            c = mix(ground, wall, smoothstep(-w, w, r.z + 0.01))
            val edge = 0.04 + rough * 0.55
            val up = max(r.z, 0.05)
            val top = band(r.x / up, -2.6, 2.6, edge * 2) * band(r.y / up, -0.62, 0.62, edge) * smoothstep(0.05, 0.25, r.z)
            val sy = max(abs(r.y), 0.05)
            val strip = band(r.z / sy, 0.20, 0.50, edge * 0.6) * band(r.x / sy, -3.2, 3.2, edge * 2) * smoothstep(0.05, 0.30, abs(r.y))
            val sx = max(abs(r.x), 0.05)
            val fill = band(r.z / sx, 0.10, 0.34, edge * 0.6) * band(r.y / sx, -1.3, 1.3, edge * 2) * smoothstep(0.10, 0.40, abs(r.x))
            val soft = 1 - rough * 0.55
            c = c + (V.all(3.2) * top + V.all(2.3) * strip + V.all(1.2) * fill) * soft
            c = c + V.all(0.20) * rough
        }
        if (look.scene.inTunnel) c = mix(c, V(0.035, 0.035, 0.04), 0.88)
        return c
    }

    fun ambientLight(p: V): V {
        val front = exp(-((p.x-0.62)/0.36).pow(2) - ((p.z-0.945)/0.34).pow(2))
        val span = 1 - smoothstep(1.3, 1.8, abs(p.x+0.25))
        val left = exp(-((p.y-0.79)/0.33).pow(2) - ((p.z-0.845)/0.36).pow(2)) * span
        val right = exp(-((p.y+0.79)/0.33).pow(2) - ((p.z-0.845)/0.36).pow(2)) * span
        val rear = exp(-((p.x+1.35)/0.32).pow(2) - ((p.z-1.015)/0.30).pow(2))
        val roof = exp(-((p.z-1.37)/0.32).pow(2)) * (1 - smoothstep(0.7, 1.2, abs(p.x+0.5)))
        fun light(zone: AmbientZone, weight: Double): V { val a=look.ambient(zone); return V.of(a) * (a[3] * weight) }
        return (light(AmbientZone.FRONT, front)+light(AmbientZone.LEFT, left)+light(AmbientZone.RIGHT, right)+light(AmbientZone.REAR, rear)+light(AmbientZone.ROOF, roof))*1.8
    }

    fun cabinSun(p: V, l: V): Double {
        if (l.z <= 0) return 0.0
        var best = 1e9
        var face = -1.0
        var t = (roofZ - p.z) / l.z
        if (t >= 0 && t < best) { best = t; face = 0.0 }
        if (l.y > 1e-6) { t = (ghw - p.y) / l.y; if (t >= 0 && t < best) { best = t; face = 1.0 } }
        if (l.y < -1e-6) { t = (ghw + p.y) / -l.y; if (t >= 0 && t < best) { best = t; face = 2.0 } }
        val aw = wnx * l.x + wnz * l.z
        if (aw > 1e-6) { t = (wo - (wnx * p.x + wnz * p.z)) / aw; if (t >= 0 && t < best) { best = t; face = 3.0 } }
        val ar = rnx * l.x + rnz * l.z
        if (ar > 1e-6) { t = (ro - (rnx * p.x + rnz * p.z)) / ar; if (t >= 0 && t < best) { best = t; face = 4.0 } }
        if (face < 0) return 0.0
        val h = p + l * best
        val visor = look.visors
        if (l.x > 1e-6) {
            val tv = (0.39 - p.x) / l.x
            val v = p + l * tv
            if (tv > 0 && tv < best && v.z > 1.205 && v.z < roofZ) {
                if (visor[0] > 0.5f && v.y > 0.17 && v.y < 0.57) return 0.0
                if (visor[2] > 0.5f && v.y < -0.17 && v.y > -0.57) return 0.0
            }
        }
        if (abs(l.y) > 1e-6) {
            val side = sign(l.y)
            val tv = (side * 0.60 - p.y) / l.y
            val v = p + l * tv
            if (tv > 0 && tv < best && v.z > 1.195 && v.z < roofZ && v.x > -0.06 && v.x < 0.34) {
                if (side > 0 && visor[1] > 0.5f) return 0.0
                if (side < 0 && visor[3] > 0.5f) return 0.0
            }
        }
        if (face < 0.5) {
            if (h.x > roof.frontX || h.x < roof.rearX || abs(h.y) > roof.halfWidth) return 0.0
            val row = clamp(floor((roof.frontX - h.x) / (roof.frontX - roof.rearX) * 6), 0.0, 5.0)
            val zones = if (row < 2.5) look.roofFront else look.roofRear
            val r3 = if (row < 2.5) row else row - 3
            return (if (r3 < 0.5) zones[0] else if (r3 < 1.5) zones[1] else zones[2]).toDouble()
        }
        if (face > 2.5 && face < 3.5) {
            if (h.z < wb.z) return 0.0
            if (abs(h.y) > ghw - g.aPillarWidthOnWindshield) return 0.0
            return 1.0
        }
        if (face > 3.5) {
            if (h.z < rb.z) return 0.0
            if (abs(h.y) > ghw - g.rearPillarWidthOnRearGlass) return 0.0
            return 1.0 - look.curtains[2]
        }
        if (h.z < beltZ) return 0.0
        val wx = wb.x + (h.z - wb.z) * (wt.x - wb.x) / (wt.z - wb.z)
        if (h.x > wx - g.aPillarWidthOnSide) return 0.0
        val left = face < 1.5
        if (h.x >= glass[0].rearX && h.x <= glass[0].frontX) return 1.0
        if (h.x >= glass[1].rearX && h.x <= glass[1].frontX) return 1.0 - (if (left) look.curtains[0] else look.curtains[1])
        if (h.x >= glass[2].rearX && h.x <= glass[2].frontX) return 1.0
        return 0.0
    }

    private fun inCabin(p: V) = p.x > -1.40 && p.x < 1.08 && p.y > -0.90 && p.y < 0.90 && p.z > 0.28 && p.z < 1.42

    /** @return (sRGB 색, 알파) */
    fun shade(u: PartUniforms?, kindOverride: Double, pos: V, normal: V, uvx: Double, uvy: Double, aoFront: Double, aoBack: Double): Pair<V, Double> {
        val v = (eye - pos).norm()
        if (kindOverride > 22.5) {
            if (pos.x > look.scene.tunnelExitDistanceM) return V.all(0.0) to 0.0
            val m = (pos.x + travel + 6.0) - 12.0 * floor((pos.x + travel + 6.0) / 12.0)
            val stripe = 1 - smoothstep(0.32, 0.40, abs(m - 6.0))
            val lamps = stripe * smoothstep(4.8, 5.65, pos.z) * (1 - smoothstep(2.3, 2.8, abs(pos.y)))
            val grain = vnoise(pos * 9.0)
            val wall = V(0.035, 0.038, 0.043) * (0.85 + 0.3*grain) + V(0.16, 0.14, 0.10)*stripe
            return tonemap(mix(wall, V(2.2, 1.8, 1.2), lamps)) to 1.0
        }
        if (kindOverride > 21.5) {
            val t = smoothstep(0.0, 0.45, -v.z)
            var sky = mix(tonemap(bg), V(0.60, 0.73, 0.88), t)
            val s = max((-v) dot sun, 0.0)
            sky = sky + V(1.0, 0.93, 0.78) * ((smoothstep(0.99955, 0.99975, s) + 0.35 * s.pow(300.0) + 0.12 * s.pow(12.0)) * sunI)
            return V(min(sky.x, 1.0), min(sky.y, 1.0), min(sky.z, 1.0)) to 1.0
        }
        if (kindOverride > 20.5) {
            val fade = if (look.shadowFade > 0) 1 - smoothstep(look.shadowFade * 0.45, look.shadowFade.toDouble(), Math.hypot(pos.x, pos.y)) else 1.0
            return V.all(0.0) to look.shadowOpacity * sunI * fade
        }
        if (kindOverride > 19.5) {
            val qx = pos.x
            val qy = pos.y
            val sd = ((abs(qx + 0.07) / 2.50).pow(4) + (abs(qy) / 0.93).pow(4)).pow(0.25)
            val contact = 0.72 * (1 - smoothstep(0.70, 1.06, sd)) + 0.28 * exp(-(sd / 1.22).pow(6))
            var c = bg
            if (road > 0.5) {
                val asphaltN = vnoise(V(qx * 7, qy * 7, 0.0)) * 0.5 + vnoise(V(qx * 31, qy * 31, 1.0)) * 0.5
                val asphalt = V(0.115, 0.12, 0.13) * (0.88 + 0.24 * asphaltN)
                val roadMask = 1 - smoothstep(5.3, 5.6, abs(qy))
                c = mix(V(0.62, 0.66, 0.62), asphalt, roadMask)
                val m = (qx + travel) - 11.0 * floor((qx + travel) / 11.0)
                val dash = step(5.0, m)
                val lane = (1 - smoothstep(0.05, 0.08, abs(abs(qy) - 1.8))) * dash
                val edge = 1 - smoothstep(0.06, 0.09, abs(abs(qy) - 5.0))
                c = mix(c, V(0.86, 0.86, 0.82), max(lane, edge) * 0.9)
                if (look.scene.inTunnel && qx < look.scene.tunnelExitDistanceM) {
                    val m = (qx + travel + 6.0) - 12.0 * floor((qx + travel + 6.0) / 12.0)
                    val lamp = 1 - smoothstep(0.4, 3.0, abs(m - 6.0))
                    c = c * (0.16 + 0.16 * lamp)
                }
                c = c * (1 - 0.55 * contact)
                c = mix(c, bg, smoothstep(40.0, 150.0, Math.hypot(qx - 25.0, qy)))
            } else {
                c = c * (1 - 0.62 * contact)
                c = mix(c, bg, smoothstep(6.0, 14.0, Math.hypot(qx, qy)))
            }
            return tonemap(c) to 1.0
        }
        u!!
        var n = normal.norm()
        val back = (n dot v) < 0
        if (back) n = -n
        var kind = u.kind
        var base = u.color
        var ao = aoFront
        if (back && u.cabin > 1.5) { base = u.inside; kind = u.insideKind; ao = aoBack }
        val ndv = max(n dot v, 0.001)
        val l = sun
        var lit = sunI
        val interior = (u.cabin > 0.5 && u.cabin < 1.5) || (u.cabin > 1.5 && back)
        if (interior && inCabin(pos)) lit *= cabinSun(pos, l)

        if (abs(kind - 7.0) < 0.1) {
            val gp = pos * 620.0
            val n0 = vnoise(gp)
            val grad = V(vnoise(gp + V(0.37, 0.0, 0.0)) - n0, vnoise(gp + V(0.0, 0.37, 0.0)) - n0, vnoise(gp + V(0.0, 0.0, 0.37)) - n0)
            n = (n - grad * 0.22).norm()
        }
        var seam = 0.0
        var perf = 0.0
        var stitch = 0.0
        if (u.quilt > 0.5 && u.quilt < 2.5) {
            val dy = abs(pos.y - u.center.y)
            val insert = if (u.quilt > 1.5) 0.075 else 0.125
            val s = if (abs(n.z) > 0.6) pos.x else pos.z
            val front = n.z > 0.6 || n.x > 0.35
            if (dy < insert && front) {
                val ch = fract(s / 0.072)
                seam = 1 - smoothstep(0.0, 0.07, min(ch, 1 - ch))
                val bulge = (ch - 0.5) * 0.35
                n = if (abs(n.z) > 0.6) (n + V(-bulge, 0.0, 0.0)).norm() else (n + V(0.0, 0.0, -bulge)).norm()
                val cx = fract(s / 0.0075) - 0.5
                val cy = fract(pos.y / 0.0075) - 0.5
                val near = 1 - smoothstep(0.7, 1.6, (eye - pos).length())
                perf = (1 - smoothstep(0.16, 0.24, sqrt(cx * cx + cy * cy))) * near
            }
            stitch = if (front) 1 - smoothstep(0.0015, 0.003, abs(dy - insert)) else 0.0
        }

        val ndl = max(n dot l, 0.0)
        val h = (l + v).norm()
        val ndh = max(n dot h, 0.0)
        val r = reflect(-v, n)
        val sunColor = V(1.0, 0.95, 0.86) * 1.9
        var ambient = if (outdoor > 0.5) mix(V(0.15, 0.15, 0.16), V(0.50, 0.52, 0.56), n.z * 0.5 + 0.5)
            else mix(V(0.30, 0.30, 0.31), V(0.62, 0.63, 0.65), n.z * 0.5 + 0.5)
        if (interior) ambient = mix(V(0.27, 0.27, 0.275), V(0.40, 0.405, 0.41), n.z * 0.5 + 0.5)
        ambient = ambient * mix(1.0, 0.14, look.cabinDim.toDouble())
        if (interior) ao = 0.45 + 0.55 * ao
        ambient = ambient * ao
        var diffuseLight = ambient + sunColor * (ndl * lit)
        if (interior) diffuseLight = diffuseLight + ambientLight(pos) * ao
        var col: V
        var alpha = u.alpha

        if (kind < 0.5) {
            val metal = if (u.coat < 0.5) 1.0 else if (u.coat < 1.5) 0.70 else 0.40
            val matte = u.coat > 1.5
            val flop = base * mix(1.0, 0.55 + 0.60 * ndv.pow(0.7), metal)
            col = flop * diffuseLight * mix(1.0, 0.55, metal)
            col = col + base * env(r, 0.42) * (0.80 * metal * ao)
            col = col + base * (ndh.pow(24.0) * ndl * lit * 1.4 * metal)
            if (u.coat > 0.5 && u.coat < 1.5) col = col + V(0.020, 0.018, 0.030) * ((1 - ndv).pow(2.0) * ao)
            val glint = step(0.986, hash(V(floor(pos.x * 900), floor(pos.y * 900), floor(pos.z * 900)))) * ndh.pow(60.0) * ndl * lit * metal * (if (matte) 0.0 else 4.0)
            col = col + V.all(glint)
            val f = fresnel(ndv, 0.045) * (if (matte) 0.35 else 1.0)
            val coat = env(r, if (matte) 0.55 else 0.0) * mix(0.35, 1.0, ao)
            col = col * (1 - f) + coat * f
            col = col + sunColor * (ndh.pow(if (matte) 30.0 else 900.0) * ndl * lit * (if (matte) 0.05 else 3.0))
        } else if (kind < 1.5) {
            val f = fresnel(ndv, 0.05) * u.reflect
            val refl = env(r, 0.0) * 0.85
            val tint = base * (ambient * 0.20 + V.all(0.10))
            val a = clamp(alpha + f * (1 - alpha), 0.0, 1.0)
            col = (tint * (alpha * (1 - f)) + refl * f) / max(a, 0.001)
            col = col + sunColor * (ndh.pow(600.0) * ndl * lit * 2.0 * u.reflect / max(a, 0.001))
            alpha = a
        } else if (kind < 2.5) {
            val f = fresnel(ndv, 0.045)
            col = base * diffuseLight * (1 - f) + env(r, 0.03) * (f * mix(0.4, 1.0, ao))
            col = col + sunColor * (ndh.pow(400.0) * ndl * lit * 1.2)
        } else if (kind < 3.5) {
            col = base * diffuseLight + sunColor * (ndh.pow(16.0) * ndl * lit * 0.03)
        } else if (kind < 4.5) {
            val f = fresnel(ndv, 0.6)
            col = env(r, 0.03) * mix(base, V.all(1.0), f) * (mix(0.45, 1.0, ao) * 0.95)
            col = col + sunColor * (ndh.pow(500.0) * ndl * lit * 3.0)
        } else if (kind < 5.5) {
            val off = base * diffuseLight * 0.25 + env(r, 0.05) * fresnel(ndv, 0.06)
            col = mix(off, base * 2.6, u.emit)
        } else if (kind < 6.5) {
            val scr = if (u.tex > 0.5 && screen != null) screen.invoke(uvx, uvy).let { V(it.x.pow(2.2), it.y.pow(2.2), it.z.pow(2.2)) * 1.05 } else base * 0.6
            col = scr + env(r, 0.02) * (fresnel(ndv, 0.04) * 0.5)
        } else if (kind < 7.5) {
            var b = base * (0.97 + 0.06 * vnoise(pos * 160.0))
            b = b * (1 - 0.35 * seam)
            b = b * (1 - 0.45 * perf)
            b = mix(b, (b + V.all(0.1)) * 0.55, stitch * 0.5)
            col = b * diffuseLight
            col = col + sunColor * (ndh.pow(14.0) * ndl * lit * 0.07)
            col = col + env(r, 0.6) * (fresnel(ndv, 0.035) * 0.55 * ao)
        } else if (kind < 8.5) {
            val grain = vnoise(V(pos.x * 160, pos.y * 5, pos.z * 160))
            val fine = vnoise(V(pos.x * 900, pos.y * 22, pos.z * 900))
            val b = base * ((0.68 + 0.55 * grain) * (0.9 + 0.2 * fine))
            val f = fresnel(ndv, 0.04)
            col = b * diffuseLight * (1 - f) + env(r, 0.18) * (f * ao)
            col = col + sunColor * (ndh.pow(80.0) * ndl * lit * 0.25)
        } else if (kind < 9.5) {
            col = base * diffuseLight + sunColor * (ndh.pow(10.0) * ndl * lit * 0.025) + env(r, 0.7) * (fresnel(ndv, 0.03) * 0.25 * ao)
        } else if (kind < 10.5) {
            var b = base * (0.965 + 0.07 * vnoise(pos * 420.0))
            if (u.quilt > 2.5) {
                val cx = abs(fract(uvx * 240.0) - 0.5); val cy = abs(fract(uvy * 120.0) - 0.5)
                val weave = smoothstep(0.12, 0.25, cx) * smoothstep(0.12, 0.25, cy)
                b = b * (0.55 + 0.45 * weave)
                alpha *= 0.92 + 0.08 * weave
            }
            col = b * diffuseLight + b * ((1 - ndv).pow(3.0) * 0.25 * ao)
        } else {
            val lines = vnoise(V(pos.x * 6, pos.y * 1400, pos.z * 6))
            val b = base * (0.88 + 0.22 * lines)
            col = b * env(r, 0.22) * (0.95 * mix(0.5, 1.0, ao)) + b * diffuseLight * 0.30
            col = col + sunColor * (ndh.pow(60.0) * ndl * lit * 0.6)
        }
        if (u.hiAmount > 0) {
            val hiCol = u.hi * ((0.70 + 0.30 * n.z) * 1.15)
            col = mix(col, hiCol, u.hiAmount)
        }
        return tonemap(col) to alpha
    }
}
