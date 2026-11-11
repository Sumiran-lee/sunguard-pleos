package com.example.hyundai_sun.model3d

import org.junit.Test

class GrandeurBodyTest {
    @Test fun probe() {
        if (System.getenv("GRANDEUR_PROBE") == null) return
        for (tau in doubleArrayOf(0.05, 0.3, 0.5, 0.8)) for (s in doubleArrayOf(0.0, 0.3, 0.7, 1.0, 1.5, 2.0, 2.5)) {
            println("glass tau=$tau s=$s -> ${GrandeurBody.glassShell.point(tau, s)}")
        }
        println("F(2.5,0.6,1.02)=${GrandeurBody.greenhouse.at(2.5, 0.6, 1.02)} F(2.5,0.5,1.2)=${GrandeurBody.greenhouse.at(2.5, 0.5, 1.2)}")
    }
}
