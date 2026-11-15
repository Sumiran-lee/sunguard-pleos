package com.example.hyundai_sun.route

import kotlin.math.max

/**
 * 주행 중 음성 안내 문장을 고른다. 말하는 장치와는 따로 두어 테스트할 수 있게 했다.
 *
 * 알리는 때:
 *  - 터널을 나가면 햇빛 방향이 들어오기 전과 달라질 때 (정면 눈부심이면 항상)
 *  - 건물·산 그늘을 벗어나 해가 나올 때 (그늘이 충분히 길었을 때만)
 *  - 탁 트인 길에서 곧 정면 눈부심이 시작될 때
 *
 * 시점은 실제 차 속도로 센다. 거의 서 있으면 말하지 않는다.
 */
class DriveAnnouncer {

    /** 이미 말한 사건 (같은 터널·그늘·눈부심을 두 번 말하지 않는다). 지나간 것은 지운다. */
    private val spoken = HashMap<String, Double>()
    private var lastSpokeS = Double.NEGATIVE_INFINITY
    /** 문장별로 마지막에 말한 시각 (같은 말을 곧바로 되풀이하지 않는다). */
    private val lastSaidS = HashMap<String, Double>()
    /** 마지막 그늘 끝 안내 시각 (산길에서 그늘이 짧게 반복될 때 계속 말하지 않는다). */
    private var lastShadeSpokeS = Double.NEGATIVE_INFINITY
    /** 마지막으로 정면 눈부심을 알린 시각 (같은 눈부심을 "잠시 후"와 "그늘 벗어나면"으로 두 번 말하지 않는다). */
    private var lastGlareSpokeS = Double.NEGATIVE_INFINITY
    /** 터널에 들어가기 직전의 상황. 터널 안에서는 그대로 둔다. */
    private var beforeTunnel: DriveKind? = null
    /** 지금 이어지는 그늘이 시작된 거리. */
    private var shadeSinceM: Double? = null
    /** 마지막으로 정면 눈부심 속을 달린 거리. */
    private var lastFrontM: Double? = null

    fun update(s: DriveSnapshot, distanceM: Double, speedMps: Double?, nowS: Double): String? {
        if (s.kind != DriveKind.TUNNEL) beforeTunnel = s.kind
        shadeSinceM = if (s.kind == DriveKind.SHADE) (shadeSinceM ?: distanceM) else null
        if (s.kind == DriveKind.FRONT) lastFrontM = distanceM
        spoken.entries.removeAll { it.value < distanceM - FORGET_M }

        val v = speedMps?.takeIf { it >= DriveForecast.MOVING_MPS } ?: return null
        if (nowS - lastSpokeS < MIN_GAP_S) return null
        val (event, text) = pick(s, distanceM, v) ?: return null
        val key = "${text.take(6)}@${(event.atM / 50).toInt()}"
        if (key in spoken) return null
        // 같은 문장은 REPEAT_S 안에 다시 하지 않는다 (눈부심 시작 위치가 조금씩 달라져 같은 안내가 두 번 나오던 문제)
        if (nowS - (lastSaidS[text] ?: Double.NEGATIVE_INFINITY) < REPEAT_S) return null
        val shade = s.kind == DriveKind.SHADE
        if (shade && nowS - lastShadeSpokeS < SHADE_QUIET_S) return null
        val glare = "정면 눈부심" in text
        // 터널·지하차도 출구 눈부심은 놓치면 위험해서 항상 말한다
        if (glare && s.kind != DriveKind.TUNNEL && nowS - lastGlareSpokeS < GLARE_REPEAT_S) return null
        spoken[key] = event.atM
        lastSaidS[text] = nowS
        if (shade) lastShadeSpokeS = nowS
        if (glare) lastGlareSpokeS = nowS
        lastSpokeS = nowS
        return text
    }

    /** atM: 사건이 일어나는 거리. 지나간 뒤 FORGET_M이 지나면 잊는다. */
    private class Event(val atM: Double)

    private fun pick(s: DriveSnapshot, d: Double, v: Double): Pair<Event, String>? {
        val ahead = s.road.indices.filter { s.road[it].first > d }
        return when (s.kind) {
            DriveKind.TUNNEL -> tunnelExit(s, d, v, ahead)
            DriveKind.SHADE -> shadeEnd(s, d, v, ahead)
            DriveKind.FRONT, DriveKind.NIGHT, DriveKind.ARRIVED -> null
            else -> glareSoon(s, d, v)
        }
    }

