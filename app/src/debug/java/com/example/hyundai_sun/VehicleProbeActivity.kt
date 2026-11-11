package com.example.hyundai_sun

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ai.pleos.playground.vehicle.Vehicle
import ai.pleos.playground.vehicle.api.model.area.WindowArea
import ai.pleos.playground.vehicle.constant.area.WindowValue
import ai.pleos.playground.vehicle.constant.control.MoveControl

/** Debug-only SDK verification; absent from release builds. */
class VehicleProbeActivity : Activity() {
    private lateinit var vehicle: Vehicle
    private lateinit var output: TextView
    private fun names(a: Iterable<WindowArea>) = a.joinToString { it.values.joinToString("+") }
    private fun names(m: Map<WindowArea, *>) = m.entries.joinToString { "${it.key.values.joinToString("+")}=${it.value}" }
    private fun report(s: String) { Log.i("VehicleProbe", s); runOnUiThread { output.append("$s\n") } }
    private val failure: (Exception) -> Unit = { report("FAILED: ${it.javaClass.simpleName}: ${it.message}") }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 16, 24, 16) }
        output = TextView(this).apply { textSize = 16f; setTextColor(0xff111111.toInt()) }
        fun button(label: String, action: () -> Unit) {
            list.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        }
        vehicle = Vehicle(this).also { it.initialize() }
        val w = vehicle.getWindow()
        button("1. READ SDK CAPABILITIES") {
            output.text = "Pleos Vehicle 2.3.2 / running emulator\n"
            vehicle.getCarInfo().getVINInfo({ report("VIN=$it") }, failure)
            w.checkWindowPositionCapabilities({ c, m -> report("Window: ${c.accessType} ${names(m)}") }, failure)
            w.checkMoveWindowBlindCapabilities({ c, a -> report("Blind move: ${c.accessType} ${names(a)}") }, failure)
            w.checkWindowBlindPositionCapabilities({ c, m -> report("Blind position: ${c.accessType} ${names(m)}") }, failure)
            w.checkSmartGlassStateCapabilities({ c -> report("Smart glass power: ${c.accessType}") }, failure)
            w.checkSmartGlassLevelCapabilities({ c, m -> report("Smart glass level: ${c.accessType} ${names(m)}") }, failure)
            w.checkSmartGlassZoneStateCapabilities({ c, a -> report("Smart glass zones: ${c.accessType} ${names(a)}") }, failure)
            vehicle.getSeat().checkSeatOccupancyCapabilities({ c, a -> report("Seat occupancy: ${c.accessType} $a") }, failure)
            vehicle.getSeat().checkSeatBeltBuckledCapabilities({ c, a -> report("Seat belts: ${c.accessType} $a") }, failure)
        }
        button("2. ROOF 1 OPEN / SMART GLASS ON / BLIND FORWARD") {
            val roof = WindowArea(WindowValue.ROOF_TOP_1)
            w.setWindowPosition(roof, 10, { a, v -> report("Roof open command: $a $v"); w.getCurrentWindowPosition(roof, { report("Roof readback=$it") }, failure) }, failure)
            w.setSmartGlassState(true, { report("Smart glass power result=$it") }, failure)
            w.getSmartGlassConfig(roof, { report("Roof glass config=$it") }, failure)
            w.moveWindowBlind(roof, MoveControl.FORWARD, { a, v -> report("Roof blind command: $a $v"); w.getCurrentWindowBlindPosition(roof, { report("Roof blind readback=$it") }, failure) }, failure)
        }
        button("3. REAR RIGHT BLIND FORWARD") {
            val a = WindowArea(WindowValue.ROW_2_RIGHT)
            w.getCurrentWindowBlindPosition(a, { report("Rear right blind before=$it") }, failure)
            w.moveWindowBlind(a, MoveControl.FORWARD, { _, v -> report("Rear right blind command=$v"); w.getCurrentWindowBlindPosition(a, { report("Rear right blind after=$it") }, failure) }, failure)
        }
        list.addView(output)
        setContentView(ScrollView(this).apply { setBackgroundColor(0xfff5f5f5.toInt()); addView(list) })
        // Explicitly opt-in automation for adb verification when emulator touch input is unavailable.
        if (intent.getBooleanExtra("runProbe", false)) {
            list.postDelayed({ list.getChildAt(0).performClick() }, 3000)
            list.postDelayed({ list.getChildAt(1).performClick() }, 6000)
            list.postDelayed({ list.getChildAt(2).performClick() }, 9000)
        }
    }
    override fun onDestroy() { vehicle.release(); super.onDestroy() }
}
