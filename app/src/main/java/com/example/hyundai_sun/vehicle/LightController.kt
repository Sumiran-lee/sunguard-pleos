package com.example.hyundai_sun.vehicle

import ai.pleos.playground.vehicle.Vehicle
import ai.pleos.playground.vehicle.api.model.area.SeatArea
import ai.pleos.playground.vehicle.constant.area.SeatValue
import com.example.hyundai_sun.cabin.AmbientCue
import com.example.hyundai_sun.cabin.AmbientZone
import ai.pleos.playground.vehicle.constant.control.LightState
import ai.pleos.playground.vehicle.constant.control.LightSwitch
import ai.pleos.playground.vehicle.listener.LightStateListener
import android.content.Context
import android.util.Log

/**
 * 어두워지면(해가 지평선 가까이·아래, 터널 안) 차의 전조등(로우빔)과 미등을 켜고, 밝아지면 '자동'으로 되돌린다.
 * 차가 지원하는 스위치만 쓴다 (시작할 때 check…Capabilities). 바뀔 때만 명령한다.
 * 실제 전조등 상태는 [lowBeamOn] 으로 받아 3D 화면의 불빛에 쓴다 (차가 없거나 모르면 null).
 */
class LightController(context: Context) {

    private val vehicle = Vehicle(context).also { it.initialize() }
    private val light = vehicle.getLight()
    @Volatile private var lowBeamSwitches: List<LightSwitch> = emptyList()
    @Volatile private var tailSwitches: List<LightSwitch> = emptyList()
    private var appliedDark: Boolean? = null
    /** 차가 알려 준 지금 로우빔 상태. 모르면 null. */
    @Volatile var lowBeamOn: Boolean? = null
        private set

    // ── 앰비언트 라이트: 터널 출구 전, 햇빛이 들어올 쪽 좌석 구역을 주황으로 켜고 가까워질수록 밝게 ──
    /** 차가 지원하는 앰비언트 구역과 쓸 수 있는 스위치. */
    @Volatile private var ambientSwitches: Map<SeatArea, List<LightSwitch>> = emptyMap()
    @Volatile private var ambientBrightness: Map<SeatArea, IntRange> = emptyMap()
    @Volatile private var ambientColorAreas: Set<SeatArea> = emptySet()
    /** 켜기 전 원래 스위치 상태 (끝나면 되돌린다). */
    private val ambientOriginal = HashMap<SeatArea, LightSwitch>()
    /** 구역마다 마지막으로 보낸 밝기 단계 (0 = 꺼 둠/원래대로). 바뀔 때만 보낸다. */
    private val ambientSent = HashMap<SeatArea, Int>()
    private var ambientLastMs = 0L

    private val listener = object : LightStateListener {
        override fun onLightStateUpdated(state: LightState?) { lowBeamOn = state?.let { it == LightState.ON } }
        override fun onFailed(e: Exception) { Log.i(TAG, "low beam state failed: ${e.message}") }
    }

    fun start() {
        runCatching {
            light.checkLowBeamLightSwitchCapabilities({ list -> lowBeamSwitches = list; Log.i(TAG, "low beam switches: $list") },
                { Log.i(TAG, "low beam switch unsupported: ${it.message}") })
            light.checkTailLampLightSwitchCapabilities({ list -> tailSwitches = list; Log.i(TAG, "tail lamp switches: $list") },
                { Log.i(TAG, "tail lamp switch unsupported: ${it.message}") })
            light.checkAmbientLightSwitchCapabilities({ _, map ->
                ambientSwitches = map.mapValues { it.value.toList() }
                Log.i(TAG, "ambient areas: ${map.keys.map { a -> a.values.joinToString("+") }}")
                map.keys.forEach { area ->
                    light.getAmbientLightSwitch(area, { sw -> if (sw != null) synchronized(ambientOriginal) { ambientOriginal[area] = sw } }, { })
                }
            }, { Log.i(TAG, "ambient light unsupported: ${it.message}") })
            light.checkAmbientLightBrightnessCapabilities({ _, map ->
                ambientBrightness = map.mapValues { (it.value.minValue ?: 0)..(it.value.maxValue ?: 10) }
            }, { Log.i(TAG, "ambient brightness unsupported: ${it.message}") })
            light.checkAmbientLightBrightnessColorCapabilities({ _, list -> ambientColorAreas = list.toSet() },
                { Log.i(TAG, "ambient color unsupported: ${it.message}") })
            light.registerLowBeamLightState(listener)
            light.getCurrentLowBeamLightState({ s -> lowBeamOn = s?.let { it == LightState.ON } }, { Log.i(TAG, "low beam read failed: ${it.message}") })
        }.onFailure { Log.w(TAG, "light setup failed", it) }
    }

