package com.example.hyundai_sun.vehicle

import ai.pleos.playground.vehicle.Vehicle
import ai.pleos.playground.vehicle.api.model.area.WindowArea
import ai.pleos.playground.vehicle.constant.area.WindowValue
import ai.pleos.playground.vehicle.constant.control.MoveControl
import ai.pleos.playground.vehicle.constant.control.SmartGlassZoneCommand
import android.content.Context
import android.util.Log
import com.example.hyundai_sun.cabin.ShadePlan
import com.example.hyundai_sun.cabin.Window

/**
 * 차(에뮬레이터)에서 ShadePlan대로 블라인드와 스마트 비전 루프를 움직인다.
 * 차가 지원하는 것만 쓴다 (2026-11-11 에뮬레이터: 블라인드 1·2열 좌우 4곳 지원, 명령은 받지만 위치는 안 바뀜.
 * 스마트 글라스는 미지원). 지원 여부는 시작할 때 check…Capabilities로 확인한다.
 * 언제 움직일지는 ShadeScheduler가 정하고, 여기서는 바뀐 것만 명령한다.
 */
class ShadeController(context: Context) {

    private val vehicle = Vehicle(context).also { it.initialize() }
    private val window = vehicle.getWindow()
    @Volatile private var blindAreas: Set<WindowValue> = emptySet()
    @Volatile private var roofZones = 0          // 스마트 글라스 패널 수 (0이면 패널별 제어 불가)
    @Volatile private var roofPower = false      // 전체 켜기/끄기만 가능
    private var applied: ShadePlan? = null
    /** 지원 여부 확인이 끝나지 않은 개수. 0이 되기 전에는 명령하지 않는다 (먼저 보내면 "블라인드 없음"으로 보고 건너뛴다). */
    private val pendingChecks = java.util.concurrent.atomic.AtomicInteger(3)
    private val ready get() = pendingChecks.get() <= 0

    fun start() {
        runCatching {
            window.checkMoveWindowBlindCapabilities({ _, areas ->
                blindAreas = areas.flatMap { it.values.toList() }.toSet()
                Log.i(TAG, "blinds: $blindAreas")
                pendingChecks.decrementAndGet()
            }, { Log.i(TAG, "blinds unsupported: ${it.message}"); pendingChecks.decrementAndGet() })
            window.checkSmartGlassZoneStateCapabilities({ _, areas ->
                if (areas.any { WindowValue.ROOF_TOP_1 in it.values }) {
                    window.getSmartGlassConfig(ROOF, { c -> roofZones = c?.zoneCount ?: 0; Log.i(TAG, "roof zones: $roofZones"); pendingChecks.decrementAndGet() },
                        { Log.i(TAG, "roof config failed: ${it.message}"); pendingChecks.decrementAndGet() })
                } else pendingChecks.decrementAndGet()
            }, { Log.i(TAG, "smart glass zones unsupported: ${it.message}"); pendingChecks.decrementAndGet() })
            window.checkSmartGlassStateCapabilities({ roofPower = true; Log.i(TAG, "smart glass power supported"); pendingChecks.decrementAndGet() },
                { Log.i(TAG, "smart glass power unsupported: ${it.message}"); pendingChecks.decrementAndGet() })
        }.onFailure { Log.w(TAG, "capability check failed", it); pendingChecks.set(0) }
    }

    /**
     * 확정된 상태(ShadeScheduler가 흔들림을 걸러 낸 값)를 받아, 바뀐 것만 차에 명령한다.
     * 매 프레임 불러도 된다.
     */
    fun update(plan: ShadePlan) {
        if (!ready) return
        val old = applied ?: ShadePlan.NONE
        if (plan == old) return
        send(old, plan)
        applied = plan
    }

    private fun send(old: ShadePlan, new: ShadePlan) {
        // 블라인드: 바뀐 창만
        for (w in old.blinds + new.blinds) {
            val value = BLIND_VALUES[w] ?: continue
            if (value !in blindAreas || (w in old.blinds) == (w in new.blinds)) continue
            val move = if (w in new.blinds) MoveControl.FORWARD else MoveControl.BACKWARD
            Log.i(TAG, "send blind $value $move")
            runCatching {
                window.moveWindowBlind(WindowArea(value), move, { _, m -> Log.i(TAG, "blind $value $m ok") },
                    { Log.w(TAG, "blind $value $move failed: ${it.message}") })
            }
        }
        // 스마트 비전 루프: 칸마다 불투명(ON)/투명(OFF).
        // 주의: SDK 문서에는 ON이 "패널 켜기"라고만 되어 있다. 여기서는 ON = 가림(불투명)으로 쓴다. 실차에서 확인 필요.
        if (old.roofOpaque == new.roofOpaque) return
        Log.i(TAG, "send roof opaque ${new.roofOpaque.sorted()}")
        runCatching {
            when {
                roofZones > 0 -> {
                    // 차의 칸 수가 6이 아니면 앞뒤 비율로 맞춘다
                    val cmds = List(roofZones) { i ->
                        val appZone = (i * ShadePlan.ROOF_ZONES) / roofZones
                        if (appZone in new.roofOpaque) SmartGlassZoneCommand.ON else SmartGlassZoneCommand.OFF
                    }
                    window.setSmartGlassZoneState(ROOF, cmds, { _, c -> Log.i(TAG, "roof zones $c ok") },
                        { Log.w(TAG, "roof zones failed: ${it.message}") })
                }
                roofPower -> window.setSmartGlassState(new.roofOpaque.isNotEmpty(), { Log.i(TAG, "roof power $it") },
                    { Log.w(TAG, "roof power failed: ${it.message}") })
                else -> Log.i(TAG, "roof not supported on this car: shown on screen only")
            }
        }
    }

    fun release() {
        runCatching { vehicle.release() }
    }

    companion object {
        private const val TAG = "ShadeController"
        private val ROOF = WindowArea(WindowValue.ROOF_TOP_1)
        /** 그랜저는 뒷좌석 양쪽 문에만 블라인드가 있다. */
        private val BLIND_VALUES = mapOf(
            Window.LEFT_ROW2 to WindowValue.ROW_2_LEFT,
            Window.RIGHT_ROW2 to WindowValue.ROW_2_RIGHT,
        )
    }
}
