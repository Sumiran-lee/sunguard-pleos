package com.example.hyundai_sun.vehicle

import android.content.Context
import android.util.Log
import ai.pleos.playground.vehicle.Vehicle
import ai.pleos.playground.vehicle.api.model.area.SeatArea
import ai.pleos.playground.vehicle.constant.area.SeatValue
import ai.pleos.playground.vehicle.constant.control.VehicleGear
import ai.pleos.playground.vehicle.constant.unit.TemperatureUnit
import ai.pleos.playground.vehicle.listener.GearSelectionListener
import ai.pleos.playground.vehicle.listener.HvacTemperatureListener
import ai.pleos.playground.vehicle.listener.SeatBeltBuckledStateListener
import ai.pleos.playground.vehicle.listener.SeatOccupancyListener

/**
 * 에뮬레이터(차량)에서 Pleos Vehicle SDK로 값을 읽어 store에 넣는다.
 * 2026-10-29 에뮬레이터 확인 결과: 탑승·벨트 5좌석, 설정온도 운전석/조수석, 실내온도, 기어 모두 동작.
 */
class PleosVehicleSource(context: Context, private val store: VehicleStore) {

    private val vehicle = Vehicle(context).also { it.initialize() }
    private val cleanups = mutableListOf<() -> Unit>()

    private val seatValues = mapOf(
        Seat.DRIVER to SeatValue.ROW_1_LEFT,
        Seat.PASSENGER to SeatValue.ROW_1_RIGHT,
        Seat.REAR_LEFT to SeatValue.ROW_2_LEFT,
        Seat.REAR_CENTER to SeatValue.ROW_2_CENTER,
        Seat.REAR_RIGHT to SeatValue.ROW_2_RIGHT,
        Seat.THIRD_LEFT to SeatValue.ROW_3_LEFT,
        Seat.THIRD_CENTER to SeatValue.ROW_3_CENTER,
        Seat.THIRD_RIGHT to SeatValue.ROW_3_RIGHT,
    )

    fun start() {
        watchSeats()
        watchClimate()
        watchGear()
        readVin()
    }

    /** 테스트용 차량 제어. 결과(성공/실패 문장)는 메인 스레드가 아닐 수 있다. */
    enum class Control(val label: String) {
        WINDOW_OPEN("2열 오른쪽 창문 열기"),
        WINDOW_CLOSE("2열 오른쪽 창문 닫기"),
        BLIND_FORWARD("2열 오른쪽 블라인드 앞으로"),
        BLIND_BACKWARD("2열 오른쪽 블라인드 뒤로"),
        TRUNK_OPEN("트렁크 열기"),
        TRUNK_CLOSE("트렁크 닫기"),
    }

    fun control(c: Control, onResult: (String) -> Unit) {
        val fail = { e: Exception -> onResult("${c.label} 실패: ${e.message}") }
        val window = vehicle.getWindow()
        val r2 = ai.pleos.playground.vehicle.api.model.area.WindowArea(ai.pleos.playground.vehicle.constant.area.WindowValue.ROW_2_RIGHT)
        val trunk = ai.pleos.playground.vehicle.api.model.area.DoorArea(ai.pleos.playground.vehicle.constant.area.DoorValue.REAR)
        try {
            when (c) {
                Control.WINDOW_OPEN, Control.WINDOW_CLOSE -> window.setWindowPosition(r2, if (c == Control.WINDOW_OPEN) WINDOW_OPEN_POS else 0, { _, v ->
                    window.getCurrentWindowPosition(r2, { now -> onResult("${c.label} 요청 $v → 지금 위치 $now") }, fail)
                }, fail)
                Control.BLIND_FORWARD, Control.BLIND_BACKWARD -> window.moveWindowBlind(
                    r2,
                    if (c == Control.BLIND_FORWARD) ai.pleos.playground.vehicle.constant.control.MoveControl.FORWARD else ai.pleos.playground.vehicle.constant.control.MoveControl.BACKWARD,
                    { _, _ -> window.getCurrentWindowBlindPosition(r2, { now -> onResult("${c.label} 요청 성공 → 지금 위치 $now") }, fail) },
                    fail,
                )
                Control.TRUNK_OPEN, Control.TRUNK_CLOSE -> vehicle.getDoor().setDoorPosition(trunk, if (c == Control.TRUNK_OPEN) WINDOW_OPEN_POS else 0, { _, v ->
                    vehicle.getDoor().getCurrentDoorPosition(trunk, { now -> onResult("${c.label} 요청 $v → 지금 위치 $now") }, fail)
                }, fail)
            }
        } catch (e: Exception) {
            fail(e)
        }
    }

    fun release() {
        cleanups.forEach { runCatching(it) }
        vehicle.release()
    }

