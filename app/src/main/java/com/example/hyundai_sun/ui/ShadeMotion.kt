package com.example.hyundai_sun.ui

import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.RoofZone
import com.example.hyundai_sun.cabin.SunShades
import com.example.hyundai_sun.model3d.Part
import com.example.hyundai_sun.model3d.PartStyle
import com.example.hyundai_sun.model3d.VehicleScene

/**
 * 3D 그랜저의 스마트 비전 루프·블라인드를 한 번에 바꾸지 않고 실제 차처럼 움직이게 한다 (렌더 스레드 전용).
 * - 루프 칸: 투명 ↔ 불투명이 [ROOF_S]초 동안 서서히 (PDLC 유리가 뿌옇게 변하는 모습)
 * - 블라인드: 문 아래 카세트에서 [CURTAIN_S]초 동안 올라오고, 내릴 때도 같은 속도로 내려간다
 *
 * 장면이 원하는 상태(scene.shades)를 목표로 매 프레임 따라간다. 처음 보는 상태는 바로 맞춘다.
 * 3D 모델(메시)은 그대로 두고 그리는 방법만 바꾼다: 루프는 투명도·색을 섞고, 블라인드는 아래 끝을 기준으로 높이를 줄인다.
 */
internal class ShadeMotion(parts: List<Part>) {

    /** 루프 칸별 투명 정도. 1 투명, 0 불투명. 셰이더 uRoofA/uRoofB 순서(RoofZone 순). */
    val roof = FloatArray(RoofZone.entries.size)
    /** 커튼별 올라온 정도. 1 다 올라옴, 0 내려감. 셰이더 uCurtain 순서(Curtain 순). */
    val curtain = FloatArray(Curtain.entries.size)
    /** 아직 목표에 닿지 않았는지. 그렇다면 다음 프레임도 그려야 한다. */
    var moving = false
        private set

    private var started = false
    private var lastNs = 0L

    /** 커튼별 아래 끝 높이(m). 올라오는 기준점. */
    private val curtainBase: Map<Curtain, Float> = Curtain.entries.associateWith { c ->
        val own = parts.filter { it.name == "curtain:${c.name}" }
        var low = Float.MAX_VALUE
        for (p in own) {
            var i = 2
            while (i < p.vertices.size) { if (p.vertices[i] < low) low = p.vertices[i]; i += Part.STRIDE }
        }
        if (low == Float.MAX_VALUE) 0f else low
    }
    private val matrix = FloatArray(16)

    /** 목표 쪽으로 한 걸음 가고, 지금 모습대로 그릴 장면을 돌려준다. */
    fun follow(scene: VehicleScene): VehicleScene {
        val target = scene.shades
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 0f else ((now - lastNs) / 1e9f).coerceIn(0f, MAX_STEP_S)
        lastNs = now
        var still = true
        RoofZone.entries.forEachIndexed { i, z ->
            val goal = if (z in target.clearRoof) 1f else 0f
            roof[i] = if (!started) goal else approach(roof[i], goal, dt / ROOF_S)
            if (roof[i] != goal) still = false
        }
        Curtain.entries.forEachIndexed { i, c ->
            val goal = if (c in target.closedCurtains) 1f else 0f
            curtain[i] = if (!started) goal else approach(curtain[i], goal, dt / CURTAIN_S)
            if (curtain[i] != goal) still = false
        }
        started = true
        moving = !still
        if (still) return scene
        // 움직이는 동안: 반 넘게 투명해진 칸은 투명 재질로, 조금이라도 올라온 커튼은 보이게
        val showing = SunShades(
            clearRoof = RoofZone.entries.filterIndexed { i, _ -> roof[i] >= 0.5f }.toSet(),
            closedCurtains = Curtain.entries.filterIndexed { i, _ -> curtain[i] > 0.001f }.toSet(),
        )
        return scene.copy(shadeOverride = showing)
    }

    /** 부품 모양새. 루프 칸은 투명할 때와 불투명할 때 모양을 지금 정도만큼 섞는다. */
    fun styles(scene: VehicleScene, parts: List<Part>): List<PartStyle> {
        if (!moving) return parts.map { scene.style(it) }
        val shades = scene.shades
        val clear = scene.copy(shadeOverride = shades.copy(clearRoof = RoofZone.entries.toSet()))
        val opaque = scene.copy(shadeOverride = shades.copy(clearRoof = emptySet()))
        return parts.map { p ->
            val zone = if (p.name.startsWith("roof:")) RoofZone.entries.firstOrNull { p.name == "roof:${it.name}" } else null
            if (zone == null) scene.style(p)
            else {
                val f = roof[zone.ordinal]
                val a = opaque.style(p)
                val b = clear.style(p)
                a.copy(alpha = a.alpha + (b.alpha - a.alpha) * f, inside = mix(a.inside, b.inside, f))
            }
        }
    }

    /** 커튼을 아래 끝 기준으로 올라온 만큼만 세운다. 다 올라왔으면 null(그대로). */
    fun curtainTransform(p: Part): FloatArray? {
        if (!p.name.startsWith("curtain:")) return null
        val c = Curtain.entries.firstOrNull { p.name == "curtain:${it.name}" || p.name.startsWith("curtain:${it.name}:") } ?: return null
        val f = curtain[c.ordinal].coerceAtLeast(0.02f)
        if (f >= 1f) return null
        val base = curtainBase.getValue(c)
        matrix.fill(0f)
        matrix[0] = 1f; matrix[5] = 1f; matrix[10] = f; matrix[15] = 1f
        matrix[14] = base * (1f - f) // z' = base + (z - base) * f
        return matrix
    }

    private fun approach(v: Float, goal: Float, step: Float): Float =
        if (v < goal) minOf(goal, v + step) else maxOf(goal, v - step)

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(shift: Int) = ((a shr shift and 255) + ((b shr shift and 255) - (a shr shift and 255)) * f).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    companion object {
        /** 비전 루프 한 칸이 바뀌는 데 걸리는 시간(초). */
        const val ROOF_S = 1.5f
        /** 블라인드가 끝까지 올라가거나 내려가는 데 걸리는 시간(초). */
        const val CURTAIN_S = 4f
        /** 프레임이 늦게 와도 한 번에 너무 많이 건너뛰지 않게. */
        private const val MAX_STEP_S = 0.25f
    }
}
