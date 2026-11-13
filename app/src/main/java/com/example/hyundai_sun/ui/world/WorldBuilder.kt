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
    const val M_LEAF = 8; const val M_TRUNK = 9; const val M_REFLECTOR = 10; const val M_SIGN = 11
    const val M_BUILDING = 12; const val M_GIRDER = 13; const val M_LAMP = 14; const val M_SIGNBACK = 15
    const val M_TREE_BILL = 16; const val M_TREE_FIXED = 17; const val M_WATER = 18; const val M_ROOF = 19; const val M_PAVEMENT = 20
    const val M_LABEL = 21; const val M_CYCLE = 22; const val M_RAIL = 23; const val M_TUNNEL = 24
    /** 먼 산 능선 (조명 없이 대기 원근 색만). */
    const val M_RIDGE = 25

    /** 표지 아틀라스: 위 절반은 문형 표지 4칸(1024×256), 아래 절반은 이름표 2열×16줄(512×64). */
    const val ATLAS_W = 1024; const val ATLAS_H = 2048
    private const val LABEL_SLOTS = 32

    // 한국 고속도로 규격 (m)
    private const val LANE = 3.6
    private const val SHOULDER_OUT = 1.0  // 실제 3 m 이지만 화면에서 차로 하나처럼 보여 안쪽(중앙분리대 쪽)과 같게 맞춘다
    private const val SHOULDER_IN = 1.0
    private const val MEDIAN_HALF = 0.35
    private const val DEFAULT_LANES = 3
    private const val DEFAULT_OPP_LANES = 2
    /** 도로 가장자리 바깥 평탄한 노견·배수로 폭. 이 너머부터 비탈이 시작된다. */
    private const val VERGE = 2.5
    /** 산 터널 단면: 벽 높이, 아치 꼭대기 높이, 라이닝·흙 덮개 두께 (m). */
    private const val BORE_WALL = 4.2
    private const val BORE_CROWN = 7.6
    private const val BORE_SHELL = 0.9

    /** 강 수면 높이 (지형 기준 높이, 땅 위 도로 = 0). 올림픽대로는 한강 수면보다 5 m 안팎 높다. */
    private const val WATER_LEVEL = -4.6

    /** 한 지점의 단면: 위치·방향과 좌우 가장자리 (오른쪽 + 미터). 차는 이 방향 차도 가운데(0)를 달린다. */
    class Section(val p: RoadPath.Pose, val lanes: Double, val oppLanes: Double, val urban: Boolean, val local: Boolean = false) {
        /** 우리 차도 가운데 (경로선 기준 오른쪽 +). 내비 지도 경로에서 실제 차도 위치로 옮긴다. */
        val c0 = p.off
        val ourL = c0 - lanes * LANE / 2
        val ourR = c0 + lanes * LANE / 2
        // 왕복 2차로 지방도: 갓길이 좁고 중앙분리대 없이 가운데 선을 맞댄다
        private val shoulder = if (local) 0.7 else SHOULDER_OUT
        private val inner = if (local) 0.0 else SHOULDER_IN
        private val median = if (local) 0.0 else MEDIAN_HALF
        val shR = ourR + shoulder
        val medC = ourL - inner - median
        val oppR = medC - median - inner
        val oppL = oppR - oppLanes * LANE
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
        val path = RoadPath.build(route, from, to, map?.let { m -> { a: Double -> m.elevationAt(a) } }, map?.let { m -> { a: Double -> m.offsetAt(a) } },
            smoothSamples = if (map?.mountain == true && map.local != true) 17 else 6,
            drive = { a ->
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
        return WorldChunk(distanceM, from, to, path, b.solid.trim(), b.trees.trim(), b.signs.trim(), b.labels.trim(), b.atlas, b.over.trim(), tunnelGeometry = map != null, routeLengthM = route.lengthM, bores = b.bores, style = style, worldUv = route.heightmap != null)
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
        val map = roadside?.map
        // 위경도 높이 격자가 있으면(굽은 고갯길) 그것을: 어느 도로 구간에서 봐도 같은 산 높이
        private val corridor: TerrainSampler? = route.heightmap?.let { HeightmapSampler(it, path) }
            ?: route.corridor?.let { CorridorSampler(it, from, to) }
        /** 산악 고속도로(navmap --terrain): 숲, 실제 높이 다리, 산 터널. */
        private val mountain = map?.mountain == true
        private val local = map?.local == true
        /** 산 터널 구간 (지하차도·건물 통과로는 예전처럼 상자형). */
        val bores: List<ClosedFloatingPointRange<Double>> = if (!mountain) emptyList()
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
        fun naturalAbs(a: Double, l: Double): Double = corridor?.natural(a, l) ?: 0.0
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

        private fun lanesRaw(a: Double) = roadside?.lanesAt(a) ?: if (local) 1 else DEFAULT_LANES
        private fun oppRaw(a: Double) = if (map != null) (if (local) lanesRaw(a) else 0) else roadside?.oppositeLanesAt(a) ?: DEFAULT_OPP_LANES  // 내비 지도: 반대 차도는 OSM 실제 선형으로 따로 그린다
        private fun smooth(a: Double, f: (Double) -> Int): Double {
            var s = 0.0
            for (k in -3..3) s += f(a + k * 20.0)
            return s / 7
        }

        // 산악 고속도로는 시가지 꾸밈(회색 포장 땅·보도·가로수·콘크리트 방호벽)을 쓰지 않는다: 시가지 판정이 읍·면 중심 반경이라
        // 대관령 고원(횡계) 같은 들판까지 도시로 잡혀 휑한 회색 땅이 된다. 건물은 실제 윤곽대로 그대로 선다
        private fun urbanAt(a: Double) = if (mountain && !local) false else route.scenery?.at(a)?.urban ?: false

        fun section(along: Double) = Section(path.pose(along), smooth(along, ::lanesRaw), smooth(along, ::oppRaw), urbanAt(along), local)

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
            val e = sec.p.z  // 노면이 다리·오르막으로 올라간 높이: 지형은 그만큼 상대적으로 낮다
            if (inBore(along)) {
                // 산 터널: 도로 위는 터널 덮개 높이, 옆은 덮개에서 실제 산 높이로 이어진다 (산을 깎지 않는다)
                kindOut?.set(0, M_GROUND)
                val top = BORE_CROWN + BORE_SHELL
                if (s <= 0.0) return top
                val nat = (corridor?.detailed(along, lateral) ?: top) - e
                return nat.coerceIn(top - 0.6 * s, top + 1.3 * s)
            }
            if (wet) {
                kindOut?.set(0, M_WATER)
                // 수면은 평평하게 (지형 자료의 강 높이는 울퉁불퉁하다)
                return WATER_LEVEL - e
            }
            // 도시는 땅이 평평하다: 굴곡 잡음을 거의 넣지 않는다 (도로·공원·건물이 땅에 묻히거나 뜨지 않게)
            // 지형 자료(DSM)는 도시에서 건물 높이까지 들어 있어 아파트 단지가 언덕·절벽처럼 솟는다: 도시는 거의 평평하게,
            // 멀리(350 m 밖)만 완만히 오르게 제한한다
            val natural = (if (sec.urban) corridor?.let {
                val limit = min(2.5 + max(0.0, s - 350.0) * 0.2, max(0.0, s - VERGE) * 0.25)
                min(it.natural(along, lateral), limit) + 0.12 * Noise.fbm(along, lateral)
            } else corridor?.detailed(along, lateral)) ?: 0.0
            val naturalRel = natural - e
            return groundRel(along, lateral, s, naturalRel, sec, kindOut)
        }

        private fun groundRel(along: Double, lateral: Double, s: Double, natural: Double, sec: Section, kindOut: IntArray?): Double {
            if (bridge(along)) {
                kindOut?.set(0, M_GROUND)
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
                // 암반이 드러난 곳은 비탈 아래쪽만: 그 위는 풀·나무가 덮은 비탈 (넓은 회색 판이 생기지 않게)
                natural > hmax && !sec.urban -> { kindOut?.set(0, if (hmax < (if (sec.local) 3.0 else 6.0)) M_CUT else M_GROUND); hmax + rough * min(1.0, hmax / 4) }
                natural > hmax -> { kindOut?.set(0, M_GROUND); natural }
                natural < hmin && sec.urban -> { kindOut?.set(0, M_CONCRETE); natural }  // 도시 고가 옆: 옹벽처럼
                natural < hmin -> { kindOut?.set(0, M_FILL); hmin }
                else -> { kindOut?.set(0, M_GROUND); natural }
            }
        }

        fun buildAll() {
            terrain()
            road()
            structures()
            forest()
            if (mountain) ridges()
            streetTrees()
            parkTrees()
            if (map != null) { otherRoads(); footprints(); tunnels() } else buildings()
            lamps()
            exits()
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
            val offs = if (map != null) doubleArrayOf(0.0, 2.5, 4.5, 7.0, 10.0, 14.0, 19.0, 25.0, 32.0, 40.0, 50.0, 62.0, 76.0, 92.0, 110.0, 130.0, 152.0,
                178.0, 208.0, 242.0, 280.0, 325.0, 375.0, 430.0, 490.0, 560.0, 640.0, 730.0, 830.0, 940.0, 1060.0, 1180.0)
            else doubleArrayOf(0.0, 2.5, 4.5, 7.0, 10.0, 14.0, 19.0, 25.0, 32.0, 42.0, 54.0, 70.0, 90.0, 115.0, 145.0, 180.0, 220.0, 270.0,
                330.0, 400.0, 480.0, 570.0, 670.0, 780.0, 900.0, 1030.0, 1180.0)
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
                for (c in 0 until cols) {
                    val l = lat[i][c]
                    val z = ground(alongs[i], l, sec, k)
                    pos[i][c] = sec.at(0.0, l, z)
                    kind[i][c] = k[0]
                    if (map != null && sec.urban && k[0] == M_GROUND && !map.greenAt(alongs[i], l) && !riverside(alongs[i], l, sec)) paved[i][c] = 1.0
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
                if (inBore(midA)) {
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
                    fun v(ii: Int, jj: Int, p: P, nn: P) = solid.vertexF(p, nn, u(alongs[ii]), lat[ii][jj], M_GROUND + 0.38 * paved[ii][jj])
                    v(i, j, a00, n00); v(i + 1, j, a10, n10); v(i + 1, j + 1, a11, n11)
                    v(i, j, a00, n00); v(i + 1, j + 1, a11, n11); v(i, j + 1, a01, n01)
                } else solid.quadV(a00, n00, u(alongs[i]), lat[i][j], a10, n10, u(alongs[i + 1]), lat[i + 1][j],
                    a11, n11, u(alongs[i + 1]), lat[i + 1][j + 1], a01, n01, u(alongs[i]), lat[i][j + 1], m)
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
                // 우리 차도: 중앙분리대 ~ 바깥 갓길 (uv: along, 왼쪽 차로선 기준 가로)
                solid.quadV(prev.at(0.0, prev.medC + MEDIAN_HALF, z), up, u(st[i - 1]), prev.medC + MEDIAN_HALF - prev.ourL,
                    cur.at(0.0, cur.medC + MEDIAN_HALF, z), up, u(st[i]), cur.medC + MEDIAN_HALF - cur.ourL,
                    cur.at(0.0, cur.shR + 0.25, z), up, u(st[i]), cur.shR + 0.25 - cur.ourL,
                    prev.at(0.0, prev.shR + 0.25, z), up, u(st[i - 1]), prev.shR + 0.25 - prev.ourL, M_ASPHALT)
                // 반대 차도
                if (!cur.single) solid.quadV(prev.at(0.0, prev.shL - 0.25, z), up, u(st[i - 1]), prev.shL - 0.25 - prev.oppL,
                    cur.at(0.0, cur.shL - 0.25, z), up, u(st[i]), cur.shL - 0.25 - cur.oppL,
                    cur.at(0.0, cur.medC - MEDIAN_HALF, z), up, u(st[i]), cur.medC - MEDIAN_HALF - cur.oppL,
                    prev.at(0.0, prev.medC - MEDIAN_HALF, z), up, u(st[i - 1]), prev.medC - MEDIAN_HALF - prev.oppL, M_ASPHALT)
                // 실선: 바깥 흰선, 안쪽(중앙분리대 쪽) 노란선
                line(prev, cur, st[i - 1], st[i], { s -> s.ourR + 0.10 }, 0.15, M_WHITE)
                line(prev, cur, st[i - 1], st[i], { s -> s.ourL - 0.10 }, 0.15, M_YELLOW)
                if (!cur.single) {
                    line(prev, cur, st[i - 1], st[i], { s -> s.oppL - 0.10 }, 0.15, M_WHITE)
                    line(prev, cur, st[i - 1], st[i], { s -> s.oppR + 0.10 }, 0.15, M_YELLOW)
                }
                prev = cur
            }
            // 점선 차선: 8 m 칠하고 12 m 띄움
            var a = floor(from / 20.0) * 20.0
            while (a < to) {
                val a0 = max(a, from); val a1 = min(a + 8.0, to)
                if (a1 > a0 + 0.5) {
                    val s0 = section(a0); val s1 = section(a1)
                    val n = s0.lanes.roundToInt(); val no = s0.oppLanes.roundToInt()
                    for (kLane in 1 until n) line(s0, s1, a0, a1, { s -> s.ourL + kLane * LANE }, 0.15, M_WHITE)
                    for (kLane in 1 until no) line(s0, s1, a0, a1, { s -> s.oppL + kLane * LANE }, 0.15, M_WHITE)
                }
                a += 20.0
            }
        }

        private fun line(s0: Section, s1: Section, a0: Double, a1: Double, lat: (Section) -> Double, w: Double, m: Int) {
            val z = 0.008
            val l0 = lat(s0); val l1 = lat(s1)
            solid.quadN(s0.at(0.0, l0 - w / 2, z), s1.at(0.0, l1 - w / 2, z), s1.at(0.0, l1 + w / 2, z), s0.at(0.0, l0 + w / 2, z), P.UP, m, u(a0), 0.0, u(a1), 1.0)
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
                // 뉴저지형 중앙분리대 (높이 1.27 m). 왕복 지방도는 없다
                if (!local) njBarrier(prev, cur, a0, a1, { s -> s.medC }, 1.27, M_CONCRETE)
                if (!onBridge) {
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
                                        tree(sec.at(aa - a, ll, z - 0.2), height, conifer = conifer, crossed = crossed, variant = h1)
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
                if (sec.urban && !bridge(a)) {
                    val rel = a - from - WorldChunk.BEHIND_M
                    for (side in intArrayOf(-1, 1)) {
                        val l = if (side > 0) sec.shR + 3.4 else sec.shL - 3.4
                        val hh = Noise.hash(a.toInt() * 3 + side, 17)
                        if (hh > 0.6) continue  // 빠진 자리가 많다: 지도가 잘 보이게 나무는 적게
                        val z = ground(a, l, sec, k)
                        if (k[0] == M_WATER) continue
                        val height = 7.0 + 3.5 * Noise.hash(a.toInt() * 11 + side, 5)
                        tree(sec.at(0.0, l, z - 0.1), height, conifer = false, crossed = rel > -60 && rel < 220, variant = hh)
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
                if (a > from + 20) {
                    val sec = secAt(a)
                    val rel = a - from - WorldChunk.BEHIND_M
                    var l = -300.0
                    while (l <= 300.0) {
                        val h = Noise.hash(a.toInt() * 13 + 5, l.toInt() * 7 + 1)
                        val aa = a + (Noise.hash(a.toInt(), l.toInt() + 9) - 0.5) * 30
                        val ll = l + (h - 0.5) * 30
                        if (h < 0.45 && (ll > sec.shR + 15 || ll < sec.shL - 15) && m.greenAt(aa, ll)) {
                            val z = ground(aa, ll, sec, k)
                            if (k[0] == M_GROUND) {
                                val height = 7.0 + 5.0 * Noise.hash(aa.toInt() * 3, ll.toInt())
                                tree(sec.at(aa - a, ll, z - 0.15), height, conifer = h < 0.08, crossed = rel > -80 && rel < 260 && abs(ll) < 90, variant = h * 2)
                            }
                        }
                        l += 40.0
                    }
                }
                a += 40.0
            }
        }

        /** 나무 카드. 빌보드(재질 16)는 꼭짓점 셰이더가 카메라 쪽으로 펼친다. 가까우면 고정 십자 카드 3장(재질 17). */
        private fun tree(base: P, h: Double, conifer: Boolean, crossed: Boolean, variant: Double) {
            val col = (variant * 4).toInt().coerceIn(0, 3)
            val row = if (conifer) 0 else 1
            val u0 = col * 0.25; val u1 = u0 + 0.25
            val vTop = row * 0.5; val vBot = vTop + 0.5
            val w = h * (if (conifer) 0.5 else 0.6)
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
                // 램프(link)는 실제 높이(층) 정보가 없어 분기점마다 같은 높이로 겹쳐 엉킨다: 그리지 않는다
                if (r.kind == NavMap.Kind.LINK) continue
                // 그림자를 만드는 것만 남긴다: 우리 도로 위를 가로지르는 다리·고가. 땅 위 도로·나란한 도로·반대 차도는 그리지 않는다
                if (!r.bridge) continue
                val n = r.pts.size / 2
                val A = DoubleArray(n) { r.pts[2 * it].toDouble() }
                val L = DoubleArray(n) { r.pts[2 * it + 1].toDouble() }
                // 길이 (펴진 좌표 근사)
                val s = DoubleArray(n)
                for (i in 1 until n) s[i] = s[i - 1] + kotlin.math.hypot(A[i] - A[i - 1], L[i] - L[i - 1])
                val total = s[n - 1]
                val inChunk = BooleanArray(n) { A[it] > from + 1 && A[it] < to - 1 }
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
                    if (r.z0 > 0) zz = max(zz, g[i] + r.z0 * (1 - s[i] / 140.0))
                    if (r.z1 > 0) zz = max(zz, g[i] + r.z1 * (1 - (total - s[i]) / 140.0))
                    val overUs = L[i] > sec.shL - 4 && L[i] < sec.shR + 4
                    if (overUs && r.bridge) zz = max(zz, sec.p.z + 6.5)
                    // 우리 차도 위를 덮는 땅 높이 부분(램프가 갈라지는 곳 등)은 그리지 않는다
                    if (L[i] > sec.shL - 0.6 - r.widthM / 2 && L[i] < sec.shR + 0.6 + r.widthM / 2 && zz < sec.p.z + 4.0) hide[i] = true
                    z[i] = zz
                }
                run {
                    var left = false; var right = false
                    for (i in 0 until n) if (inChunk[i]) { val sec = secAt(A[i]); if (L[i] < sec.shL) left = true; if (L[i] > sec.shR) right = true }
                    if (!(left && right)) continue
                }
                // 오르내림을 부드럽게 (최대 1:14)
                for (i in 1 until n) if (inChunk[i] && inChunk[i - 1]) z[i] = max(z[i], z[i - 1] - (s[i] - s[i - 1]) / 14.0)
                for (i in n - 2 downTo 0) if (inChunk[i] && inChunk[i + 1]) z[i] = max(z[i], z[i + 1] - (s[i + 1] - s[i]) / 14.0)
                var i0 = 0
                while (i0 < n) {
                    while (i0 < n && (!inChunk[i0] || hide[i0])) i0++
                    var i1 = i0
                    while (i1 + 1 < n && inChunk[i1 + 1] && !hide[i1 + 1]) i1++
                    // 잘리고 남은 짧은 토막(40 m 미만)은 떠 있는 상자처럼 보여 그리지 않는다
                    if (i1 > i0 && s[i1] - s[i0] >= 40.0) ribbon(r, A, L, s, z, g, i0, i1)
                    i0 = i1 + 1
                }
            }
        }

        /** 도로 한 가닥을 [i0]..[i1] 꼭짓점으로 띠 모양으로: 노면·차선, 높으면 상판·난간·교각 또는 옹벽. */
        private fun ribbon(r: NavMap.Road, A: DoubleArray, L: DoubleArray, s: DoubleArray, z: DoubleArray, g: DoubleArray, i0: Int, i1: Int) {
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
                over.quadV(a - ra * half, up, ua, 0.0, b - rb * half, up, ub, 0.0, b + rb * half, up, ub, r.widthM, a + ra * half, up, ua, r.widthM, surf)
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
                        over.quadN(at(0.0, -w / 2), at(1.0, -w / 2), at(1.0, w / 2), at(0.0, w / 2), up, mat)
                    } else {
                        val period = on + offLen
                        var d0 = floor(sa / period) * period
                        while (d0 < sb) {
                            val x0 = max(d0, sa); val x1 = min(d0 + on, sb)
                            if (x1 > x0) {
                                val t0 = (x0 - sa) / (sb - sa); val t1 = (x1 - sa) / (sb - sa)
                                over.quadN(at(t0, -w / 2), at(t1, -w / 2), at(t1, w / 2), at(t0, w / 2), up, mat)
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
                        over.quad(pa - P(0.0, 0.0, slab), pb - P(0.0, 0.0, slab), pb, pa, M_CONCRETE, s[ia], 0.0, s[ib], 1.0)
                        // 난간 (콘크리트 + 금속)
                        val wa = pa - ra * (side * 0.25); val wb = pb - rb * (side * 0.25)
                        over.quad(wa, wb, wb + P(0.0, 0.0, 1.0), wa + P(0.0, 0.0, 1.0), M_CONCRETE, s[ia], 0.0, s[ib], 1.0)
                        over.quad(wa + P(0.0, 0.0, 1.25), wb + P(0.0, 0.0, 1.25), wb + P(0.0, 0.0, 1.32), wa + P(0.0, 0.0, 1.32), M_STEEL)
                    }
                    over.quadN(a - ra * ea - P(0.0, 0.0, slab), b - rb * eb - P(0.0, 0.0, slab), b + rb * eb - P(0.0, 0.0, slab), a + ra * ea - P(0.0, 0.0, slab), P(0.0, 0.0, -1.0), M_GIRDER)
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
                            over.box(P(c.x, c.y, top - 0.6), tt * 1.0, rr * (half + 0.2), P(0.0, 0.0, 0.6), M_CONCRETE, bottom = true)
                            for (side in if (half > 6) doubleArrayOf(-pierHalf, pierHalf) else doubleArrayOf(0.0)) {
                                val pc = P(c.x, c.y, cz) + rr * side
                                over.box(pc, tt * 0.8, rr * 0.8, P(0.0, 0.0, (top - base) / 2 - 0.6), M_CONCRETE)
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
            val pick = m.buildings.filter { b -> b.aMin > from + 2 && b.aMax < to - 2 && clearOfRoad(b) }
                .sortedBy { b -> abs((b.aMin + b.aMax) / 2 - carA) * 0.5 + abs(b.lMid) - b.heightM * 3 }
                .take(1500)
            for (b in pick) footprint(b)
        }

        /** 우리 차도(양옆 14 m 포함)에 걸치거나 너무 붙은 건물은 뺀다: 카메라가 건물 안으로 들어가지 않게. */
        private fun clearOfRoad(b: NavMap.Footprint): Boolean {
            var minL = Double.MAX_VALUE; var maxL = -Double.MAX_VALUE
            var i = 0
            while (i < b.pts.size) {
                val a = b.pts[i].toDouble(); val l = b.pts[i + 1].toDouble()
                val sec = secAt(a)
                val rel = when { l > sec.shR -> l - sec.shR; l < sec.shL -> l - sec.shL; else -> 0.0 }
                if (rel == 0.0 || abs(rel) < 14.0) return false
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
            // 높은 건물은 유리벽(조금 푸른), 낮은 건물은 아파트·상가처럼 밝은 벽 — 소수부에 색 값
            val mat = M_BUILDING + (if (h > 60) 0.30 + 0.09 * seed else 0.02 + 0.25 * seed)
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

        // ---------- 지하차도 (경로 자료의 underpass/building 구간): 벽·천장·조명 ----------
        private fun tunnels() {
            for (t in bores) bore(t)
            for ((i, t) in route.tunnels.withIndex()) {
                if (mountain && route.coverOf(i) == Route.Cover.TUNNEL) continue
                val a0 = max(t.start, from + 1); val a1 = min(t.endInclusive, to - 1)
                if (a1 <= a0) continue
                var a = a0
                var prev = section(a)
                while (a < a1) {
                    val b = min(a + 4.0, a1)
                    val cur = section(b)
                    val h = 5.6
                    for (side in intArrayOf(-1, 1)) {
                        val l0 = if (side > 0) prev.shR + 0.8 else prev.shL - 0.8
                        val l1 = if (side > 0) cur.shR + 0.8 else cur.shL - 0.8
                        solid.quad(prev.at(0.0, l0, 0.0), cur.at(0.0, l1, 0.0), cur.at(0.0, l1, h), prev.at(0.0, l0, h), M_CONCRETE, u(a), 0.0, u(b), h)
                    }
                    val lL0 = prev.shL - 1.0; val lR0 = prev.shR + 1.0; val lL1 = cur.shL - 1.0; val lR1 = cur.shR + 1.0
                    // 천장·덮개는 '머리 위 구조물'로: 내비 시점(위에서 내려다봄)에서는 비쳐 보이게 그린다
                    over.quadN(prev.at(0.0, lL0, h), cur.at(0.0, lL1, h), cur.at(0.0, lR1, h), prev.at(0.0, lR0, h), P(0.0, 0.0, -1.0), M_GIRDER)
                    over.quadN(prev.at(0.0, lL0, h + 1.2), prev.at(0.0, lR0, h + 1.2), cur.at(0.0, lR1, h + 1.2), cur.at(0.0, lL1, h + 1.2), P.UP, M_ROOF)
                    // 천장 조명 줄 (차로마다)
                    if (((a - from) / 8.0).roundToInt() % 2 == 0) for (lane in 0 until prev.lanes.roundToInt()) {
                        val lc = prev.ourL + LANE * (lane + 0.5)
                        over.box(prev.at(2.0, lc, h - 0.08), prev.t * 1.4, prev.r * 0.18, P(0.0, 0.0, 0.06), M_REFLECTOR, bottom = true)
                    }
                    prev = cur; a = b
                }
                // 입구 위 벽면
                for (edge in doubleArrayOf(a0, a1)) if (edge == t.start || edge == t.endInclusive) {
                    val sec = section(edge)
                    over.quad(sec.at(0.0, sec.shL - 1.0, 5.6), sec.at(0.0, sec.shR + 1.0, 5.6), sec.at(0.0, sec.shR + 1.0, 7.0), sec.at(0.0, sec.shL - 1.0, 7.0), M_CONCRETE)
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
            val lR = sec.shR + 1.3
            val lL = sec.medC
            val h = 7.4
            for (l in doubleArrayOf(lR, lL)) solid.box(sec.at(0.0, l, h / 2), sec.t * 0.25, sec.r * 0.25, P(0.0, 0.0, h / 2), M_STEEL)
            val span = lR - lL
            val mid = (lR + lL) / 2
            for (zz in doubleArrayOf(6.2, 7.3)) solid.box(sec.at(0.0, mid, zz), sec.t * 0.07, sec.r * (span / 2), P(0.0, 0.0, 0.07), M_STEEL)
            for (zz in doubleArrayOf(6.2, 7.3)) for (dt in doubleArrayOf(-0.45, 0.45)) solid.box(sec.at(dt, mid, zz), sec.t * 0.05, sec.r * (span / 2), P(0.0, 0.0, 0.05), M_STEEL)
            var l = lL
            while (l < lR) {
                solid.box(sec.at(0.0, l, 6.75), sec.t * 0.04, sec.r * 0.04, P(0.0, 0.0, 0.55), M_STEEL)
                val d0 = sec.at(0.0, l, 6.2); val d1 = sec.at(0.0, min(l + 1.2, lR), 7.3)
                solid.box((d0 + d1) * 0.5, (d1 - d0) * 0.5, sec.t * 0.035, P(0.0, 0.0, 0.035), M_STEEL)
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
            val base = h.heightM(path.latOf(y), path.lonOf(x)) - h.roadM(along)
            val dist = abs(lateral)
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
