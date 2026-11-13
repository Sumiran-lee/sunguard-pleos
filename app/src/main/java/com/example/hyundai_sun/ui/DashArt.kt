package com.example.hyundai_sun.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface

/**
 * 싼타페 실내 화면에 띄울 그림. 실차는 12.3인치 계기판과 12.3인치 내비(각 1920 × 720, 8:3)가 한 유리 아래 나란히 있다.
 * 3D 모델의 화면 판도 8:3 이라 여기 그림도 모두 8:3 으로 만든다(늘어나지 않게).
 */
object DashArt {
    const val W = 960
    const val H = 360

    /** 계기판: 왼쪽 속도 원, 오른쪽 기어 원, 가운데 시계와 한 줄 안내. */
    fun wideCluster(speedKph: Int, clock: String, note: String, warn: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.drawColor(0xFF06080B.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun ring(cx: Float, sweep: Float) {
            val r = RectF(cx - 138f, 180f - 138f, cx + 138f, 180f + 138f)
            p.style = Paint.Style.STROKE; p.strokeWidth = 9f; p.strokeCap = Paint.Cap.ROUND
            p.color = 0xFF232830.toInt(); c.drawArc(r, 135f, 270f, false, p)
            p.color = 0xFFE9EDF2.toInt(); if (sweep > 0.5f) c.drawArc(r, 135f, sweep, false, p)
            p.style = Paint.Style.FILL
        }
        ring(214f, 270f * (speedKph / 220f).coerceIn(0f, 1f))
        ring(746f, 0f)
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        p.color = 0xFFFFFFFF.toInt(); p.textSize = 120f
        c.drawText("$speedKph", 214f, 216f, p)
        p.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        p.color = 0xFF8C939C.toInt(); p.textSize = 26f
        c.drawText("km/h", 214f, 258f, p)
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        p.color = 0xFFFFFFFF.toInt(); p.textSize = 104f
        c.drawText("D", 746f, 212f, p)
        p.textSize = 24f
        "PRND".forEachIndexed { i, ch ->
            p.color = if (ch == 'D') 0xFFFFFFFF.toInt() else 0xFF5E6670.toInt()
            c.drawText(ch.toString(), 746f + (i - 1.5f) * 34f, 258f, p)
        }
        p.color = 0xFFFFFFFF.toInt(); p.textSize = 34f
        c.drawText(clock, 480f, 120f, p)
        p.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        p.textSize = 27f
        p.color = if (warn) 0xFFF0A53C.toInt() else 0xFFB8BEC6.toInt()
        c.drawText(if (note.length > 13) note.take(12) + "…" else note, 480f, 206f, p)
        return bitmap
    }

    /** 앱 화면 캡처를 8:3 화면에 꽉 차게(늘이지 않고 위아래를 잘라) 맞춘다. source 는 재활용한다. */
    fun fitWide(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(1024, 384, Bitmap.Config.ARGB_8888)
        val bandH = (source.width * 384f / 1024f).toInt().coerceAtMost(source.height)
        val top = ((source.height - bandH) * 0.45f).toInt()
        Canvas(out).drawBitmap(source, Rect(0, top, source.width, top + bandH), Rect(0, 0, 1024, 384), Paint(Paint.FILTER_BITMAP_FLAG))
        source.recycle()
        return out
    }

    /**
     * 내비 화면(촬영용 장면: 주행 화면이 따로 없을 때). 밝은 지도 위 경로, 내 차, 왼쪽 안내 카드, 오른쪽 위 햇빛 알림.
     * @param travelM 주행 거리(도로 눈금이 흐른다)
     */
    fun navScreen(title: String, sub: String, note: String?, warn: Boolean, travelM: Double): Bitmap {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.drawColor(0xFFE8EBEF.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // 주변 길(옅은 흰 띠)과 흐르는 가로 길
        p.color = 0xFFFFFFFF.toInt()
        val shift = ((travelM * 1.6) % 150.0).toFloat()
        var y = -150f + shift
        while (y < H + 20) { c.drawRect(330f, y, 960f, y + 16f, p); y += 150f }
        c.drawRect(450f, 0f, 474f, H.toFloat(), p); c.drawRect(840f, 0f, 858f, H.toFloat(), p)
        // 경로: 가운데 길
        p.color = 0xFFFFFFFF.toInt(); c.drawRect(610f, 0f, 690f, H.toFloat(), p)
        p.color = 0xFF2F6BFF.toInt(); c.drawRect(636f, 0f, 664f, 250f, p)
        // 내 차(위를 향한 화살촉)
        val car = Path().apply { moveTo(650f, 226f); lineTo(682f, 296f); lineTo(650f, 280f); lineTo(618f, 296f); close() }
        p.color = 0xFFFFFFFF.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = 8f; p.strokeJoin = Paint.Join.ROUND; c.drawPath(car, p)
        p.style = Paint.Style.FILL; p.color = 0xFF15181D.toInt(); c.drawPath(car, p)
        // 왼쪽 안내 카드
        p.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(RectF(24f, 24f, 300f, 164f), 26f, 26f, p)
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.create("sans-serif", Typeface.BOLD); p.color = 0xFF15181D.toInt(); p.textSize = 34f
        c.drawText(title, 48f, 84f, p)
        p.typeface = Typeface.create("sans-serif", Typeface.NORMAL); p.color = 0xFF5B636E.toInt(); p.textSize = 25f
        c.drawText(sub, 48f, 128f, p)
        // 햇빛 알림
        if (note != null) {
            p.textSize = 26f; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val w = p.measureText(note) + 76f
            p.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(RectF(24f, 280f, 24f + w, 336f), 28f, 28f, p)
            p.color = if (warn) 0xFFE5484D.toInt() else 0xFFF0A53C.toInt(); c.drawCircle(52f, 308f, 8f, p)
            p.color = 0xFF15181D.toInt(); c.drawText(note, 74f, 317f, p)
        }
        return bitmap
    }
}
