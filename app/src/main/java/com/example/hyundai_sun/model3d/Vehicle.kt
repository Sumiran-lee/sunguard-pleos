package com.example.hyundai_sun.model3d

/** 3D 로 그리는 차. 앱은 그랜저, 촬영용 탭은 싼타페(촬영할 실제 차). */
enum class Vehicle(val label: String) {
    GRANDEUR("그랜저"),
    SANTA_FE("싼타페");

    /** 처음 부르면 만들 때까지 기다린다(렌더 스레드에서 부른다). */
    val model: Model3D get() = when (this) { GRANDEUR -> GrandeurModel.model; SANTA_FE -> SantaFeModel.model }
    val isReady: Boolean get() = when (this) { GRANDEUR -> GrandeurModel.isReady; SANTA_FE -> SantaFeModel.isReady }

    /** 실내 카메라(운전석·실내 거울·앞유리)를 올리는 높이. */
    val cabinLift: Double get() = if (this == SANTA_FE) SantaFeModel.INTERIOR_DZ else 0.0
}
