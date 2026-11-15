package com.example.hyundai_sun.ui.world

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.SystemClock
import com.example.hyundai_sun.cabin.Vec3
import com.example.hyundai_sun.model3d.Mat4
import com.example.hyundai_sun.model3d.cross
import com.example.hyundai_sun.model3d.normalized
import com.example.hyundai_sun.ui.GrandeurView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 고속도로 세계를 그리는 GL 프로그램 (차 셰이더와 별도). 같은 EGL 컨텍스트에서 차보다 먼저 그린다.
 * 하늘(절차적 하늘+구름) → 먼 패스(far 7 km) → 깊이 지우고 가까운 패스(차와 같은 투영) 순서.
 * 해 방향 섀도맵(RGBA 로 깊이 저장, 확장 불필요) 으로 지형·나무·구조물 그림자를 넣는다.
 */
internal class WorldRenderer {
    private val program = GrandeurView.link(WorldShader.VERTEX, WorldShader.FRAGMENT)
    private val skyProgram = GrandeurView.link(WorldShader.SKY_VERTEX, WorldShader.SKY_FRAGMENT)
    private val shadowProgram = GrandeurView.link(WorldShader.SHADOW_VERTEX, WorldShader.SHADOW_FRAGMENT)
    private val loc = HashMap<String, Int>()
    private fun u(name: String) = loc.getOrPut(name) { GLES20.glGetUniformLocation(program, name) }
    private val aPos = GLES20.glGetAttribLocation(program, "aPos")
    private val aNrm = GLES20.glGetAttribLocation(program, "aNrm")
    private val aUv = GLES20.glGetAttribLocation(program, "aUv")
    private val aMat = GLES20.glGetAttribLocation(program, "aMat")
    private val sAttr = intArrayOf(
        GLES20.glGetAttribLocation(shadowProgram, "aPos"), GLES20.glGetAttribLocation(shadowProgram, "aNrm"),
        GLES20.glGetAttribLocation(shadowProgram, "aUv"), GLES20.glGetAttribLocation(shadowProgram, "aMat"))
    private val sVp = GLES20.glGetUniformLocation(shadowProgram, "uVp")
    private val sModel = GLES20.glGetUniformLocation(shadowProgram, "uModel")
    private val sRight = GLES20.glGetUniformLocation(shadowProgram, "uCamRight")
    private val sFoliage = GLES20.glGetUniformLocation(shadowProgram, "uFoliage")
    private val kPos = GLES20.glGetAttribLocation(skyProgram, "aPos")

    private val buffers = IntArray(6) // 0 solid, 1 trees, 2 signs, 3 sky dome, 4 labels, 5 overhead
    private val counts = IntArray(6)
    private var uploaded: WorldChunk? = null
    private val textures = IntArray(3) // 0 표지 아틀라스, 1 섀도맵, 2 나무 잎 아틀라스
    private val shadowFbo = IntArray(1)
    private val shadowDepth = IntArray(1)
    private var skyCount = 0
    private val lightVp = FloatArray(16)
    private val saved = IntArray(4)
    private val clearColor = FloatArray(4)
    private var shadowOk = false
    private val startMs = SystemClock.uptimeMillis()

