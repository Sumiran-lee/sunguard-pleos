package com.example.hyundai_sun.ui.world

import android.util.Log
import com.example.hyundai_sun.route.Route
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 3D 도로 장면의 바깥 세계. 차 주변 덩어리([WorldChunk])를 뒤 스레드에서 만들고, 차가 [WorldChunk.REBUILD_M] 넘게 가면 다시 만든다.
 * 만드는 동안은 이전 덩어리를 계속 그린다.
 */
internal class World {
    @Volatile var chunk: WorldChunk? = null
        private set
    @Volatile private var route: Route? = null
    @Volatile private var roadside: RoadsideData? = null
    @Volatile private var water: WaterData? = null
    private val building = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "World-build").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }

    /** 매 프레임 불러도 된다. 새 덩어리가 준비되면 [onReady]를 부른다(뒤 스레드). */
    fun update(route: Route?, roadside: RoadsideData?, water: WaterData?, distanceM: Double, onReady: () -> Unit) {
        if (route == null || route.corridor == null) {
            if (chunk != null) { chunk = null; onReady() }
            this.route = null
            return
        }
        if (this.route !== route) { this.route = route; this.roadside = roadside; this.water = water; chunk = null }
        val current = chunk
        if (current != null && !current.stale(distanceM)) return
        if (!building.compareAndSet(false, true)) return
        executor.execute {
            try {
                val t0 = System.nanoTime()
                val built = WorldBuilder.build(route, roadside, water, distanceM)
                Log.i(TAG, "world chunk @%.0f m: %d solid, %d tree, %d sign verts in %d ms".format(distanceM, built.solid.size / WorldMesh.STRIDE,
                    built.trees.size / WorldMesh.STRIDE, built.signs.size / WorldMesh.STRIDE, (System.nanoTime() - t0) / 1_000_000))
                chunk = built
                onReady()
            } catch (e: Throwable) {
                Log.e(TAG, "world build failed", e)
            } finally {
                building.set(false)
            }
        }
    }

    /**
     * 내비 카메라가 지하차도 안 시점으로 내려갈 정도 (0~1). 지하차도가 짧아서 입구 80 m 앞부터 내려가기 시작해 25 m 앞에서 다 내려가고,
     * 출구 15 m 뒤부터 60 m 뒤까지 다시 올라온다.
     */
    fun tunnelView(distanceM: Double): Double {
        val r = route ?: return 0.0
        fun ss(e0: Double, e1: Double, x: Double): Double { val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
        var k = 0.0
        for (t in r.tunnels) k = maxOf(k, ss(t.start - 80.0, t.start - 25.0, distanceM) * (1 - ss(t.endInclusive + 15.0, t.endInclusive + 60.0, distanceM)))
        return k
    }

    fun headingAt(distanceM: Double): Double = route?.positionAtDistance(distanceM)?.headingDeg ?: 0.0

    companion object { private const val TAG = "World" }
}
