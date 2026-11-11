package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.Vec3
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SurfacingTest {
    // Analytic surface intentionally curves away from its triangle chords.
    private fun patch(): Patch {
        val sheet = Sheet({ u, v -> Vec3(u, v, u * u + v * v) }, { Vec3(0.0, 0.0, 1.0) })
        val vs = Verts(sheet)
        for ((u, v) in listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)) vs.add(u, v, sheet.point(u, v)!!)
        return Patch(vs, intArrayOf(0, 1, 2, 0, 2, 3))
    }

    @Test fun repeatedCutsStayOnTheOriginalMesh() {
        val p = patch()
        val stripe = p.carve({ it.x - 0.30 }, { 0.31 - it.x }, { it.y - 0.1 })
        assertTrue(stripe.drop.triangleCount > 0)
        for (i in stripe.drop.tris + stripe.keep.tris) {
            val q = p.verts.p[i]
            // Both original triangles lie on z=x+y. Recasting creates cracks off this plane.
            assertEquals(q.x + q.y, q.z, 1e-7)
        }
    }

    @Test fun cutsConserveAreaAndHaveBoundaries() {
        val p = patch()
        val cut = p.carve({ it.x - 0.3 }, { 0.31 - it.x })
        fun area(q: Patch): Double = q.tris.toList().chunked(3).sumOf { (i, j, k) ->
            ((q.verts.p[j] - q.verts.p[i]).cross(q.verts.p[k] - q.verts.p[i])).length() * 0.5
        }
        assertEquals(area(p), area(cut.keep) + area(cut.drop), 1e-7)
        assertTrue(cut.edges.isNotEmpty())
        assertTrue(cut.drop.tris.all { abs(p.verts.p[it].x - 0.305) <= 0.0050001 })
    }

    @Test fun mirrorFinishesDoNotShareMutableNormals() {
        val p = patch()
        val other = p.copy()
        p.split { it.x - 0.5 }.bevel(30.0)
        assertTrue(other.verts.n.all { it == null })
    }
}
