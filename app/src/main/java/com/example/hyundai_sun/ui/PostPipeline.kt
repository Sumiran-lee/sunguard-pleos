package com.example.hyundai_sun.ui

import android.opengl.GLES20
import android.opengl.GLES30
import com.example.hyundai_sun.model3d.PostFx
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * GL 스레드 전용 렌즈 후처리. 장면은 그대로 화면(MSAA)에 그려 계단 현상이 없고,
 * 그 색을 텍스처로 복사한 뒤 1/2 해상도 깊이 패스를 더해 [PostFx] 셰이더로 합성한다.
 */
internal class PostPipeline(private val es3: Boolean) {
    /** ES3 문맥에서만 켠다: MSAA 렌더버퍼에 그린 장면을 blit 으로 풀어 텍스처로 만든다. */
    val supported: Boolean = es3

    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).also { it.position(0) }
    private val bright by lazy { Program(PostFx.BRIGHT) }
    private val blur by lazy { Program(PostFx.BLUR) }
    private val rays by lazy { Program(PostFx.RAYS) }
    private val composite by lazy { Program(PostFx.COMPOSITE) }
    private val depthProgram by lazy { GrandeurView.link(PostFx.DEPTH_VERTEX, PostFx.DEPTH_FRAGMENT) }
    private val depthLoc = HashMap<String, Int>()
    fun depthUniform(name: String) = depthLoc.getOrPut(name) { GLES20.glGetUniformLocation(depthProgram, name) }
    val depthPosition by lazy { GLES20.glGetAttribLocation(depthProgram, "aPosition") }

    private var w = 0
    private var h = 0
    private val fbo = IntArray(4)        // 0 깊이(1/2), 1 블룸 A, 2 블룸 B, 3 빛줄기
    private val tex = IntArray(5)        // 0 장면 색(전체), 1 깊이(1/2), 2 블룸 A, 3 블룸 B, 4 빛줄기
    private val depthBuffer = IntArray(1)
    private val msaa = IntArray(1)          // 장면 MSAA FBO
    private val msaaBuffers = IntArray(2)   // 색, 깊이·스텐실
    private val resolve = IntArray(1)       // tex[0] 이 붙은 FBO
    private var made = false
    private var used = false

    /** 장면을 그리기 전에 부른다. 이후 그리기는 MSAA FBO 로 간다. */
    fun begin(width: Int, height: Int): Boolean {
        if (!supported) return false
        if (!made || width != w || height != h) allocate(width, height)
        used = true
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, msaa[0])
        return GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
    }

    /**
     * [begin] 으로 MSAA FBO 에 장면을 다 그린 뒤 부른다. 색을 텍스처로 풀고, [drawDepth] 로 1/2 해상도 깊이를 그린 다음 합성한다.
     * [drawDepth] 는 깊이 프로그램이 쓰이는 상태에서 불리며 uVp/uModel/aPosition 을 직접 채운다.
     * [sunPos] 화면의 (u, v, 깊이). null 이면 해 효과 없음.
     */
    fun apply(far: Float, drawDepth: () -> Unit, p: PostFx.Params, sunPos: FloatArray?, focus: Float, opaque: Boolean, dofScale: Float = 1f) {
        // MSAA 장면 → 텍스처(다중 표본을 평균)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, msaa[0])
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, resolve[0])
        GLES30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_NEAREST)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

        // 깊이 패스
        val dw = (w / 2).coerceAtLeast(1)
        val dh = (h / 2).coerceAtLeast(1)
        target(fbo[0], dw, dh)
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_STENCIL_TEST)
        GLES20.glUseProgram(depthProgram)
        GLES20.glUniform1f(depthUniform("uFar"), far)
        GLES20.glEnableVertexAttribArray(depthPosition)
        drawDepth()
        GLES20.glDisableVertexAttribArray(depthPosition)

        val qw = (w / 4).coerceAtLeast(1)
        val qh = (h / 4).coerceAtLeast(1)
        val aspect = w.toFloat() / h
        val sun = sunPos ?: floatArrayOf(-10f, -10f, 1f)
        val sunOn = if (sunPos == null) 0f else p.sunStrength
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)

        // 1) 밝은 부분 + 빛줄기 재료 (1/4)
        target(fbo[1], qw, qh)
        bright.use {
            texture(0, tex[0], "uColor"); texture(1, tex[1], "uDepth")
            GLES20.glUniform2f(u("uTexel"), 1f / w, 1f / h)
            GLES20.glUniform3f(u("uSunPos"), sun[0], sun[1], sun[2])
            GLES20.glUniform1f(u("uSunOn"), sunOn)
            GLES20.glUniform1f(u("uAspect"), aspect)
        }
        // 2) 빛줄기
        target(fbo[3], qw, qh)
        rays.use {
            texture(0, tex[2], "uSrc")
            GLES20.glUniform3f(u("uSunPos"), sun[0], sun[1], sun[2])
        }
        // 3) 블룸 가로·세로 두 번
        for (k in 0 until 2) {
            target(fbo[2], qw, qh)
            blur.use { texture(0, tex[2], "uSrc"); GLES20.glUniform2f(u("uStep"), (1.6f + k) / qw, 0f) }
            target(fbo[1], qw, qh)
            blur.use { texture(0, tex[3], "uSrc"); GLES20.glUniform2f(u("uStep"), 0f, (1.6f + k) / qh) }
        }
        // 4) 합성(화면 전체를 덮어 쓴다)
        target(0, w, h)
        composite.use {
            texture(0, tex[0], "uColor"); texture(1, tex[1], "uDepth"); texture(2, tex[2], "uBloom"); texture(3, tex[4], "uRays")
            GLES20.glUniform2f(u("uTexel"), 1f / w, 1f / h)
            GLES20.glUniform1f(u("uAspect"), aspect)
            GLES20.glUniform2f(u("uClip"), 0f, far)
            GLES20.glUniform1f(u("uFocus"), focus)
            GLES20.glUniform4f(u("uDof"), p.focusTolerance, p.aperture * dofScale, PostFx.MAX_BLUR.toFloat(), p.nearBlur)
            GLES20.glUniform3f(u("uSunPos"), sun[0], sun[1], sun[2])
            GLES20.glUniform1f(u("uSunOn"), sunOn)
            GLES20.glUniform1f(u("uBloomK"), p.bloom)
            GLES20.glUniform1f(u("uVignette"), p.vignette)
            GLES20.glUniform1f(u("uOpaque"), if (opaque) 1f else 0f)
            GLES20.glUniform1f(u("uWarm"), p.warm)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun target(framebuffer: Int, width: Int, height: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
        GLES20.glViewport(0, 0, width, height)
    }

    private fun allocate(width: Int, height: Int) {
        release()
        w = width; h = height
        GLES20.glGenFramebuffers(4, fbo, 0)
        GLES20.glGenTextures(5, tex, 0)
        GLES20.glGenRenderbuffers(1, depthBuffer, 0)
        fun color(t: Int, tw: Int, th: Int, filter: Int = GLES20.GL_LINEAR) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
            params(filter)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        }
        color(tex[0], w, h)
        val dw = (w / 2).coerceAtLeast(1)
        val dh = (h / 2).coerceAtLeast(1)
        // 깊이 바이트를 섞으면 값이 깨진다: 가장 가까운 화소만
        color(tex[1], dw, dh, GLES20.GL_NEAREST)
        val qw = (w / 4).coerceAtLeast(1)
        val qh = (h / 4).coerceAtLeast(1)
        color(tex[2], qw, qh); color(tex[3], qw, qh); color(tex[4], qw, qh)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depthBuffer[0])
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, dw, dh)
        // 장면 MSAA FBO 와 풀어 담을 FBO
        GLES20.glGenFramebuffers(1, msaa, 0)
        GLES20.glGenFramebuffers(1, resolve, 0)
        GLES20.glGenRenderbuffers(2, msaaBuffers, 0)
        val max = IntArray(1).also { GLES20.glGetIntegerv(GLES30.GL_MAX_SAMPLES, it, 0) }[0]
        val samples = minOf(4, max).coerceAtLeast(0)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, msaaBuffers[0])
        GLES30.glRenderbufferStorageMultisample(GLES20.GL_RENDERBUFFER, samples, GLES30.GL_RGBA8, w, h)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, msaaBuffers[1])
        GLES30.glRenderbufferStorageMultisample(GLES20.GL_RENDERBUFFER, samples, GLES30.GL_DEPTH24_STENCIL8, w, h)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, msaa[0])
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_RENDERBUFFER, msaaBuffers[0])
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES30.GL_DEPTH_STENCIL_ATTACHMENT, GLES20.GL_RENDERBUFFER, msaaBuffers[1])
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, resolve[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[0], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[1], 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, depthBuffer[0])
        for ((f, t) in listOf(1 to 2, 2 to 3, 3 to 4)) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[f])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[t], 0)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        made = true
    }

    private fun params(filter: Int) {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun release() {
        if (!made) return
        GLES20.glDeleteFramebuffers(4, fbo, 0)
        GLES20.glDeleteTextures(5, tex, 0)
        GLES20.glDeleteRenderbuffers(1, depthBuffer, 0)
        GLES20.glDeleteFramebuffers(1, msaa, 0)
        GLES20.glDeleteFramebuffers(1, resolve, 0)
        GLES20.glDeleteRenderbuffers(2, msaaBuffers, 0)
        made = false
    }

    fun destroy() {
        release()
        if (!used) return
        listOf(bright, blur, rays, composite).forEach { GLES20.glDeleteProgram(it.id) }
        GLES20.glDeleteProgram(depthProgram)
    }

    private inner class Program(fragment: String) {
        val id = GrandeurView.link(PostFx.QUAD_VERTEX, fragment)
        private val loc = HashMap<String, Int>()
        private val aPos = GLES20.glGetAttribLocation(id, "aPos")
        fun u(name: String) = loc.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }
        fun texture(unit: Int, t: Int, name: String) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
            GLES20.glUniform1i(u(name), unit)
        }
        fun use(setup: Program.() -> Unit) {
            GLES20.glUseProgram(id)
            setup()
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
        }
    }
}
