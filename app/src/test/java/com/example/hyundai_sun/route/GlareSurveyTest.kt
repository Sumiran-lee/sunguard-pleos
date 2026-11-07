package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.VehicleGeometries
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 노선별 눈부심 조사용. GLARE_SURVEY_DIR 환경 변수가 있을 때만 돈다.
 * 그 폴더의 routes 폴더의 경로 JSON마다 매달 21일, 15분 간격 출발의 운전자 눈부심 시간을 survey.csv로 쓴다.
 */
class GlareSurveyTest {

    @Test
    fun survey() {
        val dir = System.getenv("GLARE_SURVEY_DIR")
        assumeTrue(dir != null)
        val routes = File(dir, "routes").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
            .map { Route.parse(it.readText()) }
        val zone = ZoneId.of("Asia/Seoul")
        File(dir, "survey.csv").printWriter().use { out ->
            out.println("id,name,direction,lengthKm,month,minute,glareS,durationS")
            routes.forEach { route ->
                (1..12).forEach { month ->
                    val day = ZonedDateTime.of(2026, month, 21, 0, 0, 0, 0, zone)
                    RouteAnalysis.departures(route, VehicleGeometries.IONIQ_5, day).forEach { d ->
                        out.println("${route.id},${route.name},${route.direction},${"%.1f".format(route.lengthM / 1000)},$month,${d.minuteOfDay},${"%.0f".format(d.glareS)},${"%.0f".format(d.durationS)}")
                    }
                }
                println("${route.id} done")
            }
        }
    }
}
