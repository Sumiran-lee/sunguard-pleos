package com.example.hyundai_sun.ui.world

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.example.hyundai_sun.route.Corridor
import com.example.hyundai_sun.route.Heightmap
import com.example.hyundai_sun.route.Route
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 차 주변 고속도로 세계 한 덩어리. 로컬 미터 좌표(기준점 기준 x 동, y 북, z 위; 도로 높이 0)로 만들고,
 * 그릴 때 [RoadPath.toCarMatrix]로 차 좌표로 옮긴다.
 *
 * 실제 자료: 경로(OSM/OSRM), 지형(Copernicus DEM corridor), 다리·차로 수(OSM), 가로등·출구(OSM, 있을 때만), 건물(국토부), 강·호수(OSM).
 * 꾸밈(위치가 실제가 아님): 나무·가로수, 가드레일·방호벽·교각의 세부, 노면 무늬, 건물 창문 무늬.
 */
internal class WorldChunk(
    val anchorM: Double,
    val fromM: Double,
    val toM: Double,
    val path: RoadPath,
    /** 지형·도로·구조물 (재질 id 로 구분). */
    val solid: FloatArray,
    /** 나무 카드 (알파 테스트). */
    val trees: FloatArray,
    /** 표지판 면 (아틀라스 텍스처). */
    val signs: FloatArray,
    /** 떠 있는 이름표 (다리·도로·랜드마크, 아틀라스 텍스처). */
    val labels: FloatArray,
    val atlas: Bitmap?,
    /** 우리 도로 위를 가로지르는 다리·고가 (내비 시점에서는 가까우면 흐리게 그린다). */
    val overhead: FloatArray = FloatArray(0),
    /** 지하차도 벽·천장까지 만들었는지 (그러면 터널 안에서도 세계를 그린다). */
    val tunnelGeometry: Boolean = false,
    val routeLengthM: Double = Double.MAX_VALUE,
    /** 가로등 불빛 자리 (로컬 미터 x, y, z 셋씩): 밤에 셰이더가 가까운 것들로 도로에 빛 웅덩이를 그린다. */
    val lampHeads: FloatArray = FloatArray(0),
    /** 산 터널 구간 (아치형 3D 터널을 만든 곳). 이 안에서는 차 주변 기본 터널 통을 그리지 않는다. */
    val bores: List<ClosedFloatingPointRange<Double>> = emptyList(),
    /** 땅 꾸밈 (셰이더 uStyle): 0 기본, 7 산악 맨 지형 (바위·풀·침식 줄기, 산에 나무 없음). */
    val style: Int = 0,
    /** 지형 무늬를 실제 위치(동·북 미터)로 입힌다: 위경도 높이 격자가 있는 굽은 고갯길. */
    val worldUv: Boolean = false,
) {
    fun inBore(distanceM: Double) = bores.any { distanceM in it }

    /**
     * 내비 카메라를 산 터널 안으로 내리는 정도 (0 바깥 높은 시점 ~ 1 터널 안 낮은 시점).
     * 차가 입구 70 m 앞부터 내려가고, 차 뒤 카메라가 출구를 빠져나온 뒤 다시 올라간다.
     */
    fun boreBlend(distanceM: Double): Double {
        var best = 0.0
        for (t in bores) {
            fun ss(e0: Double, e1: Double, x: Double): Double { val k = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0); return k * k * (3 - 2 * k) }
            val v = ss(t.start - 70.0, t.start - 12.0, distanceM) * (1.0 - ss(t.endInclusive + 18.0, t.endInclusive + 70.0, distanceM))
            if (v > best) best = v
        }
        return best
    }

    /** 산 터널 입구 앞 160 m ~ 출구 뒤 40 m: 머리 위 구조물 망사 처리(빗금)를 끈다. */
    fun nearBore(distanceM: Double) = bores.any { distanceM > it.start - 160.0 && distanceM < it.endInclusive + 40.0 }

    /** 경로 처음·끝에서는 덩어리를 더 늘릴 수 없으니 가장자리 조건을 보지 않는다 (매 프레임 다시 만들어 끊기던 문제). */
    fun stale(distanceM: Double) = abs(distanceM - anchorM) > REBUILD_M ||
        (fromM > 0.5 && distanceM < fromM + 200) || (toM < routeLengthM - 0.5 && distanceM > toM - 900)

    companion object {
        const val REBUILD_M = 160.0
        const val BEHIND_M = 420.0
        const val AHEAD_M = 1700.0
    }
}

internal object WorldBuilder {
    /** 산 꾸밈 시안 (디버그로 덮어쓰기): 0 = 경로에 맞게 (산악 경로는 7 맨 지형). 1~8 은 비교용 시안. */
    @Volatile var mountainStyle = 0
    // 재질 id (셰이더와 같아야 한다)
    const val M_GROUND = 0; const val M_CUT = 1; const val M_FILL = 2; const val M_ASPHALT = 3
    const val M_WHITE = 4; const val M_YELLOW = 5; const val M_CONCRETE = 6; const val M_STEEL = 7
    /** 나무 종류 (FoliageAtlas 칸). false 면 예전처럼 낙엽송·활엽수 두 가지만. */
    const val TREE_SPECIES = false
    const val T_LARCH = 0; const val T_BROAD = 1; const val T_ZELKOVA = 2; const val T_GINKGO = 3; const val T_PINE = 4
    const val M_LEAF = 8; const val M_TRUNK = 9; const val M_REFLECTOR = 10; const val M_SIGN = 11
    const val M_BUILDING = 12; const val M_GIRDER = 13; const val M_LAMP = 14; const val M_SIGNBACK = 15
    const val M_TREE_BILL = 16; const val M_TREE_FIXED = 17; const val M_WATER = 18; const val M_ROOF = 19; const val M_PAVEMENT = 20
    const val M_LABEL = 21; const val M_CYCLE = 22; const val M_RAIL = 23
    /** 문형 표지 철골 (강철과 같은 색, 셰이더가 카메라-차 사이에서 비운다). */
    const val G_STEEL = 27
    /** 켜진 신호등 불(초록, 스스로 빛남). */
    const val M_SIGNAL = 28
    /** 산 터널 라이닝. */
    const val M_TUNNEL = 29
    /** 먼 산 능선 (조명 없이 대기 원근 색만). */
    const val M_RIDGE = 30
    /** 땅(0)의 소수부 0.45: 도심 경로 안의 산 (셰이더가 uStyle 7 산 질감으로). 포장 비율(0~0.38)과 겹치지 않는다. */
    const val M_MOUNTAIN = 0.45
    /** 교차로 옆길 입구 아스팔트를 우리 도로 가장자리 바깥으로 깔 폭. */
    private const val JUNCTION_ARM = 14.0
    /** 경로별로 교차로를 그리지 않고 직진 차선만 둘 자리 (교차로 중심 거리, m). 보기 좋게 고른 것. */
    private val JUNCTION_SKIP = mapOf(
        "yeongdong_olympicro" to doubleArrayOf(722.0, 1192.0, 2709.0, 2747.0, 2820.0, 2998.0, 3332.0),
    )
    /** 지하차도: 짙은 흡음판(24), 입구 베이지 타일(25), 흰 옹벽(26). */
    const val M_PANEL = 24; const val M_TILE = 25; const val M_WALL = 26
    /** 지하차도 천장 높이 (높이 제한 4.2 m + 여유). 우리 굴 반폭(한 차로). */
    private const val TUNNEL_H = 4.8; private const val BORE_HALF = 2.4

    /** 표지 아틀라스: 위 절반은 문형 표지 4칸(1024×256), 아래 절반은 이름표 2열×16줄(512×64). */
    const val ATLAS_W = 1024; const val ATLAS_H = 2048
    private const val LABEL_SLOTS = 32
    private const val CITY_GROUND_ROADS = false

    // 한국 고속도로 규격 (m)
    private const val LANE = 3.6
    private const val SHOULDER_OUT = 1.0  // 실제 3 m 이지만 화면에서 차로 하나처럼 보여 안쪽(중앙분리대 쪽)과 같게 맞춘다
    private const val SHOULDER_IN = 1.0
    private const val MEDIAN_HALF = 0.35
    private const val DEFAULT_LANES = 3
    private const val DEFAULT_OPP_LANES = 2
    /** 도로 가장자리 바깥 평탄한 노견·배수로 폭. 이 너머부터 비탈이 시작된다. */
    private const val VERGE = 2.5
    /** 실제 평면 격자 땅을 쓸 때 도로 띠 폭(가장자리에서 m). */
    private const val BAND_M = 76.0
    private const val WORLD_GRID_M = 20.0
    private const val WORLD_RADIUS_M = 1180.0
    /** 먼 땅 고리 (강릉 쪽 낮은 땅처럼 고개 아래로 내려다보이는 곳). heightmap.py MARGIN_M 안이어야 한다. */
    private const val FAR_GRID_M = 60.0
    private const val FAR_RADIUS_M = 3600.0
    /** 산 터널 단면: 벽 높이, 아치 꼭대기 높이, 라이닝·흙 덮개 두께 (m). */
    private const val BORE_WALL = 4.2
    private const val BORE_CROWN = 7.6
    private const val BORE_SHELL = 0.9

    /** 강 수면 높이 (지형 기준 높이, 땅 위 도로 = 0). 올림픽대로는 한강 수면보다 5 m 안팎 높다. */
    private const val WATER_LEVEL = -4.6

    /** 한 지점의 단면: 위치·방향과 좌우 가장자리 (오른쪽 + 미터). 차는 이 방향 차도 가운데(0)를 달린다. */
    class Section(val p: RoadPath.Pose, val lanes: Double, val oppLanes: Double, val urban: Boolean, val street: Boolean = false, val local: Boolean = false) {
        /** 도심 대로(양방향 일반도로): 갓길·중앙분리대 없이 겹 노란선, 차로 폭 3.3 m. */
        val laneW = if (street) 3.3 else LANE
        /** 차가 달리는 자리 (경로선 기준 오른쪽 +). 내비 지도 경로에서 실제 차도 위치로 옮긴 곳. */
        val car = p.off
        /** 우리 차도 가운데. 도심·고속화도로는 차로 수를 홀수로 그려서([lanesRaw]) 차가 가운데 차로 한가운데를 달린다. */
        val c0 = car
        // 왕복 2차로 지방도: 갓길이 좁고 중앙분리대 없이 가운데 선을 맞댄다
        val mh = if (street) 0.12 else if (local) 0.0 else MEDIAN_HALF
        private val shIn = if (street) 0.05 else if (local) 0.0 else SHOULDER_IN
        private val shoulder = if (street) 0.5 else if (local) 0.7 else SHOULDER_OUT
        val ourL = c0 - lanes * laneW / 2
        val ourR = c0 + lanes * laneW / 2
        val shR = ourR + shoulder
        val medC = ourL - shIn - mh
        val oppR = medC - mh - shIn
        val oppL = oppR - oppLanes * laneW
        /** 반대 차도가 없으면(내비 지도) 중앙분리대 바로 바깥이 왼쪽 끝. */
        val single get() = oppLanes < 0.05
        val shL = if (oppLanes < 0.05) medC - MEDIAN_HALF - 0.3 else oppL - shoulder
        val edgeL get() = shL - 0.9
        val edgeR get() = shR + 0.9
        /** 노면 높이 [p].z 기준 상대 높이 [z] 의 점. */
        fun at(da: Double, lateral: Double, z: Double) = P(p.x + p.tx * da + p.rx * lateral, p.y + p.ty * da + p.ry * lateral, p.z + z)
        val t get() = P(p.tx, p.ty, 0.0)
        val r get() = P(p.rx, p.ry, 0.0)
    }

    fun build(route: Route, roadside: RoadsideData?, water: WaterData?, distanceM: Double): WorldChunk {
        val from = (distanceM - WorldChunk.BEHIND_M).coerceAtLeast(0.0)
        val to = (distanceM + WorldChunk.AHEAD_M).coerceAtMost(route.lengthM)
        val map = roadside?.map
        // 위경도 높이 격자가 있는 고갯길은 도로가 실제로 오르내린다 (차 위치 기준 높이): 헤어핀 위아래 구간의 땅이 한 장으로 이어지게
        val hm = route.heightmap
        val zRef = hm?.roadM(distanceM.coerceIn(from, to)) ?: 0.0
        val elevation: ((Double) -> Double)? = when {
            hm != null -> { a: Double -> (map?.elevationAt(a) ?: 0.0) + hm.roadM(a) - zRef }
            map != null -> { a: Double -> map.elevationAt(a) }
            else -> null
        }
        val path = RoadPath.build(route, from, to, elevation, map?.let { m -> { a: Double -> m.offsetAt(a) } },
            smoothSamples = if (map?.mountain == true && map.local != true) 17 else 6,
            drive = if (map?.mountain != true) null else { a ->
                // 산악 경로만 (다른 경로는 차로 수를 홀수로 그려 차가 늘 가운데 차로에 있다).
                // 홀수 차로(3차로 등)는 가운데 차로, 짝수 차로(2·4차로)는 가운데 바로 오른쪽 차로 가운데. 차로 수가 바뀌는 곳은 부드럽게
                val local = map?.local == true
                var s = 0.0
                for (k in -3..3) s += (roadside?.lanesAt(a + k * 20.0) ?: if (local) 1 else DEFAULT_LANES).toDouble()
                val c = cos(PI * (s / 7) / 2)
                LANE / 2 * c * c
            })
        val style = if (mountainStyle != 0) mountainStyle else if (map?.mountain == true) 7 else 0
        val b = Builder(route, roadside, water, path, from, to, distanceM.coerceIn(from, to), style)
        b.buildAll()
        return WorldChunk(distanceM, from, to, path, b.solid.trim(), b.trees.trim(), b.signs.trim(), b.labels.trim(), b.atlas, b.over.trim(), tunnelGeometry = map != null, routeLengthM = route.lengthM, lampHeads = b.lampHeads.toFloatArray(), bores = b.bores, style = style, worldUv = route.heightmap != null)
    }

    private class Builder(val route: Route, val roadside: RoadsideData?, val water: WaterData?, val path: RoadPath, val from: Double, val to: Double, val carM: Double = from, val style: Int = 0) {
        val solid = WorldMesh()
        val trees = WorldMesh()
        val signs = WorldMesh()
        /** 떠 있는 이름표 (깊이 검사 없이 맨 위에 그린다). */
        val labels = WorldMesh()
        /** 머리 위 다리·고가. */
        val over = WorldMesh()
        var atlas: Bitmap? = null
        private var atlasCanvas: Canvas? = null
        /** 가로등 불빛 자리 (x, y, z 셋씩). */
        val lampHeads = ArrayList<Float>()
        val map = roadside?.map
        // 위경도 높이 격자가 있으면(굽은 고갯길) 그것을: 어느 도로 구간에서 봐도 같은 산 높이
        private val corridor: TerrainSampler? = route.heightmap?.let { HeightmapSampler(it, path) }
            ?: route.corridor?.let { CorridorSampler(it, from, to) }
        /** 산악 고속도로(navmap --terrain): 숲, 실제 높이 다리, 산 터널. */
        private val mountain = map?.mountain == true
        private val local = map?.local == true
        /** 산 터널 구간 (지하차도·건물 통과로는 예전처럼 상자형). */
        /** 시연 경로(demo_…): 도심 지도에 산 터널을 넣고 터널 둘레에 산을 쌓는다 (실제 지형 아님). */
        private val demoHills = route.id.startsWith("demo_")
        /** 시연 산 언저리 (터널 앞뒤 [pad] m): 건물·교차로·옆길·가로수를 비운다. */
        fun nearDemoHill(a: Double, pad: Double = 400.0) = demoHills && route.tunnels.any { a > it.start - pad && a < it.endInclusive + pad }
        /**
         * 시연 산 높이 (노면 기준 m). 터널 위는 입구에서 50 m 안쪽으로 들어가며 솟고, 터널 앞뒤 260 m 는 길 양옆에 골짜기 벽처럼 선다.
         * 길 위(갓길 안)는 터널 밖이면 0: 길을 막지 않는다.
         */
        private fun demoHill(a: Double, s: Double, overRoad: Boolean): Double {
            if (!demoHills) return 0.0
            fun ss(x: Double): Double { val k = x.coerceIn(0.0, 1.0); return k * k * (3 - 2 * k) }
            var h = 0.0
            for (t in route.tunnels) {
                // 영동고속도로 대관령 구간처럼 큰 산: 능선이 굽이치게 큰 잡음을 섞는다
                val hTop = 48.0 + 0.04 * (t.endInclusive - t.start) + 22.0 * Noise.fbm(a / 160.0, s / 160.0) + 8.0 * Noise.fbm(a / 45.0, s / 45.0)
                val far = 1.0 - ss((s - 450.0) / 500.0)      // 옆으로 450 m 넘으면 서서히 낮아진다
                val v = if (overRoad) {
                    // 터널 안 길 위: 입구 벽 위에서 안쪽으로 40 m 동안 산비탈처럼 솟는다 (터널 위 덮개 땅과 옆 땅이 같은 비탈)
                    if (a <= t.start || a >= t.endInclusive) 0.0 else hTop * ss((a - t.start - 3.0) / 90.0) * ss((t.endInclusive - a - 3.0) / 90.0)
                } else {
                    val outside = when { a < t.start -> t.start - a; a > t.endInclusive -> a - t.endInclusive; else -> 0.0 }
                    // 길가에서 완만히 오른다 (가파르면 회색 바위 절벽처럼 보였다). 입구 바로 앞·터널 옆은 가파르게: 입구가 산 속 골짜기에 박히게
                    val ramp = 85.0 + 90.0 * ss(outside / 200.0)
                    hTop * (1.0 - ss(outside / 380.0)) * ss((s - 4.0) / ramp) * far
                }
                h = max(h, v)
            }
            return h
        }
        /** 시연 산 땅인지 (셰이더 산 질감 표시): 터널 앞뒤 400 m 안, 길가 밖. */
        private fun mountainAt(a: Double, l: Double): Boolean {
            if (!nearDemoHill(a, 400.0)) return false
            if (inBore(a)) return true
            val sec = secAt(a)
            return l > sec.shR + 2.0 || l < sec.shL - 2.0
        }
        val bores: List<ClosedFloatingPointRange<Double>> = if (!mountain && !demoHills) emptyList()
            else route.tunnels.filterIndexed { i, _ -> route.coverOf(i) == Route.Cover.TUNNEL }
        /** 터널 안(입구 경계 제외): 도로 위가 산이다. */
        fun inBore(a: Double) = bores.any { a > it.start + 0.01 && a < it.endInclusive - 0.01 }

        private fun canvas(): Canvas = atlasCanvas ?: run {
            val bmp = Bitmap.createBitmap(ATLAS_W, ATLAS_H, Bitmap.Config.ARGB_8888)
            atlas = bmp
            Canvas(bmp).also { atlasCanvas = it }
        }

        /** 2 m 간격 단면 캐시 (가로 자료가 많은 지도 요소용). */
        private val secCache = HashMap<Int, Section>()
        fun secAt(a: Double): Section { val k = (a / 2.0).roundToInt(); return secCache.getOrPut(k) { section((k * 2.0).coerceIn(from, to)) } }

        /** 곧게 편 좌표 (a, l) 의 실제 위치, 높이는 절대값 [z] (지형 기준 높이). */
        fun xy(a: Double, l: Double, z: Double): P { val p = path.pose(a); return P(p.x + p.rx * l, p.y + p.ry * l, z) }

        /** (a, l) 땅 높이 (절대값). 도로 부지 안이면 노면 높이. */
        fun groundAbs(a: Double, l: Double): Double { val s = secAt(a); return s.p.z + ground(a, l, s) }

        /** 지형 자료 그대로의 높이 (절대값, 도로 깎기·쌓기 없이). */
        fun naturalAbs(a: Double, l: Double): Double = (corridor?.natural(a, l) ?: 0.0) + climb(a)

        /** 도로가 실제로 오르내리는 높이 (위경도 높이 격자가 있을 때만, 차 위치 기준). */
        private val zRef = route.heightmap?.roadM(carM) ?: 0.0
        fun climb(a: Double): Double = route.heightmap?.let { it.roadM(a) - zRef } ?: 0.0
        private val bridgeGrid: BooleanArray
        private val bridgeStep = 8.0

        init {
            // 다리 구간: OSM 자료가 있으면 그대로, 없으면 지형이 도로보다 8 m 넘게 낮은 곳(히스테리시스)
            val n = ((to - from) / bridgeStep).toInt() + 2
            bridgeGrid = BooleanArray(n)
            if (roadside != null && roadside.hasBridgeData()) {
                for (i in 0 until n) bridgeGrid[i] = roadside.onBridge(from + i * bridgeStep)
            } else if (corridor != null) {
                var on = false
                for (i in 0 until n) {
                    val a = from + i * bridgeStep
                    val h = min(min(corridor.natural(a, -12.0), corridor.natural(a, 0.0)), corridor.natural(a, 12.0))
                    on = if (on) h < -4.0 else h < -9.0
                    bridgeGrid[i] = on
                }
                var i = 0
                while (i < n) {
                    if (bridgeGrid[i]) {
                        var j = i; while (j < n && bridgeGrid[j]) j++
                        if ((j - i) * bridgeStep < 40) for (k in i until j) bridgeGrid[k] = false
                        i = j
                    } else i++
                }
            }
        }

