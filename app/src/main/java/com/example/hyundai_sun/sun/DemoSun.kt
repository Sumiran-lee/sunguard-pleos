package com.example.hyundai_sun.sun

import android.content.Context
import com.example.hyundai_sun.route.Route
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * 시연용 해 방향 (숨은 설정). 시연 경로([ROUTE_ID]) 위에서만 실제 계산 대신 정해 둔 해를 쓴다.
 *
 * 길을 [SEGMENTS]개 구간으로 나눈다: 출발~1번 터널 2구간, 두 터널 사이 3구간, 2번 터널 뒤 1구간.
 * 구간마다 해 방향([Dir])과 높이([Height])를 정한다. 탁 트인 길에서 구간이 바뀔 때는 200 m 동안 천천히 돌고,
 * 터널을 나오면 바로 다음 구간의 해다. 해가 높으면(25° 이상) 스마트 비전 루프가 칸마다 바뀐다.
 * 메인 화면 출발 시각을 길게 누르면 정하는 창이 뜬다.
 */
object DemoSun {
    const val ROUTE_ID = "demo_bokjeong_suji"
    private const val PREFS = "demo_sun"
    const val SEGMENTS = 6
    val segmentTitles = listOf("출발 직후", "1번 터널 앞", "터널 사이 ①", "터널 사이 ②", "터널 사이 ③", "2번 터널 나온 뒤")

    enum class Dir(val label: String, val relDeg: Double) {
        FRONT("정면", 0.0), LEFT("왼쪽", -85.0), RIGHT("오른쪽", 85.0), BACK("뒤", 180.0)
    }
    /** 해 높이: 낮으면 옆창·앞유리 눈부심, 높으면 지붕(비전 루프)으로 든다. */
    enum class Height(val label: String, val deg: Double) { LOW("낮게", 15.0), MID("중간", 35.0), HIGH("높게", 58.0) }

    /** 설정을 바꿀 때마다 늘어난다 (화면이 다시 계산할지 알 수 있게). */
    @Volatile var version = 0
    @Volatile var enabled = true
    // 촬영 대본 기본값: 출발 오른쪽 햇빛(뒷좌석 오른쪽 블라인드) → 1번 터널 앞 정면 눈부심 → 터널 나오면 왼쪽
    // → 높은 해(비전 루프 불투명) → 낮은 왼쪽 해(비전 루프 다시 투명) → 2번 터널 나오면 오른쪽(블라인드 다시)
    @Volatile var dirs: List<Dir> = listOf(Dir.RIGHT, Dir.FRONT, Dir.LEFT, Dir.FRONT, Dir.LEFT, Dir.RIGHT)
    @Volatile var heights: List<Height> = listOf(Height.LOW, Height.LOW, Height.LOW, Height.HIGH, Height.LOW, Height.LOW)
    @Volatile private var route: Route? = null
    private var minLat = 0.0; private var maxLat = 0.0; private var minLon = 0.0; private var maxLon = 0.0

