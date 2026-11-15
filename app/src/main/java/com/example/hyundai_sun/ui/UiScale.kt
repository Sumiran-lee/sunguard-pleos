package com.example.hyundai_sun.ui

import android.content.Context
import android.content.res.Configuration
import kotlin.math.roundToInt

/**
 * 화면이 dp로 너무 큰 기기(Pleos 차 화면 2560×1440 · 160dpi = 가로 2560dp)에서는 모든 글자·카드가 작게 보인다.
 * 화면 높이가 태블릿(약 760dp)과 비슷해지도록 밀도를 올려, 태블릿에서 맞춘 배치 그대로 크게 보이게 한다.
 * 태블릿·휴대폰처럼 이미 알맞은 기기는 건드리지 않는다.
 */
object UiScale {
    private const val TARGET_HEIGHT_DP = 760

    fun wrap(base: Context): Context {
        val res = base.resources
        val dm = res.displayMetrics
        val cfg = res.configuration
        val heightPx = minOf(dm.widthPixels, dm.heightPixels)
        val heightDp = heightPx / dm.density
        if (heightDp < TARGET_HEIGHT_DP * 1.25f) return base
        val dpi = (160f * heightPx / TARGET_HEIGHT_DP).roundToInt()
        val k = dpi / cfg.densityDpi.toFloat()
        val c = Configuration(cfg).apply {
            densityDpi = dpi
            screenWidthDp = (cfg.screenWidthDp / k).roundToInt()
            screenHeightDp = (cfg.screenHeightDp / k).roundToInt()
            smallestScreenWidthDp = (cfg.smallestScreenWidthDp / k).roundToInt()
        }
        return base.createConfigurationContext(c)
    }
}
