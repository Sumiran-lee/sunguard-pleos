package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import com.example.hyundai_sun.R
import com.example.hyundai_sun.model3d.Paint as CarPaint
import com.example.hyundai_sun.parking.AreaKind
import com.example.hyundai_sun.parking.AutoPark
import com.example.hyundai_sun.parking.BuildingTone
import com.example.hyundai_sun.parking.Gear
import com.example.hyundai_sun.parking.P2
import com.example.hyundai_sun.parking.ParkPlan
import com.example.hyundai_sun.parking.ParkingAdvisor
import com.example.hyundai_sun.parking.ParkingLot
import com.example.hyundai_sun.parking.PathPoint
import com.example.hyundai_sun.parking.Recommendation
import com.example.hyundai_sun.parking.Shadows
import com.example.hyundai_sun.parking.Slot
import com.example.hyundai_sun.parking.SlotKind
import com.example.hyundai_sun.sun.SunPosition
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 주차장 항공 화면. 바닥·칸·나무·건물을 바닥 좌표(m)로 그리고, 그림자는 해 위치로 투영한 다각형을 흐린 마스크로 굽는다.
 * 차는 우리 그랜저 모델을 위에서 그린 그림([ParkSprites]).
 *
 * - 둘러보기: 북쪽이 위, 주차장 전체. 빈 칸은 머무는 동안 받는 햇빛만큼 따뜻한 색, 추천 칸은 파란색과 순위.
 * - 자동 주차: 카메라가 차를 따라가며 차 앞이 위(서라운드 뷰처럼). 예상 궤적선·목표 칸·주차 센서 표시.
 * - 완료: 차 주변을 북쪽 위로 보여 준다.
 */
