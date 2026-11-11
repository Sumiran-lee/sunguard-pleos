package com.example.hyundai_sun.model3d

import org.junit.Assume.assumeTrue
import org.junit.Test

/** 모델 생성 시간과 크기. GRANDEUR_PREVIEW 가 있을 때만 출력한다. */
class ModelTimingTest {
    @Test fun buildTime() {
        assumeTrue(System.getenv("GRANDEUR_PREVIEW") != null)
        val t0 = System.nanoTime()
        val m = GrandeurModel.model
        val t1 = System.nanoTime()
        val bytes = m.parts.sumOf { it.vertices.size } * 4L
        println("MODEL parts=${m.parts.size} vertices=${m.vertexCount} bytes=${bytes / 1024} KiB build=${(t1 - t0) / 1_000_000} ms")
        println("MODEL timings ${GrandeurModel.timings} ${Occlusion.stats}")
        m.parts.sortedByDescending { it.vertexCount }.take(8).forEach { println("MODEL   ${it.name} ${it.vertexCount}") }
    }
}