    init {
        GLES20.glGenBuffers(6, buffers, 0)
        GLES20.glGenTextures(3, textures, 0)
        GLES20.glGenFramebuffers(1, shadowFbo, 0)
        GLES20.glGenRenderbuffers(1, shadowDepth, 0)
        // 표지 아틀라스 기본값(흰색)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[0])
        texParams(GLES20.GL_LINEAR, GLES20.GL_LINEAR)
        val blank = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, blank, 0); blank.recycle()
        // 나무 잎 아틀라스 (절차적으로 그린 침엽수·활엽수 카드, 밉맵)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        texParams(GLES20.GL_LINEAR_MIPMAP_LINEAR, GLES20.GL_LINEAR)
        val foliage = FoliageAtlas.draw()
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, foliage, 0)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        foliage.recycle()
        // 섀도맵
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[1])
        texParams(GLES20.GL_NEAREST, GLES20.GL_NEAREST)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SHADOW_SIZE, SHADOW_SIZE, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, shadowDepth[0])
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, SHADOW_SIZE, SHADOW_SIZE)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, textures[1], 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, shadowDepth[0])
        shadowOk = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        // 하늘 돔 (단위 구)
        val dome = ArrayList<Float>()
        val nu = 32; val nv = 12
        for (j in 0 until nv) for (i in 0 until nu) {
            fun p(ii: Int, jj: Int): FloatArray {
                val a = 2 * PI * ii / nu
                val e = -0.35 + (PI / 2 + 0.35) * jj / nv
                return floatArrayOf((cos(a) * cos(e)).toFloat(), (sin(a) * cos(e)).toFloat(), sin(e).toFloat())
            }
            val p00 = p(i, j); val p10 = p(i + 1, j); val p11 = p(i + 1, j + 1); val p01 = p(i, j + 1)
            for (q in arrayOf(p00, p10, p11, p00, p11, p01)) { dome += q[0]; dome += q[1]; dome += q[2] }
        }
        skyCount = dome.size / 3
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[3])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, dome.size * 4, direct(dome.toFloatArray()), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun texParams(min: Int, mag: Int) {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, min)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, mag)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun direct(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).also { it.position(0) }

    private fun upload(chunk: WorldChunk) {
        if (uploaded === chunk) return
        val arrays = arrayOf(chunk.solid, chunk.trees, chunk.signs, FloatArray(0), chunk.labels, chunk.overhead)
        for (i in 0 until 6) {
            if (i == 3) continue
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[i])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, arrays[i].size * 4, direct(arrays[i]), GLES20.GL_STATIC_DRAW)
            counts[i] = arrays[i].size / WorldMesh.STRIDE
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        chunk.atlas?.let {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[0])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, it, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        uploaded = chunk
    }

    /** 그릴 때 필요한 장면 값. 방향은 모두 차 좌표(x 앞, y 왼쪽, z 위). */
    class Frame(
        val chunk: WorldChunk,
        val distanceM: Double,
        val headingDeg: Double,
        val nearVp: FloatArray,
        val farVp: FloatArray,
        val eye: FloatArray,
        val target: FloatArray,
        val sun: FloatArray,
        val sunIntensity: Float,
        /** 내비 시점: 카메라 가까운 머리 위 다리·고가를 흐리게. */
        val navigation: Boolean,
        val width: Int,
        val height: Int,
        /** 실제 해 고도·상대 방위 (지평선 아래도): 시간대별 하늘색([SkyPalette])을 정한다. */
        val sunElevDeg: Double = 45.0,
        val sunRelDeg: Double = 0.0,
        /** 전조등 켜짐 (차 신호, 없으면 어두울 때 자동). */
        val headlights: Boolean = false,
    )

    fun draw(f: Frame) {
        upload(f.chunk)
        navigation = f.navigation
        val model = f.chunk.path.toCarMatrix(f.distanceM)
        val shadows = shadowOk && f.sunIntensity > 0f
        if (shadows) shadowPass(model, f)

        // 하늘
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(skyProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(skyProgram, "uVp"), 1, false, f.farVp, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uEye"), f.eye[0], f.eye[1], f.eye[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, "uSun"), f.sun[0], f.sun[1], f.sun[2])
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uSunI"), f.sunIntensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uHeading"), Math.toRadians(f.headingDeg).toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uTravel"), (f.distanceM % 100000.0).toFloat())
        val pal = SkyPalette(f.sunElevDeg, f.sunRelDeg)
        fun sky3(n: String, v: FloatArray) = GLES20.glUniform3f(GLES20.glGetUniformLocation(skyProgram, n), v[0], v[1], v[2])
        sky3("uHor", pal.horizon); sky3("uZen", pal.zenith); sky3("uSunCol", pal.sunColor); sky3("uSkySun", pal.sunDir)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uSunset"), pal.sunset)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uNight"), pal.night)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(skyProgram, "uAmbK"), pal.ambient)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[3])
        GLES20.glEnableVertexAttribArray(kPos)
        GLES20.glVertexAttribPointer(kPos, 3, GLES20.GL_FLOAT, false, 12, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, skyCount)
        GLES20.glDisableVertexAttribArray(kPos)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)

        // 세계
        val look = Vec3((f.target[0] - f.eye[0]).toDouble(), (f.target[1] - f.eye[1]).toDouble(), 0.0).normalized()
        val camRight = look.cross(Vec3(0.0, 0.0, 1.0)).normalized()
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(u("uModel"), 1, false, model, 0)
        GLES20.glUniformMatrix4fv(u("uShadowVp"), 1, false, lightVp, 0)
        GLES20.glUniform3f(u("uEye"), f.eye[0], f.eye[1], f.eye[2])
        GLES20.glUniform3f(u("uCamRight"), camRight.x.toFloat(), camRight.y.toFloat(), 0f)
        GLES20.glUniform3f(u("uSun"), f.sun[0], f.sun[1], f.sun[2])
        GLES20.glUniform1f(u("uSunI"), f.sunIntensity)
        GLES20.glUniform3f(u("uHaze"), pal.horizon[0] * 1.06f + 0.02f, pal.horizon[1] * 1.04f + 0.02f, pal.horizon[2])
        GLES20.glUniform3f(u("uZenith"), pal.zenith[0], pal.zenith[1], pal.zenith[2])
        GLES20.glUniform3f(u("uSunCol"), pal.sunColor[0], pal.sunColor[1], pal.sunColor[2])
        GLES20.glUniform1f(u("uAmbK"), pal.ambient)
        val nightK = (1f - ((pal.ambient - 0.30f) / 0.50f).coerceIn(0f, 1f))
        GLES20.glUniform1f(u("uNightK"), nightK)
        GLES20.glUniform1f(u("uHeadlight"), if (f.headlights) 1f else 0f)
        GLES20.glUniform3fv(u("uLamps[0]"), 12, nearestLamps(f.chunk, model), 0)
        GLES20.glUniform1f(u("uShadowOn"), if (shadows) 1f else 0f)
        GLES20.glUniform1f(u("uTexel"), 1f / SHADOW_SIZE)
        GLES20.glUniform1f(u("uZBase"), f.chunk.path.pose(f.distanceM).z.toFloat())
        GLES20.glUniform1f(u("uTime"), ((SystemClock.uptimeMillis() - startMs) % 600000L) / 1000f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[0])
        GLES20.glUniform1i(u("uAtlas"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[1])
        GLES20.glUniform1i(u("uShadow"), 1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        GLES20.glUniform1i(u("uFoliage"), 2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        enableAttribs()
        // 먼 패스
        GLES20.glUniformMatrix4fv(u("uVp"), 1, false, f.farVp, 0)
        drawBatches()
        // 가까운 패스 (차와 같은 투영; 깊이를 지워 차가 세계와 올바르게 겹친다)
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUniformMatrix4fv(u("uVp"), 1, false, f.nearVp, 0)
        drawBatches()
        // 이름표: 깊이 검사 없이 맨 위에 (먼 투영: 화면 위치는 가까운 투영과 같고 멀리까지 잘리지 않는다)
        if (counts[4] > 0) {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthMask(false)
            GLES20.glUniformMatrix4fv(u("uVp"), 1, false, f.farVp, 0)
            bind(4, aPos, aNrm, aUv, aMat)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, counts[4])
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthMask(true)
        }
        disableAttribs()
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    private fun enableAttribs() {
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aNrm)
        GLES20.glEnableVertexAttribArray(aUv); GLES20.glEnableVertexAttribArray(aMat)
    }

    private fun disableAttribs() {
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aNrm)
        GLES20.glDisableVertexAttribArray(aUv); GLES20.glDisableVertexAttribArray(aMat)
    }

    private fun bind(i: Int, p: Int, n: Int, uv: Int, m: Int) {
        val s = WorldMesh.STRIDE * 4
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[i])
        GLES20.glVertexAttribPointer(p, 3, GLES20.GL_FLOAT, false, s, 0)
        GLES20.glVertexAttribPointer(n, 3, GLES20.GL_FLOAT, false, s, 12)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, s, 24)
        GLES20.glVertexAttribPointer(m, 1, GLES20.GL_FLOAT, false, s, 32)
    }

    private var navigation = false

    private fun drawBatches() {
        GLES20.glUniform1f(u("uStyle"), (uploaded?.style ?: 0).toFloat())
        // 지형 무늬 좌표: 덩어리 원점의 실제 위치(동·북 미터)를 4 km 격자에 맞춰 뺀 값. 덩어리를 새로 만들어도 무늬가 제자리
        val ch = uploaded
        if (ch != null && ch.worldUv) {
            val gx = ch.path.anchorLon * 111320.0 * WORLD_COS
            val gy = ch.path.anchorLat * 111320.0
            val bx = kotlin.math.floor(gx / 4096.0) * 4096.0; val by = kotlin.math.floor(gy / 4096.0) * 4096.0
            GLES20.glUniform2f(u("uWorldOff"), (gx - bx).toFloat(), (gy - by).toFloat())
            GLES20.glUniform1f(u("uWorldUv"), 1f)
        } else GLES20.glUniform1f(u("uWorldUv"), 0f)
        for (i in intArrayOf(0, 1, 2, 5)) {
            if (counts[i] == 0) continue
            GLES20.glUniform1f(u("uFade"), if (!navigation) 0f else if (i == 5) 1f else if (i <= 1) 2f else 0f)
            GLES20.glUniform1f(u("uDig"), if (navigation && i <= 1 && ch?.worldUv == true) 1f else 0f)
            bind(i, aPos, aNrm, aUv, aMat)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, counts[i])
        }
        GLES20.glUniform1f(u("uFade"), 0f)
        GLES20.glUniform1f(u("uDig"), 0f)
    }

    private val lampBuf = FloatArray(36)
    /** 차(원점)에 가까운 가로등 12개를 차 좌표로. 모자라면 아주 먼 곳에 둔다. */
    private fun nearestLamps(chunk: WorldChunk, model: FloatArray): FloatArray {
        val h = chunk.lampHeads
        val n = h.size / 3
        val idx = IntArray(12) { -1 }; val dd = FloatArray(12) { Float.MAX_VALUE }
        val cx = FloatArray(n); val cy = FloatArray(n); val cz = FloatArray(n)
        for (i in 0 until n) {
            val x = h[3 * i]; val y = h[3 * i + 1]; val z = h[3 * i + 2]
            cx[i] = model[0] * x + model[4] * y + model[8] * z + model[12]
            cy[i] = model[1] * x + model[5] * y + model[9] * z + model[13]
            cz[i] = model[2] * x + model[6] * y + model[10] * z + model[14]
            val d = (cx[i] - 15f) * (cx[i] - 15f) + cy[i] * cy[i]   // 차 조금 앞 기준
            var k = 11
            if (d >= dd[k]) continue
            while (k > 0 && dd[k - 1] > d) { dd[k] = dd[k - 1]; idx[k] = idx[k - 1]; k-- }
            dd[k] = d; idx[k] = i
        }
        for (k in 0 until 12) {
            val i = idx[k]
            if (i < 0) { lampBuf[3 * k] = 0f; lampBuf[3 * k + 1] = 0f; lampBuf[3 * k + 2] = -1e4f }
            else { lampBuf[3 * k] = cx[i]; lampBuf[3 * k + 1] = cy[i]; lampBuf[3 * k + 2] = cz[i] }
        }
        return lampBuf
    }

    private fun shadowPass(model: FloatArray, f: Frame) {
        // 해 방향 직교 투영: 차 앞 70 m 를 중심으로 ±SHADOW_HALF m. 해가 낮으면(아침) 그림자를 드리우는 건물이 해 쪽으로
        // 수백 m 떨어져 있으므로 광원 카메라를 1.8 km 밖에 두고 깊이 범위를 넓게 잡는다 (차광 계산은 600 m 안의 건물을 본다)
        val sun = Vec3(f.sun[0].toDouble(), f.sun[1].toDouble(), f.sun[2].toDouble())
        val centre = Vec3(70.0, 0.0, 0.0)
        val eye = centre + sun * 1800.0
        val up = if (abs(sun.z) > 0.98) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 0.0, 1.0)
        val view = Mat4.lookAt(eye, centre, up)
        val proj = ortho(-SHADOW_HALF, SHADOW_HALF, -SHADOW_HALF, SHADOW_HALF, 1.0, 3600.0)
        Mat4.multiply(proj, view).copyInto(lightVp)
        // 빌보드 나무는 해에서 본 오른쪽 방향으로 펼쳐 그림자를 만든다
        val lightRight = Vec3(-sun.x, -sun.y, 0.0).normalized().let { if (it.x == 0.0 && it.y == 0.0) Vec3(1.0, 0.0, 0.0) else it.cross(Vec3(0.0, 0.0, 1.0)).normalized() }
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, saved, 0)
        val fb = saved[0]
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, saved, 0)
        GLES20.glGetFloatv(GLES20.GL_COLOR_CLEAR_VALUE, clearColor, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFbo[0])
        GLES20.glViewport(0, 0, SHADOW_SIZE, SHADOW_SIZE)
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(shadowProgram)
        GLES20.glUniformMatrix4fv(sVp, 1, false, lightVp, 0)
        GLES20.glUniformMatrix4fv(sModel, 1, false, model, 0)
        GLES20.glUniform3f(sRight, lightRight.x.toFloat(), lightRight.y.toFloat(), 0f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        GLES20.glUniform1i(sFoliage, 2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        for (a in sAttr) GLES20.glEnableVertexAttribArray(a)
        for (i in intArrayOf(0, 1, 5)) {  // 머리 위 다리·고가도 그림자는 그대로 (흐리게 그려도 그림자는 진하게)
            if (counts[i] == 0) continue
            bind(i, sAttr[0], sAttr[1], sAttr[2], sAttr[3])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, counts[i])
        }
        for (a in sAttr) GLES20.glDisableVertexAttribArray(a)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb)
        GLES20.glViewport(saved[0], saved[1], saved[2], saved[3])
        GLES20.glClearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3])
    }

    /** 후처리 깊이 패스용: 세계를 깊이 프로그램으로 그린다 (호출자가 프로그램·uVp 를 준비). 나무 카드는 뺀다. */
    fun drawDepth(chunk: WorldChunk, distanceM: Double, modelLoc: Int, positionAttr: Int) {
        if (uploaded !== chunk) return
        GLES20.glUniformMatrix4fv(modelLoc, 1, false, chunk.path.toCarMatrix(distanceM), 0)
        for (i in intArrayOf(0, 2)) {
            if (counts[i] == 0) continue
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[i])
            GLES20.glVertexAttribPointer(positionAttr, 3, GLES20.GL_FLOAT, false, WorldMesh.STRIDE * 4, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, counts[i])
        }
    }

    fun release() {
        GLES20.glDeleteBuffers(6, buffers, 0)
        GLES20.glDeleteTextures(3, textures, 0)
        GLES20.glDeleteFramebuffers(1, shadowFbo, 0)
        GLES20.glDeleteRenderbuffers(1, shadowDepth, 0)
        GLES20.glDeleteProgram(program); GLES20.glDeleteProgram(skyProgram); GLES20.glDeleteProgram(shadowProgram)
    }

    companion object {
        const val SHADOW_SIZE = 2048
        const val SHADOW_HALF = 150.0

        fun ortho(l: Double, r: Double, b: Double, t: Double, n: Double, f: Double): FloatArray {
            val m = FloatArray(16)
            m[0] = (2 / (r - l)).toFloat(); m[5] = (2 / (t - b)).toFloat(); m[10] = (-2 / (f - n)).toFloat()
            m[12] = (-(r + l) / (r - l)).toFloat(); m[13] = (-(t + b) / (t - b)).toFloat(); m[14] = (-(f + n) / (f - n)).toFloat(); m[15] = 1f
            return m
        }
    }
}

/** 무늬 좌표용 고정 경도 축척 (한반도 가운데 위도 37.5°). 덩어리 원점마다 달라지지 않게. */
private val WORLD_COS = kotlin.math.cos(Math.toRadians(37.5))