        fun bridge(along: Double): Boolean {
            val i = ((along - from) / bridgeStep).toInt()
            return i in bridgeGrid.indices && bridgeGrid[i]
        }

        /**
         * 그릴 차로 수. 보기 좋게 늘 홀수로: 짝수면 하나 늘린다 (2→3, 4→5). 차가 가운데 차로를 달려 화면이 좌우로 반듯하다.
         * 지하차도 앞뒤(진입로·나온 길)는 지도에 차로 수가 없어 앞 본선 값을 이어 받으므로 3차로로 둔다.
         */
        private fun lanesRaw(a: Double): Int {
            val n = roadside?.lanesAt(a) ?: if (local) 1 else DEFAULT_LANES
            if (mountain) return n  // 산악 경로: 실제 차로 수 그대로 (짝수면 차가 가운데 오른쪽 차로로 비켜 달린다)
            if (route.tunnels.any { a >= it.start - 170.0 && a <= it.endInclusive + 50.0 }) return 3
            return if (n % 2 == 0) n + 1 else n
        }
        /**
         * 반대 차로 수. 도심 경로(영동대로·올림픽로 같은 양방향 대로)는 반대 차도를 우리 단면에 붙여 그린다(겹 노란선 너머).
         * 지도의 반대 차도는 따로 떨어진 일방 도로 조각이라, 겹치는 곳·짧은 토막·다리에서 빠져 군데군데 끊겨 보였다.
         * 고속화도로(내비 지도, 도심 아님)는 반대 차도가 멀리 떨어져 있어 양방향 일반도로만 그린다.
         */
        private fun oppRaw(a: Double): Int = when {
            map != null && local -> lanesRaw(a)     // 왕복 2차로 지방도
            map != null && map.city -> lanesRaw(a)  // 도심 대로는 좌우 대칭 (반대쪽도 우리와 같은 차로 수)
            map != null && mountain -> 0         // 산악 고속도로: 반대 차도는 OSM 실제 선형으로 따로 그린다 (붙이면 5차로로 보였다)
            map != null -> roadside?.oppositeLanesAt(a) ?: 0
            else -> roadside?.oppositeLanesAt(a) ?: DEFAULT_OPP_LANES
        }
        /**
         * 차로 수 변화를 140 m 에 걸쳐 고르게. 20 m 격자점의 7점 평균을 격자 사이에서 부드럽게 잇는다
         * (그냥 a 기준 7점 평균은 표본이 경계를 넘을 때마다 폭이 계단처럼 뛰어 가장자리가 지그재그로 꺾였다).
         */
        private fun smooth(a: Double, f: (Double) -> Int): Double {
            fun at(g: Double): Double { var s = 0.0; for (k in -3..3) s += f(g + k * 20.0); return s / 7 }
            val g0 = floor(a / 20.0) * 20.0
            val t = (a - g0) / 20.0
            val v0 = at(g0); val v1 = at(g0 + 20.0)
            return if (v0 == v1) v0 else v0 + (v1 - v0) * t * t * (3 - 2 * t)
        }

        // 산악 고속도로는 시가지 꾸밈(회색 포장 땅·보도·가로수·콘크리트 방호벽)을 쓰지 않는다: 시가지 판정이 읍·면 중심 반경이라
        // 대관령 고원(횡계) 같은 들판까지 도시로 잡혀 휑한 회색 땅이 된다. 건물은 실제 윤곽대로 그대로 선다
        private fun urbanAt(a: Double) = if (mountain && !local) false else route.scenery?.at(a)?.urban ?: false

        fun section(along: Double): Section {
            val opp = smooth(along, ::oppRaw)
            return Section(path.pose(along), smooth(along, ::lanesRaw), opp, urbanAt(along),
                street = map != null && !local && !mountain && (opp > 0.05 || map.city), local = local)  // 도심 경로: 방호벽 없는 일반도로
        }

        /** 셰이더용 가로 좌표: 덩어리 시작 기준 (float 정밀도). */
        private fun u(along: Double) = along - uBase
        /** 무늬 기준점: 4 km 격자에 맞춰 덩어리를 새로 만들어도 땅 무늬가 그대로 (float 정밀도는 4 km 안이면 충분). */
        private val uBase = floor(from / 4096.0) * 4096.0

        /** 절개 비탈 높이: 1:1.2 로 오르다 8 m 마다 2 m 소단. */
        private fun cutProfile(s: Double): Double {
            val period = 8 * 1.2 + 2.0
            val k = floor(s / period)
            val rem = s - k * period
            return 8 * k + min(8.0, rem / 1.2)
        }

        /**
         * 도로 바깥 땅 높이와 종류 (0 자연, 1 절개, 2 성토, 18 물, 20 보도). 도로부지 안은 노면보다 조금 낮게.
         * 지형은 절대 노면·갓길 위로 올라오지 않는다: 가장자리 + VERGE 까지 평탄하고 그 너머에서만 비탈이 시작된다.
         */
        fun ground(along: Double, lateral: Double, sec: Section, kindOut: IntArray? = null): Double {
            val s = when { lateral > sec.edgeR -> lateral - sec.edgeR; lateral < sec.edgeL -> sec.edgeL - lateral; else -> 0.0 }
            // 물 격자(20 m 칸)가 도로 바로 옆에 네모난 웅덩이를 만들지 않게, 도로에서 30 m 넘게 떨어진 곳만 물
            val wet = water != null && s > 30.0 && water.at(along, lateral)
            val e = sec.p.z - climb(along)  // 노면이 다리·오르막으로 올라간 높이: 지형은 그만큼 상대적으로 낮다 (실제 오르내림은 빼고)
            if (inBore(along)) {
                // 산 터널: 도로 위는 터널 덮개 높이, 옆은 덮개에서 실제 산 높이로 이어진다 (산을 깎지 않는다)
                kindOut?.set(0, M_GROUND)
                val top = BORE_CROWN + BORE_SHELL
                if (s <= 0.0) return top + demoHill(along, 0.0, overRoad = true)
                val nat = (corridor?.detailed(along, lateral) ?: top) - e
                return nat.coerceIn(top - 0.6 * s, top + 1.3 * s) + max(demoHill(along, s, overRoad = true), demoHill(along, s, overRoad = false))
            }
            if (wet) {
                kindOut?.set(0, M_WATER)
                // 수면은 평평하게 (지형 자료의 강 높이는 울퉁불퉁하다)
                return WATER_LEVEL - e
            }
            // 도시는 땅이 평평하다: 굴곡 잡음을 거의 넣지 않는다 (도로·공원·건물이 땅에 묻히거나 뜨지 않게)
            // 지형 자료(DSM)는 도시에서 건물 높이까지 들어 있어 아파트 단지가 언덕·절벽처럼 솟는다: 도시는 거의 평평하게,
            // 멀리(350 m 밖)만 완만히 오르게 제한한다
            // 도로에서 80 m 안은 도로 높이 그대로(도로가 땅에 묻혀 보이지 않게), 강 쪽 둔치는 평평한 공원
            // 서울 내비 지도 경로도 도시처럼: 지형 자료(DSM)의 아파트·나무 높이가 도로 옆 암반 절개면처럼 솟지 않게
            val natural = (if (sec.urban || (map != null && !mountain)) corridor?.let {  // 산악 경로는 실제 산 높이 그대로
                val river = riverSide(along, lateral, sec)
                val limit = if (river) 0.0 else if (s < 80.0) 0.0 else min(2.5 + max(0.0, s - 350.0) * 0.2, (s - 80.0) * 0.01)
                val n = it.natural(along, lateral) - e
                val floor = (if (river) -1.6 else -8.0) - e  // 바닥은 절대 높이 기준 (고가 옆 둔치를 고가 높이로 올리지 않게)
                (max(min(n, limit), floor) + e) + 0.08 * Noise.fbm(along, lateral)
            } else corridor?.detailed(along, lateral)) ?: 0.0
            var naturalRel = natural - e
            // 도심: 도로가 오르막(다리 진입 등)으로 올라가도 옆 땅이 낭떠러지처럼 꺼지지 않게, 도로 옆 30 m 까지는 도로 높이, 60 m 까지 서서히 원래 땅으로
            if (map?.city == true && !bridge(along)) {
                val keep = ((60.0 - s) / 30.0).coerceIn(0.0, 1.0)
                naturalRel = naturalRel * (1 - keep) + max(naturalRel, -0.06) * keep
            }
            val hill = demoHill(along, s, overRoad = false)
            if (demoHills) naturalRel = max(naturalRel, naturalRel + hill)
            val g = groundRel(along, lateral, s, naturalRel, sec, kindOut)
            // 시연 산: 절개·성토면 대신 산 땅 그대로 (셰이더가 대관령 산 질감으로 칠한다)
            if (demoHills && hill > 0.8 && kindOut != null && (kindOut[0] == M_FILL || kindOut[0] == M_CUT)) kindOut[0] = M_GROUND
            return g
        }

        private fun groundRel(along: Double, lateral: Double, s: Double, natural: Double, sec: Section, kindOut: IntArray?): Double {
            if (bridge(along)) {
                // 서울 강변 고가 옆 비탈은 풀 (M_GROUND 는 가파르면 셰이더가 회색 바위로 칠해 아스팔트처럼 보였다)
                kindOut?.set(0, if (map != null && !mountain) M_FILL else M_GROUND)
                // 다리 밑 골짜기만 낮춘다 (도로 옆 30 m 까지, 80 m 에서 실제 땅으로). 예전엔 1 km 밖까지 깎아 다리 끝마다 수십 m 절벽이 섰다
                if (s == 0.0) return min(natural, -0.6)
                val under = min(natural, -0.3 - min(s, 30.0) * 0.3)
                val w = ((s - 30.0) / 50.0).coerceIn(0.0, 1.0)
                return under + (natural - under) * (w * w * (3 - 2 * w))
            }
            if (s <= VERGE) { kindOut?.set(0, if (sec.urban) M_PAVEMENT else M_FILL); return if (sec.urban) -0.04 else -0.06 }
            val s2 = s - VERGE
            val rough = 0.35 * Noise.fbm(along * 1.7, lateral * 1.7)
            // 지방도(옛 고갯길)는 소단 있는 큰 절개면이 없다: 가파른 비탈로 짧게 깎고 바로 산으로 이어진다
            val hmax = (if (sec.local) s2 * 1.6 else cutProfile(s2)) - 0.06
            val hmin = -s2 / 1.5 - 0.06
            return when {
                natural > hmax && !sec.urban && map != null && !mountain -> { kindOut?.set(0, M_FILL); hmax }  // 서울: 바위 대신 풀 둔덕
                // 암반이 드러난 곳은 비탈 아래쪽만: 그 위는 풀·나무가 덮은 비탈 (넓은 회색 판이 생기지 않게)
                natural > hmax && !sec.urban -> { kindOut?.set(0, if (hmax < (if (sec.local) 3.0 else 6.0)) M_CUT else M_GROUND); hmax + rough * min(1.0, hmax / 4) }
                natural > hmax -> { kindOut?.set(0, M_GROUND); natural }
                natural < hmin && sec.urban && map != null -> { kindOut?.set(0, M_FILL); natural }  // 서울: 잔디 비탈
                natural < hmin && sec.urban -> { kindOut?.set(0, M_CONCRETE); natural }  // 도시 고가 옆: 옹벽처럼
                natural < hmin -> { kindOut?.set(0, M_FILL); hmin }
                else -> { kindOut?.set(0, M_GROUND); natural }
            }
        }

        fun buildAll() {
            terrain()
            if (worldGrid) { terrainWorld(WORLD_GRID_M, 0.0, WORLD_RADIUS_M); terrainWorld(FAR_GRID_M, WORLD_RADIUS_M - 2 * FAR_GRID_M, FAR_RADIUS_M) }
            road()
            structures()
            forest()
            if (mountain) ridges()
            streetTrees()
            parkTrees()
            if (map != null) { otherRoads(); footprints(); tunnels(); junctionDraw(); landmarkTowers() } else buildings()
            lamps()
            exits()
        }

        /** 덩어리 중심선 8 m 표본 (접힘 검사용). */
        private val foldSamples: Array<DoubleArray> by lazy {
            val n = ((to - from) / 8.0).toInt() + 1
            Array(n) { k -> val a = from + k * 8.0; val q = path.pose(a); doubleArrayOf(a, q.x, q.y) }
        }

        /** (a, l) 의 실제 위치가 자기 줄보다 다른 구간 중심선에 더 가까우면 접힌 것 (90° 꺾이는 도심 교차로 안쪽). */
        private fun folded(a: Double, l: Double): Boolean {
            if (abs(l) < 25.0) return false
            val q = path.pose(a)
            val x = q.x + q.rx * l; val y = q.y + q.ry * l
            val own = l * l
            for (smp in foldSamples) {
                if (abs(smp[0] - a) < 12.0) continue
                val dx = smp[1] - x; val dy = smp[2] - y
                if (dx * dx + dy * dy < own * 0.81) return true
            }
            return false
        }

        /** 강 쪽인지 (바깥쪽 400 m 안에 물): 둔치는 평평하게, 물가에서만 내려간다. 2 m 단면 캐시처럼 20 m 칸으로 기억한다. */
        private val riverCache = HashMap<Long, Boolean>()
        private fun riverSide(a: Double, l: Double, sec: Section): Boolean {
            val w = water ?: return false
            val dir = if (l > sec.c0) 1 else -1
            val key = ((a / 20.0).roundToInt().toLong() shl 20) or ((dir + 1).toLong() shl 18) or ((l / 20.0).roundToInt() + 100).toLong()
            return riverCache.getOrPut(key) {
                var d = 0.0
                var hit = false
                while (d <= 400.0) { if (w.at(a, l + dir * d)) { hit = true; break }; d += 20.0 }
                hit
            }
        }

        /** 도로와 한강 사이 땅(한강공원 둔치): 바깥쪽 250 m 안에 물이 있으면 녹지로 본다. */
        private fun riverside(a: Double, l: Double, sec: Section): Boolean {
            val w = water ?: return false
            val dir = if (l > sec.c0) 1.0 else -1.0
            var d = 20.0
            while (d <= 250.0) { if (w.at(a, l + dir * d)) return true; d += 20.0 }
            return false
        }

        // ---------- 지형 ----------
        private fun terrain() {
            val offsAll = if (map != null) doubleArrayOf(0.0, 2.5, 4.5, 7.0, 10.0, 14.0, 19.0, 25.0, 32.0, 40.0, 50.0, 62.0, 76.0, 92.0, 110.0, 130.0, 152.0,
                178.0, 208.0, 242.0, 280.0, 325.0, 375.0, 430.0, 490.0, 560.0, 640.0, 730.0, 830.0, 940.0, 1060.0, 1180.0)
            else doubleArrayOf(0.0, 2.5, 4.5, 7.0, 10.0, 14.0, 19.0, 25.0, 32.0, 42.0, 54.0, 70.0, 90.0, 115.0, 145.0, 180.0, 220.0, 270.0,
                330.0, 400.0, 480.0, 570.0, 670.0, 780.0, 900.0, 1030.0, 1180.0)
            // 실제 평면 격자 땅([terrainWorld])이 있으면 도로 띠는 도로 가까이만: 먼 띠가 헤어핀에서 접히거나 구멍 나지 않게
            val offs = if (worldGrid) offsAll.filter { it <= BAND_M }.toDoubleArray() else offsAll
            val alongs = ArrayList<Double>()
            var a = from
            while (a < to) { alongs += a; a += if (a - from < WorldChunk.BEHIND_M + 540) 8.0 else 40.0 }
            alongs += to
            // 터널 입구에 줄을 맞춘다: 입구 벽과 산 덮개가 정확히 이어지게
            for (t in bores) for (edge in doubleArrayOf(t.start, t.endInclusive)) if (edge > from + 0.5 && edge < to - 0.5) alongs += edge
            alongs.sort()
            val rows = alongs.size
            val cols = offs.size * 2 + 3
            val pos = Array(rows) { arrayOfNulls<P>(cols) }
            val kind = Array(rows) { IntArray(cols) }
            val lat = Array(rows) { DoubleArray(cols) }
            // 도시 땅: 녹지(OSM 공원·잔디·숲)가 아니면 포장된 땅 색 (0 자연 ~ 1 포장). 셰이더가 꼭짓점 사이를 부드럽게 섞는다
            val paved = Array(rows) { DoubleArray(cols) }
            val k = IntArray(1)
            for (i in 0 until rows) {
                val sec = section(alongs[i])
                // 줄마다 실제 도로 가장자리에서 바깥으로: 지형이 도로를 덮지 않는다
                var j = 0
                for (o in offs.indices.reversed()) lat[i][j++] = sec.edgeL - offs[o]
                lat[i][j++] = sec.edgeL + (sec.edgeR - sec.edgeL) * 0.25
                lat[i][j++] = sec.edgeL + (sec.edgeR - sec.edgeL) * 0.5
                lat[i][j++] = sec.edgeL + (sec.edgeR - sec.edgeL) * 0.75
                for (o in offs) lat[i][j++] = sec.edgeR + o
                // 굽은 길 안쪽에서 곧게 편 좌표가 겹치는 곳(다른 구간의 땅이 이 줄 위로 접혀 들어옴)은 거기서 바깥 열을 잘라낸다
                val n = offs.size
                var good = lat[i][n - 1]
                for (c in n - 1 downTo 0) { if (folded(alongs[i], lat[i][c])) lat[i][c] = good else good = lat[i][c] }
                good = lat[i][n + 3]
                for (c in n + 3 until cols) { if (folded(alongs[i], lat[i][c])) lat[i][c] = good else good = lat[i][c] }
                for (c in 0 until cols) {
                    val l = lat[i][c]
                    // 오르내리는 도로: 땅 줄 사이는 직선이라 오목한 곳에서 노면 위로 올라온다 → 노면 밑 땅은 조금 낮춘다
                    val z = ground(alongs[i], l, sec, k) - (if (worldGrid && c in n until n + 3) 0.8 else 0.0)
                    pos[i][c] = sec.at(0.0, l, z)
                    kind[i][c] = k[0]
                    // 도로 바로 옆(35 m 안)은 도로변 녹지·둔덕: 포장색이 고가 옆 비탈까지 깔려 아스팔트처럼 보이지 않게
                    if (map != null && sec.urban && k[0] == M_GROUND && !map.greenAt(alongs[i], l) && !riverside(alongs[i], l, sec)) {
                        val s = if (l > sec.edgeR) l - sec.edgeR else if (l < sec.edgeL) sec.edgeL - l else 0.0
                        // 도심 경로(영동대로 등)는 길가부터 포장 (건물 앞 광장·보도)
                        paved[i][c] = 0.0 * s  // 땅은 모두 잔디색 (회색 포장 없이, 사용자 요청)
                    }
                }
            }
            fun normal(i: Int, j: Int): P {
                val i0 = (i - 1).coerceAtLeast(0); val i1 = (i + 1).coerceAtMost(rows - 1)
                val j0 = (j - 1).coerceAtLeast(0); val j1 = (j + 1).coerceAtMost(cols - 1)
                val da = pos[i1][j]!! - pos[i0][j]!!
                val dl = pos[i][j1]!! - pos[i][j0]!!
                val n = da.cross(dl)
                return if (n.z < 0) (-n).unit() else n.unit()
            }
            val norms = Array(rows) { i -> Array(cols) { j -> normal(i, j) } }
            val bandL = offs.size; val bandR = offs.size + 4  // 도로 가장자리 왼쪽·오른쪽 열
            val legA = ArrayList<Double>().apply { var x = from; while (x <= to) { add(x); x += 12.0 } }.toDoubleArray()
            val legX = DoubleArray(legA.size) { path.pose(legA[it]).x }
            val legY = DoubleArray(legA.size) { path.pose(legA[it]).y }
            for (i in 0 until rows - 1) for (j in 0 until cols - 1) {
                // 산 터널 위 도로 띠: 터널 덮개(머리 위 구조물)가 대신한다
                // 굴 단면(벽·아치·껍데기) 안쪽 땅도 비운다: 입구에서 지형이 굴 안으로 비스듬히 파고들지 않게
                val midA = (alongs[i] + alongs[i + 1]) / 2
                // 시연 산: 터널 안쪽(입구 2 m 안)은 길 위 땅도 깐다 — 산이 터널 위를 덮는다 (비워 두면 입구 위가 V 자로 갈라져 보였다)
                val demoCover = demoHills && inBore(alongs[i] - 2.0) && inBore(alongs[i + 1] + 2.0)
                if (inBore(midA) && !demoCover) {
                    if (j >= bandL && j + 1 <= bandR) continue
                    val sm = secAt(midA)
                    val bl = sm.shL - 0.8 - BORE_SHELL - 1.5; val br = sm.shR + 0.8 + BORE_SHELL + 1.5
                    if (minOf(lat[i][j], lat[i + 1][j]) < br && maxOf(lat[i][j + 1], lat[i + 1][j + 1]) > bl) continue
                }
                val a00 = pos[i][j]!!; val a10 = pos[i + 1][j]!!; val a11 = pos[i + 1][j + 1]!!; val a01 = pos[i][j + 1]!!
                // 급커브(고갯길 헤어핀) 안쪽: 먼 가로 열이 커브 반지름을 넘어 뒤로 접힌다. 접힌 칸은 하늘에 뜬 검은 판이 되므로 버린다
                // (그 자리 땅은 반대편 도로 구간의 지형이 덮는다)
                val cc = cols / 2
                val tx = pos[i + 1][cc]!!.x - pos[i][cc]!!.x; val ty = pos[i + 1][cc]!!.y - pos[i][cc]!!.y
                if ((a10.x - a00.x) * tx + (a10.y - a00.y) * ty <= 0.0 || (a11.x - a01.x) * tx + (a11.y - a01.y) * ty <= 0.0) continue
                // 뒤집힌 칸(위에서 본 감김 방향이 도로 쪽 칸과 반대): 땅 뒷면이 회색 판으로 보인다
                val lx = pos[i][cc + 1]!!.x - pos[i][cc]!!.x; val ly = pos[i][cc + 1]!!.y - pos[i][cc]!!.y
                val ref = tx * ly - ty * lx
                fun cz(p: P, q: P, r: P) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
                if (cz(a00, a10, a11) * ref <= 0.0 || cz(a00, a11, a01) * ref <= 0.0) continue
                // 고갯길처럼 도로가 되돌아오는 곳: 다른 도로 구간이 더 가까운 땅은 그 구간의 지형에 맡긴다
                // (두 구간의 지형 띠가 겹치면 높이가 어긋난 한 장이 카메라 위에 떠 바닥면이 회색 판으로 보인다)
                if (local || mountain) {
                    val own = abs(lat[i][j] + lat[i][j + 1] + lat[i + 1][j] + lat[i + 1][j + 1]) / 4
                    if (own > 20.0) {
                        val qx = (a00.x + a10.x + a11.x + a01.x) / 4; val qy = (a00.y + a10.y + a11.y + a01.y) / 4
                        val lim = (own - 4.0).let { it * it }
                        val gap = max(own * 1.6, 60.0)
                        var other = false
                        for (k in legA.indices) {
                            if (abs(legA[k] - midA) < gap) continue
                            val dx = legX[k] - qx; val dy = legY[k] - qy
                            if (dx * dx + dy * dy < lim) { other = true; break }
                        }
                        if (other) continue
                    }
                }
                // 띠 맨 바깥 칸은 덮인 것으로 치지 않는다 (가장자리가 들쭉날쭉해 격자와의 사이에 하늘이 보였다)
                if (worldGrid && j > 0 && j < cols - 2) cover(a00, a10, a01)
                val ks =intArrayOf(kind[i][j], kind[i + 1][j], kind[i + 1][j + 1], kind[i][j + 1])
                val m = when {
                    ks.count { it == M_WATER } >= 3 -> M_WATER
                    ks.count { it == M_CUT } >= 2 -> M_CUT
                    ks.count { it == M_FILL } >= 2 -> M_FILL
                    ks.count { it == M_PAVEMENT } >= 2 -> M_PAVEMENT
                    ks.count { it == M_CONCRETE } >= 1 -> M_CONCRETE
                    else -> M_GROUND
                }
                val up = P.UP
                val n00 = if (m == M_WATER) up else norms[i][j]; val n10 = if (m == M_WATER) up else norms[i + 1][j]
                val n11 = if (m == M_WATER) up else norms[i + 1][j + 1]; val n01 = if (m == M_WATER) up else norms[i][j + 1]
                if (m == M_GROUND) {
                    fun v(ii: Int, jj: Int, p: P, nn: P) = solid.vertexF(p, nn, u(alongs[ii]), lat[ii][jj],
                        if (demoHills && mountainAt(alongs[ii], lat[ii][jj])) M_MOUNTAIN else M_GROUND + 0.38 * paved[ii][jj])
                    v(i, j, a00, n00); v(i + 1, j, a10, n10); v(i + 1, j + 1, a11, n11)
                    v(i, j, a00, n00); v(i + 1, j + 1, a11, n11); v(i, j + 1, a01, n01)
                } else solid.quadV(a00, n00, u(alongs[i]), lat[i][j], a10, n10, u(alongs[i + 1]), lat[i + 1][j],
                    a11, n11, u(alongs[i + 1]), lat[i + 1][j + 1], a01, n01, u(alongs[i]), lat[i][j + 1], m)
            }
        }

