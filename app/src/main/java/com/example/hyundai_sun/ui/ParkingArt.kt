package com.example.hyundai_sun.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import com.example.hyundai_sun.parking.AreaKind
import com.example.hyundai_sun.parking.BuildingTone
import com.example.hyundai_sun.parking.Tree
import kotlin.math.roundToInt

/**
 * 주차 항공 지도의 질감·나무 그림(assets/parking, ParkingArtBakeTest 가 만든다).
 * 질감은 바닥 좌표(m)에 맞춰 반복한다: 한 장이 [TILE_M] m.
 */
object ParkingArt {
    /** 그림 한 장이 덮는 바닥 크기(m). 웹 미리보기(parking.js)와 같다. */
    val TILE_M = mapOf(
        "asphalt" to 4.0, "street" to 4.0, "grass" to 4.0, "sidewalk" to 3.0, "plaza" to 4.8, "water" to 8.0,
        "roof" to 6.0, "roof_warm" to 6.0, "roof_glass" to 12.0,
        // 큰 얼룩(밝고 어두운 넓은 자국)을 바닥 질감 위에 한 번 더: 4 m 반복이 눈에 띄지 않게 하는 게임식 매크로 변화
        "macro" to 37.0,
    )

    /** 매크로 얼룩을 덧칠할 바닥. */
    fun macro(kind: AreaKind) = kind == AreaKind.ASPHALT || kind == AreaKind.STREET || kind == AreaKind.GRASS

    /** 같은 종이라도 나무마다 다른 그림(3가지). 웹(parking.js treeAsset)과 같은 식. */
    fun treeAsset(t: Tree): String = when (Math.floorMod((t.center.x * 7 + t.center.y * 13).roundToInt(), 3)) {
        1 -> t.kind.asset + "_2"
        2 -> t.kind.asset + "_3"
        else -> t.kind.asset
    }

    /** 나무 그림에서 수관 반지름이 그림 반폭의 몇 배인지. */
    const val CROWN_FRACTION = 0.86

    private val bitmaps = HashMap<String, Bitmap?>()
    private val shaders = HashMap<String, BitmapShader?>()
    private val alphas = HashMap<String, Bitmap?>()

    fun bitmap(context: Context, name: String): Bitmap? = bitmaps.getOrPut(name) {
        runCatching { context.assets.open("parking/$name.png").use { BitmapFactory.decodeStream(it) } }.getOrNull()
    }

    /** 바닥 좌표(m)에서 반복되는 질감. 캔버스가 바닥 좌표로 바뀐 상태에서 쓴다. */
    fun shader(context: Context, name: String): BitmapShader? = shaders.getOrPut(name) {
        val b = bitmap(context, name) ?: return@getOrPut null
        BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            val k = (TILE_M[name] ?: 4.0) / b.width
            setLocalMatrix(Matrix().apply { setScale(k.toFloat(), k.toFloat()) })
        }
    }

    fun ground(kind: AreaKind): String? = when (kind) {
        AreaKind.ASPHALT -> "asphalt"
        AreaKind.STREET -> "street"
        AreaKind.GRASS -> "grass"
        AreaKind.SIDEWALK -> "sidewalk"
        AreaKind.PLAZA -> "plaza"
        AreaKind.WATER -> "water"
        AreaKind.CROSSWALK -> null
    }

    fun roof(tone: BuildingTone) = when (tone) { BuildingTone.GLASS -> "roof_glass"; BuildingTone.WARM -> "roof_warm"; else -> "roof" }

    fun tree(context: Context, t: Tree): Bitmap? = bitmap(context, treeAsset(t)) ?: bitmap(context, t.kind.asset)

    /** 나무 그림의 알파만(그림자 마스크용). */
    fun treeAlpha(context: Context, t: Tree): Bitmap? = alphas.getOrPut(treeAsset(t)) { tree(context, t)?.extractAlpha() }
}
