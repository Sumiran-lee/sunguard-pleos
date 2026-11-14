package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

operator fun Vec3.minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
fun Vec3.cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
fun Vec3.length() = sqrt(this dot this)
fun Vec3.normalized(): Vec3 {
    val l = length()
    return if (l < 1e-12) Vec3(0.0, 0.0, 1.0) else this * (1 / l)
}

/**
 * 표면 종류. 렌더러가 종류별로 반사·투명·발광·결(텍스처)을 정한다.
 * PAINT 클리어코트 도장, GLASS 유리, GLOSS 피아노 블랙·광택 플라스틱, MATTE 무광 플라스틱, METAL 크롬,
 * LIGHT 램프·앰비언트(발광), SCREEN 디스플레이, LEATHER 가죽(결·타공·퀼팅), WOOD 우드 가니시, RUBBER 타이어,
 * FABRIC 직물(천장·카펫·커튼), SATIN 헤어라인 알루미늄.
 */
enum class Kind { PAINT, GLASS, GLOSS, MATTE, METAL, LIGHT, SCREEN, LEATHER, WOOD, RUBBER, FABRIC, SATIN }

/**
 * @param color 0xRRGGBB. PAINT는 렌더러가 고른 외장색으로 바꿔 칠한다.
 * @param inside 뒷면(차 안쪽에서 본 면) 색. 차체 안쪽은 도어 트림, 지붕 안쪽은 천장 색.
 */
data class Material(val kind: Kind, val color: Int, val alpha: Float = 1f, val inside: Int = color)

/** 이름과 재질이 같은 삼각형 묶음. 이름으로 렌더러가 색·표시 여부를 바꾼다. */
data class Tag(val name: String, val material: Material)

/** 삼각형 목록. 꼭짓점마다 위치 3, 법선 3, 텍스처 좌표 2, 바깥 AO 1, 안쪽(뒷면) AO 1. AO는 [Occlusion]이 굽는다. */
class Part(val name: String, val material: Material, val vertices: FloatArray) {
    val vertexCount: Int get() = vertices.size / STRIDE

    companion object {
        const val STRIDE = 10
        /** 꼭짓점 안에서 AO 값의 위치. 1은 열림, 0은 완전히 가려짐. */
        const val AO = 8
        /** 뒷면(차 안쪽에서 본 면)의 AO. */
        const val AO_BACK = 9
    }
}

/** @param wheels 바퀴 이름 접두어(예: "wheel:FL") → 축 중심. 렌더러가 이 축으로 바퀴를 굴린다. */
class Model3D(val parts: List<Part>, val wheels: Map<String, Vec3>) {
    fun part(name: String): Part? = parts.firstOrNull { it.name == name }
    val vertexCount: Int get() = parts.sumOf { it.vertexCount }
}

class MeshBuilder {

    private class Sink(val material: Material) {
        var data = FloatArray(4096)
        var size = 0
        fun put(p: Vec3, n: Vec3, u: Float, v: Float) {
            if (size + Part.STRIDE > data.size) data = data.copyOf(data.size * 2)
            data[size++] = p.x.toFloat(); data[size++] = p.y.toFloat(); data[size++] = p.z.toFloat()
            data[size++] = n.x.toFloat(); data[size++] = n.y.toFloat(); data[size++] = n.z.toFloat()
            data[size++] = u; data[size++] = v
            data[size++] = 1f
            data[size++] = 1f
        }
    }

    private val sinks = LinkedHashMap<String, Sink>()

    /** 꼭짓점 옮기기(평행 이동·균일 확대만: 법선은 그대로 둔다). 다른 차에 같은 부품을 옮겨 쓸 때. */
    var warp: ((Vec3) -> Vec3)? = null

    fun tri(tag: Tag, a0: Vec3, b0: Vec3, c0: Vec3, na: Vec3, nb: Vec3, nc: Vec3, uv: FloatArray? = null) {
        val w = warp
        val a = w?.invoke(a0) ?: a0; val b = w?.invoke(b0) ?: b0; val c = w?.invoke(c0) ?: c0
        if ((b - a).cross(c - a).length() < 1e-11) return // 넓이 없는 삼각형
        val sink = sinks.getOrPut(tag.name) { Sink(tag.material) }
        sink.put(a, na, uv?.get(0) ?: 0f, uv?.get(1) ?: 0f)
        sink.put(b, nb, uv?.get(2) ?: 0f, uv?.get(3) ?: 0f)
        sink.put(c, nc, uv?.get(4) ?: 0f, uv?.get(5) ?: 0f)
    }

    /** 평평한 사각형. 꼭짓점 순서는 둘레를 따라. u는 a→b, v는 a→d. */
    fun quad(tag: Tag, a: Vec3, b: Vec3, c: Vec3, d: Vec3, normal: Vec3) {
        val n = normal.normalized()
        tri(tag, a, b, c, n, n, n, floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
        tri(tag, a, c, d, n, n, n, floatArrayOf(0f, 0f, 1f, 1f, 0f, 1f))
    }

    /**
     * (nu+1)×(nv+1) 격자 곡면. 법선은 이웃 점 차분으로 구하고 hint 쪽을 향하게 뒤집는다.
     * tag가 null을 주는 칸은 비운다.
     */
    fun grid(nu: Int, nv: Int, hint: (Int, Int, Vec3) -> Vec3, tag: (Int, Int) -> Tag?, point: (Int, Int) -> Vec3) {
        val w = nu + 1
        val p = Array(w * (nv + 1)) { point(it % w, it / w) }
        val n = Array(p.size) { k ->
            val i = k % w
            val j = k / w
            val du = p[j * w + min(i + 1, nu)] - p[j * w + max(i - 1, 0)]
            val dv = p[min(j + 1, nv) * w + i] - p[max(j - 1, 0) * w + i]
            val h = hint(i, j, p[k])
            val c = du.cross(dv)
            if (c.length() < 1e-10) h.normalized() else c.normalized().let { if ((it dot h) < 0) it * -1.0 else it }
        }
        for (j in 0 until nv) for (i in 0 until nu) {
            val t = tag(i, j) ?: continue
            val a = j * w + i
            val b = a + 1
            val c = a + w + 1
            val d = a + w
            val u0 = i.toFloat() / nu
            val u1 = (i + 1).toFloat() / nu
            val v0 = j.toFloat() / nv
            val v1 = (j + 1).toFloat() / nv
            tri(t, p[a], p[b], p[c], n[a], n[b], n[c], floatArrayOf(u0, v0, u1, v0, u1, v1))
            tri(t, p[a], p[c], p[d], n[a], n[c], n[d], floatArrayOf(u0, v0, u1, v1, u0, v1))
        }
    }

    fun build(wheels: Map<String, Vec3>): Model3D =
        Model3D(sinks.map { (name, s) -> Part(name, s.material, s.data.copyOf(s.size)) }, wheels)
}
