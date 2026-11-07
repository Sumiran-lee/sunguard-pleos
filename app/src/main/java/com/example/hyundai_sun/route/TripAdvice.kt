package com.example.hyundai_sun.route

import com.example.hyundai_sun.vehicle.Seat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** 주행 전체를 한 줄로 요약하고, 출발 전에 할 일을 알려준다. */
data class TripAdvice(
    val headline: String,
    val action: String,
    /** 짧은 덧붙임 (선글라스 시간대, 뒷좌석 추천, 터널 출구 등). */
    val notes: List<String>,
    /** 출발 전 브리핑: 꼭 해 둘 일만. 할 게 없으면 비어 있다. */
    val tips: List<TripTip> = emptyList(),
    /** 이 길 한 줄 요약 (예: "주로 정면 햇빛 · 16:20 터널 출구 눈부심 주의"). 말할 게 없으면 null. */
    val briefing: String? = null,
)

/**
 * 출발 전에 해 둘 일 하나: 왜(없을 수 있음)와 무엇을.
 * emphasis: action 안에서 굵게 보일 말. rearLeft/RightPercent: 뒷좌석 좌우에 햇빛이 드는 시간 비율(%).
 */
data class TripTip(
    val kind: Kind,
    val reason: String?,
    val action: String,
    val emphasis: List<String> = emptyList(),
    val rearLeftPercent: Int? = null,
    val rearRightPercent: Int? = null,
) {
    enum class Kind { VISOR, SUNGLASSES, REAR_SEAT }
}

object TripAdvisor {

    private const val MEANINGFUL_S = 3 * 60.0
    private const val SIDE_S = 5 * 60.0
    private const val REAR_DIFFERENCE_S = 5 * 60.0
    /** 이 안에 정면 눈부심이 있으면 "출발하자마자"로 본다. 그 뒤라면 운전석 선바이저는 그때 내리면 된다. */
    private const val START_S = 5 * 60.0
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun advise(summary: RouteSummary, departure: ZonedDateTime, occupied: Set<Seat>): TripAdvice {
        if (!summary.hasDaylight) {
            val unlit = minutes(summary.unlitS)
            return TripAdvice(
                headline = "해 진 뒤 출발 · 햇빛 걱정 없는 주행이에요",
                action = "해 진 뒤 출발이에요 · 햇빛 걱정 없어요",
                notes = emptyList(),
            )
        }
        val glare = minutes(summary.glareS)
        val right = summary.rightSunS
        val left = summary.leftSunS
        val sideRight = right >= left
        val side = minutes(if (sideRight) right else left)
        val sideName = if (sideRight) "오른쪽" else "왼쪽"
        val headline = buildList {
            if (glare > 0) add("정면 눈부심 ${glare}분")
            if (side > 0) add("$sideName 햇빛 ${side}분")
        }.joinToString(" · ").ifEmpty { "햇빛이 거의 들지 않아요" }.let { "이번 주행: $it" }

        val alone = occupied.none { it != Seat.DRIVER }
        val rearLeft = summary.seatSunS[Seat.REAR_LEFT]
        val rearRight = summary.seatSunS[Seat.REAR_RIGHT]
        val rearTaken = occupied.any { it == Seat.REAR_LEFT || it == Seat.REAR_CENTER || it == Seat.REAR_RIGHT }
        val rearTip = if (rearTaken && rearLeft != null && rearRight != null && kotlin.math.abs(rearLeft - rearRight) >= REAR_DIFFERENCE_S)
            TripTip(
                TripTip.Kind.REAR_SEAT, null, "뒷좌석은 ${if (rearLeft < rearRight) "왼쪽" else "오른쪽"} 자리가 덜 눈부셔요",
                emphasis = listOf(if (rearLeft < rearRight) "왼쪽 자리" else "오른쪽 자리"),
                rearLeftPercent = percent(rearLeft, summary.durationS),
                rearRightPercent = percent(rearRight, summary.durationS),
            ) else null
        val glareAtStart = summary.samples.any { it.glare > 0 && !it.tunnel && it.startFraction * summary.durationS < START_S }
        // 출발 전 브리핑: 미리 해 둘 일만. 할 게 없으면 아무 말도 하지 않는다.
        // 운전석 선바이저는 출발하자마자 해가 정면일 때만 (아니면 그때 내리면 된다)
        val visor = when {
            glareAtStart -> TripTip(TripTip.Kind.VISOR, "출발하자마자 해가 정면이에요", "운전석 선바이저를 내리고 출발하세요", listOf("운전석 선바이저", "내리고"))
            summary.glareS >= MEANINGFUL_S && summary.glareS >= maxOf(right, left) -> TripTip(TripTip.Kind.SUNGLASSES, "가는 길에 정면 햇빛 구간이 있어요", "선글라스를 챙기세요", listOf("선글라스"))
            right >= SIDE_S && right >= left ->
                TripTip(TripTip.Kind.VISOR, "오른쪽 창으로 해가 들어와요", if (alone) "동승석 선바이저를 오른쪽 창으로 펴 두세요" else "동승석 선바이저를 옆 창으로 펴 주세요", listOf("동승석 선바이저", "오른쪽 창", "옆 창"))
            left >= SIDE_S -> TripTip(TripTip.Kind.VISOR, "왼쪽 창으로 해가 들어와요", "운전석 선바이저를 왼쪽 창으로 돌려 두세요", listOf("운전석 선바이저", "왼쪽 창"))
            else -> null
        }
        val tips = listOfNotNull(visor, rearTip)
        val action = tips.joinToString(" · ") { listOfNotNull(it.reason, it.action).joinToString(" ") }

        val notes = mutableListOf<String>()
        summary.longestGlare?.takeIf { it.endInclusive - it.start >= 60 }?.let {
            notes += "선글라스 ${departure.plusSeconds(it.start.toLong()).format(TIME)}~${departure.plusSeconds(it.endInclusive.toLong()).format(TIME)}"
        }
        if (rearLeft != null && rearRight != null && kotlin.math.abs(rearLeft - rearRight) >= REAR_DIFFERENCE_S) {
            val leftBetter = rearLeft < rearRight
            notes += "뒷좌석은 ${if (leftBetter) "왼쪽" else "오른쪽"} 추천 (햇빛 ${minutes(minOf(rearLeft, rearRight))}분)"
        }
        if (summary.glaringTunnelExits > 0) notes += "터널 출구 ${summary.glaringTunnelExits}곳 눈부심"
        // 한 줄 브리핑: 해가 주로 어디서 오는지 + 터널을 나서자마자 눈부신 곳
        val mainly = listOf("정면" to summary.glareS, "오른쪽 창" to right, "왼쪽 창" to left)
            .maxBy { it.second }.takeIf { it.second >= MEANINGFUL_S }?.let { "주로 ${it.first} 햇빛" }
        val tunnel = summary.firstGlaringExitS?.let { "${departure.plusSeconds(it.toLong()).format(TIME)} 터널 출구 눈부심 주의" }
        val briefing = listOfNotNull(mainly, tunnel).joinToString(" · ").ifEmpty { null }
        return TripAdvice(headline, action, notes, tips, briefing)
    }

    private fun minutes(s: Double) = (s / 60).roundToInt()

    private fun percent(s: Double, total: Double) = if (total <= 0) 0 else (s / total * 100).roundToInt()
}
