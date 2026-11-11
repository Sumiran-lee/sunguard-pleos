package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import java.awt.image.BufferedImage
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * GL 렌더러와 같은 순서(바닥 → 그림자 → 불투명 → 반투명)로 그리는 JVM 래스터라이저.
 * 원근 보정 보간, 근평면 클리핑, 스텐실 그림자, ss배 슈퍼샘플링. 셰이딩은 [ShaderPort].
 */
class PreviewRenderer(private val w: Int, private val h: Int, private val ss: Int = 2) {

    private val W = w * ss
    private val H = h * ss
    private val model = GrandeurModel.model

    // 불투명 G버퍼
    private val depth = FloatArray(W * H)
    private val owner = IntArray(W * H)
    private val attr = FloatArray(W * H * ATTR)
    private val color = DoubleArray(W * H * 3)
    private val shadow = DoubleArray(W * H) // 0 = 그림자 없음, 아니면 그림자 알파(스텐실: 처음 값만)

    private companion object {
        const val ATTR = 12 // pos3 normal3 uv2 ao2 (2 여분)
        const val NEAR = 0.03
        const val FLOOR_OWNER = -2
        const val TUNNEL_OWNER = -3
    }

    fun render(scene: VehicleScene, backdrop: Int, screen: ((Double, Double) -> V)? = null, override: Rig? = null): BufferedImage {
        val look = SceneLook(scene, backdrop)
        val aspect = W.toDouble() / H
        val rig = override ?: CameraRig.rig(scene, aspect)
        val vp = rig.viewProjection(aspect)
        val eye = V(rig.eye.x, rig.eye.y, rig.eye.z)
        val port = ShaderPort(look, eye, screen)
        val bgPreview = if (look.transparent) floatArrayOf(1f, 1f, 1f) else look.backdropRgb
        depth.fill(Float.MAX_VALUE)
        owner.fill(-1)
        shadow.fill(0.0)
        for (i in 0 until W * H) for (k in 0..2) color[i * 3 + k] = bgPreview[k].toDouble()

        val styles = model.parts.map { scene.style(it) }
        // 0) 하늘(도로 장면): 색 버퍼에 바로
        if (!look.transparent && scene.road) raster(GrandeurModel.sky, null, false, null, vp) { i, a ->
            val (c, _) = port.shade(null, GrandeurShader.SKY.toDouble(), V(a[0], a[1], a[2]), V(a[3], a[4], a[5]), 0.0, 0.0, 1.0, 1.0)
            color[i * 3] = c.x; color[i * 3 + 1] = c.y; color[i * 3 + 2] = c.z
        }
        // 1) 불투명 G버퍼(바닥 포함)
        if (!look.transparent) raster(GrandeurModel.floor, null, false, null, vp) { i, a -> gbuffer(i, a, FLOOR_OWNER) }
        if (!look.transparent && scene.road && scene.inTunnel) raster(GrandeurModel.tunnel, null, false, null, vp) { i, a ->
            if (a[0] <= scene.tunnelExitDistanceM) gbuffer(i, a, TUNNEL_OWNER)
        }
        model.parts.forEachIndexed { index, p ->
            val st = styles[index]
            if (!st.visible || st.alpha < 0.99f) return@forEachIndexed
            raster(p, SceneLook.wheelTransform(model, p, scene.distanceM), false, null, vp) { i, a -> gbuffer(i, a, index) }
        }
        // 2) 그림자 마스크(스텐실: 픽셀당 한 번)
        if (look.groundShadow) {
            val dir = look.shadowDirection
            for (p in model.parts) {
                if (!look.castsShadow(p)) continue
                raster(p, SceneLook.wheelTransform(model, p, scene.distanceM), true, dir, vp) { i, a ->
                    if (a[0].isNaN()) return@raster
                    if (depthOf(a) <= depth[i] && shadow[i] == 0.0) {
                        shadow[i] = port.shade(null, GrandeurShader.SHADOW.toDouble(), V(a[0], a[1], a[2]), V(a[3], a[4], a[5]), 0.0, 0.0, 1.0, 1.0).second.coerceAtLeast(1e-9)
                    }
                }
            }
        }
        // 3) 불투명 셰이딩
        val uniforms = model.parts.mapIndexed { index, p -> uniformsFor(p, styles[index], look) }
        for (i in 0 until W * H) {
            val o = owner[i]
            if (o == -1) {
                if (shadow[i] > 0) blend(i, V.all(0.0), shadow[i])
                continue
            }
            val a = i * ATTR
            val pos = V(attr[a].toDouble(), attr[a + 1].toDouble(), attr[a + 2].toDouble())
            val nor = V(attr[a + 3].toDouble(), attr[a + 4].toDouble(), attr[a + 5].toDouble())
            val (c, alpha) = if (o == FLOOR_OWNER) port.shade(null, GrandeurShader.FLOOR.toDouble(), pos, nor, 0.0, 0.0, 1.0, 1.0)
            else if (o == TUNNEL_OWNER) port.shade(null, GrandeurShader.TUNNEL.toDouble(), pos, nor, 0.0, 0.0, 1.0, 1.0)
            else port.shade(uniforms[o], uniforms[o].kind, pos, nor, attr[a + 6].toDouble(), attr[a + 7].toDouble(), attr[a + 8].toDouble(), attr[a + 9].toDouble())
            blend(i, c, alpha)
            if (o == FLOOR_OWNER && shadow[i] > 0) blend(i, V.all(0.0), shadow[i])
        }
        // 4) 반투명: 중심이 먼 것부터
        val translucent = model.parts.indices.filter { styles[it].visible && styles[it].alpha < 0.99f }
            .sortedByDescending { val c = SceneLook.centroid(model.parts[it]); (c - rig.eye).let { d -> d dot d } }
        for (index in translucent) {
            val p = model.parts[index]
            val u = uniforms[index]
            raster(p, SceneLook.wheelTransform(model, p, scene.distanceM), false, null, vp) { i, a ->
                if (depthOf(a) > depth[i]) return@raster
                val (c, alpha) = port.shade(u, u.kind, V(a[0], a[1], a[2]), V(a[3], a[4], a[5]), a[6], a[7], a[8], a[9])
                blend(i, c, alpha)
            }
        }
        return downsample()
    }

