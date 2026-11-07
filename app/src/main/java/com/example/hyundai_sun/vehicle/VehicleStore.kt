package com.example.hyundai_sun.vehicle

import android.os.Handler
import android.os.Looper

/** 차량 값을 어디서 받고 있는지. */
enum class DataSource(val label: String) {
    VEHICLE("차량 API"),
    RELAY("에뮬레이터 차량 데이터"),
    WAITING("차량 연결 대기"),
    SIMULATED("가상 차량 데이터"),
}

/**
 * 현재 차량 상태 보관소. 모든 갱신과 알림은 메인 스레드에서 일어나므로 화면 코드는 스레드를 신경 쓰지 않아도 된다.
 * SDK 콜백이나 소켓 스레드에서 update()를 불러도 된다.
 */
class VehicleStore(initialSource: DataSource, initialState: VehicleState) {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<() -> Unit>()

    var state: VehicleState = initialState
        private set
    var source: DataSource = initialSource
        private set

    fun update(transform: (VehicleState) -> VehicleState) = onMain {
        val next = transform(state)
        if (next != state) {
            state = next
            notifyListeners()
        }
    }

    fun switchTo(source: DataSource, state: VehicleState) = onMain {
        this.source = source
        this.state = state
        notifyListeners()
    }

    fun observe(listener: () -> Unit) {
        listeners += listener
        listener()
    }

    private fun notifyListeners() = listeners.forEach { it() }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
