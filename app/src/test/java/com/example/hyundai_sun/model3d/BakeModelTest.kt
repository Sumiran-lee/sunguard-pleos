package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.BuildConfig
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** GRANDEUR_BAKE=1 sh gradlew :app:testDebugUnitTest --tests '*BakeModelTest*' */
class BakeModelTest {
    @Test fun bakeAndVerify() {
        assumeTrue(System.getenv("GRANDEUR_BAKE") == "1")
        val model = GrandeurModel.model
        val dir = File("src/main/assets/models").apply { mkdirs() }
        // AAPT transparently expands .gz assets and strips that suffix. Keep the gzip
        // payload under .mesh so the renderer receives exactly these compressed bytes.
        val asset = File(dir, "grandeur.mesh")
        val temp = File(dir, "grandeur.mesh.tmp")
        ModelCache.write(GZIPOutputStream(temp.outputStream()), model)
        val start = System.nanoTime()
        val decoded = ModelCache.read(GZIPInputStream(temp.inputStream()))!!
        assertEquals(model.wheels, decoded.wheels)
        assertEquals(model.parts.size, decoded.parts.size)
        for ((a, b) in model.parts.zip(decoded.parts)) {
            assertEquals(a.name, b.name)
            assertEquals(a.material, b.material)
            assertTrue(a.vertices.contentEquals(b.vertices))
        }
        check(temp.renameTo(asset))
        File(dir, "grandeur.sha256").writeText(BuildConfig.GRANDEUR_MODEL_REVISION + "\n")
        println("BAKED vertices=${model.vertexCount} bytes=${asset.length()} decodeMs=${(System.nanoTime()-start)/1_000_000}")
        println("BUILD ${GrandeurModel.timings} ${Occlusion.stats}")
    }
}
