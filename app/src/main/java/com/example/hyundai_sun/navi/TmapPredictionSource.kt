package com.example.hyundai_sun.navi

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.hyundai_sun.BuildConfig
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.TrafficProfile
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 나중에 출발할 때의 예상 교통. TMAP 타임머신 자동차 길 안내에 출발 시각을 넣어 구간별 통과 시간을 받는다.
 *
 * TMAP이 우리 경로와 같은 길로 가도록 경로 위 두 지점을 경유지로 넣고,
 * 받은 구간 시간을 거리 비율로 우리 경로 위에 펼쳐 [TrafficProfile]로 만든다.
 * 같은 경로·출발 시각(15분 단위)은 한 번만 묻는다.
 */
class TmapPredictionSource(private val onProfile: (Route, Int, TrafficProfile) -> Unit) {

    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val cache = mutableMapOf<String, TrafficProfile?>() // 메인 스레드에서만. null = 요청 중이거나 실패
    // 테스트 중 하루 무료 한도(1,000회)를 아끼려고 잠시 끈다. 다시 쓰려면 PAUSED = false
    val enabled = BuildConfig.TMAP_APP_KEY.isNotBlank() && !PAUSED

    /** 이미 받은 예상 교통. 없으면 null. */
    fun cached(route: Route, departure: ZonedDateTime): TrafficProfile? = cache[key(route, departure)]

    /** 아직 묻지 않았으면 백그라운드에서 묻는다. 끝나면 onProfile이 메인 스레드에서 불린다. */
    fun request(route: Route, departure: ZonedDateTime) {
        if (!enabled) return
        val key = key(route, departure)
        if (key in cache) return
        cache[key] = null
        val slot = slotOf(departure)
        io.execute {
            val result = runCatching { fetch(route, departure) }
                .onFailure { Log.w(TAG, "${route.id} ${departure.toLocalTime()}: $it") }
            main.post {
                val profile = result.getOrNull()
                when {
                    profile != null -> {
                        cache[key] = profile
                        onProfile(route, slot, profile)
                    }
                    // 인터넷이 잠깐 끊긴 경우는 조금 뒤 다시 물을 수 있게 비운다
                    result.exceptionOrNull() is java.io.IOException -> main.postDelayed({ cache.remove(key) }, RETRY_MS)
                    // 응답은 왔지만 쓸 수 없는 경우(다른 길로 감 등)는 null로 남겨 되풀이하지 않는다
                    else -> Unit
                }
            }
        }
    }

    fun release() = io.shutdownNow()

    /**
     * 도심 고속화도로는 양방향 차로가 떨어져 있어, 경유지가 반대 차로에 찍히면 TMAP이 돌아서 간다.
     * 그래서 경유지를 진행 방향 오른쪽으로 조금씩 옮겨 가며, 길이가 우리 경로와 맞는 첫 답을 쓴다.
     */
    private fun fetch(route: Route, departure: ZonedDateTime): TrafficProfile? {
        WAYPOINT_TRIES.forEach { (fractions, rightM) ->
            val json = ask(route, departure, fractions, rightM) ?: return null
            toProfile(route, departure, json)?.let { return it }
        }
        return null
    }

