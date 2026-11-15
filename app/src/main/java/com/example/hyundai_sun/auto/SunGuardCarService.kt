package com.example.hyundai_sun.auto

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * 안드로이드 오토 진입점. 휴대폰을 차에 연결하면 이 서비스가 차 화면 전용 UI([CarVehicleScreen])를 띄운다.
 * 휴대폰·태블릿에서 앱을 직접 열면 기존 화면(MainActivity) 그대로다.
 */
class SunGuardCarService : CarAppService() {
    // 시연용: 직접 설치한 앱을 개발자 모드 안드로이드 오토에서 띄우므로 호스트를 가리지 않는다.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = CarVehicleScreen(carContext)
    }
}
