package com.example.hyundai_sun.cabin

import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class Window(val label: String) {
    WINDSHIELD("앞유리"),
    LEFT_ROW1("왼쪽 1열 창"),
    LEFT_ROW2("왼쪽 2열 창"),
    LEFT_ROW3("왼쪽 3열 창"),
    RIGHT_ROW1("오른쪽 1열 창"),
    RIGHT_ROW2("오른쪽 2열 창"),
    RIGHT_ROW3("오른쪽 3열 창"),
    REAR_GLASS("뒷유리"),
    ROOF("지붕 유리");

    val isLeftSide get() = this == LEFT_ROW1 || this == LEFT_ROW2 || this == LEFT_ROW3
    val isRightSide get() = this == RIGHT_ROW1 || this == RIGHT_ROW2 || this == RIGHT_ROW3

    companion object {
        fun side(left: Boolean, row: Int): Window = when (row) {
            1 -> if (left) LEFT_ROW1 else RIGHT_ROW1
            2 -> if (left) LEFT_ROW2 else RIGHT_ROW2
            else -> if (left) LEFT_ROW3 else RIGHT_ROW3
        }
    }
}

enum class SunExposure {
    /** 정면 시야 안으로 해가 직접 보임. 눈부심. */
    GLARE,
    /** 몸이나 얼굴에 직사광이 닿지만 정면 시야 밖. */
    DIRECT,
    /** 차체(지붕·필러·도어)에 가려짐. */
    SHADE,
    /** 해가 지평선 아래. */
    NO_SUN,
    /** 터널 등 차 전체가 덮인 곳. */
    COVERED,
    /** 해가 산(지형) 뒤에 있음. */
    TERRAIN,
}

data class SeatSun(val exposure: SunExposure, val window: Window?)

data class CabinSun(
    /** 차 정면 기준 태양 방향. 0 정면, +90 오른쪽, -90 왼쪽, ±180 뒤. */
    val relativeBearingDeg: Double,
    val seats: Map<Seat, SeatSun>,
)

object CabinSunModel {

    /** 정면을 볼 때 이 각도 안에 해가 있으면 눈부심으로 본다. */
    const val GLARE_CONE_DEG = 30.0

    /** 얼굴 외에 몸통(어깨~가슴)도 확인하기 위해 눈 위치에서 내리는 높이. */
    private const val TORSO_DROP_M = 0.30

    /**
     * @param occupied 탑승한 좌석. 사람은 햇빛을 가리지 않는다고 보므로 계산에는 쓰지 않는다 (차체만 빛을 막는다).
     * @param covered 터널 안처럼 차 전체가 덮여 있는지.
     * @param terrainShaded 해가 산 뒤에 있는지.
     * @param shades 지붕 유리 구역의 투명도와 커튼 상태. 기본값은 지붕 불투명, 커튼 열림.
     */
    fun evaluate(
        geometry: VehicleGeometry,
        sun: SunPosition,
        headingDeg: Double,
        occupied: Set<Seat> = emptySet(),
        covered: Boolean = false,
        terrainShaded: Boolean = false,
        shades: SunShades = SunShades.NONE,
    ): CabinSun {
        val relative = relativeBearing(sun.azimuthDeg, headingDeg)
        if (covered) {
            return CabinSun(relative, geometry.eyes.mapValues { SeatSun(SunExposure.COVERED, null) })
        }
        if (terrainShaded && sun.isUp) {
            return CabinSun(relative, geometry.eyes.mapValues { SeatSun(SunExposure.TERRAIN, null) })
        }
        if (!sun.isUp) {
            return CabinSun(relative, geometry.eyes.mapValues { SeatSun(SunExposure.NO_SUN, null) })
        }
        val toSun = directionInVehicle(sun.elevationDeg, relative)
        return CabinSun(relative, geometry.eyes.mapValues { (seat, _) -> seatSun(geometry, seat, toSun, occupied, shades) })
    }

    /** 태양 방위와 차 진행 방향(둘 다 북 기준 시계방향)으로 차 기준 방향을 구한다. 결과 범위 (-180, 180]. */
    fun relativeBearing(sunAzimuthDeg: Double, headingDeg: Double): Double {
        val r = (sunAzimuthDeg - headingDeg).mod(360.0)
        return if (r > 180.0) r - 360.0 else r
    }

