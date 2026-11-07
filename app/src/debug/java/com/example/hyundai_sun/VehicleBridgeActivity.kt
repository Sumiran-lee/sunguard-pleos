package com.example.hyundai_sun

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import com.example.hyundai_sun.vehicle.VehicleState

/** 태블릿 시연용 경량 수신 화면. 에뮬레이터에서 지도/내비를 중복 실행하지 않는다. */
class VehicleBridgeActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private val refresh = object : Runnable {
        override fun run() {
            val state = VehicleBridgeService.currentState ?: VehicleState()
            status.text = "태블릿 차량 데이터 연결\n\n" +
                "AAOS 차량 속도: ${state.speedMps?.let { "%.0f km/h".format(it * 3.6) } ?: "수신 대기"}\n" +
                "Pleos 탑승 좌석: ${state.occupied.filterValues { it }.keys.joinToString { it.label }}\n\n" +
                "태블릿의 기존 화면에서 주행 시작을 누르세요.\nPC 속도 입력: http://127.0.0.1:8766/"
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) { finish(); return }
        status = TextView(this).apply { textSize = 22f; setPadding(40, 40, 40, 40) }
        setContentView(status)
        if (checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED) startSpeed()
        else requestPermissions(arrayOf(PERMISSION), 101)
        handler.post(refresh)
    }

    private fun startSpeed() {
        startForegroundService(Intent(this, VehicleBridgeService::class.java))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startSpeed()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private companion object { const val PERMISSION = "android.car.permission.CAR_SPEED" }
}
