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
import ai.pleos.playground.vehicle.listener.WindowPositionListener

/** Emulator-only manual diagnostic, excluded from release builds. */
class BlindProbeActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var vehicle: Vehicle
    private lateinit var output: TextView
    private val areas = linkedMapOf(
        "FL" to WindowArea(WindowValue.ROW_1_LEFT),
        "FR" to WindowArea(WindowValue.ROW_1_RIGHT),
        "RL" to WindowArea(WindowValue.ROW_2_LEFT),
        "RR" to WindowArea(WindowValue.ROW_2_RIGHT),
    )
    private val listeners = mutableMapOf<String, WindowPositionListener>()
    private fun report(s: String) {
        Log.i("BlindProbe", s)
        handler.post { output.append("$s\n") }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply {
            textSize = 20f
            setPadding(28, 92, 28, 28)
            setTextColor(0xff111111.toInt())
            text = "SIDE WINDOW BLIND / Vehicle SDK 2.3.2\nWaiting for service...\n"
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xfffafafa.toInt()); addView(output) })
        vehicle = Vehicle(this).also { it.initialize() }
        handler.postDelayed({ startProbe() }, 4000)
    }
    private fun startProbe() {
        val w = vehicle.getWindow()
        w.checkMoveWindowBlindCapabilities({ c, a ->
            report("MOVE ${c.accessType}: ${a.flatMap { it.values.toList() }}")
            w.checkWindowBlindPositionCapabilities({ pc, bounds ->
                report("POSITION ${pc.accessType}: " + bounds.entries.joinToString { "${it.key.values.joinToString()}=${it.value.minValue}..${it.value.maxValue}" })
                handler.post {
                    areas.forEach { (name, area) ->
                        val listener = object : WindowPositionListener {
                            override fun onWindowPositionUpdated(position: Int?) { report("EVENT $name=$position") }
                            override fun onFailed(e: Exception) { report("EVENT $name FAILED ${e.message}") }
                        }
                        listeners[name] = listener
                        runCatching { w.registerWindowBlindPosition(area, listener) }
                            .onFailure { report("SUBSCRIBE $name FAILED ${it.message}") }
                    }
                    snapshot("BASELINE") { direction(MoveControl.FORWARD) { direction(MoveControl.BACKWARD) { windowControlCheck() } } }
                }
            }, { report("POSITION CHECK FAILED ${it.message}") })
        }, { report("MOVE CHECK FAILED ${it.message}") })
    }
    private fun snapshot(label: String, done: () -> Unit = {}) {
        var remaining = areas.size
        val result = mutableMapOf<String, String>()
        fun receive(name: String, value: String) { handler.post {
            result[name] = value
            remaining--
            if (remaining == 0) {
                report("$label: " + areas.keys.joinToString("  ") { "$it=${result[it]}" })
                done()
            }
        } }
        areas.forEach { (name, area) -> vehicle.getWindow().getCurrentWindowBlindPosition(area,
            { receive(name, it.toString()) }, { receive(name, "ERROR:${it.message}") }) }
    }
    private fun command(move: MoveControl, done: () -> Unit) {
        var remaining = areas.size
        fun complete() { handler.post { remaining--; if (remaining == 0) done() } }
        areas.forEach { (name, area) -> vehicle.getWindow().moveWindowBlind(area, move,
            { _, value -> report("COMMAND $name $move -> $value"); complete() },
            { report("COMMAND $name $move FAILED ${it.message}"); complete() }) }
    }
    private fun direction(move: MoveControl, done: () -> Unit) {
        command(move) {
            handler.postDelayed({ snapshot("$move +1s") }, 1000)
            handler.postDelayed({ snapshot("$move +3s") }, 3000)
            handler.postDelayed({ snapshot("$move +10s") {
                command(MoveControl.STOP) { handler.postDelayed({ done() }, 1000) }
            } }, 10000)
        }
    }
    private fun windowControlCheck() {
        val area = areas.getValue("RR")
        val w = vehicle.getWindow()
        w.getCurrentWindowPosition(area, { old ->
            if (old == null) { report("WINDOW CONTROL: unavailable; DONE"); return@getCurrentWindowPosition }
            val target = if (old == 0) 10 else 0
            report("WINDOW CONTROL: original=$old target=$target")
            w.setWindowPosition(area, target, { _, _ -> handler.postDelayed({
                w.getCurrentWindowPosition(area, { now ->
                    report("WINDOW CONTROL: after3s=$now")
                    w.setWindowPosition(area, old, { _, _ -> handler.postDelayed({
                        w.getCurrentWindowPosition(area, { report("WINDOW RESTORED=$it; DONE") }, { report("RESTORE READ FAILED ${it.message}; DONE") })
                    }, 3000) }, { report("RESTORE FAILED ${it.message}; DONE") })
                }, { report("WINDOW READ FAILED ${it.message}; DONE") })
            }, 3000) }, { report("WINDOW SET FAILED ${it.message}; DONE") })
        }, { report("WINDOW CONTROL FAILED ${it.message}; DONE") })
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::vehicle.isInitialized) {
            listeners.forEach { (name, listener) -> runCatching { vehicle.getWindow().unregisterWindowBlindPosition(areas.getValue(name), listener) } }
            vehicle.release()
        }
        super.onDestroy()
    }
}
