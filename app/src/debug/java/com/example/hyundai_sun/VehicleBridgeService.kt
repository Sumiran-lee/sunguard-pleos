package com.example.hyundai_sun

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import java.util.concurrent.Executors
import com.example.hyundai_sun.vehicle.CarSpeedSource
import com.example.hyundai_sun.vehicle.DataSource
import com.example.hyundai_sun.vehicle.PleosVehicleSource
import com.example.hyundai_sun.vehicle.VehicleState
import com.example.hyundai_sun.vehicle.VehicleStore

/** 시연용 차량 데이터 동기화. 자동차의 주행 중 화면 제한을 변경하지 않는다. */
class VehicleBridgeService : Service() {
    private lateinit var relay: RelayServer
    @Volatile private var pleos: PleosVehicleSource? = null
    private var speed: CarSpeedSource? = null
    @Volatile private var released = false
    private val sdkWorker = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "태블릿 차량 데이터", NotificationManager.IMPORTANCE_LOW))
        startForeground(1001, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("태블릿에 차량 데이터 전달 중")
            .setContentText("에뮬레이터 속도와 Pleos 좌석 정보를 동기화합니다.")
            .setOngoing(true).build())
        val store = VehicleStore(DataSource.VEHICLE, VehicleState())
        relay = RelayServer().also { it.start() }
        store.observe {
            if (!released) {
                currentState = store.state
                store.state.encode().forEach { (key, value) -> relay.publish(key, value) }
            }
        }
        speed = CarSpeedSource(this, store).also { it.start() }
        // SDK 초기 연결/속성 조회가 오래 걸려도 AAOS 속도 콜백과 중계의 메인 루프를 막지 않는다.
        sdkWorker.execute {
            runCatching {
                val input = PleosVehicleSource(this, store)
                pleos = input
                if (released) input.release() else input.start()
            }.onFailure { Log.w("VehicleBridgeService", "Pleos startup", it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        released = true
        sdkWorker.shutdownNow()
        speed?.release()
        pleos?.release()
        relay.stop()
        currentState = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "vehicle-demo-relay"
        @Volatile var currentState: VehicleState? = null
            private set
    }
}
