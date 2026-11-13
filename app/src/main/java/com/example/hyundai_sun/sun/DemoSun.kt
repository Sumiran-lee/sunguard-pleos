package com.example.hyundai_sun.sun

import android.content.Context
import com.example.hyundai_sun.route.Route
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * 시연용 해 방향 (숨은 설정). 시연 경로([ROUTE_ID]) 위에서만 실제 계산 대신 정해 둔 해를 쓴다:
 * 해는 늘 차 진행 방향 기준 [Dir] 쪽, 고도 [elevationDeg]. 시간과 상관없이 낮이다.
 *
 * 구간: 0 1번 터널 전, 1 1번 터널 나온 뒤, 2 2번 터널 들어가기 전, 3 2번 터널 나온 뒤.
 * 두 터널 사이에서는 가운데 300 m 동안 1 → 2 방향으로 천천히 돈다 (터널 안에서는 해가 안 보이므로 바로 바뀐다).
 * 메인 화면 시각(시계)을 길게 누르면 정하는 창이 뜬다.
 */
object DemoSun {
    const val ROUTE_ID = "demo_bokjeong_suji"
    private const val PREFS = "demo_sun"

    enum class Dir(val label: String, val relDeg: Double) {
        FRONT("정면", 0.0), LEFT("왼쪽", -85.0), RIGHT("오른쪽", 85.0), BACK("뒤", 180.0)
    }

    /** 설정을 바꿀 때마다 늘어난다 (화면이 다시 계산할지 알 수 있게). */
    @Volatile var version = 0
    @Volatile var enabled = true
    @Volatile var phases: List<Dir> = listOf(Dir.FRONT, Dir.LEFT, Dir.FRONT, Dir.RIGHT)
    @Volatile var elevationDeg = 18.0
    @Volatile private var route: Route? = null
    private var minLat = 0.0; private var maxLat = 0.0; private var minLon = 0.0; private var maxLon = 0.0

    /** 앱 화면마다 한 번 (경로 파일과 저장된 설정을 읽는다). */
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled = p.getBoolean("enabled", true)
        elevationDeg = p.getFloat("elevation", 18f).toDouble()
        phases = (0..3).map { i -> runCatching { Dir.valueOf(p.getString("phase$i", null) ?: "") }.getOrNull() ?: phases[i] }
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
            putBoolean("enabled", enabled)
            putFloat("elevation", elevationDeg.toFloat())
            phases.forEachIndexed { i, d -> putString("phase$i", d.name) }
        }.apply()
    }

    /** 시연 경로 위(60 m 안)면 정해 둔 해, 아니면 null (실제 계산). */
    fun override(latitudeDeg: Double, longitudeDeg: Double): SunPosition? {
        if (!enabled) return null
        val r = route ?: return null
        if (latitudeDeg !in minLat..maxLat || longitudeDeg !in minLon..maxLon) return null
        val along = alongOf(r, latitudeDeg, longitudeDeg) ?: return null
        val heading = r.positionAtDistance(along).headingDeg
        val rel = relAt(r, along)
        return SunPosition(elevationDeg, ((heading + rel) % 360.0 + 360.0) % 360.0)
    }

    private fun relAt(r: Route, a: Double): Double {
        val t = r.tunnels
        if (t.size < 2) return phases[0].relDeg
        val t1 = t[0]; val t2 = t[1]
        return when {
            a < t1.endInclusive -> phases[0].relDeg
            a > t2.start -> phases[3].relDeg
            else -> {
                // 두 터널 사이: 가운데 300 m 에서 구간 1 → 2 로 (짧은 쪽으로 돈다)
                val mid = (t1.endInclusive + t2.start) / 2
                val k = ((a - (mid - 150.0)) / 300.0).coerceIn(0.0, 1.0)
                val s = k * k * (3 - 2 * k)
                val from = phases[1].relDeg; var to = phases[2].relDeg
                if (to - from > 180) to -= 360.0 else if (from - to > 180) to += 360.0
                from + (to - from) * s
            }
        }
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
    fun summary(): String =
        if (!enabled) "꺼짐 (실제 해)" else "1번 터널 ${phases[0].label}→${phases[1].label} · 2번 터널 ${phases[2].label}→${phases[3].label} · 고도 ${elevationDeg.toInt()}°"

}