    /** 앱 화면마다 한 번 (경로 파일과 저장된 설정을 읽는다). */
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled = p.getBoolean("v2_enabled", true)
        dirs = (0 until SEGMENTS).map { i -> runCatching { Dir.valueOf(p.getString("v2_seg${i}_dir", null) ?: "") }.getOrNull() ?: dirs[i] }
        heights = (0 until SEGMENTS).map { i -> runCatching { Height.valueOf(p.getString("v2_seg${i}_h", null) ?: "") }.getOrNull() ?: heights[i] }
        if (route == null) runCatching {
            val r = Route.parse(context.assets.open("routes/$ROUTE_ID.json").bufferedReader().use { it.readText() })
            minLat = r.nodes.minOf { it.latitude } - 0.002; maxLat = r.nodes.maxOf { it.latitude } + 0.002
            minLon = r.nodes.minOf { it.longitude } - 0.003; maxLon = r.nodes.maxOf { it.longitude } + 0.003
            route = r
        }
    }

    fun save(context: Context) {
        version++
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            putBoolean("v2_enabled", enabled)
            dirs.forEachIndexed { i, d -> putString("v2_seg${i}_dir", d.name) }
            heights.forEachIndexed { i, h -> putString("v2_seg${i}_h", h.name) }
        }.apply()
    }

    /** 시연 경로 위(60 m 안)면 정해 둔 해, 아니면 null (실제 계산). */
    fun override(latitudeDeg: Double, longitudeDeg: Double): SunPosition? {
        if (!enabled) return null
        val r = route ?: return null
        if (latitudeDeg !in minLat..maxLat || longitudeDeg !in minLon..maxLon) return null
        val along = alongOf(r, latitudeDeg, longitudeDeg) ?: return null
        val heading = r.positionAtDistance(along).headingDeg
        val (rel, elev) = sunAt(r, along)
        return SunPosition(elev, ((heading + rel) % 360.0 + 360.0) % 360.0)
    }

    /** 구간 [시작, 끝] 과 그 구간 뒤가 탁 트인 길로 이어지는지 (터널로 끊기면 false). */
    private fun segments(r: Route): List<Triple<Double, Double, Boolean>> {
        val t = r.tunnels
        val len = r.lengthM
        val (a1, b1) = if (t.isNotEmpty()) t[0].start to t[0].endInclusive else len * 0.3 to len * 0.3
        val (a2, b2) = if (t.size > 1) t[1].start to t[1].endInclusive else len * 0.7 to len * 0.7
        val m = (b2 - b1) / 3
        return listOf(
            // 출발 구간을 길게(1번 터널 앞 62%): 블라인드는 앞으로 1분 동안 햇빛이 들어야 올라가고, 정면 눈부심은 30초는 돼야 안내한다
            Triple(0.0, a1 * 0.62, true), Triple(a1 * 0.62, a1, false),
            Triple(b1, b1 + m, true), Triple(b1 + m, b1 + 2 * m, true), Triple(b1 + 2 * m, a2, false),
            Triple(b2, len, false),
        )
    }

    private fun sunAt(r: Route, a: Double): Pair<Double, Double> {
        val segs = segments(r)
        // 터널 안이면 다음 구간 (나오자마자 그 해)
        val i = segs.indexOfFirst { a <= it.second }.let { if (it < 0) SEGMENTS - 1 else it }
        var rel = dirs[i].relDeg; var elev = heights[i].deg
        val seg = segs[i]
        if (seg.third && i + 1 < SEGMENTS && a > seg.second - 200.0) {
            // 끝 200 m: 다음 구간 해로 천천히 (짧은 쪽으로 돈다)
            val k = ((a - (seg.second - 200.0)) / 200.0).coerceIn(0.0, 1.0)
            val s = k * k * (3 - 2 * k)
            var to = dirs[i + 1].relDeg
            if (to - rel > 180) to -= 360.0 else if (rel - to > 180) to += 360.0
            rel += (to - rel) * s
            elev += (heights[i + 1].deg - elev) * s
        }
        return rel to elev
    }

    /** 경로 꺾은선에서 가장 가까운 점의 출발부터 거리 (60 m 넘게 떨어지면 null). */
    private fun alongOf(r: Route, lat: Double, lon: Double): Double? {
        val kx = 111_320.0 * cos(Math.toRadians(lat))
        var best = Double.MAX_VALUE; var along = 0.0
        val n = r.nodes
        for (i in 0 until n.size - 1) {
            val ax = (n[i].longitude - lon) * kx; val ay = (n[i].latitude - lat) * 111_320.0
            val bx = (n[i + 1].longitude - lon) * kx; val by = (n[i + 1].latitude - lat) * 111_320.0
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 < 1e-9) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + dx * t; val py = ay + dy * t
            val d = px * px + py * py
            if (d < best) { best = d; along = n[i].distanceM + (n[i + 1].distanceM - n[i].distanceM) * t }
        }
        return if (best <= 60.0 * 60.0) min(max(along, 0.0), r.lengthM) else null
    }

    /** 설정 창 요약 한 줄. */
    fun summary(): String = if (!enabled) "꺼짐 (실제 해)" else dirs.indices.joinToString(" · ") { "${dirs[it].label}/${heights[it].label}" }

}
