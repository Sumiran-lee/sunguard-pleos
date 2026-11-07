package com.example.hyundai_sun.vehicle

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.cabin.VehicleGeometry
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 차대번호(VIN)로 차종을 알아낸다. Vehicle SDK는 차종 이름을 주지 않고 VIN만 준다.
 *
 * 1. 한 번 알아낸 VIN은 기기에 저장해 두고 다시 쓴다.
 * 2. 처음 보는 VIN은 미국 도로교통안전국(NHTSA) 공개 VIN 해석기에 물어 영문 모델명을 받는다.
 *    현대·기아 수출형 VIN은 해석되지만, 내수형 VIN은 해석되지 않을 수 있다.
 * 3. 모르면 null: 화면에서 고른 차(테스트용)를 그대로 쓴다.
 */
class VinModel(context: Context) {

    private val prefs = context.getSharedPreferences("vin_model", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** 결과는 메인 스레드에서. 모르면 null. */
    fun resolve(vin: String, onResult: (VehicleGeometry?) -> Unit) {
        val clean = vin.trim().uppercase()
        if (!VALID.matches(clean)) {
            onResult(null)
            return
        }
        prefs.getString(clean, null)?.let { saved ->
            onResult(VehicleGeometries.byName(saved))
            return
        }
        io.execute {
            val model = runCatching { decode(clean) }.onFailure { Log.w(TAG, "VIN 해석 실패: $it") }.getOrNull()
            val geometry = model?.let { VehicleGeometries.byModelName(it) }
            Log.i(TAG, "VIN 모델 \"$model\" → ${geometry?.name}")
            if (geometry != null) prefs.edit().putString(clean, geometry.name).apply()
            main.post { onResult(geometry) }
        }
    }

    fun release() = io.shutdownNow()

    private fun decode(vin: String): String? {
        val connection = (URL("$ENDPOINT$vin?format=json").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        if (connection.responseCode != 200) return null
        val results = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getJSONArray("Results")
        if (results.length() == 0) return null
        return results.getJSONObject(0).optString("Model").takeIf { it.isNotBlank() }
    }

    private companion object {
        const val TAG = "VinModel"
        const val ENDPOINT = "https://vpic.nhtsa.dot.gov/api/vehicles/DecodeVinValues/"
        /** 17자리, I·O·Q 없음. 에뮬레이터는 "invalid"를 준다. */
        val VALID = Regex("[A-HJ-NPR-Z0-9]{17}")
    }
}
