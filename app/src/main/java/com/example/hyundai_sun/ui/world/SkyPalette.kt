package com.example.hyundai_sun.ui.world

import kotlin.math.cos
import kotlin.math.sin

/**
 * 맑은 날 기준 시간대별 하늘색 (해 고도로 정한다). 셰이더 선형 색(톤매핑 전) 값.
 * 낮(파랑) → 해 지기 전 황금빛 → 해 질 녘 주황·분홍 → 박명(보랏빛 남색) → 밤(어두운 남색 + 별).
 * 하늘 돔, 대기 안개, 햇빛 색, 주변광 세기를 함께 바꿔 밤에는 거리 전체가 어두워진다.
 */
internal class SkyPalette(elevationDeg: Double, relativeDeg: Double) {
    /** 지평선 색(= 대기 안개 색). */
    val horizon: FloatArray
    /** 천정 색. */
    val zenith: FloatArray
    /** 햇빛 색 (낮 흰빛 → 해 질 녘 주황). */
    val sunColor: FloatArray
    /** 주변광 배율 (낮 1, 밤 0.12). */
    val ambient: Float
    /** 0 낮 ~ 1 노을이 가장 짙을 때. 해 쪽 지평선 빛무리·구름 물들임 세기. */
    val sunset: Float
    /** 0 ~ 1 밤 (별). */
    val night: Float
    /** 실제 고도의 해 방향 (지평선 아래도 그대로, 차 좌표). */
    val sunDir: FloatArray

    init {
        val e = elevationDeg
        // 고도 열쇠: 밤 -12°, 박명 -5°, 해 질 녘 0°, 황금빛 5°, 낮 16°
        val keys = doubleArrayOf(-12.0, -5.0, 0.0, 5.0, 16.0)
        val hor = arrayOf(
            floatArrayOf(0.035f, 0.045f, 0.09f),
            floatArrayOf(0.42f, 0.27f, 0.40f),
            floatArrayOf(1.20f, 0.48f, 0.26f),
            floatArrayOf(1.20f, 0.74f, 0.48f),
            floatArrayOf(0.50f, 0.70f, 1.05f),
        )
        val zen = arrayOf(
            floatArrayOf(0.008f, 0.012f, 0.035f),
            floatArrayOf(0.07f, 0.09f, 0.26f),
            floatArrayOf(0.20f, 0.22f, 0.52f),
            floatArrayOf(0.26f, 0.38f, 0.80f),
            floatArrayOf(0.16f, 0.42f, 0.98f),
        )
        val sunC = arrayOf(
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(1.0f, 0.50f, 0.25f),
            floatArrayOf(1.0f, 0.75f, 0.52f),
            floatArrayOf(1.0f, 0.96f, 0.88f),
        )
        val amb = floatArrayOf(0.12f, 0.28f, 0.55f, 0.80f, 1.0f)
        var i = 0
        while (i < keys.size - 2 && e > keys[i + 1]) i++
        val t = ((e - keys[i]) / (keys[i + 1] - keys[i])).coerceIn(0.0, 1.0).toFloat()
        val s = t * t * (3 - 2 * t)
        fun mix(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] + (b[it] - a[it]) * s }
        horizon = mix(hor[i], hor[i + 1])
        zenith = mix(zen[i], zen[i + 1])
        sunColor = mix(sunC[i], sunC[i + 1])
        ambient = amb[i] + (amb[i + 1] - amb[i]) * s
        fun ss(a: Double, b: Double, x: Double): Float { val k = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return (k * k * (3 - 2 * k)).toFloat() }
        sunset = ss(16.0, 2.0, e) * ss(-9.0, -2.0, e)
        night = ss(-5.0, -11.0, e)
        val el = Math.toRadians(e.coerceAtLeast(-20.0))
        val r = Math.toRadians(relativeDeg)
        sunDir = floatArrayOf((cos(el) * cos(r)).toFloat(), (-cos(el) * sin(r)).toFloat(), sin(el).toFloat())
    }
}