    /** 매 프레임 불러도 된다: 어두움이 바뀔 때만 차에 명령한다. */
    fun update(dark: Boolean) {
        if (appliedDark == dark) return
        if (lowBeamSwitches.isEmpty() && tailSwitches.isEmpty()) return  // 지원 확인 전이거나 지원 안 함
        appliedDark = dark
        fun pick(list: List<LightSwitch>): LightSwitch? =
            if (dark) LightSwitch.ON.takeIf { it in list } else (LightSwitch.AUTOMATIC.takeIf { it in list } ?: LightSwitch.OFF.takeIf { it in list })
        runCatching {
            pick(lowBeamSwitches)?.let { sw ->
                Log.i(TAG, "send low beam $sw")
                light.setLowBeamLightSwitch(sw, { Log.i(TAG, "low beam $it ok") }, { Log.w(TAG, "low beam $sw failed: ${it.message}") })
            }
            pick(tailSwitches)?.let { sw ->
                light.setTailLampLightSwitch(sw, { Log.i(TAG, "tail lamp $it ok") }, { Log.w(TAG, "tail lamp $sw failed: ${it.message}") })
            }
        }.onFailure { Log.w(TAG, "light command failed", it) }
    }

    /**
     * 3D 화면·계기판과 같은 [AmbientCue](터널 출구 몇 초 전, 햇빛이 들어올 방향)로 실제 차의 앰비언트 라이트를 켠다.
     * 왼쪽 햇빛 → 운전석·뒷좌석 왼쪽, 오른쪽 → 동승석·뒷좌석 오른쪽, 정면 → 앞줄, 뒤 → 뒷줄, 아주 높으면 전체.
     * cue 가 없으면 원래 스위치 상태로 되돌린다. 차가 앰비언트를 지원하지 않으면 아무것도 하지 않는다.
     */
    fun ambient(cue: AmbientCue?) {
        val areas = ambientSwitches
        if (areas.isEmpty()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - ambientLastMs < 400) return
        ambientLastMs = now
        for ((area, switches) in areas) {
            val w = if (cue == null) 0f else area.values.maxOf { seatWeight(cue, it) }
            val step = if (w < 0.3f) 0 else (1 + ((cue!!.strength * w) * 9).toInt()).coerceIn(1, 10)
            if (ambientSent[area] == step) continue
            ambientSent[area] = step
            val name = area.values.joinToString("+")
            runCatching {
                if (step == 0) {
                    val back = synchronized(ambientOriginal) { ambientOriginal[area] } ?: LightSwitch.AUTOMATIC.takeIf { it in switches } ?: LightSwitch.OFF
                    if (back in switches) light.setAmbientLightSwitch(area, back, { _, sw -> Log.i(TAG, "ambient $name $sw ok") }, { Log.w(TAG, "ambient $name restore failed: ${it.message}") })
                    return@runCatching
                }
                if (LightSwitch.ON in switches) light.setAmbientLightSwitch(area, LightSwitch.ON, { _, _ -> }, { Log.w(TAG, "ambient $name on failed: ${it.message}") })
                if (area in ambientColorAreas) light.setAmbientLightBrightnessColor(area, SUN_COLOR, { _, _ -> }, { Log.w(TAG, "ambient $name color failed: ${it.message}") })
                ambientBrightness[area]?.let { r ->
                    val level = r.first + ((r.last - r.first) * step / 10f).toInt()
                    Log.i(TAG, "send ambient $name level $level (${cue!!.directionLabel}, ${"%.0f".format(cue.secondsToLight)}s)")
                    light.setAmbientLightBrightness(area, level, { _, v -> Log.i(TAG, "ambient $name $v ok") }, { Log.w(TAG, "ambient $name brightness failed: ${it.message}") })
                }
            }.onFailure { Log.w(TAG, "ambient command failed", it) }
        }
    }

    /** 좌석 자리에서 본 햇빛 방향 가중치: 옆 창(왼/오), 앞뒤(앞줄은 정면, 뒷줄은 뒤), 지붕(해가 아주 높을 때). */
    private fun seatWeight(cue: AmbientCue, seat: SeatValue): Float {
        val left = seat == SeatValue.ROW_1_LEFT || seat == SeatValue.ROW_2_LEFT || seat == SeatValue.ROW_3_LEFT
        val right = seat == SeatValue.ROW_1_RIGHT || seat == SeatValue.ROW_2_RIGHT || seat == SeatValue.ROW_3_RIGHT
        val front = seat == SeatValue.ROW_1_LEFT || seat == SeatValue.ROW_1_CENTER || seat == SeatValue.ROW_1_RIGHT
        val side = when { left -> cue.weight(AmbientZone.LEFT); right -> cue.weight(AmbientZone.RIGHT); else -> 0f }
        val end = if (front) cue.weight(AmbientZone.FRONT) else cue.weight(AmbientZone.REAR)
        return maxOf(side, end, cue.weight(AmbientZone.ROOF))
    }

    fun release() {
        ambientLastMs = 0L
        runCatching { ambient(null) }
        runCatching { light.unregisterLowBeamLightState(listener) }
        runCatching { vehicle.release() }
    }

    companion object {
        private const val TAG = "LightController"
        /** 햇빛 느낌의 주황 (ARGB). */
        private const val SUN_COLOR = 0xFFFFA020.toInt()
    }
}