        // ---------- 실제 평면 격자 땅 (위경도 높이 격자가 있는 굽은 고갯길) ----------
        /** 위경도 높이 격자가 있으면 먼 땅은 도로 띠가 아닌 평면 격자로: 어느 도로 구간에서 봐도 한 장의 땅이다. */
        private val worldGrid = route.heightmap != null

        /** 덩어리 중심선 4 m 표본 (가장 가까운 도로 구간 찾기). */
        private val legs: Array<DoubleArray> by lazy {
            val n = ((to - from) / 4.0).toInt() + 1
            Array(n) { k -> val a = (from + k * 4.0).coerceAtMost(to); val q = path.pose(a); doubleArrayOf(a, q.x, q.y) }
        }

        private fun dist2Far(d2: Double) = d2 > FAR_RADIUS_M * FAR_RADIUS_M

        /** 도로 띠 땅이 실제로 그려진 자리 (5 m 칸). 평면 격자는 여기를 띠에 맡기고, 띠가 빠진 곳(헤어핀 안쪽)만 메운다. */
        private val bandCover = HashSet<Long>()
        private fun coverKey(x: Double, y: Double) = (floor(x / 5.0).toLong() shl 32) xor (floor(y / 5.0).toLong() and 0xffffffffL)
        private fun cover(o: P, ea: P, el: P) {
            val da = ea - o; val dl = el - o
            val na = (hypot(da.x, da.y) / 2.5).toInt() + 1; val nl = (hypot(dl.x, dl.y) / 2.5).toInt() + 1
            for (u in 0..na) for (v in 0..nl) {
                val fu = u.toDouble() / na; val fv = v.toDouble() / nl
                bandCover += coverKey(o.x + da.x * fu + dl.x * fv, o.y + da.y * fu + dl.y * fv)
            }
        }
        private fun covered(x: Double, y: Double) = coverKey(x, y) in bandCover

