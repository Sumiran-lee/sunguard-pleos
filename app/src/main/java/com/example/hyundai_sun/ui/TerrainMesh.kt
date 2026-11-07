package com.example.hyundai_sun.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 지형 표면 그리기. 격자 꼭짓점마다 화면 위치와 색을 정하면 삼각형으로 이어 한 번에 그린다 (꼭짓점 사이 색은 부드럽게 섞인다).
 * 줄(row)은 먼 곳부터 채워야 가까운 땅이 먼 땅을 덮는다.
 */
class TerrainMesh {
    var rows = 0
        private set
    var cols = 0
        private set
    /** 꼭짓점 화면 위치 [x0, y0, x1, y1, ...] (줄 단위, 먼 줄부터). */
    var xy = FloatArray(0)
        private set
    /** 꼭짓점 색 (ARGB). */
    var colors = IntArray(0)
        private set
    /** 꼭짓점별 그림자 색 (ARGB). 같은 격자 위에 덮어 그린다. */
    var shadow = IntArray(0)
        private set
    private var indices = ShortArray(0)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun resize(rows: Int, cols: Int) {
        if (rows == this.rows && cols == this.cols) return
        require(rows * cols < Short.MAX_VALUE) { "격자가 너무 큼" }
        this.rows = rows
        this.cols = cols
        xy = FloatArray(rows * cols * 2)
        colors = IntArray(rows * cols)
        shadow = IntArray(rows * cols)
        indices = ShortArray((rows - 1) * (cols - 1) * 6)
        var k = 0
        for (r in 0 until rows - 1) for (c in 0 until cols - 1) {
            val a = r * cols + c
            val b = a + 1
            val d = a + cols
            val e = d + 1
            indices[k++] = a.toShort(); indices[k++] = b.toShort(); indices[k++] = d.toShort()
            indices[k++] = b.toShort(); indices[k++] = e.toShort(); indices[k++] = d.toShort()
        }
    }

    fun draw(canvas: Canvas) {
        if (rows < 2 || cols < 2) return
        canvas.drawVertices(
            Canvas.VertexMode.TRIANGLES, xy.size, xy, 0, null, 0,
            colors, 0, indices, 0, indices.size, paint,
        )
    }

    fun drawShadow(canvas: Canvas) {
        if (rows < 2 || cols < 2) return
        canvas.drawVertices(
            Canvas.VertexMode.TRIANGLES, xy.size, xy, 0, null, 0,
            shadow, 0, indices, 0, indices.size, paint,
        )
    }

    companion object {
        /** 해가 없을 때 빛: 왼쪽 앞 위에서. (오른쪽, 앞, 위) */
        val DEFAULT_LIGHT = normalize(floatArrayOf(-0.5f, 0.55f, 0.67f))

        fun normalize(v: FloatArray): FloatArray {
            val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).takeIf { it > 0 } ?: 1f
            return floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
        }

        /**
         * 음영 지형 색: 낮은 곳 연한 세이지 → 높은 곳 흰빛, 빛 받는 비탈은 밝고 반대편은 어둡게.
         * @param heightM 도로보다 높은 정도(m), @param light 0~1 (비탈과 빛의 각도), @param alpha 0~1
         */
        fun shade(heightM: Double, light: Float, alpha: Float): Int {
            val k = min(1.0, max(0.0, heightM) / 450.0).toFloat()
            val f = 0.80f + 0.30f * light
            val r = min(255f, (196 + 44 * k) * f)
            val g = min(255f, (208 + 35 * k) * f)
            val b = min(255f, (190 + 48 * k) * f)
            return Color.argb((255 * alpha.coerceIn(0f, 1f)).toInt(), r.toInt(), g.toInt(), b.toInt())
        }

        /**
         * 땅을 얼마나 보이게 할지 (0~1). 지형 자료는 지표면 높이라 시가지에선 건물 덩어리도 낮은 언덕처럼 잡힌다.
         * 실제 건물 자료가 있으면 건물로 따로 그리므로 낮은 덩어리(건물·둑)는 빼고 진짜 언덕·산만 남긴다.
         */
        fun visible(heightM: Double, hasBuildings: Boolean): Double =
            if (hasBuildings) smoothstep((heightM - 20.0) / 25.0) else smoothstep(heightM / 14.0)

        fun smoothstep(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return x * x * (3 - 2 * x)
        }
    }
}