    private fun ask(route: Route, departure: ZonedDateTime, fractions: List<Double>, rightM: Double): JSONObject? {
        val start = route.positionAtFraction(0.0)
        val end = route.positionAtFraction(1.0)
        val waypoints = JSONArray()
        fractions.forEach { f ->
            val p = route.positionAtFraction(f)
            // 진행 방향 오른쪽(우측 통행)으로 rightM 만큼
            val toRight = Math.toRadians(p.headingDeg + 90)
            val lat = p.latitude + kotlin.math.cos(toRight) * rightM / 111_320
            val lon = p.longitude + kotlin.math.sin(toRight) * rightM / (111_320 * kotlin.math.cos(Math.toRadians(p.latitude)))
            waypoints.put(JSONObject().put("lon", lon.toString()).put("lat", lat.toString()))
        }
        val body = JSONObject().put(
            "routesInfo",
            JSONObject()
                .put("departure", point(route.startName, start.longitude, start.latitude))
                .put("destination", point(route.endName, end.longitude, end.latitude))
                // arrival: predictionTime에 출발 시각을 넣으면 도착 시각을 예측한다
                .put("predictionType", "arrival")
                .put("predictionTime", departure.format(ISO))
                .put("wayPoints", JSONObject().put("wayPoint", waypoints))
                .put("searchOption", "00")
                .put("tollgateCarType", "car"),
        )
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("appKey", BuildConfig.TMAP_APP_KEY)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json")
        }
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        if (connection.responseCode != 200) {
            Log.w(TAG, "${route.id}: HTTP ${connection.responseCode}")
            return null
        }
        return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
    }

    private fun toProfile(route: Route, departure: ZonedDateTime, json: JSONObject): TrafficProfile? {
        val features = json.getJSONArray("features")
        // 선(LineString) 구간마다 거리와 통과 시간
        val pieces = mutableListOf<Pair<Double, Double>>()
        for (i in 0 until features.length()) {
            val f = features.getJSONObject(i)
            if (f.getJSONObject("geometry").getString("type") != "LineString") continue
            val p = f.getJSONObject("properties")
            pieces += p.optDouble("distance", 0.0) to p.optDouble("time", 0.0)
        }
        val tmapLength = pieces.sumOf { it.first }
        if (tmapLength <= 0) return null
        // TMAP이 우리 경로와 많이 다른 길로 갔으면 쓰지 않는다
        if (abs(tmapLength - route.lengthM) > route.lengthM * LENGTH_TOLERANCE) {
            Log.w(TAG, "${route.id}: TMAP %.0fkm vs route %.0fkm".format(tmapLength / 1000, route.lengthM / 1000))
            return null
        }
        val scale = route.lengthM / tmapLength
        var cursor = 0.0
        val segments = pieces.filter { it.first > 0 }.map { (d, t) ->
            val s = TrafficProfile.Segment(cursor * scale, (cursor + d) * scale, t)
            cursor += d
            s
        }
        Log.i(TAG, "${route.id} ${departure.toLocalTime()}: %.0f min".format(segments.sumOf { it.durationS } / 60))
        return TrafficProfile(route.id, departure.toInstant().toEpochMilli(), 1, 1, segments)
    }

    private fun point(name: String, lon: Double, lat: Double) =
        JSONObject().put("name", name).put("lon", lon.toString()).put("lat", lat.toString())

    private fun slotOf(departure: ZonedDateTime) = (departure.hour * 60 + departure.minute) / 15
    private fun key(route: Route, departure: ZonedDateTime) = "${route.id}|${departure.toLocalDate()}|${slotOf(departure)}"

    private companion object {
        const val TAG = "TmapPrediction"
        /** TMAP 예상 교통 호출을 막는다 (테스트 기간). */
        const val PAUSED = false
        const val ENDPOINT = "https://apis.openapi.sk.com/tmap/routes/prediction?version=1&reqCoordType=WGS84GEO&resCoordType=WGS84GEO&sort=index"
        const val LENGTH_TOLERANCE = 0.2
        const val RETRY_MS = 20_000L
        /** 경유지 위치(경로 비율)와 오른쪽으로 옮길 거리(m). 앞에서부터 차례로 시도한다. */
        val WAYPOINT_TRIES = listOf(
            listOf(1.0 / 3, 2.0 / 3) to 0.0,
            listOf(1.0 / 3, 2.0 / 3) to 25.0,
            listOf(0.2, 0.4, 0.6, 0.8) to 25.0,
            listOf(0.2, 0.4, 0.6, 0.8) to 35.0,
        )
        val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT)
    }
}
