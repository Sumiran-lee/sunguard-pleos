package com.example.hyundai_sun

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import ai.pleos.playground.vehicle.Vehicle
import ai.pleos.playground.vehicle.api.model.area.WindowArea
import ai.pleos.playground.vehicle.constant.area.WindowValue
import ai.pleos.playground.vehicle.constant.control.MoveControl
import ai.pleos.playground.vehicle.constant.control.SmartGlassZoneCommand

/** Labels each real SDK call so unsupported property/area failures are distinguishable. */
class ShadeAuditActivity : Activity() {
    private lateinit var vehicle: Vehicle
    private lateinit var output: TextView
    private val handler = Handler(Looper.getMainLooper())
    private fun report(s: String) {
        Log.i("ShadeAudit", s)
        runOnUiThread { output.append("$s\n") }
    }
    private fun fail(name: String): (Exception) -> Unit = { report("$name: FAILED ${it.message}") }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply {
            textSize = 18f
            setTextColor(0xff111111.toInt())
            setPadding(24, 88, 24, 20)
            text = "차양 SDK 종합 검증 · Vehicle 2.3.2\n"
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xfffafafa.toInt()); addView(output) })
        vehicle = Vehicle(this).also { it.initialize() }
        handler.postDelayed({ audit() }, 4000)
    }
    private fun audit() {
        val w = vehicle.getWindow()
        w.checkSmartGlassStateCapabilities({ report("스마트 글라스 전원 지원: ${it.accessType}") }, fail("스마트 글라스 전원 지원"))
        w.checkSmartGlassLevelCapabilities({ c, a ->
            report("스마트 글라스 농도 지원: ${c.accessType}, ${a.keys.flatMap { it.values.toList() }}")
            a.forEach { (area, range) ->
                w.setSmartGlassLevel(area, range.minValue, { _, v -> report("글라스 농도 명령: $v") }, fail("글라스 농도 명령"))
            }
        }, fail("스마트 글라스 농도 지원"))
        w.checkSmartGlassZoneStateCapabilities({ c, a -> report("스마트 글라스 구역 지원: ${c.accessType}, ${a.flatMap { it.values.toList() }}") }, fail("스마트 글라스 구역 지원"))
        w.getCurrentSmartGlassState({ report("스마트 글라스 전원 읽기: $it") }, fail("스마트 글라스 전원 읽기"))
        w.setSmartGlassState(true, { report("스마트 글라스 ON 응답: $it") }, fail("스마트 글라스 ON"))
        w.setSmartGlassState(false, { report("스마트 글라스 OFF 응답: $it") }, fail("스마트 글라스 OFF"))
        listOf(WindowValue.ROOF_TOP_1, WindowValue.ROOF_TOP_2).forEach { value ->
            val roof = WindowArea(value)
            w.getSmartGlassConfig(roof, { config ->
                report("$value 글라스 구성: $config")
                if (config != null && config.zoneCount > 0) {
                    w.setSmartGlassZoneState(roof, List(config.zoneCount) { SmartGlassZoneCommand.ON },
                        { _, v -> report("$value 구역 명령: $v") }, fail("$value 구역 명령"))
                }
            }, fail("$value 글라스 구성"))
            w.getCurrentWindowBlindPosition(roof, { report("$value 차양막 위치: $it") }, fail("$value 차양막 위치"))
            listOf(MoveControl.FORWARD, MoveControl.BACKWARD, MoveControl.STOP).forEach { move ->
                w.moveWindowBlind(roof, move, { _, v -> report("$value 차양막 $move 응답: $v") }, fail("$value 차양막 $move"))
            }
        }
        handler.postDelayed({ report("검증 호출 완료 · 성공 응답과 실제 위치 변화는 별도 판정") }, 12000)
    }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); vehicle.release(); super.onDestroy() }
}
