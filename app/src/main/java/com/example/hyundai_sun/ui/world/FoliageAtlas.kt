package com.example.hyundai_sun.ui.world

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 나무 카드 텍스처를 절차적으로 그린다 (1024×2048, 4열×4행, 칸 256×512).
 * 0행: 침엽수(낙엽송 느낌) 4종, 1행: 활엽수(플라타너스류 가로수) 4종,
 * 2행: 느티나무(단풍 드는 중) 2종 + 은행나무(노랑) 2종, 3행: 소나무(적송) 4종.
 * 가장자리가 들쭉날쭉해 멀리서 카드로 보이지 않게 한다.
 */
internal object FoliageAtlas {
    const val SIZE = 1024
    const val HEIGHT = 2048
    const val ROWS = 4
    const val CELL_W = 256
    const val CELL_H = 512

    fun draw(): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        for (v in 0 until 4) conifer(c, v * CELL_W, 0, Random(11L + v))
        for (v in 0 until 4) broadleaf(c, v * CELL_W, CELL_H, Random(101L + v))
        for (v in 0 until 2) zelkova(c, v * CELL_W, 2 * CELL_H, Random(201L + v))
        for (v in 2 until 4) ginkgo(c, v * CELL_W, 2 * CELL_H, Random(301L + v))
        for (v in 0 until 4) pine(c, v * CELL_W, 3 * CELL_H, Random(401L + v))
        return bmp
    }

    private fun green(r: Random, dark: Float, variant: Int): Int {
        // 종마다 기본 색을 조금 다르게 (청록 ~ 황록)
        val hue = when (variant % 4) { 0 -> 0.00f; 1 -> 0.06f; 2 -> -0.05f; else -> 0.03f }
        val g = (0.30f + 0.32f * (1 - dark)) * (0.85f + 0.3f * r.nextFloat())
        val rr = g * (0.42f + hue * 2.5f)
        val bb = g * (0.30f - hue * 1.5f)
        return Color.rgb((rr * 255).toInt().coerceIn(0, 255), (g * 255).toInt().coerceIn(0, 255), (bb * 255).toInt().coerceIn(0, 255))
    }

    private fun conifer(c: Canvas, ox: Int, oy: Int, r: Random) {
        val variant = (ox / CELL_W)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = ox + CELL_W / 2f
        // 줄기
        paint.color = Color.rgb(62, 44, 30)
        c.drawRect(cx - 5f, oy + 250f, cx + 5f, oy + CELL_H - 6f, paint)
        paint.color = Color.rgb(84, 62, 42)
        c.drawRect(cx - 5f, oy + 250f, cx - 1f, oy + CELL_H - 6f, paint)
        // 가지 층: 위에서 아래로 갈수록 넓어진다. 층마다 아래로 처진 V 자 모양을 따라 바늘잎 뭉치를 찍는다
        val top = oy + 22f
        val bottom = oy + 470f
        val tiers = 11 + r.nextInt(3)
        val path = Path()
        for (t in 0 until tiers) {
            val f = t / (tiers - 1f)
            val y = top + (bottom - top) * (0.02f + 0.98f * f * f.coerceAtLeast(0.15f))
            val hw = 10f + 96f * f * (0.85f + 0.3f * r.nextFloat()) * (if (variant == 2) 0.8f else 1f)
            val droop = 10f + 22f * f
            val clusters = 4 + (hw / 7).toInt()
            for (k in 0 until clusters) {
                val u = (k + r.nextFloat()) / clusters * 2f - 1f  // -1..1 가로 위치
                val x = cx + u * hw
                val yy = y + abs(u) * droop + (r.nextFloat() - 0.5f) * 8f
                val size = 9f + 9f * r.nextFloat() + 4f * (1 - abs(u))
                val dark = (0.35f + 0.5f * f) * (0.6f + 0.4f * abs(u)) * (0.9f + 0.2f * r.nextFloat())
                paint.color = green(r, dark.coerceIn(0f, 1f), variant)
                // 아래로 뾰족한 바늘잎 뭉치
                path.reset()
                path.moveTo(x - size * 0.9f, yy - size * 0.35f)
                path.lineTo(x + size * 0.9f, yy - size * 0.25f)
                path.lineTo(x + size * 0.25f, yy + size * 0.9f)
                path.lineTo(x - size * 0.3f, yy + size * 1.1f)
                path.close()
                c.drawPath(path, paint)
                // 밝은 윗면
                paint.color = green(r, (dark - 0.3f).coerceIn(0f, 1f), variant)
                c.drawOval(x - size * 0.55f, yy - size * 0.45f, x + size * 0.45f, yy + size * 0.1f, paint)
            }
        }
        // 꼭대기
        paint.color = green(r, 0.3f, variant)
        path.reset(); path.moveTo(cx, top - 10f); path.lineTo(cx + 9f, top + 22f); path.lineTo(cx - 9f, top + 22f); path.close()
        c.drawPath(path, paint)
    }

    private fun broadleaf(c: Canvas, ox: Int, oy: Int, r: Random) {
        val variant = (ox / CELL_W)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = ox + CELL_W / 2f
        // 줄기와 큰 가지
        paint.color = Color.rgb(70, 52, 38)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 14f
        c.drawLine(cx, oy + CELL_H - 6f, cx, oy + 300f, paint)
        paint.strokeWidth = 7f
        c.drawLine(cx, oy + 320f, cx - 45f, oy + 230f, paint)
        c.drawLine(cx, oy + 300f, cx + 50f, oy + 215f, paint)
        c.drawLine(cx, oy + 280f, cx + 10f, oy + 190f, paint)
        // 수관: 타원 안에 잎 덩어리(원)를 많이 겹친다. 가장자리는 듬성듬성
        val cy = oy + 190f
        val rx = 100f * (if (variant == 1) 0.85f else 1f)
        val ry = 150f * (if (variant == 3) 1.1f else 1f)
        val blobs = 150
        for (k in 0 until blobs) {
            val a = r.nextFloat() * 6.2832f
            val rad = Math.sqrt(r.nextDouble()).toFloat()
            if (rad > 0.86f && r.nextFloat() < 0.55f) continue
            val x = cx + Math.cos(a.toDouble()).toFloat() * rx * rad
            val y = cy + Math.sin(a.toDouble()).toFloat() * ry * rad
            val size = 12f + 16f * r.nextFloat() * (1.1f - rad * 0.6f)
            // 아래쪽·안쪽이 어둡고 위쪽·바깥 윗부분이 밝다
            val dark = (0.25f + 0.55f * ((y - (cy - ry)) / (2 * ry))).coerceIn(0f, 1f) * (0.8f + 0.4f * r.nextFloat())
            paint.color = green(r, dark, variant + 1)
            c.drawCircle(x, y, size, paint)
            paint.color = green(r, (dark - 0.25f).coerceIn(0f, 1f), variant + 1)
            c.drawCircle(x - size * 0.25f, y - size * 0.3f, size * 0.5f, paint)
        }
        // 잎 사이로 보이는 하늘 구멍 (지우기)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        for (k in 0 until 10) {
            val x = cx + (r.nextFloat() - 0.5f) * rx * 1.4f
            val y = cy + (r.nextFloat() - 0.5f) * ry * 1.4f
            c.drawCircle(x, y, 5f + 7f * r.nextFloat(), paint)
        }
        paint.xfermode = null
        @Suppress("UNUSED_VARIABLE") val unused = max(0, min(1, 0))
    }

    private fun rgb(r: Float, g: Float, b: Float, k: Float) =
        Color.rgb((r * k * 255).toInt().coerceIn(0, 255), (g * k * 255).toInt().coerceIn(0, 255), (b * k * 255).toInt().coerceIn(0, 255))

    /** 잎 덩어리 색: [palette] 중 하나를 무게대로 고르고, 어두운 쪽(아래·안쪽)일수록 어둡게. */
    private fun leaf(r: Random, palette: Array<FloatArray>, weights: FloatArray, dark: Float): Int {
        var x = r.nextFloat() * weights.sum(); var i = 0
        while (i < weights.size - 1 && x > weights[i]) { x -= weights[i]; i++ }
        val p = palette[i]
        val k = (1.15f - 0.75f * dark) * (0.88f + 0.24f * r.nextFloat())
        return rgb(p[0], p[1], p[2], k)
    }

    private fun clearHoles(c: Canvas, r: Random, cx: Float, cy: Float, rx: Float, ry: Float, n: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        for (k in 0 until n) c.drawCircle(cx + (r.nextFloat() - 0.5f) * rx * 1.4f, cy + (r.nextFloat() - 0.5f) * ry * 1.4f, 4f + 6f * r.nextFloat(), paint)
    }

    /** 느티나무: 짧은 줄기에서 가지가 부채꼴로 퍼지는 넓은 우산형 수관. 11월이라 초록·주황·적갈색이 섞인다. */
    private fun zelkova(c: Canvas, ox: Int, oy: Int, r: Random) {
        val variant = ox / CELL_W
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = ox + CELL_W / 2f
        paint.color = Color.rgb(88, 74, 62); paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 15f; c.drawLine(cx, oy + CELL_H - 6f, cx, oy + 340f, paint)
        paint.strokeWidth = 8f
        for (k in -3..3) c.drawLine(cx, oy + 350f, cx + k * 30f, oy + 200f - abs(k) * 8f, paint)
        val palette = arrayOf(
            floatArrayOf(0.36f, 0.46f, 0.16f),  // 남은 초록
            floatArrayOf(0.78f, 0.46f, 0.12f),  // 주황
            floatArrayOf(0.62f, 0.24f, 0.10f),  // 적갈
            floatArrayOf(0.70f, 0.60f, 0.20f),  // 황갈
        )
        val weights = if (variant == 0) floatArrayOf(0.35f, 0.3f, 0.2f, 0.15f) else floatArrayOf(0.15f, 0.35f, 0.35f, 0.15f)
        val cy = oy + 175f; val rx = 118f; val ry = 120f
        for (k in 0 until 170) {
            val a = r.nextFloat() * 6.2832f
            val rad = Math.sqrt(r.nextDouble()).toFloat()
            if (rad > 0.85f && r.nextFloat() < 0.5f) continue
            val x = cx + Math.cos(a.toDouble()).toFloat() * rx * rad
            var y = cy + Math.sin(a.toDouble()).toFloat() * ry * rad
            if (y > cy) y = cy + (y - cy) * 0.55f  // 아래가 평평한 우산형
            val size = 11f + 14f * r.nextFloat() * (1.1f - rad * 0.6f)
            val dark = ((y - (cy - ry)) / (1.6f * ry)).coerceIn(0f, 1f)
            paint.color = leaf(r, palette, weights, dark); c.drawCircle(x, y, size, paint)
            paint.color = leaf(r, palette, weights, (dark - 0.3f).coerceIn(0f, 1f)); c.drawCircle(x - size * 0.25f, y - size * 0.3f, size * 0.5f, paint)
        }
        clearHoles(c, r, cx, cy, rx, ry * 0.8f, 12)
    }

    /** 은행나무: 곧은 줄기, 위로 길쭉한 원뿔·달걀형 수관, 샛노란 잎. */
    private fun ginkgo(c: Canvas, ox: Int, oy: Int, r: Random) {
        val variant = ox / CELL_W
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = ox + CELL_W / 2f
        paint.color = Color.rgb(80, 70, 60); paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 12f; c.drawLine(cx, oy + CELL_H - 6f, cx, oy + 60f, paint)
        val palette = arrayOf(
            floatArrayOf(0.95f, 0.78f, 0.12f),  // 샛노랑
            floatArrayOf(0.88f, 0.66f, 0.08f),  // 진노랑
            floatArrayOf(0.70f, 0.66f, 0.18f),  // 연두빛 남은 잎
        )
        val weights = if (variant == 2) floatArrayOf(0.55f, 0.35f, 0.10f) else floatArrayOf(0.45f, 0.30f, 0.25f)
        val top = oy + 30f; val bottom = oy + 400f
        for (k in 0 until 190) {
            val f = r.nextFloat()  // 0 꼭대기 → 1 아래
            val y = top + (bottom - top) * f
            val hw = (20f + 80f * Math.sqrt(f.toDouble()).toFloat()) * (if (f > 0.85f) (1f - (f - 0.85f) * 3f) else 1f)
            val x = cx + (r.nextFloat() * 2f - 1f) * hw
            val size = 9f + 11f * r.nextFloat()
            val side = abs(x - cx) / 100f
            val dark = (0.15f + 0.5f * f + 0.2f * side).coerceIn(0f, 1f)
            paint.color = leaf(r, palette, weights, dark); c.drawCircle(x, y, size, paint)
            paint.color = leaf(r, palette, weights, (dark - 0.3f).coerceIn(0f, 1f)); c.drawCircle(x - size * 0.2f, y - size * 0.3f, size * 0.45f, paint)
        }
        clearHoles(c, r, cx, (top + bottom) / 2f, 70f, 170f, 10)
    }

    /** 소나무(적송): 붉은 줄기가 조금 휘고, 납작한 잎 뭉치가 층층이 옆으로 퍼진다. 짙은 초록. */
    private fun pine(c: Canvas, ox: Int, oy: Int, r: Random) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = ox + CELL_W / 2f
        val lean = (r.nextFloat() - 0.5f) * 40f
        paint.color = Color.rgb(128, 72, 46); paint.strokeCap = Paint.Cap.ROUND
        val path = Path()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 12f
        path.moveTo(cx, oy + CELL_H - 6f); path.quadTo(cx - lean, oy + 320f, cx + lean * 0.6f, oy + 90f)
        c.drawPath(path, paint)
        val palette = arrayOf(
            floatArrayOf(0.14f, 0.26f, 0.12f),
            floatArrayOf(0.18f, 0.32f, 0.14f),
            floatArrayOf(0.22f, 0.30f, 0.12f),
        )
        val weights = floatArrayOf(0.4f, 0.4f, 0.2f)
        val clumps = 5 + r.nextInt(3)
        for (t in 0 until clumps) {
            val f = t / (clumps - 1f)
            val y = oy + 70f + f * 250f
            val along = (1f - (y - (oy + 90f)) / (CELL_H - 96f)).coerceIn(0f, 1f)
            val stem = cx + lean * 0.6f * along
            val tx = stem + (if (t % 2 == 0) -1 else 1) * (20f + 30f * r.nextFloat()) * (0.4f + f)
            val w = 40f + 50f * (0.3f + f * 0.7f) * (0.8f + 0.4f * r.nextFloat())
            val h = 20f + 14f * r.nextFloat()
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 5f; paint.color = Color.rgb(110, 66, 44)
            c.drawLine(stem, y + 10f, tx, y + 6f, paint)
            paint.style = Paint.Style.FILL
            for (k in 0 until 38) {
                val u = r.nextFloat() * 2f - 1f
                val x = tx + u * w
                val yy = y + (r.nextFloat() - 0.6f) * h * (1f - 0.5f * abs(u))
                val size = 7f + 8f * r.nextFloat()
                val dark = (0.3f + 0.6f * ((yy - (y - h)) / (2 * h))).coerceIn(0f, 1f)
                paint.color = leaf(r, palette, weights, dark); c.drawCircle(x, yy, size, paint)
            }
        }
    }
}
