package com.example.hyundai_sun.vehicle

import android.car.Car
import android.car.VehiclePropertyIds
import android.car.hardware.CarPropertyValue
import android.car.hardware.property.CarPropertyManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** 공개 AAOS 속도 센서. Pleos SDK의 크루즈 목표 속도를 실제 속도로 쓰지 않는다. */
class CarSpeedSource(private val context: Context, private val store: VehicleStore) {
    private var car: Car? = null
    private var properties: CarPropertyManager? = null
    private var released = false
    private var lastLogMs = 0L
    private val callback = object : CarPropertyManager.CarPropertyEventCallback {
        override fun onChangeEvent(value: CarPropertyValue<*>) {
            if (released || value.propertyId != VehiclePropertyIds.PERF_VEHICLE_SPEED) return
            val speed = (value.value as? Float)?.takeIf {
                value.status == CarPropertyValue.STATUS_AVAILABLE && it.isFinite()
            }
            val now = SystemClock.elapsedRealtime()
            store.update { it.copy(speedMps = speed, speedReceivedAtMs = now) }
            if (now - lastLogMs >= 1000) {
                lastLogMs = now
                Log.i(TAG, "PERF_VEHICLE_SPEED mps=$speed")
            }
        }
        override fun onErrorEvent(propertyId: Int, areaId: Int) = unavailable()
    }

    @Suppress("DEPRECATION") // Android 14 AVD에는 신규 subscribePropertyEvents가 없다.
    fun start() {
        try {
            car = Car.createCar(context, Handler(Looper.getMainLooper()), Car.CAR_WAIT_TIMEOUT_DO_NOT_WAIT) { connected, ready ->
                if (released) return@createCar
                if (!ready) {
                    properties = null
                    unavailable()
                    return@createCar
                }
                try {
                    val manager = connected.getCarManager(Car.PROPERTY_SERVICE) as CarPropertyManager
                    properties = manager
                    val subscribed = manager.registerCallback(callback, VehiclePropertyIds.PERF_VEHICLE_SPEED, 5f)
                    Log.i(TAG, "speed subscription=$subscribed")
                    if (!subscribed) unavailable()
                } catch (e: Exception) {
                    Log.w(TAG, "speed subscription failed", e)
                    unavailable()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "car connection failed", e)
            unavailable()
        }
    }

    private fun unavailable() {
        store.update { it.copy(speedMps = null, speedReceivedAtMs = SystemClock.elapsedRealtime()) }
    }

    fun release() {
        released = true
        runCatching { properties?.unregisterCallback(callback) }
        car?.disconnect()
        car = null
    }

    private companion object { const val TAG = "CarSpeedSource" }
}
