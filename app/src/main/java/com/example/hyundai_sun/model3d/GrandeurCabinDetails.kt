package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.*
import kotlin.math.abs

/** Interior hardware follows the existing exterior surface; it does not alter Fable's silhouette. */
internal object GrandeurCabinDetails {
    private val frame = Tag("in:roofFrame", Material(Kind.SATIN, 0x8C939C))
    private val dark = Tag("in:blindRoller", Material(Kind.MATTE, 0x23272D))
    private val roofLight = Tag("in:ambient:ROOF", Material(Kind.LIGHT, AMBIENT_WHITE))
    private val frontLight = Tag("in:ambient:FRONT", roofLight.material)
    private val rearLight = Tag("in:ambient:REAR", roofLight.material)
    fun build(b: MeshBuilder) {
        val roof = VehicleGeometries.GRANDEUR.roofGlass!!
        val front = GrandeurModel.NOSE_X - roof.frontX
        val rear = GrandeurModel.NOSE_X - roof.rearX
        fun at(n: Double, y: Double, lower: Double = 0.014): Vec3 {
            val p = GrandeurBody.topPoint(n, y) ?: error("Roof surface missing")
            return Vec3(GrandeurModel.NOSE_X - n, y, p.z - lower)
        }
        fun across(n: Double, half: Double, tag: Tag, width: Double) {
            b.grid(40, 1, hint = { _, _, _ -> Vec3(0.0, 0.0, -1.0) }, tag = { _, _ -> tag }) { i, j -> at(n + (j - 0.5) * width, -half + 2 * half * i / 40) }
        }
        fun along(y: Double, tag: Tag, width: Double) {
            b.grid(56, 1, hint = { _, _, _ -> Vec3(0.0, 0.0, -1.0) }, tag = { _, _ -> tag }) { i, j -> at(front + (rear - front) * i / 56, y + (j - 0.5) * width) }
        }
        // 가로 띠 6줄: 앞뒤 끝은 프레임, 띠 사이는 가는 이음선만(실차처럼 한 장의 유리로 보이게).
        for (row in 0..RoofGlass.ROWS) across(front + (rear - front) * row / RoofGlass.ROWS, 0.51, frame, if (row == 0 || row == RoofGlass.ROWS) 0.014 else 0.007)
        for (side in listOf(-1, 1)) {
            along(side * 0.51, frame, 0.018)
            along(side * 0.497, roofLight, 0.004)
            // Retracted rear door blind cassette at the beltline.
            b.grid(24, 2, hint = { _, _, _ -> Vec3(0.0, -side.toDouble(), 0.5) }, tag = { _, _ -> dark }) { i, j ->
                val n = 2.81 + (3.70 - 2.81) * i / 24
                val z = 1.038 + j * 0.004
                val y = (GrandeurBody.sidePoint(n, z)?.y ?: 0.78) - 0.035
                Vec3(GrandeurModel.NOSE_X - n, side * (y - j * 0.004), z)
            }
            val name = if (side > 0) Curtain.REAR_LEFT_DOOR else Curtain.REAR_RIGHT_DOOR
            b.grid(32, 1, hint = { _, _, _ -> Vec3(0.0, -side.toDouble(), 0.2) }, tag = { _, _ -> Tag("curtain:${name.name}:bar", Material(Kind.SATIN, 0x373E46)) }) { i, j ->
                val n = 2.82 + (3.69 - 2.82) * i / 32
                val z = blindTop(n) - 0.008 + j * 0.006
                val y = (GrandeurBody.sidePoint(n, z)?.y ?: 0.72) - 0.024
                Vec3(GrandeurModel.NOSE_X - n, side * y, z)
            }
            // Console and footwell accents.
            b.quad(frontLight, Vec3(0.13, side * 0.101, 0.615), Vec3(0.52, side * 0.101, 0.615), Vec3(0.52, side * 0.101, 0.619), Vec3(0.13, side * 0.101, 0.619), Vec3(0.0, side.toDouble(), 0.5))
        }
        b.quad(rearLight, Vec3(-1.355, 0.68, 1.015), Vec3(-1.355, -0.68, 1.015), Vec3(-1.355, -0.68, 1.020), Vec3(-1.355, 0.68, 1.020), Vec3(1.0, 0.0, 0.5))
    }
    fun blindTop(n: Double): Double = if (n <= 3.42) 1.375 - (n - 2.81) * 0.054 else 1.342 - (n - 3.42) * 1.0
}
