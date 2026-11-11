package com.example.hyundai_sun.cabin

/**
 * 블라인드·비전 루프를 언제 실제로 움직일지 정한다 (와리가리 방지).
 * 지금 순간만 보지 않고, 경로 예측으로 앞으로 몇 분의 "원하는 상태"를 같이 본다.
 *
 * 블라인드 (뒷좌석 양쪽):
 *  - 올림: 지금 그 창으로 햇빛이 들고, 앞으로 [BLIND_UP_AHEAD_S]초 동안도 대부분(80%) 들 때
 *  - 내림: 앞으로 [BLIND_DOWN_AHEAD_S]초 동안 그 창으로 해가 전혀 안 들 때 (건물 그늘이 3분 미만이면 그대로 올려 둔다)
 *  - 한 블라인드는 [BLIND_MIN_GAP_S]초에 한 번만 움직인다
 * 비전 루프 (6칸, 칸마다):
 *  - 불투명: 지금 그 칸으로 햇빛이 머리에 떨어지고, 앞으로 [ROOF_ON_AHEAD_S]초 동안도 대부분(75%) 그럴 때
 *  - 투명: 앞으로 [ROOF_OFF_AHEAD_S]초 동안 그 칸에 해가 전혀 안 떨어질 때
 *  - 한 칸은 [ROOF_MIN_GAP_S]초에 한 번만 바꾼다
 * 터널: 안에서는 바꾸지 않는다. 출구가 [TUNNEL_LEAD_S]초 안이면 출구 뒤 상태로 미리 바꾼다.
 * 해가 지면 바로 모두 내리고 투명으로.
 */
class ShadeScheduler {

    /** 예측 한 점: 지금부터 aheadS초 뒤 원하는 상태. plan이 null이면 터널 안(판단 보류). */
    data class Sample(val aheadS: Double, val plan: ShadePlan?)

    private val blindsUp = mutableSetOf<Window>()
    private val roofOpaque = mutableSetOf<Int>()
    private val lastBlindMoveS = HashMap<Window, Double>()
    private val lastRoofChangeS = HashMap<Int, Double>()

    val current: ShadePlan get() = ShadePlan(blindsUp.toSet(), roofOpaque.toSet())

    /**
     * @param nowS 실제 시간(초, 단조 증가).
     * @param samples 지금(0초)부터 몇 분 뒤까지의 예측. aheadS 오름차순.
     * @param sunUp 해가 떠 있는지. 지면 모두 내린다.
     */
    fun update(nowS: Double, samples: List<Sample>, sunUp: Boolean): ShadePlan {
        if (!sunUp) {
            blindsUp.clear(); roofOpaque.clear()
            return current
        }
        val known = samples.filter { it.plan != null }
        // 터널 안이고 출구가 아직 멀면 그대로
        val first = known.firstOrNull { it.aheadS <= TUNNEL_LEAD_S } ?: return current

        for (w in ShadePlan.BLIND_WINDOWS) {
            val since = nowS - (lastBlindMoveS[w] ?: Double.NEGATIVE_INFINITY)
            if (since < BLIND_MIN_GAP_S) continue
            if (w !in blindsUp) {
                val window = known.filter { it.aheadS <= BLIND_UP_AHEAD_S }
                if (w in first.plan!!.blinds && share(window) { w in it.blinds } >= 0.8) {
                    blindsUp += w; lastBlindMoveS[w] = nowS
                }
            } else {
                val window = known.filter { it.aheadS <= BLIND_DOWN_AHEAD_S }
                if (window.none { w in it.plan!!.blinds }) {
                    blindsUp -= w; lastBlindMoveS[w] = nowS
                }
            }
        }

        for (z in 0 until ShadePlan.ROOF_ZONES) {
            val since = nowS - (lastRoofChangeS[z] ?: Double.NEGATIVE_INFINITY)
            if (since < ROOF_MIN_GAP_S) continue
            if (z !in roofOpaque) {
                val window = known.filter { it.aheadS <= ROOF_ON_AHEAD_S }
                if (z in first.plan!!.roofOpaque && share(window) { z in it.roofOpaque } >= 0.75) {
                    roofOpaque += z; lastRoofChangeS[z] = nowS
                }
            } else {
                val window = known.filter { it.aheadS <= ROOF_OFF_AHEAD_S }
                if (window.none { z in it.plan!!.roofOpaque }) {
                    roofOpaque -= z; lastRoofChangeS[z] = nowS
                }
            }
        }
        return current
    }

    private fun share(samples: List<Sample>, test: (ShadePlan) -> Boolean): Double =
        if (samples.isEmpty()) 0.0 else samples.count { test(it.plan!!) }.toDouble() / samples.size

    companion object {
        /** 예측을 몇 초 간격으로, 몇 초 뒤까지 볼지. */
        const val STEP_S = 10.0
        const val HORIZON_S = 180.0

        const val BLIND_UP_AHEAD_S = 60.0
        const val BLIND_DOWN_AHEAD_S = 180.0
        const val BLIND_MIN_GAP_S = 120.0
        const val ROOF_ON_AHEAD_S = 30.0
        const val ROOF_OFF_AHEAD_S = 60.0
        const val ROOF_MIN_GAP_S = 60.0
        const val TUNNEL_LEAD_S = 10.0

        /** 예측할 시점들: 0, 10, 20, … 180초. */
        val AHEAD: List<Double> = (0..(HORIZON_S / STEP_S).toInt()).map { it * STEP_S }
    }
}