    private fun tunnelExit(s: DriveSnapshot, d: Double, v: Double, ahead: List<Int>): Pair<Event, String>? {
        val exitM = s.tunnelExitM ?: return null
        if ((exitM - d) / v > TUNNEL_LEAD_S) return null
        val i = ahead.firstOrNull { s.road[it].first > exitM && s.road[it].second != DriveKind.TUNNEL } ?: return null
        val after = s.road[i].second
        val before = beforeTunnel
        val key = Event(exitM)
        val out = DriveForecast.coverName(s.cover).let { if (it == "고가 아래") "고가 아래를" else "${it}${if (it == "터널") "을" else "를"}" }
        return when {
            after == DriveKind.FRONT -> key to "$out 나가면 바로 정면 눈부심이에요. 선바이저를 내려 두세요."
            !after.isSide() || after == before -> null
            before != null && before.isSide() -> key to "$out 나가면 햇빛이 ${where(before)}에서 ${where(after)}으로 바뀌어요. ${visor(after)}"
            else -> key to "$out 나가면 햇빛이 ${where(after)}으로 들어와요. ${visor(after)}"
        }
    }

    private fun shadeEnd(s: DriveSnapshot, d: Double, v: Double, ahead: List<Int>): Pair<Event, String>? {
        val since = shadeSinceM ?: return null
        val i = ahead.firstOrNull { s.road[it].second != DriveKind.SHADE } ?: return null
        val (sunM, after) = s.road[i]
        if (!(after == DriveKind.FRONT || after.isSide()) || (sunM - d) / v > SHADE_LEAD_S) return null
        // 건물 사이 짧은 깜빡임은 넘긴다: 그늘이 길었고, 나온 뒤 햇빛도 한동안 이어질 때만
        if (sunM - since < MIN_SHADE_M) return null
        val sunny = s.road.drop(i).takeWhile { it.second == after }
        // 빠르게 달리면 100m 햇빛은 몇 초뿐이라 시간으로도 따진다
        val minSun = max(MIN_SUN_M, v * MIN_SUN_S)
        if (sunny.size < 2 || sunny.last().first - sunM < minSun - DriveForecast.ROAD_STEP_M) return null
        val what = if (s.roadShade.getOrNull(i - 1) == Route.Shade.MOUNTAIN) "산" else "건물"
        val key = Event(sunM)
        return if (after == DriveKind.FRONT) key to "곧 $what 그늘을 벗어나요. 정면 눈부심에 대비하세요."
        else key to "곧 $what 그늘을 벗어나요. 햇빛이 ${where(after)}으로 들어와요. ${visor(after)}"
    }

    private fun glareSoon(s: DriveSnapshot, d: Double, v: Double): Pair<Event, String>? {
        val glareM = s.glareStartM ?: return null
        if ((glareM - d) / v > GLARE_LEAD_S) return null
        // 굽은 길에서 잠깐씩 켜졌다 꺼지는 눈부심은 넘긴다: 충분히 길고, 한동안 눈부심이 없었을 때만
        val front = s.spans.firstOrNull { it.kind == DriveKind.FRONT } ?: return null
        if (front.lengthS < MIN_GLARE_S) return null
        lastFrontM?.let { if (d - it < GLARE_QUIET_M) return null }
        return Event(glareM) to "잠시 후 정면 눈부심이에요. 선바이저를 내려 두세요."
    }

    private fun where(kind: DriveKind) = when (kind) {
        DriveKind.FRONT -> "정면"
        DriveKind.LEFT -> "왼쪽 창"
        DriveKind.RIGHT -> "오른쪽 창"
        else -> "차 안"
    }

    /** 옆 햇빛일 때 선바이저를 그 창 쪽으로 돌리라는 말. */
    private fun visor(kind: DriveKind) = "선바이저를 ${where(kind)}으로 돌려 두세요."

    private fun DriveKind.isSide() = this == DriveKind.LEFT || this == DriveKind.RIGHT

    companion object {
        /** 이보다 짧은 정면 눈부심은 미리 말하지 않는다 (화면 카드에는 나온다). */
        const val MIN_GLARE_S = 30.0
        /** 정면 눈부심을 지난 뒤 이 거리 안에서 다시 시작되면 말하지 않는다. */
        const val GLARE_QUIET_M = 2000.0
        /** 터널 출구 몇 초 전에 알릴지. */
        const val TUNNEL_LEAD_S = 12.0
        /** 그늘 끝 몇 초 전에 알릴지. */
        const val SHADE_LEAD_S = 6.0
        /** 정면 눈부심 몇 초 전에 알릴지. */
        const val GLARE_LEAD_S = 15.0
        /** 이보다 짧은 그늘(건물 하나 그림자 등)에서 나올 때는 말하지 않는다. */
        const val MIN_SHADE_M = 150.0
        /** 나온 뒤 햇빛이 이만큼은 이어져야 알린다. */
        const val MIN_SUN_M = 100.0
        /** 나온 뒤 햇빛이 이 시간(초)은 이어져야 알린다. */
        const val MIN_SUN_S = 8.0
        /** 같은 문장을 다시 하기까지 최소 시간(초). */
        const val REPEAT_S = 90.0
        /** 그늘 끝 안내 사이 최소 시간(초). */
        const val SHADE_QUIET_S = 60.0
        /** 정면 눈부심 안내 사이 최소 시간(초). 터널 출구 안내는 예외. */
        const val GLARE_REPEAT_S = 45.0
        /** 안내 사이 최소 간격. */
        const val MIN_GAP_S = 8.0
        private const val FORGET_M = 200.0
    }
}
