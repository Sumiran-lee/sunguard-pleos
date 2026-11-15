package com.example.hyundai_sun.vehicle

import ai.pleos.playground.vehicle.Vehicle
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

    fun release() {
        runCatching { light.unregisterLowBeamLightState(listener) }
        runCatching { vehicle.release() }
    }

    companion object {
        private const val TAG = "LightController"
    }
}