    private fun watchSeats() {
        val seat = vehicle.getSeat()
        seatValues.forEach { (s, value) ->
            val area = SeatArea(value)
            val onOccupancy = { raw: Boolean? ->
                val occupied = SeatOccupancyDecode.decode(raw, android.os.Build.FINGERPRINT)
                Log.i(TAG, "seat=$s sdk=$raw occupied=$occupied")
                if (occupied != null) store.update { it.copy(occupied = it.occupied + (s to occupied)) }
            }
            val onBelt = { v: Boolean? -> if (v != null) store.update { it.copy(belted = it.belted + (s to v)) } }

            guard("occupancy $s") {
                seat.getCurrentSeatOccupancy(area, onOccupancy, ::logFailure)
                val listener = object : SeatOccupancyListener {
                    override fun onSeatOccupancyUpdated(occupied: Boolean?) = onOccupancy(occupied)
                    override fun onFailed(e: Exception) = logFailure(e)
                }
                seat.registerSeatOccupancy(area, listener)
                cleanups += { seat.unregisterSeatOccupancy(area, listener) }
            }
            guard("belt $s") {
                seat.getCurrentSeatBeltBuckledState(area, onBelt, ::logFailure)
                val listener = object : SeatBeltBuckledStateListener {
                    override fun onSeatBeltBuckledStateUpdated(buckled: Boolean?) = onBelt(buckled)
                    override fun onFailed(e: Exception) = logFailure(e)
                }
                seat.registerSeatBeltBuckledState(area, listener)
                cleanups += { seat.unregisterSeatBeltBuckledState(area, listener) }
            }
        }
    }

    private fun watchClimate() {
        val hvac = vehicle.getHVAC()

        val cabinArea = SeatArea(SeatValue.ROW_1_LEFT)
        val onCabin = { t: Float? -> if (t != null) store.update { it.copy(cabinTemperature = t) } }
        guard("cabin temperature") {
            hvac.getHvacTemperatureCurrent(cabinArea, onCabin, ::logFailure)
            val listener = object : HvacTemperatureListener {
                override fun onHvacTemperatureUpdated(temperature: Float?) = onCabin(temperature)
                override fun onFailed(e: Exception) = logFailure(e)
            }
            hvac.registerHvacTemperatureCurrent(cabinArea, listener)
            cleanups += { hvac.unregisterHvacTemperatureCurrent(cabinArea, listener) }
        }

        listOf(Seat.DRIVER, Seat.PASSENGER).forEach { s ->
            val area = SeatArea(seatValues.getValue(s))
            val onSet = { t: Float? -> if (t != null) store.update { it.copy(setTemperature = it.setTemperature + (s to t)) } }
            guard("set temperature $s") {
                hvac.getHvacTemperature(area, TemperatureUnit.CELSIUS, onSet, ::logFailure)
                val listener = object : HvacTemperatureListener {
                    override fun onHvacTemperatureUpdated(temperature: Float?) = onSet(temperature)
                    override fun onFailed(e: Exception) = logFailure(e)
                }
                hvac.registerHvacTemperature(area, listener)
                cleanups += { hvac.unregisterHvacTemperature(area, listener) }
            }
        }
    }

    private fun watchGear() {
        val gear = vehicle.getGear()
        val onGear = { g: VehicleGear? -> store.update { it.copy(gear = g.toGear()) } }
        guard("gear") {
            gear.getCurrentGearSelectionState(onGear, ::logFailure)
            val listener = object : GearSelectionListener {
                override fun onSelected(g: VehicleGear?) = onGear(g)
                override fun onFailed(e: Exception) = logFailure(e)
            }
            gear.registerGearSelection(listener)
            cleanups += { gear.unregisterGearSelection(listener) }
        }
    }

    /** 차대번호 (차종을 알아내는 데 쓴다). 에뮬레이터는 "invalid". */
    private fun readVin() {
        guard("vin") {
            vehicle.getCarInfo().getVINInfo({ vin ->
                Log.i(TAG, "VIN 받음 (${vin?.length ?: 0}자)")
                if (vin != null) store.update { it.copy(vin = vin) }
            }, ::logFailure)
        }
    }

    private fun VehicleGear?.toGear() = when (this) {
        VehicleGear.GEAR_PARK -> Gear.PARK
        VehicleGear.GEAR_REVERSE -> Gear.REVERSE
        VehicleGear.GEAR_NEUTRAL -> Gear.NEUTRAL
        null, VehicleGear.GEAR_UNKNOWN -> Gear.UNKNOWN
        else -> Gear.DRIVE // GEAR_DRIVE, GEAR_1~9
    }

    private inline fun guard(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "$what failed", e)
        }
    }

    private fun logFailure(e: Exception) {
        Log.w(TAG, "vehicle callback failed", e)
    }

    private companion object {
        const val TAG = "PleosVehicleSource"
        /** 에뮬레이터 창문 위치 범위가 0~10 이라 끝까지 연 값. */
        const val WINDOW_OPEN_POS = 10
    }
}