    /** 차량 좌표계(x 앞, y 왼쪽, z 위)에서 태양을 향하는 단위 벡터. */
    fun directionInVehicle(elevationDeg: Double, relativeBearingDeg: Double): Vec3 {
        val el = Math.toRadians(elevationDeg)
        val r = Math.toRadians(relativeBearingDeg)
        return Vec3(cos(el) * cos(r), -cos(el) * sin(r), sin(el))
    }

    private fun seatSun(g: VehicleGeometry, seat: Seat, toSun: Vec3, occupied: Set<Seat>, shades: SunShades): SeatSun {
        val eye = g.eyes.getValue(seat)
        litWindow(g, seat, eye, toSun, occupied, torso = false, shades)?.let { window ->
            val glare = toSun.x >= cos(Math.toRadians(GLARE_CONE_DEG))
            return SeatSun(if (glare) SunExposure.GLARE else SunExposure.DIRECT, window)
        }
        val torso = eye + Vec3(0.0, 0.0, -TORSO_DROP_M)
        litWindow(g, seat, torso, toSun, occupied, torso = true, shades)?.let { return SeatSun(SunExposure.DIRECT, it) }
        return SeatSun(SunExposure.SHADE, null)
    }

    /** 차체를 통과한 빛이 실내 물체(좌석 등받이, 다른 탑승자)에 막히지 않고 닿는 경우에만 그 창을 돌려준다. */
    private fun litWindow(g: VehicleGeometry, seat: Seat, point: Vec3, toSun: Vec3, occupied: Set<Seat>, torso: Boolean, shades: SunShades): Window? {
        val window = exitWindow(g, point, toSun, shades) ?: return null
        val eye = g.eyes.getValue(seat)
        val blocked = when {
            // 뒤에서 오는 빛: 몸통은 자기 등받이가, 맨 뒷줄이 아니면 뒷줄 등받이·헤드레스트가 가린다.
            window == Window.REAR_GLASS -> torso || eye.x > g.lastRowX + VehicleGeometry.SAME_ROW_M
            window.isLeftSide -> isFarSide(g, seat, towardLeft = true, occupied, torso)
            window.isRightSide -> isFarSide(g, seat, towardLeft = false, occupied, torso)
            // 앞에서 오는 빛: 1열이 아니면 몸통은 앞줄 등받이가 가린다. 앞에 앉은 사람은 가리지 않는다고 본다.
            window == Window.WINDSHIELD -> eye.x < g.firstRowX - VehicleGeometry.SAME_ROW_M && torso
            else -> false // 지붕 유리
        }
        return if (blocked) null else window
    }

    /**
     * 반대편 옆창으로 들어온 빛이 막히는지.
     * 몸통 높이는 사이의 좌석·콘솔에 막히고, 얼굴 높이는 막히지 않는다 (옆자리 사람이 가린다고 보지 않는다).
     */
    private fun isFarSide(g: VehicleGeometry, seat: Seat, towardLeft: Boolean, occupied: Set<Seat>, torso: Boolean): Boolean {
        val eye = g.eyes.getValue(seat)
        val sameSide = if (towardLeft) eye.y > SIDE_THRESHOLD_M else eye.y < -SIDE_THRESHOLD_M
        if (sameSide) return false
        return torso
    }

    private const val SIDE_THRESHOLD_M = 0.1

    private enum class Face { ROOF, LEFT, RIGHT, WINDSHIELD, REAR }

    /** 바깥쪽을 향하는 법선 n과 n·p = offset 으로 정의한 평면. */
    private class Plane(val face: Face, val normal: Vec3, val offset: Double)

    /**
     * from 에서 태양 방향으로 나간 직선이 실내를 빠져나가는 곳의 유리. 차체에 막히면 null.
     * 실내가 볼록한 상자라서, 바깥으로 향하는 면 중 가장 먼저 만나는 면이 빠져나가는 면이다.
     */
    internal fun exitWindow(g: VehicleGeometry, from: Vec3, toSun: Vec3, shades: SunShades = SunShades.NONE): Window? {
        val exit = exitFace(g, from, toSun) ?: return null
        val hit = exit.second
        return when (exit.first) {
            Face.ROOF -> when {
                g.glassRoof -> Window.ROOF
                g.roofGlass?.zoneAt(hit.x, hit.y)?.let { it in shades.clearRoof } == true -> Window.ROOF
                else -> null
            }
            Face.WINDSHIELD -> when {
                hit.z < g.windshieldBottom.z -> null // 대시보드·보닛
                abs(hit.y) > g.glassHalfWidth - g.aPillarWidthOnWindshield -> null // A필러
                else -> Window.WINDSHIELD
            }
            Face.REAR -> when {
                hit.z < g.rearGlassBottom.z -> null
                abs(hit.y) > g.glassHalfWidth - g.rearPillarWidthOnRearGlass -> null // 뒷유리 옆 필러
                Curtain.REAR_GLASS in shades.closedCurtains -> null
                else -> Window.REAR_GLASS
            }
            Face.LEFT -> sideWindow(g, hit, left = true, shades)
            Face.RIGHT -> sideWindow(g, hit, left = false, shades)
        }
    }

