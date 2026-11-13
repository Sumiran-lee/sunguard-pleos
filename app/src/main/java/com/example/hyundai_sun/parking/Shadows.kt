package com.example.hyundai_sun.parking

import com.example.hyundai_sun.sun.SunPosition
import kotlin.math.max
import kotlin.math.tan

/** 바닥(z = 0)에 떨어지는 그림자 모양. 화면과 웹 미리보기가 같은 식을 쓴다. */
object Shadows {
    /** 이보다 낮은 해는 그림자를 이 고도로 그린다(끝없이 길어지지 않게). */
    const val MIN_ELEVATION = 5.0

    /** 높이 h 인 점의 그림자가 발밑에서 밀려나는 거리(바닥 m). */
    fun offset(sun: SunPosition, h: Double): P2 {
        val el = max(sun.elevationDeg, MIN_ELEVATION)
        return -P2.dir(sun.azimuthDeg) * (h / tan(Math.toRadians(el)))
    }

    /** 각기둥(바닥 다각형 + 높이)의 그림자 = 바닥과 지붕 그림자를 감싸는 볼록 껍질. */
    fun prism(outline: List<P2>, height: Double, sun: SunPosition): List<P2> {
        val v = offset(sun, height)
        return hull(outline + outline.map { it + v })
    }

    /** 차 그림자: 아래 차체(높이 0.85 m) + 실내 지붕(1.47 m, 앞뒤로 짧고 좁다). */
    fun car(center: P2, headingDeg: Double, sun: SunPosition): List<List<P2>> {
        val f = P2.dir(headingDeg)
        val body = ParkingAdvisor.carOutline(center, headingDeg, 4.9, 1.82)
        val cabin = ParkingAdvisor.carOutline(center - f * 0.2, headingDeg, 2.7, 1.42)
        return listOf(prism(body, 0.85, sun), prism(cabin, 1.47, sun))
    }

    /** 나무 수관(구) 그림자: 해 방향으로 늘어난 타원. 가운데, 짧은 반지름, 긴 반지름, 긴 축 방위. */
    data class Ellipse(val center: P2, val minor: Double, val major: Double, val axisDeg: Double)

    fun tree(t: Tree, sun: SunPosition): Ellipse {
        val el = max(sun.elevationDeg, MIN_ELEVATION)
        val c = t.center + offset(sun, t.heightM - t.crownRadius)
        return Ellipse(c, t.crownRadius, t.crownRadius / kotlin.math.sin(Math.toRadians(el)), sun.azimuthDeg)
    }

    /** 볼록 껍질(Andrew monotone chain), 반시계 방향. */
    fun hull(points: List<P2>): List<P2> {
        val p = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (p.size < 3) return p
        fun turn(o: P2, a: P2, b: P2) = (a - o) cross (b - o)
        val lower = ArrayList<P2>()
        for (q in p) { while (lower.size >= 2 && turn(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower += q }
        val upper = ArrayList<P2>()
        for (q in p.asReversed()) { while (upper.size >= 2 && turn(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper += q }
        return lower.dropLast(1) + upper.dropLast(1)
    }
}
