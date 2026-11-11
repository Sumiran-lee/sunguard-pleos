package com.example.hyundai_sun.vehicle

import ai.pleos.playground.tts.constant.ErrorType
import ai.pleos.playground.tts.constant.Mode
import ai.pleos.playground.tts.listener.OnInitializeListener
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.Locale
import ai.pleos.playground.tts.TextToSpeech as PleosTts
import android.speech.tts.TextToSpeech as SystemTts

/**
 * 음성 안내. 차(Pleos)에서는 Pleos TTS SDK로 말하고, 차량 음성 서비스가 없는 곳(태블릿)이나
 * Pleos TTS 초기화가 실패하면 안드로이드 기본 TTS로 말한다. 모든 호출은 메인 스레드에서.
 */
class VoiceGuide(context: Context) {

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var pleos: PleosTts? = null
    private var pleosReady = false
    private var system: SystemTts? = null
    private var systemReady = false
    /** 엔진이 준비되기 전에 들어온 마지막 문장. */
    private var pending: String? = null
    var enabled = true

    init {
        if (hasPleosSpeech()) startPleos() else startSystem()
    }

    fun speak(text: String) {
        if (!enabled) return
        Log.i(TAG, "speak: $text")
        val p = pleos
        val s = system
        when {
            pleosReady && p != null -> runCatching { p.stop(); p.speak(text, true) }
                .onFailure { Log.w(TAG, "Pleos TTS speak failed", it); fallback(text) }
            systemReady && s != null -> s.speak(text, SystemTts.QUEUE_FLUSH, null, text.hashCode().toString())
            else -> pending = text
        }
    }

    fun release() {
        runCatching { pleos?.stop(); pleos?.release() }
        system?.shutdown()
        pleos = null
        system = null
        pleosReady = false
        systemReady = false
    }

    private fun hasPleosSpeech(): Boolean =
        app.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE) &&
            runCatching { app.packageManager.getPackageInfo(PLEOS_SPEECH_PACKAGE, 0) }.isSuccess

    private fun startPleos() {
        runCatching {
            // 서버 TTS는 Pleos 클라이언트 키가 필요해서 차 안 엔진만 쓴다
            val tts = PleosTts(app, Mode.ON_DEVICE)
            pleos = tts
            tts.initialize(object : OnInitializeListener {
                override fun onSuccess() = main.post {
                    Log.i(TAG, "Pleos TTS ready")
                    runCatching { tts.setLocale(Locale.KOREA) }
                    pleosReady = true
                    pending?.let { pending = null; speak(it) }
                }.let { }

                override fun onFailure(error: ErrorType) = main.post {
                    Log.w(TAG, "Pleos TTS init failed: $error, using Android TTS")
                    fallback(null)
                }.let { }
            })
        }.onFailure { Log.w(TAG, "Pleos TTS unavailable", it); fallback(null) }
    }

    private fun fallback(text: String?) {
        pleosReady = false
        if (text != null) pending = text
        if (system == null) startSystem()
    }

    private fun startSystem() {
        system = SystemTts(app) { status ->
            main.post {
                if (status != SystemTts.SUCCESS) {
                    Log.w(TAG, "Android TTS init failed: $status")
                    return@post
                }
                system?.language = Locale.KOREAN
                systemReady = true
                Log.i(TAG, "Android TTS ready")
                pending?.let { pending = null; speak(it) }
            }
        }
    }

    companion object {
        private const val TAG = "VoiceGuide"
        /** Pleos 음성 서비스(CAAS) 패키지. 차 이미지에만 있다. */
        private const val PLEOS_SPEECH_PACKAGE = "ai.pleos.playground.caas"
    }
}

