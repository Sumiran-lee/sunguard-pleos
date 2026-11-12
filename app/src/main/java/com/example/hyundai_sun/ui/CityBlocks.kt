package com.example.hyundai_sun.ui

import com.example.hyundai_sun.model3d.Kind
import com.example.hyundai_sun.model3d.Material
import com.example.hyundai_sun.model3d.MeshBuilder
import com.example.hyundai_sun.model3d.Tag
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.route.Buildings
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * 3D 도로 장면에 세울 도로 옆 실제 건물 (2D 주행 화면 DriveSceneView 와 같은 자료).
 * 3D 도로는 곧게 펴져 있고 건물 자료도 도로를 곧게 편 좌표라 그대로 놓는다: x 앞(+), y 왼쪽(+), z 위.
 *
 * 차가 움직일 때마다 새로 만들지 않도록 [anchorM] 기준으로 한 번 만들고,
 * 그릴 때 (anchorM - 지금 거리)만큼 앞뒤로 옮긴다. 차가 [REBUILD_M] 넘게 가면 다시 만든다.
 */
internal class CityBlocks(val source: Buildings, val anchorM: Double, val vertices: FloatArray) {
    val vertexCount get() = vertices.size / com.example.hyundai_sun.model3d.Part.STRIDE

    fun stale(source: Buildings?, distanceM: Double) = source !== this.source || abs(distanceM - anchorM) > REBUILD_M

    companion object {
        /** 이만큼 움직이면 주변 건물을 다시 고른다. */
        const val REBUILD_M = 80.0
        private const val BEHIND_M = 220.0
        private const val AHEAD_M = 420.0
        /** 그릴 수 있는 거리(카메라 원거리 320 m 안). */
        private const val REACH_M = 300.0
        /** 도로(차선 끝 5.5 m)와 갓길을 덮지 않게, 이보다 가까운 건물은 뺀다. */
        private const val ROAD_CLEAR_M = 9.0
        private const val MAX_BUILDINGS = 220
        private val TAG = Tag("building", Material(Kind.MATTE, 0xD3D8DF))

        fun build(source: Buildings, distanceM: Double): CityBlocks {
            val picked = ArrayList<Buildings.Building>()
            source.forEachBetween(distanceM - BEHIND_M, distanceM + AHEAD_M) {
                val w = max(it.widthM, 6.0)
                val gap = abs(it.lateralM) - w / 2
                if (gap > ROAD_CLEAR_M && hypot(it.alongM - distanceM, it.lateralM) < REACH_M && it.heightM > 2.0) picked += it
            }
            // 가까운 것부터 (먼 작은 건물보다 바로 옆 건물이 창밖에 보인다)
            picked.sortBy { hypot(it.alongM - distanceM, it.lateralM) }
            val mesh = MeshBuilder()
            for (b in picked.take(MAX_BUILDINGS)) box(mesh, b.alongM - distanceM, -b.lateralM, max(b.lengthM, 6.0), max(b.widthM, 6.0), b.heightM)
            val part = mesh.build(emptyMap()).parts.firstOrNull()
            return CityBlocks(source, distanceM, part?.vertices ?: FloatArray(0))
        }

        /** 도로 방향으로 놓인 상자: 네 옆면 + 지붕 (바닥은 안 보인다). */
        private fun box(m: MeshBuilder, x: Double, y: Double, length: Double, width: Double, height: Double) {
            val x0 = x - length / 2; val x1 = x + length / 2
            val y0 = y - width / 2; val y1 = y + width / 2
            fun p(px: Double, py: Double, pz: Double) = Vec3(px, py, pz)
            m.quad(TAG, p(x1, y0, 0.0), p(x1, y1, 0.0), p(x1, y1, height), p(x1, y0, height), Vec3(1.0, 0.0, 0.0))
            m.quad(TAG, p(x0, y1, 0.0), p(x0, y0, 0.0), p(x0, y0, height), p(x0, y1, height), Vec3(-1.0, 0.0, 0.0))
            m.quad(TAG, p(x0, y1, 0.0), p(x1, y1, 0.0), p(x1, y1, height), p(x0, y1, height), Vec3(0.0, 1.0, 0.0))
            m.quad(TAG, p(x1, y0, 0.0), p(x0, y0, 0.0), p(x0, y0, height), p(x1, y0, height), Vec3(0.0, -1.0, 0.0))
            m.quad(TAG, p(x0, y0, height), p(x1, y0, height), p(x1, y1, height), p(x0, y1, height), Vec3(0.0, 0.0, 1.0))
        }
    }
}