    /** 디버그: 출력 좌표(x, y)의 불투명 픽셀 주인 파트 이름과 법선·시선 내적. */
    fun ownerAt(x: Int, y: Int, eye: Vec3): String {
        val i = (y * ss) * W + x * ss
        val o = owner[i]
        if (o < 0) return if (o == FLOOR_OWNER) "floor" else "-"
        val a = i * ATTR
        val nx = attr[a + 3]; val ny = attr[a + 4]; val nz = attr[a + 5]
        val vx = eye.x - attr[a]; val vy = eye.y - attr[a + 1]; val vz = eye.z - attr[a + 2]
        return "${model.parts[o].name} n=(${"%.2f".format(nx)},${"%.2f".format(ny)},${"%.2f".format(nz)}) n.v=${"%.2f".format(nx * vx + ny * vy + nz * vz)} p=(${"%.2f".format(attr[a])},${"%.2f".format(attr[a+1])},${"%.2f".format(attr[a+2])}) ao=${"%.2f".format(attr[a+8])}/${"%.2f".format(attr[a+9])}"
    }

    private fun uniformsFor(p: Part, st: PartStyle, look: SceneLook): ShaderPort.PartUniforms {
        val m = look.material(p, st, hasScreen = true)
        val c = SceneLook.centroid(p)
        return ShaderPort.PartUniforms(
            V.of(m.color), V.of(m.inside), m.insideKind.toDouble(), st.alpha.toDouble(), m.kind.toDouble(), m.coat.toDouble(),
            st.cabinLight.toDouble(), V.of(m.highlight), st.highlightAmount.toDouble(), st.reflect.toDouble(), m.emit.toDouble(),
            m.texture.toDouble(), m.quilt.toDouble(), V(c.x, c.y, c.z),
        )
    }

    private fun blend(i: Int, c: V, a: Double) {
        val o = i * 3
        color[o] = c.x * a + color[o] * (1 - a)
        color[o + 1] = c.y * a + color[o + 1] * (1 - a)
        color[o + 2] = c.z * a + color[o + 2] * (1 - a)
    }

    // 보간된 속성 배열의 [10]에 깊이를 넣어 둔다.
    private fun depthOf(a: DoubleArray) = a[10].toFloat()

    private fun gbuffer(i: Int, a: DoubleArray, who: Int) {
        val d = a[10].toFloat()
        if (d > depth[i]) return
        depth[i] = d
        owner[i] = who
        val o = i * ATTR
        for (k in 0 until 10) attr[o + k] = a[k].toFloat()
    }

    /** 클립 공간 꼭짓점: x y z w + 속성 10개(pos3 normal3 uv2 ao2). */
    private class CV(val c: DoubleArray, val a: DoubleArray)

    private fun lerp(p: CV, q: CV, t: Double) = CV(
        DoubleArray(4) { p.c[it] + (q.c[it] - p.c[it]) * t },
        DoubleArray(10) { p.a[it] + (q.a[it] - p.a[it]) * t },
    )