    /**
     * 이 점에서 해 쪽으로 나간 빛이 지나는 지붕 유리 구역. 지붕 유리가 아니면 null.
     * 구역이 투명한지는 따지지 않는다 (투명하게 두면 빛이 닿는지 알아볼 때 쓴다).
     */
    fun roofZoneToward(g: VehicleGeometry, from: Vec3, toSun: Vec3): RoofZone? {
        val exit = exitFace(g, from, toSun) ?: return null
        if (exit.first != Face.ROOF) return null
        return g.roofGlass?.zoneAt(exit.second.x, exit.second.y)
    }

    /** from 에서 해 쪽으로 나간 직선이 실내 상자를 빠져나가는 면과 그 지점. */
    private fun exitFace(g: VehicleGeometry, from: Vec3, toSun: Vec3): Pair<Face, Vec3>? {
        var exit: Plane? = null
        var exitT = Double.MAX_VALUE
        for (plane in planes(g)) {
            val approach = plane.normal dot toSun
            if (approach <= 1e-9) continue
            val t = (plane.offset - (plane.normal dot from)) / approach
            if (t >= 0 && t < exitT) {
                exit = plane
                exitT = t
            }
        }
        val face = exit?.face ?: return null
        return face to (from + toSun * exitT)
    }

    private fun sideWindow(g: VehicleGeometry, hit: Vec3, left: Boolean, shades: SunShades): Window? {
        if (hit.z < g.beltlineZ) return null // 도어
        if (hit.x > windshieldXAt(g, hit.z) - g.aPillarWidthOnSide) return null // A필러
        val glass = g.sideGlass.firstOrNull { hit.x in it.rearX..it.frontX } ?: return null // 창 사이는 필러
        if (glass.row == 2 && !glass.quarter) {
            val curtain = if (left) Curtain.REAR_LEFT_DOOR else Curtain.REAR_RIGHT_DOOR
            if (curtain in shades.closedCurtains) return null
        }
        return Window.side(left, glass.row)
    }
    private fun windshieldXAt(g: VehicleGeometry, z: Double): Double {
        val b = g.windshieldBottom
        val t = g.windshieldTop
        return b.x + (z - b.z) * (t.x - b.x) / (t.z - b.z)
    }

    private fun planes(g: VehicleGeometry): List<Plane> {
        // 앞유리: 아래→위 방향 (dx, dz)에 수직이면서 앞·위를 향하는 법선 (dz, -dx).
        val wb = g.windshieldBottom
        val wt = g.windshieldTop
        val windshieldNormal = unit(wt.z - wb.z, wb.x - wt.x)
        // 뒷유리: 아래→위 방향 (dx, dz)에 수직이면서 뒤·위를 향하는 법선 (-dz, dx).
        val rb = g.rearGlassBottom
        val rt = g.rearGlassTop
        val rearNormal = unit(-(rt.z - rb.z), rt.x - rb.x)
        return listOf(
            Plane(Face.ROOF, Vec3(0.0, 0.0, 1.0), g.roofZ),
            Plane(Face.LEFT, Vec3(0.0, 1.0, 0.0), g.glassHalfWidth),
            Plane(Face.RIGHT, Vec3(0.0, -1.0, 0.0), g.glassHalfWidth),
            Plane(Face.WINDSHIELD, windshieldNormal, windshieldNormal dot Vec3(wb.x, 0.0, wb.z)),
            Plane(Face.REAR, rearNormal, rearNormal dot Vec3(rb.x, 0.0, rb.z)),
        )
    }

    private fun unit(x: Double, z: Double): Vec3 {
        val length = hypot(x, z)
        return Vec3(x / length, 0.0, z / length)
    }
}
