package com.example.hyundai_sun.cabin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeSchedulerTest {
    private val sunny = ShadePlan(setOf(Window.RIGHT_ROW2), setOf(1, 2))
    private val shade = ShadePlan.NONE

    /** 예측: aheadS → 원하는 상태. */
    private fun ahead(f: (Double) -> ShadePlan?) = ShadeScheduler.AHEAD.map { ShadeScheduler.Sample(it, f(it)) }

    @Test fun raisesOnlyWhenSunLastsAMinute() {
        val s = ShadeScheduler()
        // 지금은 해가 드는데 20초 뒤 그늘 → 안 올린다
        assertFalse(Window.RIGHT_ROW2 in s.update(0.0, ahead { if (it < 20) sunny else shade }, true).blinds)
        // 앞으로 계속 해 → 올린다
        assertTrue(Window.RIGHT_ROW2 in s.update(1.0, ahead { sunny }, true).blinds)
    }

    @Test fun shortBuildingShadeKeepsBlindUp() {
        val s = ShadeScheduler()
        s.update(0.0, ahead { sunny }, true)
        // 300초 뒤: 지금 건물 그늘이지만 2분 뒤 다시 해 → 그대로 올려 둔다
        assertTrue(Window.RIGHT_ROW2 in s.update(300.0, ahead { if (it < 120) shade else sunny }, true).blinds)
        // 3분 내내 그늘 → 내린다
        assertFalse(Window.RIGHT_ROW2 in s.update(301.0, ahead { shade }, true).blinds)
    }

    @Test fun blindMovesAtMostEveryTwoMinutes() {
        val s = ShadeScheduler()
        s.update(0.0, ahead { sunny }, true)
        // 30초 뒤 길이 꺾여 3분 내내 그늘이어도 2분이 안 지났으면 그대로
        assertTrue(Window.RIGHT_ROW2 in s.update(30.0, ahead { shade }, true).blinds)
        assertFalse(Window.RIGHT_ROW2 in s.update(130.0, ahead { shade }, true).blinds)
    }

    @Test fun waitsInsideTunnelUntilNearTheExit() {
        val s = ShadeScheduler()
        // 터널 출구가 40초 뒤: 아직 판단하지 않는다
        assertEquals(ShadePlan.NONE, s.update(0.0, ahead { if (it < 40) null else sunny }, true))
        // 출구 5초 전: 출구 뒤 상태로 미리
        assertTrue(Window.RIGHT_ROW2 in s.update(35.0, ahead { if (it < 5) null else sunny }, true).blinds)
    }

    @Test fun sunsetClearsEverything() {
        val s = ShadeScheduler()
        s.update(0.0, ahead { sunny }, true)
        assertEquals(ShadePlan.NONE, s.update(10.0, ahead { shade }, false))
    }
}