class ParkingLotView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    enum class Mode { OVERVIEW, PARKING, DONE }

    var lot: ParkingLot = ParkingLot.ALL.first()
        set(value) { if (field !== value) { field = value; shadowsDirty = true; snapCamera = true; invalidate() } }

    /** 그림자를 그릴 해. null 이거나 지평선 아래면 그림자 없음. */
    var sun: SunPosition? = null
        set(value) { if (field != value) { field = value; shadowsDirty = true; invalidate() } }

    /** 빈 칸별 머무는 동안 직사광 비율(0~1). 칸 색에 쓴다. */
    var litRatio: Map<String, Double> = emptyMap()
        set(value) { field = value; invalidate() }

    var picks: List<Recommendation> = emptyList()
        set(value) { field = value; invalidate() }

    var selected: String? = null
        set(value) { field = value; invalidate() }

    var mode: Mode = Mode.OVERVIEW
        set(value) { if (field != value) { field = value; invalidate() } }

    var plan: ParkPlan? = null
        set(value) { field = value; invalidate() }

    /** 자동 주차 경과 시간(초). */
    var planT: Double = 0.0
        set(value) { field = value; invalidate() }

    var myPaint: CarPaint = CarPaint.DEFAULT
        set(value) { field = value; invalidate() }

    /** 위·아래에 떠 있는 UI 가 가리는 높이(px). 둘러보기 카메라가 그만큼 피한다. */
    var topInset = 0f
    var bottomInset = 0f
    /** 왼쪽 위 이름표가 가리는 폭(px). 남는 가로 폭 안에서만 오른쪽으로 비킨다. */
    var leftInset = 0f

    var onSlotTap: ((Slot) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun color(res: Int) = ContextCompat.getColor(context, res)

    // ---------- 카메라 (화면 = 회전 · 축척 · 남북 뒤집기)
    private var camX = 0.0
    private var camY = 0.0
    private var camScale = 10.0
    private var camRot = 0.0
    private var snapCamera = true
    private var lastFrame = 0L
    private val world = Matrix()
    private val inverse = Matrix()

    private data class Cam(val x: Double, val y: Double, val scale: Double, val rot: Double, val cy: Float)

    private fun overviewCam(): Cam {
        val pad = dp(18f)
        val h = height - topInset - bottomInset - 2 * pad
        val dx = lot.max.x - lot.min.x
        val dy = lot.max.y - lot.min.y
        val s = min((width - 2 * pad) / dx, h / dy).toDouble()
        // 축척은 그대로 두고, 남는 가로 폭 안에서 이름표 오른쪽으로 비킨다
        val spare = ((width - 2 * pad - dx * s) / 2).toFloat()
        val shift = (leftInset + dp(8f) - (width / 2f - (dx * s / 2).toFloat())).coerceIn(0f, max(0f, spare))
        return Cam((lot.min.x + lot.max.x) / 2 - shift / s, (lot.min.y + lot.max.y) / 2, s, 0.0, topInset + pad + h / 2)
    }

    private fun followCam(p: PathPoint): Cam {
        val c = p.center
        // 움직이는 쪽을 더 보여 준다: 전진이면 차를 아래로, 후진이면 위로
        val ahead = if (p.gear == Gear.R) -2.4 else 3.2
        val focus = c + P2.dir(p.headingDeg) * ahead
        val s = (height - topInset - bottomInset) / 24.0
        return Cam(focus.x, focus.y, s, -p.headingDeg, topInset + (height - topInset - bottomInset) / 2f)
    }

    private fun doneCam(p: PathPoint): Cam {
        val s = (height - topInset - bottomInset) / 34.0
        return Cam(p.center.x, p.center.y, s, 0.0, topInset + (height - topInset - bottomInset) / 2f)
    }

    private var camCy = 0f

    private fun stepCamera(): Boolean {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016 else ((now - lastFrame) / 1e9).coerceIn(0.0, 0.1)
        lastFrame = now
        val p = plan
        val target = when {
            mode == Mode.PARKING && p != null -> followCam(p.at(planT))
            mode == Mode.DONE && p != null -> doneCam(p.final)
            else -> overviewCam()
        }
        if (snapCamera) {
            camX = target.x; camY = target.y; camScale = target.scale; camRot = target.rot; camCy = target.cy
            snapCamera = false
            return false
        }
        val k = 1 - exp(-dt * if (mode == Mode.PARKING) 5.0 else 3.2)
        camX += (target.x - camX) * k
        camY += (target.y - camY) * k
        camScale *= Math.pow(target.scale / camScale, k)
        camRot += angle(target.rot - camRot) * k
        camCy += ((target.cy - camCy) * k).toFloat()
        val moving = hypot(target.x - camX, target.y - camY) * camScale > 0.5 || abs(target.scale / camScale - 1) > 0.002 || abs(angle(target.rot - camRot)) > 0.1
        return moving
    }

    private fun angle(d: Double): Double { val r = (d + 540.0).mod(360.0) - 180.0; return r }

    private fun updateMatrix() {
        world.reset()
        world.postTranslate(-camX.toFloat(), -camY.toFloat())
        world.postScale(camScale.toFloat(), -camScale.toFloat())
        world.postRotate(camRot.toFloat())
        world.postTranslate(width / 2f, camCy)
        world.invert(inverse)
    }

    private val tmp = FloatArray(2)
    private fun screen(p: P2): FloatArray { tmp[0] = p.x.toFloat(); tmp[1] = p.y.toFloat(); world.mapPoints(tmp); return floatArrayOf(tmp[0], tmp[1]) }

    // ---------- 그림자 마스크 (바닥 좌표에 맞춘 ALPHA_8, 소프트웨어로 흐림)
    private var overhead: Bitmap? = null
    private var ambient: Bitmap? = null
    private var carShadows: Bitmap? = null
    private var shadowsDirty = true
    private val maskMatrix = Matrix()

    private fun rebuildShadows() {
        shadowsDirty = false
        overhead?.recycle(); overhead = null
        carShadows?.recycle(); carShadows = null
        ambient?.recycle(); ambient = null
        val w = ((lot.max.x - lot.min.x) * MASK_PPM).toInt()
        val h = ((lot.max.y - lot.min.y) * MASK_PPM).toInt()
        fun canvasFor(b: Bitmap) = Canvas(b).apply {
            translate((-lot.min.x * MASK_PPM).toFloat(), (lot.max.y * MASK_PPM).toFloat())
            scale(MASK_PPM.toFloat(), -MASK_PPM.toFloat())
        }
        // 접지 그늘(AO): 해와 상관없이 차 바닥·건물 밑동·나무 밑동 주변이 어둡다
        val ao = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        canvasFor(ao).apply {
            val carAo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; maskFilter = BlurMaskFilter((0.40 * MASK_PPM).toFloat(), BlurMaskFilter.Blur.NORMAL) }
            for (slot in lot.slots) slot.occupant?.let { drawPolyPx(this, ParkingAdvisor.carOutline(slot.center, it.headingDeg, 4.7, 1.75), carAo) }
            val wallAo = Paint(carAo).apply { maskFilter = BlurMaskFilter((1.1 * MASK_PPM).toFloat(), BlurMaskFilter.Blur.OUTER) }
            for (b in lot.buildings) drawPolyPx(this, b.outline, wallAo)
            for (t in lot.trees) drawPolyPx(this, (0 until 10).map { t.center + P2.dir(it * 36.0) * 0.7 }, carAo)
        }
        ambient = ao
        val s = sun?.takeIf { it.isUp } ?: return
        val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; maskFilter = BlurMaskFilter((0.45 * MASK_PPM).toFloat(), BlurMaskFilter.Blur.NORMAL) }
        val a = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        canvasFor(a).apply {
            // 흐림 반경이 바닥 좌표로 줄어들지 않게 흐림은 픽셀 단위 → 경로를 픽셀로 옮겨서 그린다
            for (b in lot.buildings) drawPolyPx(this, Shadows.prism(b.outline, b.heightM, s), soft)
            for (t in lot.trees) {
                val e = Shadows.tree(t, s)
                val sprite = ParkingArt.treeAlpha(context, t)
                if (sprite != null) drawTreeShadowPx(this, sprite, e, soft) else drawEllipsePx(this, e, soft)
                // 줄기
                drawPolyPx(this, Shadows.prism(listOf(t.center + P2(-0.18, -0.18), t.center + P2(0.18, -0.18), t.center + P2(0.18, 0.18), t.center + P2(-0.18, 0.18)), t.heightM - t.crownRadius * 1.4, s), soft)
            }
        }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val carSoft = Paint(soft).apply { maskFilter = BlurMaskFilter((0.22 * MASK_PPM).toFloat(), BlurMaskFilter.Blur.NORMAL) }
        canvasFor(b).apply {
            for (slot in lot.slots) {
                val car = slot.occupant ?: continue
                for (poly in Shadows.car(slot.center, car.headingDeg, s)) drawPolyPx(this, poly, carSoft)
            }
        }
        overhead = a
        carShadows = b
    }

    /** 바닥 좌표 캔버스에서 흐림 필터가 픽셀 반경으로 먹게, 행렬을 풀고 픽셀 좌표로 그린다. */
    private fun drawPolyPx(c: Canvas, poly: List<P2>, paint: Paint) {
        if (poly.size < 3) return
        val m = c.matrix
        val pts = FloatArray(poly.size * 2)
        poly.forEachIndexed { i, p -> pts[2 * i] = p.x.toFloat(); pts[2 * i + 1] = p.y.toFloat() }
        m.mapPoints(pts)
        c.save(); c.setMatrix(Matrix())
        val path = Path()
        path.moveTo(pts[0], pts[1])
        for (i in 1 until poly.size) path.lineTo(pts[2 * i], pts[2 * i + 1])
        path.close()
        c.drawPath(path, paint)
        c.restore()
    }

    /** 나무 그림 실루엣을 해 반대쪽으로 늘여 그림자로(잎 사이 틈까지). 수관 그림과 같은 방향(위 = 해 방위). */
    private fun drawTreeShadowPx(c: Canvas, alpha: Bitmap, e: Shadows.Ellipse, paint: Paint) {
        val pts = floatArrayOf(e.center.x.toFloat(), e.center.y.toFloat())
        c.matrix.mapPoints(pts)
        val crownPx = (ParkingArt.CROWN_FRACTION * alpha.width / 2).toFloat()
        c.save(); c.setMatrix(Matrix())
        c.translate(pts[0], pts[1])
        c.rotate(e.axisDeg.toFloat())
        c.scale((e.minor * MASK_PPM).toFloat() / crownPx, (e.major * MASK_PPM).toFloat() / crownPx)
        c.drawBitmap(alpha, -alpha.width / 2f, -alpha.height / 2f, paint)
        c.restore()
    }

    private fun drawEllipsePx(c: Canvas, e: Shadows.Ellipse, paint: Paint) {
        val m = c.matrix
        val pts = floatArrayOf(e.center.x.toFloat(), e.center.y.toFloat())
        m.mapPoints(pts)
        c.save(); c.setMatrix(Matrix())
        c.translate(pts[0], pts[1])
        // 바닥 방위 → 화면(북쪽 위): 긴 축이 방위 방향
        c.rotate(e.axisDeg.toFloat())
        val minor = (e.minor * MASK_PPM).toFloat()
        val major = (e.major * MASK_PPM).toFloat()
        c.drawOval(-minor, -major, minor, major, paint)
        c.restore()
    }

    private fun drawMask(canvas: Canvas, mask: Bitmap?, alpha: Float) {
        mask ?: return
        maskMatrix.reset()
        maskMatrix.setScale((1.0 / MASK_PPM).toFloat(), (-1.0 / MASK_PPM).toFloat())
        maskMatrix.postTranslate(lot.min.x.toFloat(), lot.max.y.toFloat())
        maskMatrix.postConcat(world)
        maskPaint.color = color(R.color.ivi_lot_shadow)
        maskPaint.alpha = (alpha * 255).toInt()
        canvas.drawBitmap(mask, maskMatrix, maskPaint)
    }

    // ---------- 그리기
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val path = Path()
    private val rect = RectF()
    private val spriteReady: () -> Unit = { invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); ParkSprites.listen(spriteReady) }
    override fun onDetachedFromWindow() {
        ParkSprites.unlisten(spriteReady)
        overhead?.recycle(); overhead = null; carShadows?.recycle(); carShadows = null; ambient?.recycle(); ambient = null; shadowsDirty = true
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { snapCamera = true }

    private fun poly(points: List<P2>): Path {
        path.reset()
        points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat()) }
        path.close()
        return path
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        if (shadowsDirty) rebuildShadows()
        val animating = stepCamera()
        updateMatrix()
        canvas.drawColor(color(R.color.ivi_lot_street))
        val sunUp = sun?.isUp == true
        val shadowAlpha = sun?.let { (0.16 + 0.20 * min(1.0, it.elevationDeg / 25.0)).toFloat() } ?: 0f

        canvas.save()
        canvas.concat(world)
        drawGround(canvas)
        drawSlots(canvas)
        canvas.restore()

        drawMask(canvas, ambient, 0.34f)
        if (sunUp) drawMask(canvas, carShadows, shadowAlpha * 1.25f)
        val myPose = myPose()
        if (sunUp && myPose != null) drawMyShadow(canvas, myPose)
        drawCars(canvas)
        if (myPose != null) drawCar(canvas, myPose.center, myPose.headingDeg, myPaint, mine = true)
        if (sunUp) drawMask(canvas, overhead, shadowAlpha)

        canvas.save()
        canvas.concat(world)
        drawBuildings(canvas)
        canvas.restore()
        drawTrees(canvas)
        canvas.save()
        canvas.concat(world)
        if (mode == Mode.PARKING) drawGuides(canvas)
        if (mode == Mode.OVERVIEW) drawRoutePreview(canvas)
        canvas.restore()

        drawLabels(canvas)
        if (mode == Mode.PARKING && myPose != null) drawSensors(canvas, myPose)
        drawCompass(canvas)
        if (animating || mode == Mode.PARKING) postInvalidateOnAnimation()
    }

    private fun myPose(): PathPoint? {
        val p = plan
        return when {
            p == null -> null
            mode == Mode.OVERVIEW -> p.points.first()
            else -> p.at(planT)
        }
    }

    private fun drawGround(canvas: Canvas) {
        for (area in lot.areas) {
            when (area.kind) {
                AreaKind.CROSSWALK -> {
                    val xs = area.outline.map { it.x }; val ys = area.outline.map { it.y }
                    fill.color = color(R.color.ivi_lot_line); fill.alpha = 230
                    // 차로 방향(긴 쪽)에 수직인 줄무늬 0.5 m 간격
                    val wide = xs.max() - xs.min() > ys.max() - ys.min()
                    var u = if (wide) xs.min() + 0.25 else ys.min() + 0.25
                    val end = if (wide) xs.max() else ys.max()
                    while (u + 0.45 <= end) {
                        if (wide) canvas.drawRect(u.toFloat(), ys.min().toFloat(), (u + 0.45).toFloat(), ys.max().toFloat(), fill)
                        else canvas.drawRect(xs.min().toFloat(), u.toFloat(), xs.max().toFloat(), (u + 0.45).toFloat(), fill)
                        u += 0.9
                    }
                    fill.alpha = 255
                }
                else -> {
                    fill.color = color(when (area.kind) {
                        AreaKind.ASPHALT -> R.color.ivi_lot_asphalt
                        AreaKind.GRASS -> R.color.ivi_lot_grass
                        AreaKind.SIDEWALK -> R.color.ivi_lot_sidewalk
                        AreaKind.WATER -> R.color.ivi_lot_water
                        AreaKind.PLAZA -> R.color.ivi_lot_plaza
                        else -> R.color.ivi_lot_street
                    })
                    fill.shader = ParkingArt.ground(area.kind)?.let { ParkingArt.shader(context, it) }
                    canvas.drawPath(poly(area.outline), fill)
                    if (ParkingArt.macro(area.kind)) ParkingArt.shader(context, "macro")?.let { fill.shader = it; canvas.drawPath(path, fill) }
                    fill.shader = null
                    if (area.kind == AreaKind.SIDEWALK || area.kind == AreaKind.GRASS || area.kind == AreaKind.PLAZA || area.kind == AreaKind.WATER) {
                        // 연석: 밝은 콘크리트 띠 + 바깥 그늘 선
                        stroke.color = 0x33000000; stroke.strokeWidth = 0.34f
                        canvas.drawPath(path, stroke)
                        stroke.color = if (area.kind == AreaKind.WATER) 0xFFB9B4A8.toInt() else 0xFFDCDFE3.toInt(); stroke.strokeWidth = 0.18f
                        canvas.drawPath(path, stroke)
                    }
                }
            }
        }
        // 바퀴 자국: 순환 통로를 따라 양쪽 바퀴 자리가 조금 어둡다
        stroke.color = 0x0D000000; stroke.strokeWidth = 0.9f
        for (side in listOf(0.8, -0.8)) {
            path.reset()
            lot.circulation.forEachIndexed { i, p ->
                val d = if (i + 1 < lot.circulation.size) lot.circulation[i + 1] - p else p - lot.circulation[i - 1]
                val q = p + (d * (1 / d.length)).right * side
                if (i == 0) path.moveTo(q.x.toFloat(), q.y.toFloat()) else path.lineTo(q.x.toFloat(), q.y.toFloat())
            }
            canvas.drawPath(path, stroke)
        }
        // 진행 방향 화살표
        fill.color = color(R.color.ivi_lot_line); fill.alpha = 210
        for (a in lot.arrows) {
            val f = P2.dir(a.headingDeg); val r = f.right
            val tail = a.at - f * 1.6
            val neck = a.at + f * 0.5
            val tip = a.at + f * 1.6
            val pts = listOf(tail + r * 0.18, neck + r * 0.18, neck + r * 0.6, tip, neck - r * 0.6, neck - r * 0.18, tail - r * 0.18)
            canvas.drawPath(poly(pts), fill)
        }
        fill.alpha = 255
    }

    private fun drawSlots(canvas: Canvas) {
        val picked = picks.map { it.slot.id }
        for (slot in lot.slots) {
            val c = slot.corners // 입구 오른쪽, 입구 왼쪽, 안쪽 왼쪽, 안쪽 오른쪽
            // 칸 바닥 색
            val tint = when {
                slot.kind == SlotKind.EV -> color(R.color.ivi_lot_ev) to 0.16f
                slot.id == selected -> color(R.color.ivi_accent) to (if (mode == Mode.OVERVIEW) 0.34f else 0.22f)
                slot.id in picked && mode == Mode.OVERVIEW -> color(R.color.ivi_accent) to 0.18f
                slot.free && mode == Mode.OVERVIEW -> color(R.color.ivi_sun) to (0.05f + 0.30f * (litRatio[slot.id] ?: 0.0).toFloat())
                else -> null
            }
            // 기름 자국: 칸 가운데 엔진 자리쯤 흐린 얼룩(칸마다 다른 진하기)
            val stain = ((slot.id.hashCode() * 2654435761L) ushr 8 and 255).toInt()
            if (stain > 60) {
                val at = slot.center + slot.out * (if (stain % 2 == 0) 1.1 else -1.1)
                fill.shader = RadialGradient(at.x.toFloat(), at.y.toFloat(), 0.9f, Color.argb(20 + stain / 8, 20, 22, 26), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                canvas.drawCircle(at.x.toFloat(), at.y.toFloat(), 0.9f, fill)
                fill.shader = null
            }
            if (tint != null) {
                fill.color = tint.first; fill.alpha = (tint.second * 255).toInt()
                canvas.drawPath(poly(ParkingAdvisor.carOutline(slot.center, slot.outDeg, slot.depth - 0.24, slot.width - 0.24)), fill)
                fill.alpha = 255
            }
            // ㄷ 자 칸 선(입구는 열림)
            stroke.color = when (slot.kind) {
                SlotKind.EV -> color(R.color.ivi_lot_ev)
                SlotKind.ACCESSIBLE -> color(R.color.ivi_lot_accessible)
                else -> color(R.color.ivi_lot_line)
            }
            stroke.strokeWidth = 0.13f
            stroke.strokeCap = Paint.Cap.BUTT
            path.reset()
            path.moveTo(c[0].x.toFloat(), c[0].y.toFloat()); path.lineTo(c[3].x.toFloat(), c[3].y.toFloat())
            path.lineTo(c[2].x.toFloat(), c[2].y.toFloat()); path.lineTo(c[1].x.toFloat(), c[1].y.toFloat())
            canvas.drawPath(path, stroke)
            stroke.strokeCap = Paint.Cap.ROUND
            if (slot.id == selected || (slot.id in picked && mode == Mode.OVERVIEW)) {
                stroke.color = color(R.color.ivi_accent)
                stroke.strokeWidth = if (slot.id == selected) 0.22f else 0.14f
                canvas.drawPath(poly(ParkingAdvisor.carOutline(slot.center, slot.outDeg, slot.depth - 0.4, slot.width - 0.4)), stroke)
            }
        }
        // 닳은 도색: 아스팔트 질감을 선 위에 옅게 한 번 더
        ParkingArt.shader(context, "asphalt")?.let { tex ->
            fill.shader = tex; fill.alpha = 52
            for (slot in lot.slots) canvas.drawPath(poly(ParkingAdvisor.carOutline(slot.center, slot.outDeg, slot.depth + 0.2, slot.width + 0.2)), fill)
            fill.shader = null; fill.alpha = 255
        }
    }

    private fun drawCars(canvas: Canvas) {
        for (slot in lot.slots) {
            val car = slot.occupant ?: continue
            drawCar(canvas, slot.center, car.headingDeg, car.paint, mine = false)
        }
    }

    /** 차 그림을 화면 좌표에서 돌려 그린다(바닥 좌표의 남북 뒤집기 때문에). */
    private fun drawCar(canvas: Canvas, center: P2, headingDeg: Double, paint: CarPaint, mine: Boolean) {
        val at = screen(center)
        val size = camScale.toFloat()
        val sprite = ParkSprites.get(paint)
        canvas.save()
        canvas.translate(at[0], at[1])
        canvas.rotate((headingDeg + camRot).toFloat())
        if (mine && mode == Mode.OVERVIEW) {
            fill.color = color(R.color.ivi_accent); fill.alpha = 40
            canvas.drawCircle(0f, 0f, 4.2f * size, fill)
            fill.alpha = 255
        }
        if (sprite != null) {
            val k = size / ParkSprites.pixelsPerMeter
            val w = sprite.width * k
            val h = sprite.height * k
            rect.set(-w / 2, -h / 2, w / 2, h / 2)
            canvas.drawBitmap(sprite, null, rect, spritePaint)
        } else {
            // 그림이 준비되기 전: 같은 크기 둥근 차체
            fill.color = paint.rgb or 0xFF000000.toInt()
            rect.set(-0.93f * size, -2.48f * size, 0.93f * size, 2.48f * size)
            canvas.drawRoundRect(rect, 0.6f * size, 0.6f * size, fill)
            fill.color = 0xFF2A3038.toInt()
            rect.set(-0.72f * size, -1.25f * size, 0.72f * size, 1.0f * size)
            canvas.drawRoundRect(rect, 0.4f * size, 0.4f * size, fill)
        }
        canvas.restore()
    }

    private fun drawMyShadow(canvas: Canvas, p: PathPoint) {
        val s = sun ?: return
        fill.color = color(R.color.ivi_lot_shadow)
        fill.alpha = (255 * (0.16 + 0.20 * min(1.0, s.elevationDeg / 25.0)) * 1.25).toInt()
        fill.maskFilter = BlurMaskFilter(max(1f, 0.2f * camScale.toFloat()), BlurMaskFilter.Blur.NORMAL)
        // 흐림은 픽셀 단위라 화면 좌표로 그린다
        for (polyW in Shadows.car(p.center, p.headingDeg, s)) {
            path.reset()
            polyW.forEachIndexed { i, q -> val a = screen(q); if (i == 0) path.moveTo(a[0], a[1]) else path.lineTo(a[0], a[1]) }
            path.close()
            canvas.drawPath(path, fill)
        }
        fill.maskFilter = null
        fill.alpha = 255
    }

    private fun drawBuildings(canvas: Canvas) {
        val sunUp = sun?.isUp == true
        for (b in lot.buildings) {
            fill.color = color(when (b.tone) { BuildingTone.GLASS -> R.color.ivi_lot_roof_glass; BuildingTone.WARM -> R.color.ivi_lot_roof_warm; else -> R.color.ivi_lot_roof })
            fill.shader = ParkingArt.shader(context, ParkingArt.roof(b.tone))
            canvas.drawPath(poly(b.outline), fill)
            fill.shader = null
            // 옥상 난간: 바깥 테두리 밝게, 안쪽 그늘
            val xs = b.outline.map { it.x }; val ys = b.outline.map { it.y }
            val x0 = xs.min() + 0.6; val x1 = xs.max() - 0.6; val y0 = ys.min() + 0.6; val y1 = ys.max() - 0.6
            stroke.color = 0xFFF7F8FA.toInt(); stroke.strokeWidth = 1.0f
            canvas.drawRect((x0 - 0.1).toFloat(), (y0 - 0.1).toFloat(), (x1 + 0.1).toFloat(), (y1 + 0.1).toFloat(), stroke)
            stroke.color = 0x30000000; stroke.strokeWidth = 0.35f
            canvas.drawRect((x0 + 0.55).toFloat(), (y0 + 0.55).toFloat(), (x1 - 0.55).toFloat(), (y1 - 0.55).toFloat(), stroke)
            stroke.color = color(R.color.ivi_lot_roof_edge); stroke.strokeWidth = 0.2f
            canvas.drawPath(poly(b.outline), stroke)
            if (x1 - x0 < 8 || y1 - y0 < 5) continue
            // 옥상 설비(실외기·계단실): 해 반대쪽 짧은 그림자 + 윗면
            val units = listOf(Triple(0.2, 0.3, 1.6), Triple(0.55, 0.62, 2.4), Triple(0.78, 0.25, 1.2), Triple(0.35, 0.78, 1.0))
            for ((u, v, hgt) in units) {
                val cx = x0 + (x1 - x0) * u; val cy = y0 + (y1 - y0) * v
                val box = listOf(P2(cx - 1.6, cy - 1.0), P2(cx + 1.6, cy - 1.0), P2(cx + 1.6, cy + 1.0), P2(cx - 1.6, cy + 1.0))
                if (sunUp) {
                    fill.color = color(R.color.ivi_lot_shadow); fill.alpha = 70
                    canvas.drawPath(poly(Shadows.prism(box, hgt, sun!!)), fill)
                    fill.alpha = 255
                }
                fill.color = 0xFFF1F3F5.toInt()
                canvas.drawPath(poly(box), fill)
                stroke.color = 0xFFB8C0CA.toInt(); stroke.strokeWidth = 0.08f
                canvas.drawPath(path, stroke)
                // 팬 두 개
                stroke.color = 0x55303844; stroke.strokeWidth = 0.06f
                canvas.drawCircle((cx - 0.75).toFloat(), cy.toFloat(), 0.55f, stroke)
                canvas.drawCircle((cx + 0.75).toFloat(), cy.toFloat(), 0.55f, stroke)
            }
        }
    }

    /**
     * 나무: 위에서 본 수관 그림(ParkingArt). 그림 위쪽이 빛 쪽이라 해 방위로 돌려 그린다(해 쪽이 밝다).
     * 바닥 좌표 뒤집기 때문에 화면 좌표에서 그린다.
     */
    private fun drawTrees(canvas: Canvas) {
        val s = sun
        val lightDeg = if (s != null && s.isUp) s.azimuthDeg else 180.0
        for (t in lot.trees) {
            val sprite = ParkingArt.tree(context, t)
            val at = screen(t.center)
            if (sprite == null) {
                fill.color = color(R.color.ivi_lot_tree)
                canvas.drawCircle(at[0], at[1], (t.crownRadius * camScale).toFloat(), fill)
                continue
            }
            val k = (t.crownRadius * camScale / (ParkingArt.CROWN_FRACTION * sprite.width / 2)).toFloat()
            canvas.save()
            canvas.translate(at[0], at[1])
            // 나무마다 조금씩 다른 각도·크기(같은 그림 반복이 안 보이게)
            val jitter = ((t.center.x * 37 + t.center.y * 11).toInt() % 24 - 12).toFloat()
            canvas.rotate((lightDeg + camRot).toFloat() + jitter)
            canvas.scale(k, k)
            spritePaint.alpha = if (s?.isUp == true) 255 else 225
            canvas.drawBitmap(sprite, -sprite.width / 2f, -sprite.height / 2f, spritePaint)
            spritePaint.alpha = 255
            canvas.restore()
        }
    }

    /** 둘러보기: 입구에서 고른 칸까지 갈 길(차 가운데 선, 점선). 후진 구간은 주황. */
    private fun drawRoutePreview(canvas: Canvas) {
        val p = plan ?: return
        stroke.strokeWidth = 0.28f
        stroke.pathEffect = DashPathEffect(floatArrayOf(0.01f, 0.75f), 0f)
        for (gear in listOf(Gear.D, Gear.R)) {
            stroke.color = color(if (gear == Gear.R) R.color.ivi_guide_reverse else R.color.ivi_accent)
            path.reset()
            var open = false
            for (q in p.points) {
                if (q.gear != gear) { open = false; continue }
                val c = q.center
                if (!open) { path.moveTo(c.x.toFloat(), c.y.toFloat()); open = true } else path.lineTo(c.x.toFloat(), c.y.toFloat())
            }
            canvas.drawPath(path, stroke)
        }
        stroke.pathEffect = null
    }

    /** 자동 주차 중 예상 궤적선(뒷바퀴 폭), 목표 칸의 차 윤곽. */
    private fun drawGuides(canvas: Canvas) {
        val p = plan ?: return
        // 목표 자세 윤곽
        val f = p.final
        stroke.color = color(R.color.ivi_accent); stroke.strokeWidth = 0.1f
        stroke.pathEffect = DashPathEffect(floatArrayOf(0.4f, 0.3f), 0f)
        canvas.drawPath(poly(ParkingAdvisor.carOutline(f.center, f.headingDeg, AutoPark.LENGTH, AutoPark.WIDTH)), stroke)
        stroke.pathEffect = null
        val ahead = p.ahead(planT, 7.5)
        if (ahead.size < 2) return
        val reverse = ahead.first().gear == Gear.R
        val c = color(if (reverse) R.color.ivi_guide_reverse else R.color.ivi_accent)
        // 차 폭 띠
        fill.color = c; fill.alpha = 34
        val half = AutoPark.WIDTH / 2
        val edge = { side: Double, q: PathPoint ->
            // 후진이면 차 뒤끝, 전진이면 차 앞끝에서 시작하는 띠
            val f2 = P2.dir(q.headingDeg)
            val end = if (reverse) q.axle - f2 * 1.10 else q.axle + f2 * (AutoPark.LENGTH - 1.10)
            end + f2.right * side
        }
        path.reset()
        ahead.forEachIndexed { i, q -> val e = edge(half, q); if (i == 0) path.moveTo(e.x.toFloat(), e.y.toFloat()) else path.lineTo(e.x.toFloat(), e.y.toFloat()) }
        ahead.asReversed().forEach { q -> val e = edge(-half, q); path.lineTo(e.x.toFloat(), e.y.toFloat()) }
        path.close()
        canvas.drawPath(path, fill)
        fill.alpha = 255
        stroke.color = c; stroke.strokeWidth = 0.12f
        for (side in listOf(half, -half)) {
            path.reset()
            ahead.forEachIndexed { i, q -> val e = edge(side, q); if (i == 0) path.moveTo(e.x.toFloat(), e.y.toFloat()) else path.lineTo(e.x.toFloat(), e.y.toFloat()) }
            canvas.drawPath(path, stroke)
        }
        // 1 m 마다 가로 눈금
        var next = ahead.first().s + 1.0
        for (q in ahead) {
            if (q.s < next) continue
            val a = edge(half, q); val b = edge(-half, q)
            stroke.strokeWidth = 0.07f; stroke.alpha = 150
            canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), stroke)
            stroke.alpha = 255
            next += 1.0
        }
    }

    /** 주차 센서: 범퍼 앞뒤 세 구역, 가장 가까운 장애물까지 거리로 노랑 → 주황 → 빨강. */
    private fun drawSensors(canvas: Canvas, p: PathPoint) {
        val f = P2.dir(p.headingDeg); val r = f.right
        val frontD = AutoPark.LENGTH - 1.10
        val zones = listOf(1.0 to -0.6, 1.0 to 0.0, 1.0 to 0.6, -1.0 to -0.6, -1.0 to 0.0, -1.0 to 0.6)
        val obstacles = lot.slots.mapNotNull { s -> s.occupant?.let { ParkingAdvisor.carOutline(s.center, it.headingDeg) } } + lot.buildings.map { it.outline }
        val near = obstacles.filter { o -> o.any { it.distance(p.center) < 9 } }
        canvas.save(); canvas.concat(world)
        for ((end, side) in zones) {
            val base = p.axle + f * (if (end > 0) frontD + 0.05 else -1.15) + r * (side * AutoPark.WIDTH / 2 * 0.9)
            val d = near.minOfOrNull { distanceToPolygon(base, it) } ?: continue
            if (d > 1.2) continue
            stroke.color = color(when { d < 0.4 -> R.color.ivi_sensor_near; d < 0.75 -> R.color.ivi_sensor_mid; else -> R.color.ivi_sensor_far })
            stroke.strokeWidth = 0.16f
            val out = f * (end * 0.32)
            val a = base + out - r * 0.28
            val b = base + out + r * 0.28
            canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), stroke)
        }
        canvas.restore()
    }

    private fun distanceToPolygon(p: P2, poly: List<P2>): Double {
        var best = Double.MAX_VALUE
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[(i + 1) % poly.size]
            val e = b - a
            val t = (((p - a) dot e) / (e dot e)).coerceIn(0.0, 1.0)
            best = min(best, p.distance(a + e * t))
        }
        return best
    }

    private fun drawLabels(canvas: Canvas) {
        // 건물 이름
        text.textSize = dp(13f)
        for (b in lot.buildings) {
            val c = screen(b.center)
            val x = c[0].coerceIn(dp(50f), width - dp(50f)); val y = c[1].coerceIn(topInset + dp(20f), height - bottomInset - dp(10f))
            text.color = color(R.color.ivi_text_secondary)
            canvas.drawText(b.name, x, y + dp(4f), text)
        }
        // 입구 표시
        val door = screen(lot.door)
        fill.color = color(R.color.ivi_text_primary)
        canvas.drawCircle(door[0], door[1], dp(5f), fill)
        fill.color = Color.WHITE
        canvas.drawCircle(door[0], door[1], dp(2.2f), fill)
        pill(canvas, lot.doorLabel, door[0], door[1] - dp(18f), dark = true)
        if (mode == Mode.OVERVIEW) {
            // 입구 표시는 기다리는 내 차 오른쪽 옆에(차를 가리지 않게)
            val f = P2.dir(P2.compass(lot.circulation[1] - lot.circulation[0]))
            val e = screen(lot.entrance + f * AutoPark.AXLE_TO_CENTER + f.right * 3.6)
            pill(canvas, "입구", e[0], e[1], dark = false)
            // 추천 순위
            picks.forEachIndexed { i, r ->
                val c = screen(r.slot.center)
                val on = r.slot.id == selected
                fill.color = if (on) color(R.color.ivi_accent) else Color.WHITE
                canvas.drawCircle(c[0], c[1], dp(13f), fill)
                stroke.color = color(R.color.ivi_accent); stroke.strokeWidth = dp(2f)
                canvas.drawCircle(c[0], c[1], dp(13f), stroke)
                text.textSize = dp(14f); text.color = if (on) Color.WHITE else color(R.color.ivi_accent)
                canvas.drawText("${i + 1}", c[0], c[1] + dp(5f), text)
            }
        }
        selected?.let { id ->
            val slot = lot.slots.firstOrNull { it.id == id } ?: return@let
            if (mode == Mode.OVERVIEW) {
                val c = screen(slot.mouth + slot.out * 1.4)
                pill(canvas, id, c[0], c[1], dark = false, accent = true)
            }
        }
    }

    private fun pill(canvas: Canvas, label: String, x: Float, y: Float, dark: Boolean, accent: Boolean = false) {
        text.textSize = dp(12f)
        val w = text.measureText(label) + dp(16f)
        val h = dp(22f)
        rect.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        fill.color = when { accent -> color(R.color.ivi_accent); dark -> color(R.color.ivi_text_primary); else -> Color.WHITE }
        fill.setShadowLayer(dp(3f), 0f, dp(1f), 0x33000000)
        canvas.drawRoundRect(rect, h / 2, h / 2, fill)
        fill.clearShadowLayer()
        text.color = if (dark || accent) Color.WHITE else color(R.color.ivi_text_primary)
        canvas.drawText(label, x, y + dp(4.2f), text)
    }

    /** 오른쪽 위 나침반: 북쪽 표시와 해 방향(지도 회전 반영), 가운데 고도. */
    private fun drawCompass(canvas: Canvas) {
        val r = dp(30f)
        val cx = width - dp(20f) - r
        val cy = topInset + dp(20f) + r
        fill.color = Color.WHITE
        fill.setShadowLayer(dp(6f), 0f, dp(2f), 0x26000000)
        canvas.drawCircle(cx, cy, r, fill)
        fill.clearShadowLayer()
        stroke.color = color(R.color.ivi_divider); stroke.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, r - dp(7f), stroke)
        fun at(deg: Double, rr: Float): FloatArray {
            val a = Math.toRadians(deg + camRot)
            return floatArrayOf(cx + (kotlin.math.sin(a) * rr).toFloat(), cy - (kotlin.math.cos(a) * rr).toFloat())
        }
        val n = at(0.0, r - dp(7f))
        text.textSize = dp(10f); text.color = color(R.color.ivi_text_secondary)
        canvas.drawText("N", n[0], n[1] + dp(3.5f), text)
        val s = sun
        if (s != null && s.isUp) {
            val p = at(s.azimuthDeg, r - dp(7f))
            fill.color = color(R.color.ivi_sun)
            canvas.drawCircle(p[0], p[1], dp(6f), fill)
            text.textSize = dp(13f); text.color = color(R.color.ivi_text_primary)
            canvas.drawText("${s.elevationDeg.toInt()}°", cx, cy + dp(5f), text)
        } else {
            text.textSize = dp(11f); text.color = color(R.color.ivi_text_secondary)
            canvas.drawText("밤", cx, cy + dp(4f), text)
        }
    }

    // ---------- 칸 누르기
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mode != Mode.OVERVIEW) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; return true }
            MotionEvent.ACTION_UP -> {
                if (hypot(event.x - downX, event.y - downY) > slop) return true
                val pts = floatArrayOf(event.x, event.y)
                inverse.mapPoints(pts)
                val p = P2(pts[0].toDouble(), pts[1].toDouble())
                val slot = lot.slots.firstOrNull { s ->
                    val local = p - s.center
                    abs(local dot s.out) <= s.depth / 2 && abs(local dot s.out.right) <= s.width / 2
                }
                if (slot != null) { performClick(); onSlotTap?.invoke(slot) }
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private companion object {
        /** 그림자 마스크 해상도(px/m). 그림자는 흐릿해서 낮아도 된다. */
        const val MASK_PPM = 8.0
    }
}