        /** 평면 위 점에서 가장 가까운 도로 구간의 (along, lateral, 거리). 덩어리 앞뒤 끝 밖이면 null. */
        private fun project(x: Double, y: Double): DoubleArray? {
            var best = -1; var bd = Double.MAX_VALUE
            var k = 0
            while (k < legs.size) { val dx = legs[k][1] - x; val dy = legs[k][2] - y; val d = dx * dx + dy * dy; if (d < bd) { bd = d; best = k }; k += 4 }
            for (j in (best - 4).coerceAtLeast(0)..(best + 4).coerceAtMost(legs.size - 1)) {
                val dx = legs[j][1] - x; val dy = legs[j][2] - y; val d = dx * dx + dy * dy; if (d < bd) { bd = d; best = j }
            }
            // 가장 가까운 표본 양옆 선분에 내린 발 (꼭짓점 바깥 쐐기에서는 꼭짓점)
            var a = legs[best][0]; var best2 = Double.MAX_VALUE; var fx = 0.0; var fy = 0.0; var out = false
            for (j in (best - 1).coerceAtLeast(0) until (best + 1).coerceAtMost(legs.size - 1)) {
                val ax = legs[j][1]; val ay = legs[j][2]; val bx = legs[j + 1][1]; val by = legs[j + 1][2]
                val len2 = (bx - ax) * (bx - ax) + (by - ay) * (by - ay)
                if (len2 < 1e-6) continue
                val tRaw = ((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / len2
                val t = tRaw.coerceIn(0.0, 1.0)
                val px = ax + (bx - ax) * t; val py = ay + (by - ay) * t
                val d = (x - px) * (x - px) + (y - py) * (y - py)
                if (d < best2) {
                    best2 = d; fx = px; fy = py
                    a = legs[j][0] + (legs[j + 1][0] - legs[j][0]) * t
                    out = (j == 0 && tRaw < -0.01) || (j + 1 == legs.size - 1 && tRaw > 1.01)
                }
            }
            // 덩어리 앞뒤 끝 너머의 땅도 그린다 (높이는 그 자리의 실제 높이라 끝 지점 기준이어도 맞다): 고개 아래로 내려다보이는 먼 땅이 비지 않게
            if (out && dist2Far(best2)) return null
            val p = path.pose(a)
            val dist = kotlin.math.sqrt(best2)
            val l = if ((x - fx) * p.rx + (y - fy) * p.ry >= 0) dist else -dist
            return doubleArrayOf(a, l, dist)
        }

        /**
         * 평면 위 점의 땅 높이(절대)와 재질, 도로 가장자리에서의 거리. 높이는 그 점의 실제 높이,
         * 절개·성토 비탈 모양만 가장 가까운 도로 구간 기준이라 구간이 겹쳐도 하나로 정해진다.
         */
        private fun worldGround(x: Double, y: Double, kindOut: IntArray): DoubleArray? {
            val pr = project(x, y) ?: return null
            val a = pr[0]; val l = pr[1]
            val sec = secAt(a)
            val s = when { l > sec.edgeR -> l - sec.edgeR; l < sec.edgeL -> sec.edgeL - l; else -> 0.0 }
            val hs = corridor as? HeightmapSampler
            val z = if (hs == null || sec.urban || s <= VERGE) sec.p.z + ground(a, l, sec, kindOut)
                else sec.p.z + groundRel(a, l, s, hs.detailedAt(x, y, a, abs(l)) - (sec.p.z - climb(a)), sec, kindOut)
            return doubleArrayOf(z, s, a, l)
        }

        /** 평면 격자 땅: 도로에서 [rIn] ~ [rOut] m 사이를 [step] m 칸으로. 먼 고리는 가까운 격자 밑으로 조금 숨겨 겹치게 둔다. */
        private fun terrainWorld(step: Double, rIn: Double, rOut: Double) {
            var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
            for (q in legs) { x0 = min(x0, q[1]); x1 = max(x1, q[1]); y0 = min(y0, q[2]); y1 = max(y1, q[2]) }
            val r = rOut
            // 격자 원점은 전역 격자에 맞춘다: 덩어리를 새로 만들어도 같은 자리에 같은 꼭짓점
            x0 = floor((x0 - r) / step) * step; y0 = floor((y0 - r) / step) * step
            val nx = ((x1 + r - x0) / step).toInt() + 2; val ny = ((y1 + r - y0) / step).toInt() + 2
            val z = Array(ny) { DoubleArray(nx) { Double.NaN } }
            val kind = Array(ny) { IntArray(nx) }
            val sd = Array(ny) { DoubleArray(nx) }
            val ua = Array(ny) { DoubleArray(nx) }
            val la = Array(ny) { DoubleArray(nx) }
            val dd = Array(ny) { DoubleArray(nx) }
            val k = IntArray(1)
            for (j in 0 until ny) for (i in 0 until nx) {
                val x = x0 + i * step; val y = y0 + j * step
                val g = worldGround(x, y, k) ?: continue
                val pr = project(x, y)!!
                if (pr[2] > r) continue
                // 도로 띠(가까운 땅) 밑으로 살짝 숨긴다: 띠가 덮는 곳은 띠가 보이고, 띠가 접혀 빠진 곳은 이 땅이 메운다
                val push = if (rIn > 0) 3.0 * ((rIn + 2 * step - pr[2]) / step).coerceIn(0.0, 1.0)
                    else 1.5 * ((BAND_M + 4.0 - g[1]) / 30.0).coerceIn(0.0, 1.0)
                z[j][i] = g[0] - push
                kind[j][i] = k[0]; sd[j][i] = g[1]; ua[j][i] = g[2]; la[j][i] = g[3]; dd[j][i] = pr[2]
            }
            fun zz(j: Int, i: Int): Double = z[j.coerceIn(0, ny - 1)][i.coerceIn(0, nx - 1)].let { if (it.isNaN()) z[j][i] else it }
            fun nrm(j: Int, i: Int): P {
                val dx = (zz(j, i + 1) - zz(j, i - 1)) / (2 * step); val dy = (zz(j + 1, i) - zz(j - 1, i)) / (2 * step)
                return P(-dx, -dy, 1.0).unit()
            }
            for (j in 0 until ny - 1) for (i in 0 until nx - 1) {
                val c = arrayOf(intArrayOf(j, i), intArrayOf(j, i + 1), intArrayOf(j + 1, i + 1), intArrayOf(j + 1, i))
                if (c.any { z[it[0]][it[1]].isNaN() }) continue
                // 도로 띠 땅이 그려진 곳은 띠에 맡긴다 (격자 칸은 굵어 가까운 절개 비탈 위로 튀어나온다): 띠가 헤어핀에서 빠진 곳만 메운다
                // 띠가 덮은 곳도 6 m 아래에 한 장 더 깐다: 띠 칸이 접혀 빠지거나 틈이 생긴 자리로 하늘이 비치지 않게 (노을 때 주황 조각으로 보였다)
                var sink = 0.0
                if (rIn == 0.0) {
                    var all = true
                    for (fu in 0..2) for (fv in 0..2) if (all && !covered(x0 + (i + fu * 0.5) * step, y0 + (j + fv * 0.5) * step)) all = false
                    if (all) sink = 6.0
                }
                if (rIn > 0 && c.all { dd[it[0]][it[1]] < rIn }) continue
                val ks = c.map { kind[it[0]][it[1]] }
                val m = when {
                    ks.count { it == M_CUT } >= 2 -> M_CUT
                    ks.count { it == M_FILL } >= 2 -> M_FILL
                    else -> M_GROUND
                }
                val pts = c.map { P(x0 + it[1] * step, y0 + it[0] * step, z[it[0]][it[1]] - sink) }
                val ns = c.map { nrm(it[0], it[1]) }
                fun v(n: Int) = solid.vertex(pts[n], ns[n], u(ua[c[n][0]][c[n][1]]), la[c[n][0]][c[n][1]], m)
                // 위에서 반시계: (i,j) → (i+1,j) → (i+1,j+1)
                v(0); v(1); v(2); v(0); v(2); v(3)
            }
        }

        // ---------- 도로 ----------
        private fun stations(): DoubleArray {
            val list = ArrayList<Double>()
            var a = from
            while (a < to) { list += a; a += if (a - from < WorldChunk.BEHIND_M + 620) 4.0 else 16.0 }
            list += to
            return list.toDoubleArray()
        }

        private fun road() {
            val st = stations()
            var prev = section(st[0])
            val up = P.UP
            val z = -0.004
            for (i in 1 until st.size) {
                val cur = section(st[i])
                // 꺾는 교차로 구간: 곧은 두 길(교차로 도로) 밑에 차가 실제로 도는 곡선 노면만 깐다 (선 없이, 조금 낮게)
                // 꺾는 교차로 구간은 리본을 그리지 않는다: 곧은 두 길이 깔끔한 십자를 이룬다
                if (inJunction((st[i - 1] + st[i]) / 2)) { prev = cur; continue }
                val turning = false
                val zr = z
                // 우리 차도: 중앙분리대 ~ 바깥 갓길 (uv: along, 왼쪽 차로선 기준 가로)
                solid.quadV(prev.at(0.0, prev.medC + prev.mh, zr), up, u(st[i - 1]), prev.medC + prev.mh - prev.ourL,
                    cur.at(0.0, cur.medC + cur.mh, zr), up, u(st[i]), cur.medC + cur.mh - cur.ourL,
                    cur.at(0.0, cur.shR + 0.25, zr), up, u(st[i]), cur.shR + 0.25 - cur.ourL,
                    prev.at(0.0, prev.shR + 0.25, zr), up, u(st[i - 1]), prev.shR + 0.25 - prev.ourL, M_ASPHALT)
                // 반대 차도
                if (!cur.single) solid.quadV(prev.at(0.0, prev.shL - 0.25, zr), up, u(st[i - 1]), prev.shL - 0.25 - prev.oppL,
                    cur.at(0.0, cur.shL - 0.25, zr), up, u(st[i]), cur.shL - 0.25 - cur.oppL,
                    cur.at(0.0, cur.medC - cur.mh, zr), up, u(st[i]), cur.medC - cur.mh - cur.oppL,
                    prev.at(0.0, prev.medC - prev.mh, zr), up, u(st[i - 1]), prev.medC - prev.mh - prev.oppL, M_ASPHALT)
                if (turning) { prev = cur; continue }
                // 실선: 바깥 흰선, 안쪽(중앙분리대 쪽) 노란선 (교차로 가운데는 비운다)
                if (inJunctionLines((st[i - 1] + st[i]) / 2)) { prev = cur; continue }
                line(prev, cur, st[i - 1], st[i], { s -> s.ourR + 0.12 }, 0.20, M_WHITE)
                line(prev, cur, st[i - 1], st[i], { s -> if (s.street) s.medC + 0.1 else s.ourL - 0.10 }, 0.15, M_YELLOW)
                if (!cur.single) {
                    line(prev, cur, st[i - 1], st[i], { s -> s.oppL - 0.12 }, 0.20, M_WHITE)
                    line(prev, cur, st[i - 1], st[i], { s -> if (s.street) s.medC - 0.1 else s.oppR + 0.10 }, 0.15, M_YELLOW)
                }
                prev = cur
            }
            // 점선 차선: 8 m 칠하고 12 m 띄움
            var a = floor(from / 20.0) * 20.0
            while (a < to) {
                val a0 = max(a, from); val a1 = min(a + 8.0, to)
                if (a1 > a0 + 0.5 && !inJunction(a0, 3.0) && !inJunction(a1, 3.0) && !inJunctionLines(a0, 4.0) && !inJunctionLines(a1, 4.0)) {
                    val s0 = section(a0); val s1 = section(a1)
                    val n = s0.lanes.roundToInt(); val no = s0.oppLanes.roundToInt()
                    for (kLane in 1 until n) line(s0, s1, a0, a1, { s -> s.ourL + kLane * s.laneW }, 0.15, M_WHITE)
                    for (kLane in 1 until no) line(s0, s1, a0, a1, { s -> s.oppL + kLane * s.laneW }, 0.15, M_WHITE)
                }
                a += 20.0
            }
        }

        private fun line(s0: Section, s1: Section, a0: Double, a1: Double, lat: (Section) -> Double, w: Double, m: Int) {
            val z = 0.008
            val l0 = lat(s0); val l1 = lat(s1)
            solid.quadN(s0.at(0.0, l0 - w / 2, z), s1.at(0.0, l1 - w / 2, z), s1.at(0.0, l1 + w / 2, z), s0.at(0.0, l0 + w / 2, z), P.UP, m, u(a0), 0.0, u(a1), 1.0)
        }

        // ---------- 도심 교차로 ----------
        /** 교차로 후보: 경로 위 중심 [a], 앞뒤 반길이 [half], 왼쪽·오른쪽 갈래 유무, 가로 길 방향(월드 단위 벡터, 오른쪽을 향함)과 폭. */
        private class Junction(val a: Double, val half: Double, val left: Boolean, val right: Boolean, val cross: P?, val crossWidth: Double)

        /**
         * 도심 경로에서 우리 대로를 가로지르는 땅 위 지도 도로(간선·보조간선·이면도로)를 모아 교차로를 찾는다.
         * 우리 도로를 거의 직각으로 지나는 토막만 보고, 25 m 안에 몰린 것은 한 교차로로 묶는다. 위치는 실제 지도 그대로.
         */
        private val junctions: List<Junction> by lazy {
            val m = map
            if (m == null || !m.city) return@lazy emptyList<Junction>()
            class Hit(val a: Double, val w: Double, val lo: Double, val hi: Double, val sec: Section, val dir: P)
            val hits = ArrayList<Hit>()
            for (r in m.roads) {
                if (r.bridge) continue
                // 큰길(간선·보조간선)끼리 만나는 곳만: 좁은 이면도로까지 잡으면 조각 같은 판이 너무 많아진다
                if (r.kind != NavMap.Kind.ARTERIAL && r.kind != NavMap.Kind.MAJOR) continue
                if (r.aMax < from || r.aMin > to) continue
                val n = r.pts.size / 2
                for (i in 0 until n - 1) {
                    val a0 = r.pts[2 * i].toDouble(); val l0 = r.pts[2 * i + 1].toDouble()
                    val a1 = r.pts[2 * i + 2].toDouble(); val l1 = r.pts[2 * i + 3].toDouble()
                    val am = (a0 + a1) / 2
                    if (am < from + 2 || am > to - 2) continue
                    val len = kotlin.math.hypot(a1 - a0, l1 - l0)
                    if (len < 0.5 || abs(l1 - l0) < 0.7 * len) continue
                    val sec = secAt(am)
                    val lo = min(l0, l1); val hi = max(l0, l1)
                    if (hi < sec.shL - 30 || lo > sec.shR + 30) continue
                    val q0 = xy(a0, l0, 0.0); val q1 = xy(a1, l1, 0.0)
                    var d = P(q1.x - q0.x, q1.y - q0.y, 0.0).unit()
                    if (d.dot(sec.r) < 0) d = d * -1.0
                    hits += Hit(am, r.widthM, lo, hi, sec, d)
                }
            }
            hits.sortBy { it.a }
            val out = ArrayList<Junction>()
            var i = 0
            while (i < hits.size) {
                var j = i
                while (j + 1 < hits.size && hits[j + 1].a - hits[j].a < 25.0) j++
                val grp = hits.subList(i, j + 1)
                if (grp.any { it.lo < it.sec.shR + 3 && it.hi > it.sec.shL - 3 }) {
                    val a0 = grp.minOf { it.a }; val a1 = grp.maxOf { it.a }; val w = grp.maxOf { it.w }
                    val c = (a0 + a1) / 2
                    var sx = 0.0; var sy = 0.0
                    for (h in grp) { sx += h.dir.x; sy += h.dir.y }
                    val cross = if (kotlin.math.hypot(sx, sy) > 1e-6) P(sx, sy, 0.0).unit() else null
                    if (!bridge(c)) out += Junction(c, ((a1 - a0) / 2 + w / 2 + 2.0).coerceIn(9.0, 30.0),
                        grp.any { it.lo < it.sec.shL - 4 }, grp.any { it.hi > it.sec.shR + 4 }, cross, (a1 - a0) + w)
                }
                i = j + 1
            }
            out
        }

        /**
         * 교차로를 이루는 곧은 도로 한 장: 축 위 시작점 [o], 방향 [d](단위), 길이 [len], 축 기준 가로 범위 [lo]..[hi](오른쪽 +).
         * [lines] 차선 위치(축 기준 가로, 점선), [yellow] 중앙 겹 노란선 자리, [edges] 바깥 흰 실선 자리.
         * [draw] 가 false 면 노면은 우리 리본이 그리고, 여기서는 정지선만 긋는다.
         */
        private class XRoad(val o: P, val d: P, val len: Double, val lo: Double, val hi: Double,
                            val lines: DoubleArray, val yellow: Double?, val edges: DoubleArray, val draw: Boolean) {
            val r get() = P(d.y, -d.x, 0.0)
            /** 선을 긋는 길이 범위: 우리 리본과 이어지는 끝은 리본 선이 끝나는 바로 그 자리부터(겹쳐 그리면 선이 어긋나 꺾여 보인다). */
            var lineFrom = 0.0
            var lineTo = Double.MAX_VALUE
            fun along(q: P) = (q.x - o.x) * d.x + (q.y - o.y) * d.y
            fun side(q: P) = (q.x - o.x) * d.y - (q.y - o.y) * d.x
            fun covers(q: P, pad: Double): Boolean {
                if (!draw) return false
                val a = along(q); val s = side(q)
                return a > -pad && a < len + pad && s > lo - pad && s < hi + pad
            }
        }

        /** 십자 교차로: 중심 [c], 두 도로 [a](우리 진입 축)·[b](가로 축). 경로 [skip0]..[skip1] 은 리본 노면을, [line0]..[line1] 은 리본 선을 비운다. */
        private class XJ(val c: P, val a: XRoad, val b: XRoad, val skip0: Double, val skip1: Double, val line0: Double, val line1: Double,
                         val turn: Int, val inSec: Section)

        /** 단면 [s] 의 차로 배치를 그 가운데선(중앙선) 기준 가로 위치로. */
        private fun lanesOf(s: Section): Triple<DoubleArray, Double?, DoubleArray> {
            val l = ArrayList<Double>()
            for (k in 1 until s.lanes.roundToInt()) l += s.ourL + k * s.laneW - s.medC
            if (!s.single) for (k in 1 until s.oppLanes.roundToInt()) l += s.oppL + k * s.laneW - s.medC
            val e = if (s.single) doubleArrayOf(s.ourR + 0.12 - s.medC) else doubleArrayOf(s.ourR + 0.12 - s.medC, s.oppL - 0.12 - s.medC)
            return Triple(l.toDoubleArray(), if (s.single) null else 0.0, e)
        }

        private fun xRoadFrom(s: Section, o: P, len: Double): XRoad {
            val (l, y, e) = lanesOf(s)
            return XRoad(o, s.t, len, s.shL - 0.25 - s.medC, s.shR + 0.25 - s.medC, l, y, e, true)
        }

        private fun synthRoad(o: P, d: P, len: Double, half: Double): XRoad {
            val n = max(2, kotlin.math.round((half - 0.5) / 3.3).toInt())
            val lw = (half - 0.5) / n
            val l = ArrayList<Double>()
            for (k in 1 until n) { l += 0.2 + k * lw; l += -0.2 - k * lw }
            return XRoad(o, d, len, -half, half, l.toDoubleArray(), 0.0, doubleArrayOf(half - 0.4, -half + 0.4), true)
        }

        private val xjs: List<XJ> by lazy {
            val out = ArrayList<XJ>()
            val skip = JUNCTION_SKIP[route.id]
            for (j in junctions) {
                if (skip != null && skip.any { abs(it - j.a) < 30.0 }) continue
                if (nearDemoHill(j.a, 300.0)) continue
                val aE = j.a - j.half - 35.0; val aX = j.a + j.half + 35.0  // 경로가 아직 곧은 자리에서 교차로 도로로 넘어간다 (휘기 시작한 자리면 선이 어긋난다)
                if (aE < from + 2 || aX > to - 2) continue
                val sE = section(aE); val sX = section(aX)
                val u = sE.t; val v = sX.t
                if (u.dot(v) < 0.6) {
                    // 꺾는 교차로: 들어오던 길이 리본 끝에서 곧게 이어져 교차로를 지나고, 나가는 길도 반대쪽부터 곧게 와서 리본에 붙는다
                    val qa = sE.at(0.0, sE.medC, 0.0); val qb = sX.at(0.0, sX.medC, 0.0)
                    val det = u.x * (-v.y) + u.y * v.x
                    if (abs(det) < 1e-3) continue
                    val rx = qb.x - qa.x; val ry = qb.y - qa.y
                    val tA = (rx * (-v.y) + ry * v.x) / det
                    val c = P(qa.x + u.x * tA, qa.y + u.y * tA, section(j.a).p.z)
                    val tB = (qb.x - c.x) * v.x + (qb.y - c.y) * v.y
                    if (tA < 3.0 || tA > 120.0 || tB < 3.0 || tB > 120.0) continue
                    // 리본 끝(4 m 간격 표본)과 틈이 없게 5 m 겹친다
                    // 곧장 가는 쪽은 롯데월드타워가 앞에 있으면 탑 바로 앞까지, 아니면 1.3 km
                    val tw = path.local(37.51256, 127.10250)
                    val towerAlong = (tw.first - c.x) * u.x + (tw.second - c.y) * u.y
                    val towerSide = abs(-(tw.first - c.x) * u.y + (tw.second - c.y) * u.x)
                    val ahead = if (towerAlong in 200.0..3000.0 && towerSide < 300.0) towerAlong + 60.0 else 1300.0
                    val ra = xRoadFrom(sE, P(qa.x - u.x * 5.0, qa.y - u.y * 5.0, 0.0), tA + 5.0 + ahead)
                    val farB = 300.0
                    val rb = xRoadFrom(sX, P(qb.x - v.x * (tB + farB), qb.y - v.y * (tB + farB), 0.0), tB + farB + 5.0)
                    ra.lineFrom = 1.0; rb.lineTo = rb.len - 1.0   // 리본 선은 aE 까지, 교차로 도로 선은 aE 부터 (노면만 5 m 겹친다)
                    out += XJ(c, ra, rb, aE, aX, aE, aX, if (u.x * v.y - u.y * v.x > 0) -1 else 1, sE)
                } else {
                    // 곧장 지나는 교차로: 우리 리본은 그대로, 가로 길 한 장이 관통한다
                    val s = section(j.a)
                    val c = s.at(0.0, s.medC, 0.0)
                    val w = j.cross ?: s.r
                    val half = (j.crossWidth / 2).coerceIn(7.0, 18.0)
                    val ourHalf = (s.shR - s.shL) / 2 + 0.5
                    // 우리가 안 가는 쪽도 양쪽 다 길게 뻗는다 (보기 좋게)
                    val lL = 150.0 + ourHalf; val lR = 150.0 + ourHalf
                    val rb = synthRoad(P(c.x - w.x * lL, c.y - w.y * lL, 0.0), w, lL + lR, half)
                    val (l, y, e) = lanesOf(s)
                    val ra = XRoad(s.at(-100.0, s.medC, 0.0), s.t, 200.0, s.shL - 0.25 - s.medC, s.shR + 0.25 - s.medC, l, y, e, false)
                    // 가로 길이 비스듬하면 우리 길 위에서 차지하는 길이가 길어진다
                    val sinA = abs(w.x * s.t.y - w.y * s.t.x).coerceAtLeast(0.5)
                    val span = min(half / sinA, half * 1.4)
                    out += XJ(c, ra, rb, 0.0, 0.0, j.a - span - 0.5, j.a + span + 0.5, 0, s)
                }
            }
            out
        }

        /** 월드 점 [q] 의 땅 높이(절대): 가장 가까운 경로 표본에서 곧게 편 좌표로 바꿔 [groundAbs]. */
        private fun groundAtWorld(q: P): Double {
            var best = 0; var bd = Double.MAX_VALUE
            for ((k, smp) in foldSamples.withIndex()) {
                val dx = smp[1] - q.x; val dy = smp[2] - q.y
                val d = dx * dx + dy * dy
                if (d < bd) { bd = d; best = k }
            }
            var a = foldSamples[best][0]
            var p = path.pose(a)
            a = (a + (q.x - p.x) * p.tx + (q.y - p.y) * p.ty).coerceIn(from, to)
            p = path.pose(a)
            val l = (q.x - p.x) * p.rx + (q.y - p.y) * p.ry
            return groundAbs(a, l)
        }

        /** 리본 노면을 비울 구간인지 (꺾는 교차로). */
        private fun inJunction(a: Double, pad: Double = 0.0) = xjs.any { it.skip1 > it.skip0 && a > it.skip0 - pad && a < it.skip1 + pad }
        /** 리본 선(차선·중앙선·바깥선)을 비울 구간인지. */
        private fun inJunctionLines(a: Double, pad: Double = 0.0) = xjs.any { a > it.line0 - pad && a < it.line1 + pad }
        /** 월드 점이 교차로 도로 위인지 (건물·지도 도로를 치울 때). */
        private fun onJunction(q: P, pad: Double) = xjs.any { it.a.covers(q, pad) || it.b.covers(q, pad) }

        /** 십자 교차로: 곧은 도로 두 장(겹치는 가운데는 선 없이), 각 방향 정지선, 우리 차로 화살표. 횡단보도·신호등은 없다. */
        private fun junctionDraw() {
            val up = P.UP
            for (x in xjs) {
                val zc = x.c.z
                fun road(rd: XRoad, other: XRoad, z: Double) {
                    // 길이 방향 6 m 마디마다 땅 높이에 붙인다: 길게 뻗은 길을 교차로 높이로 평평하게 깔면 비탈에서 땅이 솟아 길을 덮는다
                    val stepM = 6.0
                    val tc = rd.along(x.c)
                    val nSeg = max(1, kotlin.math.ceil(rd.len / stepM).toInt())
                    // 멀수록 땅보다 조금 더 띄운다: 먼 곳은 깊이 정밀도가 낮아 5 cm 로는 땅이 비쳐 올라와 선이 끊겨 보였다
                    fun lift(al: Double) = 0.05 + 0.0009 * max(0.0, abs(al - tc) - 60.0)
                    val hz = DoubleArray(nSeg + 1) { k ->
                        val al = min(rd.len, k * stepM)
                        val q = P(rd.o.x + rd.d.x * al, rd.o.y + rd.d.y * al, 0.0)
                        val gc = groundAtWorld(q)
                        val gl = groundAtWorld(P(q.x + rd.r.x * rd.lo, q.y + rd.r.y * rd.lo, 0.0))
                        val gr = groundAtWorld(P(q.x + rd.r.x * rd.hi, q.y + rd.r.y * rd.hi, 0.0))
                        max(gc, max(gl, gr)) + lift(al)
                    }
                    fun h(al: Double): Double {
                        val f = (al / stepM).coerceIn(0.0, nSeg.toDouble())
                        val i = min(f.toInt(), nSeg - 1)
                        val t = f - i
                        return hz[i] * (1 - t) + hz[i + 1] * t
                    }
                    fun at(al: Double, sd: Double, dz: Double = 0.0) = P(rd.o.x + rd.d.x * al + rd.r.x * sd, rd.o.y + rd.d.y * al + rd.r.y * sd, h(al) + z + dz)
                    fun strip(s0: Double, s1: Double, a0: Double, a1: Double, m: Int) {
                        if (a1 <= a0) return
                        var x0 = a0
                        while (x0 < a1 - 1e-6) {
                            val x1 = min(a1, (kotlin.math.floor(x0 / stepM) + 1) * stepM)
                            val d0 = 0.012 + 0.0003 * max(0.0, abs(x0 - tc) - 60.0); val d1 = 0.012 + 0.0003 * max(0.0, abs(x1 - tc) - 60.0)
                            solid.quadN(at(x0, s0, d0), at(x1, s0, d1), at(x1, s1, d1), at(x0, s1, d0), up, m)
                            x0 = x1
                        }
                    }
                    val oh = max(abs(other.lo), abs(other.hi)) + 0.5      // 다른 도로가 이 도로 위에서 차지하는 반길이
                    val sinA = abs(rd.d.x * other.d.y - rd.d.y * other.d.x).coerceAtLeast(0.5)
                    val g0 = tc - oh / sinA; val g1 = tc + oh / sinA          // 겹치는 가운데 (선 없음)
                    if (rd.draw) {
                        for (k in 0 until nSeg) {
                            val x0 = k * stepM; val x1 = min(rd.len, (k + 1) * stepM)
                            solid.quadN(at(x0, rd.lo), at(x1, rd.lo), at(x1, rd.hi), at(x0, rd.hi), up, M_ASPHALT, x0, 0.0, x1, rd.hi - rd.lo)
                        }
                        for ((p0, p1) in listOf(0.0 to g0 - 3.0, g1 + 3.0 to rd.len)) {
                            val a0 = max(rd.lineFrom, p0); val a1 = min(min(rd.len, rd.lineTo), p1)
                            if (a1 <= a0) continue
                            // 겹 노란선: 리본과 같은 자리·폭 (가운데 ±0.1, 폭 0.15)
                            rd.yellow?.let { yl -> strip(yl - 0.175, yl - 0.025, a0, a1, M_YELLOW); strip(yl + 0.025, yl + 0.175, a0, a1, M_YELLOW) }
                            for (e in rd.edges) strip(e - 0.1, e + 0.1, a0, a1, M_WHITE)
                            var s = a0 + 4.0
                            while (s + 8.0 <= a1) { for (l in rd.lines) strip(l - 0.075, l + 0.075, s, s + 8.0, M_WHITE); s += 20.0 }
                        }
                    }
                    // 정지선: 우리가 들어가는 쪽만 (가로 길 반쪽 정지선은 좌우가 안 맞아 보여 긋지 않는다)
                    if (rd === x.a && g0 - 2.5 > 0.0) strip(0.2, rd.hi - 0.4, g0 - 2.45, g0 - 2.0, M_WHITE)
                    // 우리 차로 화살표 (정지선 뒤 11 m, 꺾는 교차로만): 꺾는 쪽 끝 차로는 꺾는 화살표, 나머지는 직진. 이 도로 노면 높이 위에
                    if (rd === x.a && x.turn != 0 && g0 - 13.5 > 0.0) {
                        val sec = x.inSec
                        val n = sec.lanes.roundToInt()
                        for (k in 0 until n) {
                            val sd = sec.mh + (k + 0.5) * sec.laneW
                            arrow(at(g0 - 13.5, sd, 0.04), rd.d, if (x.turn == -1 && k == 0) -1 else if (x.turn == 1 && k == n - 1) 1 else 0)
                        }
                    }
                }
                road(x.a, x.b, -0.0015)
                road(x.b, x.a, -0.001)
            }
        }

        /** 노면 화살표: [base] 에서 [f] 방향으로. [kind] 0 직진, -1 좌회전, 1 우회전. 흰 도료. */
        private fun arrow(base: P, f: P, kind: Int) {
            val up = P.UP
            val r = P(f.y, -f.x, 0.0)
            fun bar(p0: P, dir: P, len: Double, w: Double) {
                val side = P(-dir.y, dir.x, 0.0) * (w / 2)
                solid.quadN(p0 - side, p0 + dir * len - side, p0 + dir * len + side, p0 + side, up, M_WHITE)
            }
            fun head(tip: P, dir: P) {
                val side = P(-dir.y, dir.x, 0.0)
                val b = tip - dir * 1.3
                solid.quadN(b - side * 0.55, tip, tip, b + side * 0.55, up, M_WHITE)
            }
            if (kind == 0) {
                bar(base, f, 3.6, 0.22); head(base + f * 4.9, f)
            } else {
                val turnDir = if (kind < 0) r * -1.0 else r
                bar(base, f, 3.0, 0.22)
                val elbow = base + f * 3.0
                bar(elbow - f * 0.11 - turnDir * 0.11, turnDir, 0.75, 0.22)
                head(elbow + turnDir * 1.75, turnDir)
            }
        }

        // ---------- 먼 랜드마크 탑 ----------
        /**
         * 롯데월드타워 (실제 위치 37.51256 N, 127.10250 E, 높이 555 m): 지도 건물 자료 범위(경로 좌우 1 km) 밖이라 따로 세운다.
         * 둥근 네모 단면이 위로 갈수록 가늘어지고, 꼭대기 55 m 는 뼈대만 있는 왕관. 은빛 유리.
         */
        private fun landmarkTowers() {
            if (map == null) return
            val xy = path.local(37.51256, 127.10250)
            val mid = path.pose((from + to) / 2)
            if (kotlin.math.hypot(xy.first - mid.x, xy.second - mid.y) > 9000.0) return
            val cx = xy.first; val cy = xy.second
            val z0 = -1.0
            val glass = M_BUILDING + (6 + 0.1 + 0.8 * 0.55) / 7.0 / 2.5
            fun half(h: Double): Double {
                val t = (h / 555.0).coerceIn(0.0, 1.0)
                return 36.0 * (1.0 - 0.80 * Math.pow(t, 1.45))
            }
            val seg = 28
            fun ring(h: Double): Array<P> = Array(seg) { k ->
                val th = 2 * PI * k / seg
                val c = cos(th); val s = sin(th)
                val w = half(h)
                // 둥근 네모(초타원, 지수 4)
                P(cx + w * Math.signum(c) * Math.pow(abs(c), 0.5), cy + w * Math.signum(s) * Math.pow(abs(s), 0.5), z0 + h)
            }
            val levels = doubleArrayOf(0.0, 40.0, 90.0, 140.0, 190.0, 240.0, 290.0, 340.0, 390.0, 430.0, 470.0, 500.0)
            for (li in 0 until levels.size - 1) {
                val r0 = ring(levels[li]); val r1 = ring(levels[li + 1])
                var per = 0.0
                for (k in 0 until seg) {
                    val k1 = (k + 1) % seg
                    val len = kotlin.math.hypot(r0[k1].x - r0[k].x, r0[k1].y - r0[k].y)
                    val mx = (r0[k].x + r0[k1].x) / 2 - cx; val my = (r0[k].y + r0[k1].y) / 2 - cy
                    val ml = kotlin.math.hypot(mx, my).coerceAtLeast(1e-6)
                    val nrm = P(mx / ml, my / ml, 0.06)
                    val v0 = levels[li]; val v1 = levels[li + 1]
                    solid.vertexF(r0[k], nrm, per, v0, glass); solid.vertexF(r0[k1], nrm, per + len, v0, glass); solid.vertexF(r1[k1], nrm, per + len, v1, glass)
                    solid.vertexF(r0[k], nrm, per, v0, glass); solid.vertexF(r1[k1], nrm, per + len, v1, glass); solid.vertexF(r1[k], nrm, per, v1, glass)
                    per += len
                }
            }
            // 꼭대기 왕관: 네 모서리 기둥이 모여 오르는 뼈대 + 테 두 줄
            val top = ring(500.0)
            for (k in 0 until seg step 7) {
                val p = top[k]
                val q = P(cx + (p.x - cx) * 0.35, cy + (p.y - cy) * 0.35, z0 + 555.0)
                val c = (p + q) * 0.5
                solid.box(c, (q - p) * 0.5, P(1.2, 0.0, 0.0), P(0.0, 1.2, 0.0), M_STEEL)
            }
            for (h in doubleArrayOf(520.0, 540.0)) {
                val r = ring(h)
                for (k in 0 until seg) {
                    val a = r[k]; val b = r[(k + 1) % seg]
                    val d = b - a
                    solid.box((a + b) * 0.5, d * 0.5, P(-d.y, d.x, 0.0).unit() * 0.5, P(0.0, 0.0, 0.5), M_STEEL)
                }
            }
        }

        // ---------- 방호벽·가드레일·교량 ----------
        private fun structures() {
            val st = stations()
            var prev = section(st[0])
            val piers = ArrayList<Double>()
            var bridgeStart: Double? = null
            for (i in 1 until st.size) {
                val cur = section(st[i])
                val a0 = st[i - 1]; val a1 = st[i]
                val onBridge = bridge((a0 + a1) / 2)
                // 뉴저지형 중앙분리대 (높이 1.27 m). 도심 대로·왕복 지방도는 없다
                if (!cur.street && !local) njBarrier(prev, cur, a0, a1, { s -> s.medC }, 1.27, M_CONCRETE)
                if (cur.street && !onBridge) {
                    // 도심 대로: 방호벽 없이 보도 연석만
                } else if (!onBridge) {
                    if (prev.urban && !local) {
                        // 도시 고속화도로: 바깥쪽도 콘크리트 방호벽
                        njBarrier(prev, cur, a0, a1, { s -> s.shR + 0.6 }, 0.9, M_CONCRETE)
                        if (!cur.single) njBarrier(prev, cur, a0, a1, { s -> s.shL - 0.6 }, 0.9, M_CONCRETE)
                    } else if (!inBore((a0 + a1) / 2)) {  // 산 터널 안은 벽이 있어 가드레일이 없다
                        guardrail(prev, cur, a0, a1, { s -> s.shR + 0.55 }, right = true)
                        if (!cur.single) guardrail(prev, cur, a0, a1, { s -> s.shL - 0.55 }, right = false)
                    }
                    if (bridgeStart != null) { pierPositions(bridgeStart, a0, piers); bridgeStart = null }
                } else {
                    if (bridgeStart == null) bridgeStart = a0
                    deck(prev, cur, a0, a1)
                }
                prev = cur
            }
            if (bridgeStart != null) pierPositions(bridgeStart, st.last(), piers)
            for (a in piers) pier(a)
        }

        private fun pierPositions(start: Double, end: Double, out: MutableList<Double>) {
            val len = end - start
            if (len < 30) return
            val n = max(1, ((len - 20) / 45.0).roundToInt())
            val gap = (len - 20) / n
            for (k in 0..n) out += start + 10 + k * gap
        }

        private fun njBarrier(s0: Section, s1: Section, a0: Double, a1: Double, lat: (Section) -> Double, h: Double, m: Int) {
            val prof = doubleArrayOf(0.0, 0.35, 0.075, 0.35, 0.33, 0.20, h - 0.2, 0.11, h, 0.085)
            val l0 = lat(s0); val l1 = lat(s1)
            for (side in intArrayOf(-1, 1)) {
                for (k in 0 until prof.size / 2 - 1) {
                    val za = prof[2 * k]; val wa = prof[2 * k + 1] * side
                    val zb = prof[2 * k + 2]; val wb = prof[2 * k + 3] * side
                    val p00 = s0.at(0.0, l0 + wa, za); val p10 = s1.at(0.0, l1 + wa, za)
                    val p11 = s1.at(0.0, l1 + wb, zb); val p01 = s0.at(0.0, l0 + wb, zb)
                    if (side > 0) solid.quad(p00, p10, p11, p01, m, u(a0), za, u(a1), zb) else solid.quad(p10, p00, p01, p11, m, u(a0), za, u(a1), zb)
                }
            }
            val top = prof[prof.size - 1]
            solid.quadN(s0.at(0.0, l0 - top, h), s1.at(0.0, l1 - top, h), s1.at(0.0, l1 + top, h), s0.at(0.0, l0 + top, h), P.UP, m, u(a0), 0.0, u(a1), 1.0)
        }

        /** 가는 기둥: 십자로 선 두 사각형 (상자보다 꼭짓점이 1/5). */
        private fun post(c: P, s: Section, half: Double, halfH: Double, m: Int) {
            val ez = P(0.0, 0.0, halfH)
            val et = s.t * half; val er = s.r * half
            solid.quadN(c - et - ez, c + et - ez, c + et + ez, c - et + ez, s.r, m)
            solid.quadN(c - er - ez, c + er - ez, c + er + ez, c - er + ez, s.t, m)
        }

        /** W빔 가드레일: 4 m 기둥 + 2단 굴곡 빔. 반사체는 기둥 위에. */
        private fun guardrail(s0: Section, s1: Section, a0: Double, a1: Double, lat: (Section) -> Double, right: Boolean) {
            val l0 = lat(s0); val l1 = lat(s1)
            val inward = if (right) -1.0 else 1.0
            val rel = a0 - from
            if (((rel / 4.0).roundToInt() * 4.0 - rel).let { abs(it) < 0.5 }) {
                post(s0.at(0.0, l0, 0.34), s0, 0.06, 0.42, M_STEEL)
                if (((rel / 16.0).roundToInt() * 16.0 - rel).let { abs(it) < 0.5 }) {
                    val rc = s0.at(0.0, l0 + inward * 0.16, 0.9)
                    solid.box(rc, s0.t * 0.05, s0.r * 0.012, P(0.0, 0.0, 0.07), M_REFLECTOR)
                }
            }
            val zs = doubleArrayOf(0.45, 0.54, 0.63, 0.72, 0.81)
            val off = doubleArrayOf(0.09, 0.15, 0.08, 0.15, 0.09)
            for (k in 0 until 4) {
                val p00 = s0.at(0.0, l0 + inward * off[k], zs[k]); val p10 = s1.at(0.0, l1 + inward * off[k], zs[k])
                val p11 = s1.at(0.0, l1 + inward * off[k + 1], zs[k + 1]); val p01 = s0.at(0.0, l0 + inward * off[k + 1], zs[k + 1])
                if (right) solid.quad(p10, p00, p01, p11, M_STEEL, u(a0), 0.0, u(a1), 1.0) else solid.quad(p00, p10, p11, p01, M_STEEL, u(a0), 0.0, u(a1), 1.0)
            }
        }

        /** 교량 상판 옆면·박스거더·콘크리트 난간(+금속 난간). */
        private fun deck(s0: Section, s1: Section, a0: Double, a1: Double) {
            val slab = 0.45
            val eL0 = s0.shL - 0.7; val eL1 = s1.shL - 0.7; val eR0 = s0.shR + 0.7; val eR1 = s1.shR + 0.7
            solid.quad(s0.at(0.0, eR0, -slab), s1.at(0.0, eR1, -slab), s1.at(0.0, eR1, 0.0), s0.at(0.0, eR0, 0.0), M_CONCRETE, u(a0), 0.0, u(a1), 1.0)
            solid.quad(s1.at(0.0, eL1, -slab), s0.at(0.0, eL0, -slab), s0.at(0.0, eL0, 0.0), s1.at(0.0, eL1, 0.0), M_CONCRETE, u(a0), 0.0, u(a1), 1.0)
            solid.quadN(s0.at(0.0, eL0, -slab), s0.at(0.0, eR0, -slab), s1.at(0.0, eR1, -slab), s1.at(0.0, eL1, -slab), P(0.0, 0.0, -1.0), M_GIRDER)
            girder(s0, s1, { s -> s.medC + 0.5 }, { s -> s.shR + 0.2 }, a0, a1)
            if (!s1.single) girder(s0, s1, { s -> s.shL - 0.2 }, { s -> s.medC - 0.5 }, a0, a1)
            parapet(s0, s1, a0, a1, { s -> s.shR + 0.45 })
            if (!s1.single) parapet(s0, s1, a0, a1, { s -> s.shL - 0.45 })
        }

        private fun girder(s0: Section, s1: Section, l: (Section) -> Double, r: (Section) -> Double, a0: Double, a1: Double) {
            val top = -0.45; val bot = -2.9; val inset = 1.4
            val l0 = l(s0); val r0 = r(s0); val l1 = l(s1); val r1 = r(s1)
            solid.quad(s0.at(0.0, r0, top), s1.at(0.0, r1, top), s1.at(0.0, r1 - inset, bot), s0.at(0.0, r0 - inset, bot), M_GIRDER, u(a0), 0.0, u(a1), 1.0)
            solid.quad(s1.at(0.0, l1, top), s0.at(0.0, l0, top), s0.at(0.0, l0 + inset, bot), s1.at(0.0, l1 + inset, bot), M_GIRDER, u(a0), 0.0, u(a1), 1.0)
            solid.quadN(s0.at(0.0, l0 + inset, bot), s0.at(0.0, r0 - inset, bot), s1.at(0.0, r1 - inset, bot), s1.at(0.0, l1 + inset, bot), P(0.0, 0.0, -1.0), M_GIRDER)
        }

        private fun parapet(s0: Section, s1: Section, a0: Double, a1: Double, lat: (Section) -> Double) {
            val h = 1.0; val w = 0.42
            val l0 = lat(s0); val l1 = lat(s1)
            val c = (s0.at(0.0, l0, h / 2) + s1.at(0.0, l1, h / 2)) * 0.5
            val et = (s1.at(0.0, l1, 0.0) - s0.at(0.0, l0, 0.0)) * 0.5
            val er = s0.r * (w / 2)
            solid.box(c, et, er, P(0.0, 0.0, h / 2), M_CONCRETE)
            solid.box(c + P(0.0, 0.0, h / 2 + 0.28), et, s0.r * 0.05, P(0.0, 0.0, 0.05), M_STEEL)
            if ((((a0 - from) / 4.0).roundToInt() * 4.0 - (a0 - from)).let { abs(it) < 0.3 }) {
                post(s0.at(0.0, l0, h + 0.12), s0, 0.03, 0.14, M_STEEL)
            }
        }

        /** 교각: 코핑(캡) + 팔각 기둥을 계곡 바닥(또는 강바닥) 실제 높이까지. 차도마다 하나. */
        private fun pier(along: Double) {
            val sec = section(along)
            val capTop = -2.9
            for (centre in if (sec.single) doubleArrayOf((sec.medC + sec.shR) / 2) else doubleArrayOf((sec.medC + sec.shR) / 2, (sec.shL + sec.medC) / 2)) {
                val halfW = (if (centre > sec.medC) sec.shR - sec.medC else sec.medC - sec.shL) / 2 - 0.9
                val cap = sec.at(0.0, centre, capTop - 0.75)
                solid.box(cap, sec.t * 1.3, sec.r * halfW, P(0.0, 0.0, 0.75), M_CONCRETE, bottom = true)
                val base = (corridor?.natural(along, centre) ?: -10.0) - 1.5 - sec.p.z  // 노면 기준 상대 높이
                val top = capTop - 1.5
                if (base >= top) continue
                val n = 8; val rad = 1.5
                for (k in 0 until n) {
                    val a0 = 2 * PI * k / n; val a1 = 2 * PI * (k + 1) / n
                    val d0 = sec.t * (cos(a0) * rad) + sec.r * (sin(a0) * rad)
                    val d1 = sec.t * (cos(a1) * rad) + sec.r * (sin(a1) * rad)
                    val c0 = sec.at(0.0, centre, 0.0)
                    solid.quad(c0 + d0 + P(0.0, 0.0, base), c0 + d1 + P(0.0, 0.0, base), c0 + d1 + P(0.0, 0.0, top), c0 + d0 + P(0.0, 0.0, top), M_CONCRETE, 0.0, base, 1.0, top)
                }
            }
        }

        // ---------- 먼 산 능선 ----------
        /**
         * 지형 자료(좌우 1.2 km) 너머의 산: 실제 DEM 지평선(route.horizon)을 차 둘레 먼 고리에 세운다.
         * 차에서 본 능선 각도가 실제와 같고, 거리에 따른 대기 원근(안개)으로 겹겹이 옅어진다. 그림만이고 차광 계산과 무관.
         */
        private fun ridges() {
            val hz = route.mountainHorizon ?: return
            val c = path.pose(carM)
            val bottom = c.z - 160.0
            for ((ring, rg) in listOf(2600.0 to 1.0, 4600.0 to 0.82).withIndex()) {
                val (r, gain) = rg
                val n = 360
                val pts = Array(n + 1) { i ->
                    val az = i * 360.0 / n
                    val rad = Math.toRadians(az)
                    // 먼 고리는 실제 지평선보다 조금 낮게: 가까운 고리 뒤로 한 겹 더 보이는 능선
                    val el = (hz.elevationDeg(carM, az) * gain + 0.25 * (Noise.fbm(az * 0.21 + r, r * 0.001) - 0.5)).coerceAtLeast(0.35)
                    val top = c.z + r * Math.tan(Math.toRadians(el))
                    doubleArrayOf(c.x + r * Math.sin(rad), c.y + r * Math.cos(rad), top, az)
                }
                for (i in 0 until n) {
                    val a = pts[i]; val b = pts[i + 1]
                    val ta = P(a[0], a[1], a[2]); val tb = P(b[0], b[1], b[2])
                    val ba = P(a[0], a[1], bottom); val bb = P(b[0], b[1], bottom)
                    // 차 쪽을 보는 비탈 (위로 기울여 햇빛을 받게)
                    fun nrm(q: DoubleArray) = P(-(q[0] - c.x) / r * 0.55, -(q[1] - c.y) / r * 0.55, 0.83).unit()
                    val na = nrm(a); val nb = nrm(b)
                    val ua = a[3] * r / 57.3; val ub = b[3] * r / 57.3
                    // uv: (고리 0 가까운·1 먼, 높이 0 바닥·1 능선)
                    solid.quadV(ba, na, ring.toDouble(), 0.0, bb, nb, ring.toDouble(), 0.0, tb, nb, ring.toDouble(), 1.0, ta, na, ring.toDouble(), 1.0, M_RIDGE)
                }
            }
        }

        // ---------- 숲 (산지) ----------
        private fun forest() {
            // 내비 지도 경로(서울 도심)는 산림을 깔지 않는다: 도시 자료에서 '도시 아님'으로 잡힌 하천변도 숲이 아니다
            if (corridor == null || (map != null && !mountain)) return
            val k = IntArray(1)
            // 나무 자리는 경로 위 고정 격자(덩어리 시작점과 무관)에서 정한다: 덩어리를 새로 만들어도 같은 나무가 같은 자리에 남는다.
            // 도로 가까이(좌우 170 m)는 촘촘히, 바깥은 성기게. 차 근처만 십자 카드 3장, 나머지는 빌보드 1장
            val carA = from + WorldChunk.BEHIND_M
            for ((stepA, stepL, lMin, lMax) in listOf(doubleArrayOf(12.0, 10.0, 0.0, 170.0), doubleArrayOf(20.0, 16.0, 170.0, 380.0)).map { it.toList() }) {
                var a = ceil((from + 40) / stepA) * stepA
                while (a < to - 20) {
                    val sec = section(a)
                    if (!sec.urban) {
                        for (side in intArrayOf(-1, 1)) {
                            var lo = lMin
                            while (lo < lMax) {
                                val l = side * (lo + stepL / 2)
                                val h1 = Noise.hash(a.toInt() * 7 + 1, l.toInt() * 13 + 3)
                                val h2 = Noise.hash(a.toInt() * 5 + 11, l.toInt() * 17 + 7)
                                val aa = a + (h1 - 0.5) * stepA * 0.9
                                val ll = l + (h2 - 0.5) * stepL * 0.9
                                if (style == 7) { lo = lMax; continue }  // H: 나무 없이 맨 지형
                                if (style >= 3 && lMin >= 170.0) { lo += stepL; continue }  // 숲 지붕 시안: 먼 숲은 땅 무늬로
                                val density = when (style) {
                                    1, 2, 4, 5, 6 -> 0.80 + 0.12 * Noise.value(aa / 90, ll / 90)
                                    8 -> 0.12 + 0.10 * Noise.value(aa / 90, ll / 90)  // I: 도로 가까이 드문드문
                                    else -> 0.42 + 0.20 * Noise.value(aa / 90, ll / 90)  // 바깥 지도(도로·지형)가 잘 보이게 나무는 성기게
                                }
                                if (Noise.hash(aa.toInt(), ll.toInt() * 3) < density) {
                                    val z = ground(aa, ll, sec, k)
                                    val outside = ll > sec.shR + 12 || ll < sec.shL - 12
                                    if (k[0] == M_GROUND && outside) {
                                        val height = 9.0 + 7.0 * Noise.hash(aa.toInt() * 3, ll.toInt() * 5)
                                        val crossed = aa - carA > -150 && aa - carA < 450 && abs(ll) < 70
                                        val conifer = style !in setOf(2, 4, 5, 6) || Noise.hash(aa.toInt() * 11, ll.toInt() * 7) < 0.55
                                        tree(sec.at(aa - a, ll, z - 0.2), height, if (!conifer) T_BROAD else if (TREE_SPECIES && h2 < 0.6) T_PINE else T_LARCH, crossed = crossed, variant = h1)
                                    }
                                }
                                lo += stepL
                            }
                        }
                    }
                    a += stepA
                }
            }
        }

        /** 도시 구간 가로수(활엽수): 도로 가장자리 바깥 보도 위에 약 12 m 간격 (위치는 꾸밈). */
        private fun streetTrees() {
            if (route.scenery == null) return
            val k = IntArray(1)
            var a = ceil((from + 20) / 24.0) * 24.0  // 고정 격자: 덩어리를 새로 만들어도 같은 자리
            while (a < to - 20) {
                val sec = section(a)
                if (sec.urban && !bridge(a) && !inJunction(a, 10.0) && !inJunctionLines(a, 8.0) && !nearDemoHill(a, 120.0)) {
                    val rel = a - from - WorldChunk.BEHIND_M
                    for (side in intArrayOf(-1, 1)) {
                        val l = if (side > 0) sec.shR + 3.4 else sec.shL - 3.4
                        val hh = Noise.hash(a.toInt() * 3 + side, 17)
                        if (hh > 0.6) continue  // 빠진 자리가 많다: 지도가 잘 보이게 나무는 적게
                        val z = ground(a, l, sec, k)
                        if (k[0] == M_WATER) continue
                        val height = 7.0 + 3.5 * Noise.hash(a.toInt() * 11 + side, 5)
                        val pick = Noise.hash(a.toInt() * 7 + side, 29)
                        // 서울 가로수: 은행나무가 가장 많고 느티나무·플라타너스가 뒤를 잇는다
                        val sp = if (!TREE_SPECIES) T_BROAD else if (pick < 0.4) T_GINKGO else if (pick < 0.7) T_ZELKOVA else T_BROAD
                        tree(sec.at(0.0, l, z - 0.1), height, sp, crossed = rel > -60 && rel < 220, variant = hh / 0.6)
                    }
                }
                a += 24.0
            }
        }

        /** 공원 나무 (꾸밈): OSM 녹지 안에만, 40 m 격자에 드문드문. 도로에서 15 m 이상 떨어진 곳. */
        private fun parkTrees() {
            val m = map ?: return
            val k = IntArray(1)
            var a = floor(from / 40.0) * 40.0 + 20.0
            while (a < to - 20) {
                if (a > from + 20 && !nearDemoHill(a, 200.0)) {
                    val sec = secAt(a)
                    val rel = a - from - WorldChunk.BEHIND_M
                    var l = -300.0
                    while (l <= 300.0) {
                        val h = Noise.hash(a.toInt() * 13 + 5, l.toInt() * 7 + 1)
                        val aa = a + (Noise.hash(a.toInt(), l.toInt() + 9) - 0.5) * 30
                        val ll = l + (h - 0.5) * 30
                        if (h < 0.45 && (ll > sec.shR + 15 || ll < sec.shL - 15) && m.greenAt(aa, ll)) {
                            // 평면 격자 땅: 실제 그 자리의 땅 높이 (헤어핀에서 다른 구간 위로 뜨거나 그 도로 위에 서지 않게)
                            val wg = if (worldGrid) sec.at(aa - a, ll, 0.0).let { q -> worldGround(q.x, q.y, k) } else null
                            if (worldGrid && (wg == null || wg[1] < 15.0)) { l += 40.0; continue }
                            val z = wg?.let { it[0] - sec.p.z } ?: ground(aa, ll, sec, k)
                            if (k[0] == M_GROUND) {
                                val height = 7.0 + 5.0 * Noise.hash(aa.toInt() * 3, ll.toInt())
                                val pick = Noise.hash(aa.toInt() * 13, ll.toInt() * 7 + 5)
                                val sp = when {
                                    h < 0.08 -> if (TREE_SPECIES) T_PINE else T_LARCH
                                    !TREE_SPECIES -> T_BROAD
                                    pick < 0.45 -> T_ZELKOVA
                                    pick < 0.65 -> T_GINKGO
                                    else -> T_BROAD
                                }
                                tree(sec.at(aa - a, ll, z - 0.15), height, sp, crossed = rel > -80 && rel < 260 && abs(ll) < 90, variant = h * 2)
                            }
                        }
                        l += 40.0
                    }
                }
                a += 40.0
            }
        }

        /** 나무 카드. 빌보드(재질 16)는 꼭짓점 셰이더가 카메라 쪽으로 펼친다. 가까우면 고정 십자 카드 3장(재질 17). */
        private fun tree(base: P, h: Double, species: Int, crossed: Boolean, variant: Double) {
            val v4 = (variant * 4).toInt().coerceIn(0, 3)
            val v2 = (variant * 2).toInt().coerceIn(0, 1)
            // 아틀라스 칸 (FoliageAtlas): 행 0 낙엽송, 1 활엽수, 2 느티나무(0~1열)·은행나무(2~3열), 3 소나무
            val (row, col) = when (species) {
                T_LARCH -> 0 to v4; T_BROAD -> 1 to v4; T_ZELKOVA -> 2 to v2; T_GINKGO -> 2 to 2 + v2; else -> 3 to v4
            }
            val u0 = col * 0.25; val u1 = u0 + 0.25
            val vTop = row * 0.25; val vBot = vTop + 0.25
            val w = h * when (species) { T_LARCH -> 0.5; T_ZELKOVA -> 0.85; T_GINKGO -> 0.5; T_PINE -> 0.65; else -> 0.6 }
            val frac = (variant * 0.4).coerceIn(0.0, 0.39)
            if (!crossed) {
                val m = M_TREE_BILL + frac
                val n0 = P(-w / 2, 0.0, 0.0); val n1 = P(w / 2, 0.0, 0.0); val n2 = P(w / 2, h, 0.0); val n3 = P(-w / 2, h, 0.0)
                trees.vertex(base, n0, u0, vBot, 0); fixMat(m)
                trees.vertex(base, n1, u1, vBot, 0); fixMat(m)
                trees.vertex(base, n2, u1, vTop, 0); fixMat(m)
                trees.vertex(base, n0, u0, vBot, 0); fixMat(m)
                trees.vertex(base, n2, u1, vTop, 0); fixMat(m)
                trees.vertex(base, n3, u0, vTop, 0); fixMat(m)
            } else {
                val m = M_TREE_FIXED + frac
                for (kk in 0 until 3) {
                    val ang = kk * PI / 3 + variant
                    val d = P(cos(ang) * w / 2, sin(ang) * w / 2, 0.0)
                    val up = P(0.0, 0.0, h)
                    trees.vertex(base - d, P.UP, u0, vBot, 0); fixMat(m)
                    trees.vertex(base + d, P.UP, u1, vBot, 0); fixMat(m)
                    trees.vertex(base + d + up, P.UP, u1, vTop, 0); fixMat(m)
                    trees.vertex(base - d, P.UP, u0, vBot, 0); fixMat(m)
                    trees.vertex(base + d + up, P.UP, u1, vTop, 0); fixMat(m)
                    trees.vertex(base - d + up, P.UP, u0, vTop, 0); fixMat(m)
                }
            }
        }

        /** 마지막 꼭짓점의 재질을 소수점 포함 값으로 (나무 색 변화·건물 벽색). */
        private fun fixMat(m: Double) { trees.data[trees.size - 1] = m.toFloat() }

        // ---------- 건물 (국토부 실제 위치) ----------
        private fun buildings() {
            val src = route.buildings ?: return
            val k = IntArray(1)
            var n = 0
            src.forEachBetween(from, to) { b ->
                if (n < 320 && abs(b.lateralM) < 520) {
                    val sec = section(b.alongM)
                    val z = ground(b.alongM, b.lateralM, sec, k)
                    if (k[0] != M_WATER) {
                        facadeBox(sec, b.alongM, b.lateralM, max(b.lengthM, 6.0), max(b.widthM, 6.0), b.heightM, z - 0.5, Noise.hash(b.alongM.toInt(), (b.lateralM * 3).toInt()))
                        n++
                    }
                }
            }
        }

        /** 창문 무늬용 uv(가로 m, 높이 m)를 가진 건물 상자. 벽 색은 재질 소수점에 담는다. */
        private fun facadeBox(sec: Section, along: Double, lateral: Double, len: Double, wid: Double, h: Double, z0: Double, seed: Double) {
            val m = M_BUILDING + seed * 0.4
            val c = sec.at(0.0, lateral, 0.0)
            val et = sec.t * (len / 2); val er = sec.r * (wid / 2)
            val z1 = z0 + h + 0.5
            fun face(a: P, b: P, nrm: P, width: Double) {
                val off = seed * 37.0
                val lo = a + P(0.0, 0.0, z0); val ro = b + P(0.0, 0.0, z0)
                val lt = a + P(0.0, 0.0, z1); val rt = b + P(0.0, 0.0, z1)
                solid.vertex(lo, nrm, off, 0.0, 0); fixSolid(m)
                solid.vertex(ro, nrm, off + width, 0.0, 0); fixSolid(m)
                solid.vertex(rt, nrm, off + width, z1 - z0, 0); fixSolid(m)
                solid.vertex(lo, nrm, off, 0.0, 0); fixSolid(m)
                solid.vertex(rt, nrm, off + width, z1 - z0, 0); fixSolid(m)
                solid.vertex(lt, nrm, off, z1 - z0, 0); fixSolid(m)
            }
            val p00 = c - et - er; val p10 = c + et - er; val p11 = c + et + er; val p01 = c - et + er
            face(p00, p10, -sec.r, len)   // 왼쪽 면 (도로 쪽일 수 있음)
            face(p11, p01, sec.r, len)
            face(p10, p11, sec.t, wid)
            face(p01, p00, -sec.t, wid)
            solid.quadN(p00 + P(0.0, 0.0, z1), p10 + P(0.0, 0.0, z1), p11 + P(0.0, 0.0, z1), p01 + P(0.0, 0.0, z1), P.UP, M_ROOF, 0.0, 0.0, len, wid)
        }

        private fun fixSolid(m: Double) { solid.data[solid.size - 1] = m.toFloat() }

        // ---------- 주변 도로 (OSM 실제 선형: 램프·교차 다리·옆 도로·자전거길·철도) ----------
        private fun otherRoads() {
            val m = map ?: return
            for (r in m.roads) {
                if (r.aMax < from || r.aMin > to) continue
                if (demoHills && route.tunnels.any { r.aMax > it.start - 300 && r.aMin < it.endInclusive + 300 }) continue
                // 램프(link)는 실제 높이(층) 정보가 없어 분기점마다 같은 높이로 겹쳐 엉킨다: 그리지 않는다
                if (r.kind == NavMap.Kind.LINK) continue
                // 그림자를 만드는 것만 남긴다: 우리 도로 위를 가로지르는 다리·고가. 땅 위 도로·나란한 도로·반대 차도는 그리지 않는다.
                // 도심 경로만 예외: 반대 방향 차도와 교차로의 큰 길(간선·보조간선)을 땅 위에 그린다 (안 그리면 대로 절반이 비어 보인다)
                val ground = !r.bridge
                if (ground && !(CITY_GROUND_ROADS && m.city && (r.kind == NavMap.Kind.ARTERIAL || r.kind == NavMap.Kind.LOCAL))) continue
                val n = r.pts.size / 2
                val A = DoubleArray(n) { r.pts[2 * it].toDouble() }
                val L = DoubleArray(n) { r.pts[2 * it + 1].toDouble() }
                // 길이 (펴진 좌표 근사)
                val s = DoubleArray(n)
                for (i in 1 until n) s[i] = s[i - 1] + kotlin.math.hypot(A[i] - A[i - 1], L[i] - L[i - 1])
                val total = s[n - 1]
                val inChunk = BooleanArray(n) { A[it] > from + 1 && A[it] < to - 1 && (!ground || abs(L[it]) < 150.0) }
                // 곧게 편 좌표에서 이웃 점이 40 m 넘게 떨어지면(굽은 길 안쪽 먼 곳에서 투영이 튀는 곳) 거기서 끊는다
                for (i in 1 until n) if (kotlin.math.hypot(A[i] - A[i - 1], L[i] - L[i - 1]) > 40.0) { inChunk[i - 1] = false; inChunk[i] = false }
                val z = DoubleArray(n)
                val g = DoubleArray(n)
                val hide = BooleanArray(n)
                val lift = when (r.kind) { NavMap.Kind.MAJOR -> 0.16; NavMap.Kind.LINK -> 0.15; NavMap.Kind.ARTERIAL -> 0.13
                    NavMap.Kind.LOCAL -> 0.11; NavMap.Kind.STREET -> 0.09; NavMap.Kind.CYCLE -> 0.07; NavMap.Kind.RAIL -> 0.12 }
                for (i in 0 until n) {
                    if (!inChunk[i]) continue
                    val sec = secAt(A[i])
                    g[i] = groundAbs(A[i], L[i])
                    var zz = g[i] + lift
                    if (r.bridge) zz = max(zz, max(naturalAbs(A[i], L[i]), 0.0) + max(1, r.layer) * 7.0)
                    // 다리로 이어지는 땅 도로: 다리 끝에서 140 m 동안 오르막
                    // 땅 위 도로(도심 경로)는 땅에 붙인다: 다리 끝에 이어진다고 들어 올리면 우리 도로 위를 덮는다
                    if (!ground && r.z0 > 0) zz = max(zz, g[i] + r.z0 * (1 - s[i] / 140.0))
                    if (!ground && r.z1 > 0) zz = max(zz, g[i] + r.z1 * (1 - (total - s[i]) / 140.0))
                    val overUs = L[i] > sec.shL - 4 && L[i] < sec.shR + 4
                    if (overUs && r.bridge) zz = max(zz, sec.p.z + 6.5)
                    // 우리 차도 위를 덮는 땅 높이 부분(램프가 갈라지는 곳 등)은 그리지 않는다
                    if (L[i] + r.widthM / 2 > sec.shL && L[i] - r.widthM / 2 < sec.shR && zz < sec.p.z + 4.0) hide[i] = true  // 우리 노면과 실제로 겹칠 때만
                    // 도심: 우리 대로와 나란히 달리는 땅 도로(반대 차도·옆 차로 조각)는 단면이 이미 그렸으니 숨긴다
                    if (ground && m.city && xjs.isNotEmpty() && onJunction(xy(A[i], L[i], 0.0), 1.0)) hide[i] = true  // 교차로 면·갈래가 대신 그린다
                    if (ground && m.city) {
                        val j0 = (i - 1).coerceAtLeast(0); val j1 = (i + 1).coerceAtMost(n - 1)
                        val ds = s[j1] - s[j0]
                        val parallel = ds > 0.1 && abs(A[j1] - A[j0]) / ds > 0.85
                        if (parallel && L[i] > sec.shL - 14.0 && L[i] < sec.shR + 14.0) hide[i] = true
                    }
                    z[i] = zz
                }
                run {
                    var left = false; var right = false
                    for (i in 0 until n) if (inChunk[i]) { val sec = secAt(A[i]); if (L[i] < sec.shL) left = true; if (L[i] > sec.shR) right = true }
                    if (!ground && !(left && right)) continue
                }
                if (ground) { for (i in 0 until n) if (inChunk[i]) z[i] = g[i] + 0.06 } else {
                // 오르내림을 부드럽게 (최대 1:14)
                for (i in 1 until n) if (inChunk[i] && inChunk[i - 1]) z[i] = max(z[i], z[i - 1] - (s[i] - s[i - 1]) / 14.0)
                for (i in n - 2 downTo 0) if (inChunk[i] && inChunk[i + 1]) z[i] = max(z[i], z[i + 1] - (s[i + 1] - s[i]) / 14.0)
                }
                var i0 = 0
                while (i0 < n) {
                    while (i0 < n && (!inChunk[i0] || hide[i0])) i0++
                    var i1 = i0
                    while (i1 + 1 < n && inChunk[i1 + 1] && !hide[i1 + 1]) i1++
                    // 잘리고 남은 짧은 토막(40 m 미만)은 떠 있는 상자처럼 보여 그리지 않는다
                    if (i1 > i0 && s[i1] - s[i0] >= 40.0) ribbon(r, A, L, s, z, g, i0, i1, if (ground) solid else over)
                    i0 = i1 + 1
                }
            }
        }

        /** 도로 한 가닥을 [i0]..[i1] 꼭짓점으로 띠 모양으로: 노면·차선, 높으면 상판·난간·교각 또는 옹벽. */
        private fun ribbon(r: NavMap.Road, A: DoubleArray, L: DoubleArray, s: DoubleArray, z: DoubleArray, g: DoubleArray, i0: Int, i1: Int, mesh: WorldMesh) {
            val cnt = i1 - i0 + 1
            val pts = Array(cnt) { xy(A[i0 + it], L[i0 + it], z[i0 + it]) }
            // 조각 끝을 반 폭만큼 늘려 이웃 조각과 겹치게 한다 (이음새·꺾인 곳의 틈 메우기)
            if (cnt >= 2) {
                val ext = min(r.widthM / 2, 1.5)
                val d0 = P(pts[0].x - pts[1].x, pts[0].y - pts[1].y, 0.0).unit()
                val d1 = P(pts[cnt - 1].x - pts[cnt - 2].x, pts[cnt - 1].y - pts[cnt - 2].y, 0.0).unit()
                pts[0] = pts[0] + d0 * ext
                pts[cnt - 1] = pts[cnt - 1] + d1 * ext
            }
            val rights = Array(cnt) {
                val a = pts[(it - 1).coerceAtLeast(0)]; val b = pts[(it + 1).coerceAtMost(cnt - 1)]
                val d = P(b.x - a.x, b.y - a.y, 0.0).unit()
                P(d.y, -d.x, 0.0)
            }
            val half = r.widthM / 2
            val surf = when (r.kind) { NavMap.Kind.CYCLE -> M_CYCLE; NavMap.Kind.RAIL -> M_RAIL; else -> M_ASPHALT }
            val up = P.UP
            for (k in 0 until cnt - 1) {
                val a = pts[k]; val b = pts[k + 1]; val ra = rights[k]; val rb = rights[k + 1]
                val ua = s[i0 + k]; val ub = s[i0 + k + 1]
                mesh.quadV(a - ra * half, up, ua, 0.0, b - rb * half, up, ub, 0.0, b + rb * half, up, ub, r.widthM, a + ra * half, up, ua, r.widthM, surf)
            }
            fun stripe(off: Double, w: Double, mat: Int, on: Double = 0.0, offLen: Double = 0.0) {
                val zl = 0.012
                for (k in 0 until cnt - 1) {
                    val sa = s[i0 + k]; val sb = s[i0 + k + 1]
                    if (sb - sa < 1e-3) continue
                    fun at(t: Double, side: Double): P {
                        val p = pts[k] * (1 - t) + pts[k + 1] * t
                        val rr = (rights[k] * (1 - t) + rights[k + 1] * t)
                        return p + rr * (off + side) + P(0.0, 0.0, zl)
                    }
                    if (on <= 0.0) {
                        mesh.quadN(at(0.0, -w / 2), at(1.0, -w / 2), at(1.0, w / 2), at(0.0, w / 2), up, mat)
                    } else {
                        val period = on + offLen
                        var d0 = floor(sa / period) * period
                        while (d0 < sb) {
                            val x0 = max(d0, sa); val x1 = min(d0 + on, sb)
                            if (x1 > x0) {
                                val t0 = (x0 - sa) / (sb - sa); val t1 = (x1 - sa) / (sb - sa)
                                mesh.quadN(at(t0, -w / 2), at(t1, -w / 2), at(t1, w / 2), at(t0, w / 2), up, mat)
                            }
                            d0 += period
                        }
                    }
                }
            }
            when (r.kind) {
                NavMap.Kind.RAIL -> {
                    // 침목 바닥 위 레일 두 줄씩 (선로 수 = 폭 / 4.5)
                    val tracks = max(1, (r.widthM / 4.5).roundToInt())
                    for (t in 0 until tracks) {
                        val c = -half + 4.5 * (t + 0.5)
                        for (side in doubleArrayOf(-0.75, 0.75)) stripe(c + side, 0.09, M_STEEL)
                    }
                }
                NavMap.Kind.CYCLE -> stripe(0.0, 0.12, M_YELLOW, 3.0, 3.0)
                else -> {
                    val dashOn = if (r.kind == NavMap.Kind.MAJOR || r.kind == NavMap.Kind.LINK) 8.0 else 3.0
                    val dashOff = if (r.kind == NavMap.Kind.MAJOR || r.kind == NavMap.Kind.LINK) 12.0 else 5.0
                    if (r.kind != NavMap.Kind.STREET) {
                        stripe(-half + 0.35, 0.15, M_WHITE); stripe(half - 0.35, 0.15, M_WHITE)
                    }
                    val usable = r.widthM - (if (r.kind == NavMap.Kind.MAJOR || r.kind == NavMap.Kind.LINK) 2.0 else 0.6)
                    if (r.oneway) {
                        val lw = usable / max(1, r.lanes)
                        for (q in 1 until r.lanes) stripe(-usable / 2 + q * lw, 0.13, M_WHITE, dashOn, dashOff)
                    } else {
                        stripe(-0.12, 0.11, M_YELLOW); stripe(0.12, 0.11, M_YELLOW)
                        val per = max(1, r.lanes / 2)
                        val lw = usable / 2 / per
                        for (q in 1 until per) { stripe(q * lw, 0.13, M_WHITE, dashOn, dashOff); stripe(-q * lw, 0.13, M_WHITE, dashOn, dashOff) }
                    }
                }
            }
            // 높이 떠 있는 부분: 다리는 상판·거더·교각, 오르막 땅 도로는 옹벽
            var nextPier = floor(s[i0] / 38.0) * 38.0 + 38.0
            for (k in 0 until cnt - 1) {
                val ia = i0 + k; val ib = ia + 1
                val hA = z[ia] - g[ia]; val hB = z[ib] - g[ib]
                if (max(hA, hB) < 0.8) continue
                val a = pts[k]; val b = pts[k + 1]; val ra = rights[k]; val rb = rights[k + 1]
                val ea = half + 0.5; val eb = half + 0.5
                run {  // 높이 떠 있으면 모두 다리처럼: 상판·난간·교각 (옹벽은 우리 도로를 가로막을 수 있어 쓰지 않는다)
                    val slab = 1.4
                    for (side in doubleArrayOf(-1.0, 1.0)) {
                        val pa = a + ra * (side * ea); val pb = b + rb * (side * eb)
                        mesh.quad(pa - P(0.0, 0.0, slab), pb - P(0.0, 0.0, slab), pb, pa, M_CONCRETE, s[ia], 0.0, s[ib], 1.0)
                        // 난간 (콘크리트 + 금속)
                        val wa = pa - ra * (side * 0.25); val wb = pb - rb * (side * 0.25)
                        mesh.quad(wa, wb, wb + P(0.0, 0.0, 1.0), wa + P(0.0, 0.0, 1.0), M_CONCRETE, s[ia], 0.0, s[ib], 1.0)
                        mesh.quad(wa + P(0.0, 0.0, 1.25), wb + P(0.0, 0.0, 1.25), wb + P(0.0, 0.0, 1.32), wa + P(0.0, 0.0, 1.32), M_STEEL)
                    }
                    mesh.quadN(a - ra * ea - P(0.0, 0.0, slab), b - rb * eb - P(0.0, 0.0, slab), b + rb * eb - P(0.0, 0.0, slab), a + ra * ea - P(0.0, 0.0, slab), P(0.0, 0.0, -1.0), M_GIRDER)
                    while (nextPier <= s[ib]) {
                        val t = ((nextPier - s[ia]) / max(s[ib] - s[ia], 1e-3)).coerceIn(0.0, 1.0)
                        val aa = A[ia] * (1 - t) + A[ib] * t; val ll = L[ia] * (1 - t) + L[ib] * t
                        val sec = secAt(aa)
                        val top = z[ia] * (1 - t) + z[ib] * t - slab
                        val base = g[ia] * (1 - t) + g[ib] * t - 1.0
                        val onUs = ll > sec.shL - 2.5 && ll < sec.shR + 2.5
                        if (!onUs && top - base > 1.5) {
                            val c = a * (1 - t) + b * t
                            val rr = (ra * (1 - t) + rb * t).unit()
                            val tt = P(-rr.y, rr.x, 0.0)
                            val pierHalf = min(half * 0.6, 4.5)
                            val cz = (top + base) / 2
                            mesh.box(P(c.x, c.y, top - 0.6), tt * 1.0, rr * (half + 0.2), P(0.0, 0.0, 0.6), M_CONCRETE, bottom = true)
                            for (side in if (half > 6) doubleArrayOf(-pierHalf, pierHalf) else doubleArrayOf(0.0)) {
                                val pc = P(c.x, c.y, cz) + rr * side
                                mesh.box(pc, tt * 0.8, rr * 0.8, P(0.0, 0.0, (top - base) / 2 - 0.6), M_CONCRETE)
                            }
                        }
                        nextPier += 38.0
                    }
                }
            }
        }

        // ---------- 건물 (국토부 실제 윤곽·높이) ----------
        private fun footprints() {
            val m = map ?: return
            val carA = from + WorldChunk.BEHIND_M
            val pick = m.buildings.filter { b -> b.aMin > from + 2 && b.aMax < to - 2 && !nearDemoHill(b.aMin) && !nearDemoHill(b.aMax) && clearOfRoad(b) }
                .sortedBy { b -> abs((b.aMin + b.aMax) / 2 - carA) * 0.5 + abs(b.lMid) - b.heightM * 3 }
                .take(1500)
            for (b in pick) footprint(b)
        }

        /** 우리 차도(양옆 14 m 포함)에 걸치거나 너무 붙은 건물은 뺀다: 카메라가 건물 안으로 들어가지 않게. */
        private fun clearOfRoad(b: NavMap.Footprint): Boolean {
            var minL = Double.MAX_VALUE; var maxL = -Double.MAX_VALUE
            var i = 0
            // 교차로 면·새로 그린 갈래 위에 걸친 건물도 뺀다
            if (xjs.isNotEmpty()) {
                var k = 0
                while (k < b.pts.size) {
                    if (onJunction(xy(b.pts[k].toDouble(), b.pts[k + 1].toDouble(), 0.0), 5.0)) return false
                    k += 2
                }
                // 꼭짓점은 길 밖이어도 길을 가로질러 덮는 큰 건물: 새 갈래 가운데선이 건물 안을 지나면 뺀다
                val nv = b.pts.size / 2
                val rx = DoubleArray(nv); val ry = DoubleArray(nv)
                for (v in 0 until nv) { val q = xy(b.pts[2 * v].toDouble(), b.pts[2 * v + 1].toDouble(), 0.0); rx[v] = q.x; ry[v] = q.y }
                fun inside(x: Double, y: Double): Boolean {
                    var c = false; var pj = nv - 1
                    for (pi in 0 until nv) {
                        if ((ry[pi] > y) != (ry[pj] > y) && x < (rx[pj] - rx[pi]) * (y - ry[pi]) / (ry[pj] - ry[pi]) + rx[pi]) c = !c
                        pj = pi
                    }
                    return c
                }
                for (x in xjs) for (rd in listOf(x.a, x.b)) {
                    if (!rd.draw) continue
                    var d = 0.0
                    while (d <= rd.len) {
                        if (inside(rd.o.x + rd.d.x * d, rd.o.y + rd.d.y * d)) return false
                        d += 8.0
                    }
                }
            }
            while (i < b.pts.size) {
                val a = b.pts[i].toDouble(); val l = b.pts[i + 1].toDouble()
                val sec = secAt(a)
                val rel = when { l > sec.shR -> l - sec.shR; l < sec.shL -> l - sec.shL; else -> 0.0 }
                if (rel == 0.0 || abs(rel) < (if (sec.street) 4.0 else 14.0)) return false
                minL = min(minL, rel); maxL = max(maxL, rel)
                i += 2
            }
            return !(minL < 0 && maxL > 0)  // 도로를 가로질러 걸친 윤곽
        }

        private fun footprint(b: NavMap.Footprint) {
            val n = b.pts.size / 2
            if (n < 3) return
            var ring = Array(n) { xy(b.pts[2 * it].toDouble(), b.pts[2 * it + 1].toDouble(), 0.0) }
            var z0 = Double.MAX_VALUE
            for (i in 0 until n) z0 = min(z0, groundAbs(b.pts[2 * i].toDouble(), b.pts[2 * i + 1].toDouble()))
            z0 -= 0.6
            // 반시계(위에서 볼 때)로 맞춘다
            var area = 0.0
            for (i in 0 until n) { val p = ring[i]; val q = ring[(i + 1) % n]; area += p.x * q.y - q.x * p.y }
            if (area < 0) ring = ring.reversedArray()
            val h = b.heightM
            val z1 = z0 + h + 0.6
            val seed = Noise.hash((b.aMin * 7).toInt(), (b.lMid * 3).toInt())
            // 외관 7가지(셰이더): 0 벽돌 상가, 1 베이지 석재, 2 흰 아파트, 3 회색 사무동, 4 분홍 아파트, 5 푸른 유리, 6 은빛 유리.
            // 높이에 맞춰 고르고 소수부(= (스타일 + 색 차이) / 7 / 2.5)에 담는다.
            val s2 = Noise.hash((b.aMin * 13).toInt() + 7, (b.lMid * 5).toInt() + 3)
            val style = when {
                h > 60 -> if (seed < 0.45) 5 else if (seed < 0.8) 6 else 3
                h > 25 -> if (seed < 0.35) 2 else if (seed < 0.55) 4 else if (seed < 0.75) 3 else if (seed < 0.9) 1 else 5
                else -> if (seed < 0.35) 0 else if (seed < 0.65) 1 else if (seed < 0.8) 2 else if (seed < 0.9) 4 else 3
            }
            val mat = M_BUILDING + (style + 0.1 + 0.8 * s2) / 7.0 / 2.5
            var per = seed * 37.0
            for (i in 0 until n) {
                val p = ring[i]; val q = ring[(i + 1) % n]
                val ex = q.x - p.x; val ey = q.y - p.y
                val len = kotlin.math.hypot(ex, ey)
                if (len < 0.05) continue
                val nrm = P(ey / len, -ex / len, 0.0)
                val lo = P(p.x, p.y, z0); val ro = P(q.x, q.y, z0); val rt = P(q.x, q.y, z1); val lt = P(p.x, p.y, z1)
                solid.vertexF(lo, nrm, per, 0.0, mat); solid.vertexF(ro, nrm, per + len, 0.0, mat); solid.vertexF(rt, nrm, per + len, z1 - z0, mat)
                solid.vertexF(lo, nrm, per, 0.0, mat); solid.vertexF(rt, nrm, per + len, z1 - z0, mat); solid.vertexF(lt, nrm, per, z1 - z0, mat)
                per += len
            }
            // 지붕: 귀 자르기 삼각분할
            val idx = ArrayList<Int>(n).apply { for (i in 0 until n) add(i) }
            var guard = 0
            while (idx.size > 3 && guard++ < 400) {
                var cut = false
                for (k in idx.indices) {
                    val ia = idx[(k + idx.size - 1) % idx.size]; val ib = idx[k]; val ic = idx[(k + 1) % idx.size]
                    val a = ring[ia]; val bb = ring[ib]; val c = ring[ic]
                    val cr = (bb.x - a.x) * (c.y - a.y) - (bb.y - a.y) * (c.x - a.x)
                    if (cr <= 1e-9) continue
                    var inside = false
                    for (o in idx) {
                        if (o == ia || o == ib || o == ic) continue
                        val p = ring[o]
                        val d1 = (bb.x - a.x) * (p.y - a.y) - (bb.y - a.y) * (p.x - a.x)
                        val d2 = (c.x - bb.x) * (p.y - bb.y) - (c.y - bb.y) * (p.x - bb.x)
                        val d3 = (a.x - c.x) * (p.y - c.y) - (a.y - c.y) * (p.x - c.x)
                        if (d1 >= 0 && d2 >= 0 && d3 >= 0) { inside = true; break }
                    }
                    if (inside) continue
                    roofTri(a, bb, c, z1)
                    idx.removeAt(k); cut = true; break
                }
                if (!cut) break
            }
            if (idx.size == 3) roofTri(ring[idx[0]], ring[idx[1]], ring[idx[2]], z1)
        }

        private fun roofTri(a: P, b: P, c: P, z: Double) {
            solid.vertex(P(a.x, a.y, z), P.UP, a.x, a.y, M_ROOF)
            solid.vertex(P(b.x, b.y, z), P.UP, b.x, b.y, M_ROOF)
            solid.vertex(P(c.x, c.y, z), P.UP, c.x, c.y, M_ROOF)
        }

        // ---------- 지하차도 (경로 자료의 underpass/building 구간) ----------
        // 종합운동장 지하차도 실물(로드뷰) 기준: 올림픽대로 밑을 지나는 짧은 상자형. 우리는 한 차로 굴(높이 제한 4.2 m)을 지난다.
        // 도로 폭 전체를 덮는다: 바깥 양쪽은 짙은 흡음판 벽, 우리 굴 양옆은 기둥 줄이고 그 너머로 옆 굴이 보인다.
        // 천장은 어둡고 강철 보·줄 조명. 입구 위는 베이지 타일 벽면 + 난간, 양옆은 흰 옹벽(갓돌)이 입구에서 멀어질수록 낮아진다.
        private fun tunnelEdges(sec: Section): DoubleArray =
            doubleArrayOf(min(sec.shL - 0.8, sec.car - BORE_HALF), max(sec.shR + 0.8, sec.car + BORE_HALF))

        private fun tunnels() {
            for (t in bores) bore(t)
            for ((i, t) in route.tunnels.withIndex()) {
                if ((mountain || demoHills) && route.coverOf(i) == Route.Cover.TUNNEL) continue
                val a0 = max(t.start, from + 1); val a1 = min(t.endInclusive, to - 1)
                // 빨간 유도선: 입구 40 m 앞부터 출구 10 m 뒤까지
                run {
                    var a = max(t.start - 40.0, from + 1)
                    val end = min(t.endInclusive + 10.0, to - 1)
                    while (a < end) {
                        val b = min(a + 4.0, end)
                        val s0 = section(a); val s1 = section(b)
                        solid.quadN(s0.at(0.0, s0.car - 0.7, 0.035), s1.at(0.0, s1.car - 0.7, 0.035), s1.at(0.0, s1.car + 0.7, 0.035), s0.at(0.0, s0.car + 0.7, 0.035),
                            P.UP, M_CYCLE, u(a), 0.0, u(b), 1.4)
                        a = b
                    }
                }
                if (a1 > a0) {
                    val h = TUNNEL_H
                    var a = a0
                    var prev = section(a)
                    var k = 0
                    while (a < a1) {
                        val b = min(a + 3.0, a1)
                        val cur = section(b)
                        val e0 = tunnelEdges(prev); val e1 = tunnelEdges(cur)
                        val lw0 = e0[0]; val lw1 = e1[0]; val rw0 = e0[1]; val rw1 = e1[1]
                        // 바깥 흡음판 벽 (양쪽)
                        solid.quadN(prev.at(0.0, lw0, 0.0), cur.at(0.0, lw1, 0.0), cur.at(0.0, lw1, h), prev.at(0.0, lw0, h), prev.r, M_PANEL, a, 0.0, b, h)
                        solid.quadN(cur.at(0.0, rw1, 0.0), prev.at(0.0, rw0, 0.0), prev.at(0.0, rw0, h), cur.at(0.0, rw1, h), -prev.r, M_PANEL, b, 0.0, a, h)
                        // 벽 밑 연석 (흰 콘크리트 띠)
                        for (l in doubleArrayOf(lw0 + 0.25, rw0 - 0.25)) {
                            solid.box(prev.at(1.5, l, 0.18), prev.t * 1.5, prev.r * 0.25, P(0.0, 0.0, 0.18), M_WALL)
                        }
                        // 우리 굴 양옆 기둥 줄 (3 m 간격): 벽까지 여유가 있을 때만
                        val pcs = ArrayList<Double>()
                        val pr = prev.car + BORE_HALF + 0.3; val pl = prev.car - BORE_HALF - 0.3
                        if (rw0 - pr > 1.2) pcs.add(pr)
                        if (pl - lw0 > 1.2) pcs.add(pl)
                        for (pc in pcs) solid.box(prev.at(0.0, pc, h / 2), prev.t * 0.35, prev.r * 0.3, P(0.0, 0.0, h / 2), M_CONCRETE)
                        // 천장 (어두운 판) · 가로 강철 보 · 덮개 윗면
                        over.quadN(prev.at(0.0, lw0 - 0.5, h), cur.at(0.0, lw1 - 0.5, h), cur.at(0.0, rw1 + 0.5, h), prev.at(0.0, rw0 + 0.5, h), P(0.0, 0.0, -1.0), M_GIRDER)
                        over.box(prev.at(0.0, (lw0 + rw0) / 2, h - 0.22), prev.t * 0.15, prev.r * ((rw0 - lw0) / 2), P(0.0, 0.0, 0.22), M_STEEL, bottom = true)
                        over.quadN(prev.at(0.0, lw0 - 1.0, h + 1.2), prev.at(0.0, rw0 + 1.0, h + 1.2), cur.at(0.0, rw1 + 1.0, h + 1.2), cur.at(0.0, lw1 - 1.0, h + 1.2), P.UP, M_ROOF)
                        // 줄 조명: 벽 위와 기둥 줄 위, 2칸에 하나
                        if (k % 2 == 0) {
                            val ls = arrayListOf(lw0 + 0.3, rw0 - 0.3)
                            for (pc in pcs) ls.add(pc + if (pc > prev.car) -0.35 else 0.35)
                            for (l in ls) solid.box(prev.at(1.5, l, h - 0.35), prev.t * 0.7, prev.r * 0.1, P(0.0, 0.0, 0.05), M_REFLECTOR, bottom = true)
                        }
                        prev = cur; a = b; k++
                    }
                }
                // 입구: 베이지 타일 벽면 + 갓돌·난간 + 옹벽
                for ((edge, dir) in listOf(t.start to -1.0, t.endInclusive to 1.0)) {
                    if (edge < from + 2 || edge > to - 2) continue
                    val sec = section(edge)
                    val h = TUNNEL_H; val top = h + 2.6
                    val e = tunnelEdges(sec)
                    val lw = e[0] - 0.6; val rw = e[1] + 0.6
                    val out = sec.t * dir          // 입구 바깥쪽
                    fun pt(l: Double, z: Double, d: Double) = sec.at(0.0, l, z) + out * d
                    // 바깥면·안쪽면 (uv = 미터: 가로, 높이)
                    solid.quadN(pt(lw, h, 0.5), pt(rw, h, 0.5), pt(rw, top, 0.5), pt(lw, top, 0.5), out, M_TILE, lw, h, rw, top)
                    solid.quadN(pt(rw, h, -0.5), pt(lw, h, -0.5), pt(lw, top, -0.5), pt(rw, top, -0.5), -out, M_TILE, rw, h, lw, top)
                    solid.quadN(pt(lw, h, 0.5), pt(lw, h, -0.5), pt(rw, h, -0.5), pt(rw, h, 0.5), P(0.0, 0.0, -1.0), M_CONCRETE)
                    for (l in doubleArrayOf(lw, rw)) {
                        val n = if (l < sec.car) -sec.r else sec.r
                        solid.quadN(pt(l, h, -0.5), pt(l, h, 0.5), pt(l, top, 0.5), pt(l, top, -0.5), n, M_TILE, 0.0, h, 1.0, top)
                    }
                    // 갓돌: 벽면보다 조금 튀어나온 흰 띠 · 입구 윗변 테두리
                    solid.box(pt((lw + rw) / 2, top + 0.15, 0.0), out * 0.65, sec.r * ((rw - lw) / 2 + 0.1), P(0.0, 0.0, 0.15), M_WALL, bottom = true)
                    solid.box(pt((lw + rw) / 2, h + 0.2, 0.55), out * 0.08, sec.r * ((rw - lw) / 2), P(0.0, 0.0, 0.2), M_WALL)
                    // 난간: 1.8 m 간격 기둥 + 위·가운데 가로대
                    run {
                        val z0 = top + 0.3
                        var l = lw + 0.2
                        while (l <= rw - 0.2) {
                            solid.box(pt(l, z0 + 0.5, 0.35), out * 0.04, sec.r * 0.04, P(0.0, 0.0, 0.5), M_STEEL)
                            l += 1.8
                        }
                        for (zz in doubleArrayOf(z0 + 0.95, z0 + 0.5))
                            solid.box(pt((lw + rw) / 2, zz, 0.35), out * 0.035, sec.r * ((rw - lw) / 2 - 0.2), P(0.0, 0.0, 0.035), M_STEEL, bottom = true)
                    }
                    // 굴 사이 입구 기둥
                    for (pc in doubleArrayOf(sec.car + BORE_HALF + 0.3, sec.car - BORE_HALF - 0.3)) {
                        if (pc > e[0] + 1.2 && pc < e[1] - 1.2)
                            solid.box(pt(pc, h / 2, 0.0), sec.t * 0.5, sec.r * 0.35, P(0.0, 0.0, h / 2), M_CONCRETE)
                    }
                    // 옹벽: 입구에서 40 m 바깥까지 부드럽게 낮아진다 (흰 콘크리트, 두께 0.4 m, 위에 갓돌)
                    fun wallH(x: Double): Double {
                        val q = (1 - x / 40.0).coerceIn(0.0, 1.0)
                        return 0.9 + (top - 0.9) * q * q * (3 - 2 * q)
                    }
                    var d = 0.0
                    while (d < 40.0) {
                        val aa = edge + dir * d; val bb = edge + dir * (d + 4.0)
                        if (aa < from + 1 || aa > to - 1 || bb < from + 1 || bb > to - 1) break
                        val s0 = section(aa); val s1 = section(bb)
                        val z0 = wallH(d); val z1 = wallH(d + 4.0)
                        val f0 = tunnelEdges(s0); val f1 = tunnelEdges(s1)
                        for (side in intArrayOf(-1, 1)) {
                            val l0 = if (side > 0) f0[1] else f0[0]; val l1 = if (side > 0) f1[1] else f1[0]
                            val th = 0.4 * side      // 바깥쪽으로 두께
                            val lip = 0.08 * side
                            solid.quad(s0.at(0.0, l0, -0.2), s1.at(0.0, l1, -0.2), s1.at(0.0, l1, z1), s0.at(0.0, l0, z0), M_WALL, u(aa), 0.0, u(bb), 1.0)
                            solid.quad(s1.at(0.0, l1 + th, -0.2), s0.at(0.0, l0 + th, -0.2), s0.at(0.0, l0 + th, z0), s1.at(0.0, l1 + th, z1), M_WALL, u(bb), 0.0, u(aa), 1.0)
                            solid.quad(s0.at(0.0, l0 - lip, z0 + 0.12), s1.at(0.0, l1 - lip, z1 + 0.12), s1.at(0.0, l1 + th + lip, z1 + 0.12), s0.at(0.0, l0 + th + lip, z0 + 0.12), M_CONCRETE)
                            solid.quad(s0.at(0.0, l0 - lip, z0 - 0.02), s1.at(0.0, l1 - lip, z1 - 0.02), s1.at(0.0, l1 - lip, z1 + 0.12), s0.at(0.0, l0 - lip, z0 + 0.12), M_CONCRETE)
                        }
                        d += 4.0
                    }
                }
            }
        }

        // ---------- 산 터널: 아치형 라이닝·조명·입구 벽·흙 덮개 ----------
        /** 단면 점 (가로 m, 높이 m): 오른쪽 벽 바닥 → 아치 → 왼쪽 벽 바닥. [grow] 만큼 바깥으로. */
        private fun boreProfile(sec: Section, grow: Double): Array<DoubleArray> {
            val wl = sec.shL - 0.8 - grow; val wr = sec.shR + 0.8 + grow
            val cx = (wl + wr) / 2; val hw = (wr - wl) / 2
            val rise = BORE_CROWN + grow - BORE_WALL
            val pts = ArrayList<DoubleArray>()
            pts += doubleArrayOf(wr, 0.0)
            val n = 12
            for (k in 0..n) { val th = PI * k / n; pts += doubleArrayOf(cx + hw * cos(th), BORE_WALL + rise * sin(th)) }
            pts += doubleArrayOf(wl, 0.0)
            return pts.toTypedArray()
        }

        private fun bore(t: ClosedFloatingPointRange<Double>) {
            val a0 = max(t.start, from + 1); val a1 = min(t.endInclusive, to - 1)
            if (a1 <= a0) return
            var a = a0
            var prev = section(a)
            var pIn = boreProfile(prev, 0.0); var pOut = boreProfile(prev, BORE_SHELL)
            var nextLamp = floor(a0 / 8.0) * 8.0 + 8.0
            while (a < a1) {
                val b = min(a + 4.0, a1)
                val cur = section(b)
                val cIn = boreProfile(cur, 0.0); val cOut = boreProfile(cur, BORE_SHELL)
                for (k in 0 until pIn.size - 1) {
                    // 안쪽 라이닝: 곧은 벽은 그대로, 아치는 내비 시점에서 비쳐 보이게 머리 위 구조물로
                    val wall = k == 0 || k == pIn.size - 2
                    val mesh = if (wall) solid else over
                    val p0 = prev.at(0.0, pIn[k][0], pIn[k][1]); val p1 = prev.at(0.0, pIn[k + 1][0], pIn[k + 1][1])
                    val c0 = cur.at(0.0, cIn[k][0], cIn[k][1]); val c1 = cur.at(0.0, cIn[k + 1][0], cIn[k + 1][1])
                    mesh.quad(p0, c0, c1, p1, M_TUNNEL, u(a), pIn[k][1], u(b), pIn[k + 1][1])
                    // 바깥 흙 덮개 (위에서 보면 산 능선처럼 이어진다)
                    if (!wall) {
                        val q0 = prev.at(0.0, pOut[k][0], pOut[k][1]); val q1 = prev.at(0.0, pOut[k + 1][0], pOut[k + 1][1])
                        val d0 = cur.at(0.0, cOut[k][0], cOut[k][1]); val d1 = cur.at(0.0, cOut[k + 1][0], cOut[k + 1][1])
                        over.quad(q1, d1, d0, q0, M_GROUND, u(a), pOut[k][0], u(b), pOut[k + 1][0])
                    }
                }
                // 조명: 양쪽 어깨에 8 m마다 (고속도로 터널의 연속 조명 줄)
                while (nextLamp <= b) {
                    val sec = section(nextLamp)
                    val pr = boreProfile(sec, 0.0)
                    for (k in intArrayOf(4, pr.size - 5)) {
                        over.box(sec.at(0.0, pr[k][0], pr[k][1] - 0.12), sec.t * 1.3, sec.r * 0.18, P(0.0, 0.0, 0.07), M_REFLECTOR, bottom = true)
                    }
                    nextLamp += 8.0
                }
                prev = cur; pIn = cIn; pOut = cOut; a = b
            }
            // 입구 벽: 아치 구멍을 둔 콘크리트 면 (아치에서 바깥 직사각형까지 방사형 띠)
            for (edge in doubleArrayOf(t.start, t.endInclusive)) {
                if (edge <= from + 1 || edge >= to - 1) continue
                val sec = section(edge)
                val prof = boreProfile(sec, 0.0)
                val wl = prof.last()[0]; val wr = prof[0][0]
                val cx = (wl + wr) / 2
                val left = wl - 6.0; val right = wr + 6.0; val top = BORE_CROWN + BORE_SHELL + 2.6
                fun rim(p: DoubleArray): DoubleArray {
                    if (p[1] <= BORE_WALL + 1e-6) return doubleArrayOf(if (p[0] > cx) right else left, p[1])
                    val dx = p[0] - cx; val dz = p[1] - BORE_WALL
                    val sx = if (abs(dx) < 1e-6) Double.MAX_VALUE else ((if (dx > 0) right else left) - cx) / dx
                    val sz = (top - BORE_WALL) / dz
                    val k = min(sx, sz)
                    return doubleArrayOf(cx + dx * k, BORE_WALL + dz * k)
                }
                for (k in 0 until prof.size - 1) {
                    val i0 = prof[k]; val i1 = prof[k + 1]; val o0 = rim(i0); val o1 = rim(i1)
                    over.quad(sec.at(0.0, i0[0], i0[1]), sec.at(0.0, i1[0], i1[1]), sec.at(0.0, o1[0], o1[1]), sec.at(0.0, o0[0], o0[1]), M_CONCRETE,
                        i0[0], i0[1], o1[0], o1[1])
                    // 한쪽은 옆변, 한쪽은 윗변에 닿으면 그 사이 직사각형 모서리를 삼각형으로 채운다
                    val side0 = o0[1] < top - 1e-6; val side1 = o1[1] < top - 1e-6
                    if (side0 != side1) {
                        val corner = sec.at(0.0, if (side0) o0[0] else o1[0], top)
                        over.quad(sec.at(0.0, o0[0], o0[1]), sec.at(0.0, o1[0], o1[1]), corner, corner, M_CONCRETE)
                    }
                }
                // 위 처마 띠
                over.box(sec.at(0.0, cx, top + 0.3), sec.t * 0.7, sec.r * ((right - left) / 2 + 0.3), P(0.0, 0.0, 0.3), M_CONCRETE)
            }
        }

        // ---------- 떠 있는 이름표 (다리·도로·랜드마크 실제 이름, 내비처럼) ----------
        private fun labels() {
            val m = map ?: return
            val list = m.labels.filter { it.a > from + 5 && it.a < to - 5 && abs(it.l) < 1150 }.take(LABEL_SLOTS)
            if (list.isEmpty()) return
            val c = canvas()
            list.forEachIndexed { slot, lb ->
                val col = slot % 2; val row = slot / 2
                val x0 = col * 512f; val y0 = 1024f + row * 64f
                val (bw, uMax) = drawLabel(c, x0, y0, lb)
                val sec = secAt(lb.a)
                val base = when (lb.kind) {
                    NavMap.LabelKind.BRIDGE -> max(naturalAbs(lb.a, lb.l), 0.0) + lb.z + 3.0
                    NavMap.LabelKind.ROAD -> groundAbs(lb.a, lb.l) + 3.5
                    NavMap.LabelKind.LANDMARK -> groundAbs(lb.a, lb.l) + lb.z
                }.let { if (abs(lb.l - (sec.ourL + sec.ourR) / 2) < 12) max(it, sec.p.z + 9.0) else it }
                val p = xy(lb.a, lb.l, base)
                // 화면에서 크기가 거의 일정하게: 셰이더가 거리만큼 키운다. 여기 크기는 가까이서의 크기 (m)
                val hgt = 1.1; val wid = hgt * bw / 64.0
                val u0 = x0 / ATLAS_W.toDouble(); val u1 = (x0 + uMax) / ATLAS_W.toDouble()
                val v0 = y0 / ATLAS_H.toDouble(); val v1 = (y0 + 64f) / ATLAS_H.toDouble()
                val mat = M_LABEL.toDouble() + if (lb.kind == NavMap.LabelKind.LANDMARK) 0.2 else 0.0
                labels.vertexF(p, P(-wid / 2, 0.0, 0.0), u0, v1, mat)
                labels.vertexF(p, P(wid / 2, 0.0, 0.0), u1, v1, mat)
                labels.vertexF(p, P(wid / 2, hgt, 0.0), u1, v0, mat)
                labels.vertexF(p, P(-wid / 2, 0.0, 0.0), u0, v1, mat)
                labels.vertexF(p, P(wid / 2, hgt, 0.0), u1, v0, mat)
                labels.vertexF(p, P(-wid / 2, hgt, 0.0), u0, v0, mat)
            }
        }

        /** 이름표 한 칸(512×64)을 그린다. 반환: (그린 폭 px, u 끝 px). */
        private fun drawLabel(c: Canvas, x0: Float, y0: Float, lb: NavMap.Label): Pair<Double, Float> {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = 38f
            val icon = when (lb.kind) { NavMap.LabelKind.BRIDGE -> "⌒ "; NavMap.LabelKind.LANDMARK -> "◆ "; NavMap.LabelKind.ROAD -> "" }
            val text = icon + lb.text
            val tw = p.measureText(text).coerceAtMost(470f)
            val w = tw + 36f
            p.color = when (lb.kind) {
                NavMap.LabelKind.BRIDGE -> Color.rgb(0x1F, 0x4E, 0x9C)
                NavMap.LabelKind.LANDMARK -> Color.rgb(0x6A, 0x2C, 0x91)
                NavMap.LabelKind.ROAD -> Color.rgb(0x2B, 0x2F, 0x36)
            }
            c.drawRoundRect(RectF(x0 + 2f, y0 + 4f, x0 + w, y0 + 60f), 26f, 26f, p)
            p.color = Color.WHITE
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f
            c.drawRoundRect(RectF(x0 + 3.5f, y0 + 5.5f, x0 + w - 1.5f, y0 + 58.5f), 24f, 24f, p)
            p.style = Paint.Style.FILL
            c.save(); c.clipRect(x0, y0, x0 + 510f, y0 + 64f)
            c.drawText(text, x0 + 19f, y0 + 46f, p)
            c.restore()
            return (w + 2.0) to (w + 2f)
        }

        // ---------- 가로등 (OSM highway=street_lamp 실제 위치에만) ----------
        private fun lamps() {
            val data = roadside ?: return
            val k = IntArray(1)
            if (data.lamps.isEmpty() && map != null && !mountain) {
                // 실제 가로등 자료가 없는 서울 지도 경로: 꾸밈 가로등 (양쪽 40 m 간격, 서로 20 m 엇갈림). 밤에 길이 너무 어둡지 않게
                var a = kotlin.math.ceil((from + 12) / 20.0) * 20.0
                while (a < to - 12) {
                    val right = ((a / 20.0).roundToInt() % 2 == 0)
                    if (!bridge(a) && !inJunction(a, 12.0) && !inJunctionLines(a, 12.0) && !nearDemoHill(a, 15.0)) {
                        val sec = section(a)
                        val lat = if (right) sec.shR + 1.6 else sec.shL - 1.6
                        lamp(sec, lat, ground(a, lat, sec, k), if (right) -1 else 1, double = false)
                    }
                    a += 20.0
                }
                return
            }
            if (data.lamps.isEmpty() && map != null && mountain) {
                // 산악 경로 꾸밈 가로등 (실제 자료 없음): 고속도로는 중앙분리대 위 양팔 등 50 m 간격,
                // 왕복 2차로 옛길은 오른쪽 길가 외팔 등 35 m 간격. 터널 안·옛길 다리 위는 건너뛴다
                val step = if (local) 35.0 else 50.0
                var a = ceil((from + 12) / step) * step
                while (a < to - 12) {
                    val inBore = bores.any { a >= it.start - 25 && a <= it.endInclusive + 25 } ||
                        route.tunnels.any { a >= it.start - 25 && a <= it.endInclusive + 25 }
                    if (!inBore && !(local && bridge(a))) {
                        val sec = section(a)
                        if (local) {
                            val lat = sec.shR + 1.2
                            lamp(sec, lat, ground(a, lat, sec, k), -1, double = false)
                        } else {
                            lamp(sec, sec.medC, 0.0, 0, double = true)
                        }
                    }
                    a += step
                }
                return
            }
            for (l in data.lamps) {
                val a = l[0]; val lat = l[1]
                if (a < from + 10 || a > to - 10) continue
                val sec = section(a)
                val z = if (lat > sec.shR || lat < sec.shL) ground(a, lat, sec, k) else 0.0
                val onMedian = abs(lat - sec.medC) < 1.5
                lamp(sec, lat, z, if (onMedian) 0 else if (lat > 0) -1 else 1, double = onMedian)
            }
        }

        /** 한국식 휘어진 팔 가로등. [dir] 팔 방향(오른쪽 +1, 왼쪽 -1), 중앙분리대면 양팔. */
        private fun lamp(sec: Section, lat: Double, z: Double, dir: Int, double: Boolean) {
            val base = sec.at(0.0, lat, z)
            val h = 12.0
            val n = 8
            for (i in 0 until n) {
                val a0 = 2 * PI * i / n; val a1 = 2 * PI * (i + 1) / n
                fun ring(r: Double, zz: Double, a: Double) = base + P(cos(a) * r, sin(a) * r, zz)
                solid.quad(ring(0.16, 0.0, a0), ring(0.16, 0.0, a1), ring(0.08, h, a1), ring(0.08, h, a0), M_STEEL)
            }
            val arms = if (double) intArrayOf(-1, 1) else intArrayOf(dir)
            for (d in arms) {
                val pts = arrayOf(P(0.0, 0.0, h), P(0.0, 0.0, h + 0.6), P(0.0, 0.0, h + 1.1), P(0.0, 0.0, h + 1.35), P(0.0, 0.0, h + 1.45))
                val outs = doubleArrayOf(0.0, 0.5, 1.4, 2.3, 3.0)
                for (i in 0 until pts.size - 1) {
                    val p0 = base + sec.r * (outs[i] * d) + pts[i]
                    val p1 = base + sec.r * (outs[i + 1] * d) + pts[i + 1]
                    solid.box((p0 + p1) * 0.5, (p1 - p0) * 0.5, sec.t * 0.05, P(0.0, 0.0, 0.05), M_STEEL)
                }
                val head = base + sec.r * (3.35 * d) + P(0.0, 0.0, h + 1.4)
                solid.box(head, sec.r * 0.45, sec.t * 0.16, P(0.0, 0.0, 0.09), M_LAMP, bottom = true)
                lampHeads += head.x.toFloat(); lampHeads += head.y.toFloat(); lampHeads += head.z.toFloat()
            }
        }

        // ---------- 출구 표지 (OSM motorway_junction 이 있을 때만) ----------
        private fun exits() {
            val data = roadside ?: return
            val slots = ArrayList<Pair<Double, RoadsideData.Exit>>()
            for (e in data.exits) {
                for (ahead in doubleArrayOf(1000.0, 150.0)) {
                    val a = e.alongM - ahead
                    if (a > from + 20 && a < to - 20 && slots.size < 4) slots += a to e
                }
            }
            if (slots.isEmpty()) return
            val canvas = canvas()
            slots.forEachIndexed { i, (a, e) -> drawSign(canvas, i, e, (e.alongM - a)) }
            slots.forEachIndexed { i, (a, _) -> gantry(section(a), i) }
        }

        private fun drawSign(c: Canvas, slot: Int, e: RoadsideData.Exit, aheadM: Double) {
            val top = slot * 256f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = Color.rgb(0x0E, 0x7A, 0x3E)
            c.drawRoundRect(RectF(0f, top, 1024f, top + 256f), 14f, 14f, paint)
            paint.color = Color.WHITE; paint.style = Paint.Style.STROKE; paint.strokeWidth = 8f
            c.drawRoundRect(RectF(10f, top + 10f, 1014f, top + 246f), 10f, 10f, paint)
            paint.style = Paint.Style.FILL
            paint.typeface = Typeface.DEFAULT_BOLD
            // 행선지(OSM destination)가 있으면 크게, 분기점 이름은 아래에 작게
            val main = e.dest.ifEmpty { e.name.ifEmpty { "출구" } }
            val sub = if (e.dest.isNotEmpty()) e.name else e.nameEn.ifEmpty { e.destRef }
            paint.textSize = 92f
            while (paint.measureText(main) > 700f && paint.textSize > 50f) paint.textSize -= 4f
            c.drawText(main, 60f, top + 125f, paint)
            paint.textSize = 48f; paint.typeface = Typeface.DEFAULT
            if (sub.isNotEmpty()) c.drawText(sub, 64f, top + 200f, paint)
            paint.textSize = 88f; paint.typeface = Typeface.DEFAULT_BOLD
            val dist = if (aheadM >= 900) "${(aheadM / 1000).roundToInt()}km" else if (e.left) "↖" else "↗"
            paint.textAlign = Paint.Align.RIGHT
            c.drawText(dist, 960f, top + 160f, paint)
            paint.textAlign = Paint.Align.LEFT
            if (e.ref.isNotEmpty()) {
                paint.color = Color.WHITE
                c.drawRoundRect(RectF(760f, top + 26f, 960f, top + 92f), 12f, 12f, paint)
                paint.color = Color.rgb(0x0E, 0x7A, 0x3E); paint.textSize = 50f
                paint.textAlign = Paint.Align.CENTER
                c.drawText(e.ref, 860f, top + 76f, paint)
                paint.textAlign = Paint.Align.LEFT
            }
        }

        /** 문형 표지: 기둥 2개 + 트러스 보 + 표지판. 우리 차도 위에 걸친다. */
        private fun gantry(sec: Section, slot: Int) {
            // 철골은 G_STEEL(27): 카메라와 차 사이에 오면(방금 지나친 표지) 셰이더가 비운다
            val lR = sec.shR + 1.3
            val lL = sec.medC
            val h = 7.4
            for (l in doubleArrayOf(lR, lL)) solid.box(sec.at(0.0, l, h / 2), sec.t * 0.25, sec.r * 0.25, P(0.0, 0.0, h / 2), G_STEEL)
            val span = lR - lL
            val mid = (lR + lL) / 2
            for (zz in doubleArrayOf(6.2, 7.3)) solid.box(sec.at(0.0, mid, zz), sec.t * 0.07, sec.r * (span / 2), P(0.0, 0.0, 0.07), G_STEEL)
            for (zz in doubleArrayOf(6.2, 7.3)) for (dt in doubleArrayOf(-0.45, 0.45)) solid.box(sec.at(dt, mid, zz), sec.t * 0.05, sec.r * (span / 2), P(0.0, 0.0, 0.05), G_STEEL)
            var l = lL
            while (l < lR) {
                solid.box(sec.at(0.0, l, 6.75), sec.t * 0.04, sec.r * 0.04, P(0.0, 0.0, 0.55), G_STEEL)
                val d0 = sec.at(0.0, l, 6.2); val d1 = sec.at(0.0, min(l + 1.2, lR), 7.3)
                solid.box((d0 + d1) * 0.5, (d1 - d0) * 0.5, sec.t * 0.035, P(0.0, 0.0, 0.035), G_STEEL)
                l += 1.2
            }
            // 표지판 (6.4 x 2.8 m), 차가 오는 쪽(-t)을 본다. 운전자가 보기에 왼쪽(가로 -)이 u=0
            val cx = (sec.ourL + sec.ourR) / 2
            val zc = 7.0 + 0.6
            val w = 6.4; val hh = 2.8
            val back = sec.t * 0.5
            val a = sec.at(-0.52, cx - w / 2, zc - hh / 2); val b = sec.at(-0.52, cx + w / 2, zc - hh / 2)
            val c = sec.at(-0.52, cx + w / 2, zc + hh / 2); val d = sec.at(-0.52, cx - w / 2, zc + hh / 2)
            val v0 = slot * 256.0 / ATLAS_H; val v1 = v0 + 246.0 / ATLAS_H
            signs.quadV(a, -sec.t, 0.0, v1, b, -sec.t, 1.0, v1, c, -sec.t, 1.0, v0, d, -sec.t, 0.0, v0, M_SIGN)
            solid.quadN(a + back * 0.2, b + back * 0.2, c + back * 0.2, d + back * 0.2, sec.t, M_SIGNBACK)
        }
    }

    /** 도로를 곧게 편 좌표(앞뒤 along, 오른쪽 + lateral)에서 땅이 노면(다리·오르막 전)보다 높은 정도(m). */
    private interface TerrainSampler {
        fun natural(along: Double, lateral: Double): Double

        /** 도로에서 멀어질수록 잔 굴곡을 더한다. */
        fun detailed(along: Double, lateral: Double): Double {
            val base = natural(along, lateral)
            val dist = abs(lateral)
            val amp = (0.4 + 2.2 * ((dist - 25) / 140).coerceIn(0.0, 1.0)) * (1 + 0.02 * abs(base).coerceAtMost(60.0))
            return base + amp * Noise.fbm(along, lateral)
        }
    }

    /** 위경도 높이 격자: 그 자리의 실제 높이 - 그 줄의 도로 높이. 잔 굴곡 잡음은 실제 위치에 붙여 구간이 겹쳐도 같은 무늬. */
    private class HeightmapSampler(val h: Heightmap, val path: RoadPath) : TerrainSampler {
        private fun world(along: Double, lateral: Double): Pair<Double, Double> {
            val p = path.pose(along)
            return p.x + p.rx * lateral to p.y + p.ry * lateral
        }

        override fun natural(along: Double, lateral: Double): Double {
            val (x, y) = world(along, lateral)
            return h.heightM(path.latOf(y), path.lonOf(x)) - h.roadM(along)
        }

        override fun detailed(along: Double, lateral: Double): Double {
            val (x, y) = world(along, lateral)
            return detailedAt(x, y, along, abs(lateral))
        }

        /** 평면 위 (x, y) 의 높이 - [along] 지점 도로 높이, 잔 굴곡 포함. [dist] 는 도로에서의 거리. */
        fun detailedAt(x: Double, y: Double, along: Double, dist: Double): Double {
            val base = h.heightM(path.latOf(y), path.lonOf(x)) - h.roadM(along)
            val amp = (0.4 + 2.2 * ((dist - 25) / 140).coerceIn(0.0, 1.0)) * (1 + 0.02 * abs(base).coerceAtMost(60.0))
            // 덩어리마다 원점이 달라도 같은 자리 같은 잡음: 위경도를 미터로
            val gx = path.lonOf(x) * 88000.0; val gy = path.latOf(y) * 111320.0
            return base + amp * Noise.fbm(gx % 100000.0, gy % 100000.0)
        }
    }

    /** corridor 60 m 격자를 bicubic(Catmull-Rom)으로 보간하고, 도로에서 멀어질수록 잔 굴곡을 더한다. */
    private class CorridorSampler(val c: Corridor, fromM: Double, toM: Double) : TerrainSampler {
        val step = c.stepM
        val latStep = 2 * c.lateralM / (c.cols - 1)
        val r0 = (floor(fromM / step).toInt() - 2).coerceAtLeast(0)
        val r1 = (floor(toM / step).toInt() + 3).coerceAtMost(c.rows - 1)
        val vals = Array(r1 - r0 + 1) { r -> DoubleArray(c.cols) { col -> c.heightM((r0 + r) * step, -c.lateralM + col * latStep) } }

        private fun v(r: Int, col: Int) = vals[(r - r0).coerceIn(0, vals.size - 1)][col.coerceIn(0, c.cols - 1)]

        private fun cr(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double =
            0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t)

        override fun natural(along: Double, lateral: Double): Double {
            val fr = along / step; val fc = (lateral + c.lateralM) / latStep
            val r = floor(fr).toInt(); val col = floor(fc).toInt()
            val tr = fr - r; val tc = fc - col
            val rows = DoubleArray(4) { i -> cr(v(r - 1 + i, col - 1), v(r - 1 + i, col), v(r - 1 + i, col + 1), v(r - 1 + i, col + 2), tc) }
            return cr(rows[0], rows[1], rows[2], rows[3], tr)
        }

    }
}

/** 결정적 잡음 (위치가 같으면 같은 값). */
internal object Noise {
    fun hash(i: Int, j: Int): Double {
        var h = i * 374761393 + j * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0x7fffffff) / 2147483647.0
    }

    fun value(x: Double, y: Double): Double {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val tx = x - xi; val ty = y - yi
        val sx = tx * tx * (3 - 2 * tx); val sy = ty * ty * (3 - 2 * ty)
        val a = hash(xi, yi); val b = hash(xi + 1, yi); val c = hash(xi, yi + 1); val d = hash(xi + 1, yi + 1)
        return (a + (b - a) * sx) * (1 - sy) + (c + (d - c) * sx) * sy
    }

    /** -0.5..0.5 근처. */
    fun fbm(x: Double, y: Double): Double =
        (value(x / 47, y / 47) - 0.5) + 0.45 * (value(x / 19 + 7, y / 19 + 3) - 0.5) + 0.2 * (value(x / 8 + 2, y / 8 + 9) - 0.5)
}
