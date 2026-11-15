package com.example.hyundai_sun

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/**
 * 디버그: Pleos TTS 음성을 차(에뮬레이터) 안에서 그대로 녹음한다 (스피커·에뮬레이터 소리 출력을 거치지 않음).
 * files/voice_capture.tsv (파일이름<TAB>문장) 를 넣고
 *   adb shell am start -n com.example.hyundai_sun/.VoiceCaptureActivity
 * 화면 캡처 허용 창에서 "시작"을 누르면 files/voice_capture 폴더에 wav 로 저장된다.
 */
class VoiceCaptureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(pm.createScreenCaptureIntent(), 1)
    }

    @Deprecated("old api")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, VoiceCaptureService::class.java).putExtra("code", resultCode).putExtra("data", data)
                .putExtra("lines", intent.getStringExtra("lines")))
        }
        finish()
    }
}
