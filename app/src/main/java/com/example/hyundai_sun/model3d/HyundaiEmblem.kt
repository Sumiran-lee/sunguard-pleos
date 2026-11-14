package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 현대 엠블럼(그랜저·싼타페 공용): 가로로 긴 타원 고리 안에 오른쪽으로 기운 H.
 * 실제 로고처럼 두 세로 획은 위아래 끝이 타원 고리에 그대로 이어지고(획의 바깥 모서리가 고리 안쪽 곡선을 따라 잘린다),
 * 가로 획은 오른쪽이 살짝 올라가며 부드럽게 휜다. 남는 빈 곳은 양옆 초승달 둘과 가운데 위아래 물방울 둘.
 *
 * 로고 좌표: 보는 사람 기준 오른쪽 sx, 위쪽 sy. 단위는 타원 반폭 = 1.
 */
internal object HyundaiEmblem {
    private const val RY = 0.510            // 타원 반높이
    private const val IN_X = 0.885          // 고리 안쪽 반폭(옆은 두껍고)
    private const val IN_Y = 0.438          // 고리 안쪽 반높이(위아래는 얇다)
    private const val LEAN = 0.37           // 획 기울기(위로 1 갈 때 오른쪽으로)
    private const val STROKE_X = 0.400      // 획 중심선의 가운데 높이 x

    /** 획 반폭: 왼쪽 획은 아래가 두껍고(고리 왼쪽 아래로 녹아든다), 오른쪽 획은 위가 두껍다. */
    private fun strokeW(sign: Int, v: Double) = 0.112 + sign * 0.050 * (v / IN_Y)

    /** @param size 타원 반폭(m), @param at 로고 좌표(m) → 차체 위 점 */
    fun build(b: MeshBuilder, tag: Tag, size: Double, out: Vec3, at: (Double, Double) -> Vec3) {
        fun p(x: Double, y: Double) = at(x * size, y * size)
        val hint = { _: Int, _: Int, _: Vec3 -> out }
        // 타원 고리
        b.grid(120, 1, hint = hint, tag = { _, _ -> tag }) { i, j ->
            val a = 2 * PI * i / 120
            if (j == 0) p(IN_X * cos(a), IN_Y * sin(a)) else p(cos(a), RY * sin(a))
        }
        // 고리 안쪽 타원의 반폭(높이 v 에서). 획은 여기서 잘려 고리와 한 덩어리가 된다. 살짝 겹쳐 틈이 없게.
        fun inner(v: Double) = IN_X * sqrt((1 - (v / IN_Y) * (v / IN_Y)).coerceAtLeast(0.0)) + 0.012
        val rows = 40
        for (sign in intArrayOf(-1, 1)) b.grid(1, rows, hint = hint, tag = { _, _ -> tag }) { i, j ->
            val v = -IN_Y + 2 * IN_Y * j / rows
            val c = sign * STROKE_X + LEAN * v
            val w = strokeW(sign, v)
            p((if (i == 0) c - w else c + w).coerceIn(-inner(v), inner(v)), v)
        }
        // 가로 획: 두 획 사이를 잇는다. 윗변은 오른쪽으로 갈수록 솟고(위 물방울의 뾰족한 끝이 왼쪽 아래),
        // 아랫변은 왼쪽으로 갈수록 내려간다(아래 물방울의 끝이 오른쪽 위). 원본 로고의 악수하는 모양.
        val cols = 32
        b.grid(cols, 1, hint = hint, tag = { _, _ -> tag }) { i, j ->
            val t = i.toDouble() / cols
            val v = if (j == 0) -0.060 - 0.34 * (1 - t) * (1 - t) else 0.060 + 0.34 * t * t
            val x0 = -STROKE_X + LEAN * v + strokeW(-1, v) - 0.035
            val x1 = STROKE_X + LEAN * v - strokeW(1, v) + 0.035
            p((x0 + (x1 - x0) * t).coerceIn(-inner(v), inner(v)), v.coerceIn(-IN_Y, IN_Y))
        }
    }
}
