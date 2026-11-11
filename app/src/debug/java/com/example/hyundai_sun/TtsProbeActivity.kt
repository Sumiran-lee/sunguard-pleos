package com.example.hyundai_sun

import ai.pleos.playground.tts.TextToSpeech
import ai.pleos.playground.tts.constant.ErrorType
import ai.pleos.playground.tts.constant.Mode
import ai.pleos.playground.tts.listener.EventListener
import ai.pleos.playground.tts.listener.OnInitializeListener
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/**
 * Pleos TTS SDK만 따로 시험하는 디버그 화면 (안드로이드 기본 TTS로 넘어가지 않는다).
 * adb shell am start --user 10 -n com.example.hyundai_sun/.TtsProbeActivity --es text "안녕하세요"
 */
class TtsProbeActivity : AppCompatActivity() {

    private lateinit var log: TextView
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        log = TextView(this).apply { textSize = 20f; setPadding(48, 48, 48, 48) }
        setContentView(log)
        val text = intent.getStringExtra("text") ?: "터널을 나가면 바로 정면 눈부심이에요. 선바이저를 내려 두세요."
        report("Pleos TTS 시험: $text")
        runCatching {
            val t = TextToSpeech(this, Mode.ON_DEVICE)
            tts = t
            t.initialize(object : OnInitializeListener {
                override fun onSuccess() {
                    report("initialize 성공")
                    t.addEventListener(object : EventListener {
                        override fun onStart() = report("onStart (말하기 시작)")
                        override fun onReady() = report("onReady")
                        override fun onDone() = report("onDone (다 읽음)")
                        override fun onError(error: ErrorType) = report("onError: $error")
                        override fun onStop() = report("onStop")
                        override fun onUpdatedRms(rms: Double) {}
                    })
                    runCatching { t.setLocale(Locale.KOREA) }.onFailure { report("setLocale 실패: $it") }
                    runCatching { t.speak(text, true) }.onFailure { report("speak 실패: $it") }
                }

                override fun onFailure(error: ErrorType) = report("initialize 실패: $error")
            })
        }.onFailure { report("생성 실패: $it") }
    }

    private fun report(line: String) {
        Log.i(TAG, line)
        runOnUiThread { log.append(line + "\n") }
    }

    override fun onDestroy() {
        runCatching { tts?.stop(); tts?.release() }
        super.onDestroy()
    }

    companion object { private const val TAG = "TtsProbe" }
}

