package com.example.hyundai_sun

import ai.pleos.playground.tts.constant.ErrorType
import ai.pleos.playground.tts.constant.Mode
import ai.pleos.playground.tts.listener.EventListener
import ai.pleos.playground.tts.listener.OnInitializeListener
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import ai.pleos.playground.tts.TextToSpeech as PleosTts

/** [VoiceCaptureActivity] 참고. 문장마다 Pleos TTS 로 읽히고, 그 소리를 AudioPlaybackCapture 로 받아 wav 로 쓴다. */
class VoiceCaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    private var lines: String? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cap", "voice capture", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "cap").setContentTitle("음성 녹음 중").setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
        startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        lines = intent?.getStringExtra("lines")
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data) ?: return START_NOT_STICKY
        Thread({ runCatching { capture(projection) }.onFailure { Log.e(TAG, "capture failed", it) }; stopSelf() }, "voice-capture").start()
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun capture(projection: android.media.projection.MediaProjection) {
        // lines: "파일이름=문장|파일이름=문장" (adb 로 넘긴다), 결과는 앱 내부 files/voice_capture
        val rows = (lines ?: "").split('|').mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 } }
        val outDir = File(filesDir, "voice_capture").apply { deleteRecursively(); mkdirs() }
        val ready = CountDownLatch(1)
        val tts = PleosTts(applicationContext, Mode.ON_DEVICE)
        tts.initialize(object : OnInitializeListener {
            override fun onSuccess() { runCatching { tts.setLocale(Locale.KOREA) }; ready.countDown() }
            override fun onFailure(error: ErrorType) { Log.e(TAG, "tts init $error") }
        })
        check(ready.await(60, TimeUnit.SECONDS)) { "tts not ready" }
        tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        var done = CountDownLatch(1)
        tts.addEventListener(object : EventListener {
            override fun onStart() {}
            override fun onReady() {}
            override fun onDone() { done.countDown() }
            override fun onError(error: ErrorType) { Log.w(TAG, "tts error $error"); done.countDown() }
            override fun onStop() { done.countDown() }
            override fun onUpdatedRms(rms: Double) {}
        })
        val rate = 48000
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val rec = AudioRecord.Builder().setAudioFormat(format).setAudioPlaybackCaptureConfig(config)
            .setBufferSizeInBytes(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 8).build()
        rec.startRecording()
        val chunk = ShortArray(2048)
        for ((name, text) in rows) {
            val pcm = java.io.ByteArrayOutputStream()
            done = CountDownLatch(1)
            // 앞에 남은 소리 비우기
            while (rec.read(chunk, 0, chunk.size, AudioRecord.READ_NON_BLOCKING) > 0) {}
            tts.speak(text, true)
            val t0 = System.currentTimeMillis()
            var doneAt = 0L
            var heard = false; var quietMs = 0.0
            while (System.currentTimeMillis() - t0 < 15_000) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n > 0) for (i in 0 until n) { pcm.write(chunk[i].toInt() and 0xFF); pcm.write(chunk[i].toInt() shr 8 and 0xFF) }
                // 말이 나온 뒤 1초 조용하면 끝 (onDone 이 늦게 오거나 안 올 때도)
                if (n > 0) {
                    val loud = (0 until n).any { kotlin.math.abs(chunk[it].toInt()) > 400 }
                    if (loud) { heard = true; quietMs = 0.0 } else if (heard) quietMs += n * 1000.0 / rate
                }
                if (heard && quietMs > 1000) break
                if (doneAt == 0L && done.count == 0L) doneAt = System.currentTimeMillis()
                if (doneAt != 0L && System.currentTimeMillis() - doneAt > 1200) break
            }
            writeWav(File(outDir, name), pcm.toByteArray(), rate)
            Log.i(TAG, "saved $name ${pcm.size()} bytes")
            Thread.sleep(400)
        }
        rec.stop(); rec.release(); tts.release(); projection.stop()
        Log.i(TAG, "all done")
    }

    private fun writeWav(file: File, pcm: ByteArray, rate: Int) {
        RandomAccessFile(file, "rw").use { f ->
            f.setLength(0)
            fun i32(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
            fun i16(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
            f.write("RIFF".toByteArray()); i32(36 + pcm.size); f.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1)
            i32(rate); i32(rate * 2); i16(2); i16(16); f.write("data".toByteArray()); i32(pcm.size); f.write(pcm)
        }
    }

    companion object { private const val TAG = "VoiceCapture" }
}
