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

    /** Pleos(현대차) 음성으로 미리 녹음해 둔 문장 (assets/voice). 차 밖(태블릿)에서는 이걸 먼저 튼다. */
    private val clips: Map<String, String> by lazy {
        runCatching {
            app.assets.open("voice/index.tsv").bufferedReader().readLines()
                .mapNotNull { line -> line.split(TAB).takeIf { it.size == 2 }?.let { it[1].trim() to it[0] } }.toMap()
        }.getOrDefault(emptyMap())
    }
    private var player: android.media.MediaPlayer? = null

    /** 녹음 문장이 재생 중이면 기다리는 다음 문장들 (앞 문장을 끊지 않는다). */
    private val queue = ArrayDeque<String>()

    private fun playClip(text: String): Boolean {
        val file = clips[text.trim()] ?: return false
        if (player != null) { queue.addLast(text); return true }
        return runCatching {
            val fd = app.assets.openFd("voice/$file")
            player = android.media.MediaPlayer().apply {
                setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                fd.close()
                setOnCompletionListener {
                    it.release(); if (player === it) player = null
                    queue.removeFirstOrNull()?.let { next -> main.postDelayed({ playClip(next) }, 250) }
                }
                prepare(); start()
            }
            true
        }.onFailure { Log.w(TAG, "clip failed: $file", it) }.getOrDefault(false)
    }

    fun speak(text: String) {
        if (!enabled) return
        Log.i(TAG, "speak: $text")
        // 차 안이 아니면(Pleos TTS 없음) 녹음해 둔 현대차 음성을 튼다. 없는 문장만 기본 TTS로
        if (!pleosReady && pleos == null && playClip(text)) return
        if (!pleosReady && pleos == null && clips.isNotEmpty()) Log.w(TAG, "no recorded clip: $text")
        val p = pleos
        val s = system
        when {
            pleosReady && p != null -> runCatching { p.stop(); p.speak(text, true) }
                .onFailure { Log.w(TAG, "Pleos TTS speak failed", it); fallback(text) }
            systemReady && s != null -> s.speak(text, SystemTts.QUEUE_ADD, null, text.hashCode().toString())
            else -> pending = text
        }
    }

    /** 녹음용: Pleos TTS 를 미디어 소리로 내보낸다 (에뮬레이터는 미디어만 PC 스피커로 나온다). */
    fun useMediaUsage() {
        runCatching {
            pleos?.setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        }.onFailure { Log.w(TAG, "setAudioAttributes failed", it) }
    }

    fun release() {
        runCatching { pleos?.stop(); pleos?.release() }
        player?.release(); player = null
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
        private const val TAB = '\u0009'
        /** Pleos 음성 서비스(CAAS) 패키지. 차 이미지에만 있다. */
        private const val PLEOS_SPEECH_PACKAGE = "ai.pleos.playground.caas"
    }
}