    private fun raster(part: Part, transform: FloatArray?, flatten: Boolean, dir: FloatArray?, vp: FloatArray, fragment: (Int, DoubleArray) -> Unit) {
        val v = part.vertices
        val s = Part.STRIDE
        val tri = arrayOfNulls<CV>(3)
        for (t in 0 until part.vertexCount / 3) {
            for (k in 0..2) {
                val o = (t * 3 + k) * s
                var px = v[o].toDouble(); var py = v[o + 1].toDouble(); var pz = v[o + 2].toDouble()
                var nx = v[o + 3].toDouble(); var ny = v[o + 4].toDouble(); var nz = v[o + 5].toDouble()
                if (transform != null) {
                    val p = Mat4.transform(transform, px, py, pz)
                    val n0 = Mat4.transform(transform, nx, ny, nz)
                    val zero = Mat4.transform(transform, 0.0, 0.0, 0.0)
                    px = p[0]; py = p[1]; pz = p[2]
                    nx = n0[0] - zero[0]; ny = n0[1] - zero[1]; nz = n0[2] - zero[2]
                }
                if (flatten && dir != null) {
                    px -= dir[0] * (pz / dir[2]); py -= dir[1] * (pz / dir[2]); pz = 0.003
                }
                val c = Mat4.transform(vp, px, py, pz)
                tri[k] = CV(c, doubleArrayOf(px, py, pz, nx, ny, nz, v[o + 6].toDouble(), v[o + 7].toDouble(), v[o + Part.AO].toDouble(), v[o + Part.AO_BACK].toDouble()))
            }
            // 근평면(w >= NEAR) 클리핑
            var poly = listOf(tri[0]!!, tri[1]!!, tri[2]!!)
            if (poly.any { it.c[3] < NEAR }) {
                val out = ArrayList<CV>()
                for (i in poly.indices) {
                    val a = poly[i]
                    val b = poly[(i + 1) % poly.size]
                    val ina = a.c[3] >= NEAR
                    val inb = b.c[3] >= NEAR
                    if (ina) out.add(a)
                    if (ina != inb) out.add(lerp(a, b, (NEAR - a.c[3]) / (b.c[3] - a.c[3])))
                }
                if (out.size < 3) continue
                poly = out
            }
            for (i in 1 until poly.size - 1) rasterTriangle(poly[0], poly[i], poly[i + 1], fragment)
        }
    }

    private fun rasterTriangle(p0: CV, p1: CV, p2: CV, fragment: (Int, DoubleArray) -> Unit) {
        val ps = arrayOf(p0, p1, p2)
        val sx = DoubleArray(3)
        val sy = DoubleArray(3)
        val sz = DoubleArray(3)
        val iw = DoubleArray(3)
        for (k in 0..2) {
            val c = ps[k].c
            iw[k] = 1 / c[3]
            sx[k] = (c[0] * iw[k] * 0.5 + 0.5) * W
            sy[k] = (1 - (c[1] * iw[k] * 0.5 + 0.5)) * H
            sz[k] = c[2] * iw[k]
        }
        val area = (sx[1] - sx[0]) * (sy[2] - sy[0]) - (sx[2] - sx[0]) * (sy[1] - sy[0])
        if (kotlin.math.abs(area) < 1e-9) return
        val x0 = max(0, floor(minOf(sx[0], sx[1], sx[2])).toInt())
        val x1 = min(W - 1, ceil(maxOf(sx[0], sx[1], sx[2])).toInt())
        val y0 = max(0, floor(minOf(sy[0], sy[1], sy[2])).toInt())
        val y1 = min(H - 1, ceil(maxOf(sy[0], sy[1], sy[2])).toInt())
        if (x0 > x1 || y0 > y1) return
        val a = DoubleArray(11)
        for (py in y0..y1) for (px in x0..x1) {
            val fx = px + 0.5
            val fy = py + 0.5
            val b0 = ((sx[1] - fx) * (sy[2] - fy) - (sx[2] - fx) * (sy[1] - fy)) / area
            val b1 = ((sx[2] - fx) * (sy[0] - fy) - (sx[0] - fx) * (sy[2] - fy)) / area
            val b2 = 1 - b0 - b1
            if (b0 < 0 || b1 < 0 || b2 < 0) continue
            val z = b0 * sz[0] + b1 * sz[1] + b2 * sz[2]
            if (z < -1 || z > 1) continue
            val q0 = b0 * iw[0]
            val q1 = b1 * iw[1]
            val q2 = b2 * iw[2]
            val qs = q0 + q1 + q2
            for (k in 0 until 10) a[k] = (q0 * ps[0].a[k] + q1 * ps[1].a[k] + q2 * ps[2].a[k]) / qs
            a[10] = z
            fragment(py * W + px, a)
        }
    }

    private fun downsample(): BufferedImage {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0.0
            var g = 0.0
            var b = 0.0
            for (j in 0 until ss) for (i in 0 until ss) {
                val o = ((y * ss + j) * W + x * ss + i) * 3
                r += color[o]; g += color[o + 1]; b += color[o + 2]
            }
            val n = (ss * ss).toDouble()
            fun c(v: Double) = (v / n * 255).toInt().coerceIn(0, 255)
            image.setRGB(x, y, (c(r) shl 16) or (c(g) shl 8) or c(b))
        }
        return image
    }

}
