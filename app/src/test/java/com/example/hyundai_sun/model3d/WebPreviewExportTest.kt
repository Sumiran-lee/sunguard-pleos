package com.example.hyundai_sun.model3d

import com.example.hyundai_sun.cabin.AmbientCue
import com.example.hyundai_sun.cabin.AmbientZone
import com.example.hyundai_sun.cabin.SunShades
import com.example.hyundai_sun.cabin.Curtain
import com.example.hyundai_sun.cabin.CabinSunModel
import com.example.hyundai_sun.cabin.SunCareAdvisor
import com.example.hyundai_sun.cabin.VehicleGeometries
import com.example.hyundai_sun.sun.SunPosition
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * 웹 미리보기(tools/web-preview)가 쓰는 데이터를 만든다. 앱과 같은 메시·셰이더·재질 값을 그대로 내보내
 * 브라우저 WebGL 이 GrandeurView.Renderer 와 같은 순서로 그리게 한다(로직을 JS로 다시 쓰지 않는다).
 *   GRANDEUR_WEB=1 sh ./gradlew :app:testDebugUnitTest --tests '*WebPreviewExportTest*'
 * 결과: tools/web-preview/data/{model.bin, model.json, scenes.json, grandeur.vert, grandeur.frag}
 */
class WebPreviewExportTest {

    private val out = File("../tools/web-preview/data")

    private fun scene(
        camera: Camera, elevation: Double = 28.0, relative: Double = -70.0, paint: Paint = Paint.DEFAULT,
        interior: Interior = Interior.DEFAULT, preview: Boolean = false, road: Boolean = false,
        occupied: Set<Seat> = setOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT),
    ): VehicleScene {
        val g = VehicleGeometries.GRANDEUR
        val sun = SunPosition(elevation, relative.mod(360.0))
        return VehicleScene(
            paint = paint, interior = interior, camera = camera, distanceM = 0.0,
            sunRelativeDeg = relative, sunElevationDeg = elevation, sunVisible = true,
            plan = SunCareAdvisor.plan(g, sun, 0.0, occupied), previewProtection = preview,
            cabin = CabinSunModel.evaluate(g, sun, 0.0, occupied), occupied = occupied, road = road,
        )
    }

    private fun f(v: Float) = String.format(Locale.US, "%.6g", v)
    private fun arr(a: FloatArray) = a.joinToString(",", "[", "]") { f(it) }
    private fun vec(x: Double, y: Double, z: Double) = "[${f(x.toFloat())},${f(y.toFloat())},${f(z.toFloat())}]"

    @Test fun export() {
        assumeTrue(System.getenv("GRANDEUR_WEB") != null)
        out.mkdirs()
        writeModel(GrandeurModel.model, out)
        File(out, "grandeur.vert").writeText(GrandeurShader.VERTEX)
        File(out, "grandeur.frag").writeText(GrandeurShader.FRAGMENT)
        // 렌즈 후처리(PostFx) 셰이더: 앱과 같은 소스
        fun q(t: String) = "\"" + t.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
        File(out, "post.json").writeText("{\"quad\":${q(PostFx.QUAD_VERTEX)},\"bright\":${q(PostFx.BRIGHT)},\"blur\":${q(PostFx.BLUR)},\"rays\":${q(PostFx.RAYS)},\"composite\":${q(PostFx.COMPOSITE)},\"depthVert\":${q(PostFx.DEPTH_VERTEX)},\"depthFrag\":${q(PostFx.DEPTH_FRAGMENT)},\"maxBlur\":${PostFx.MAX_BLUR}}")

        // 2) 장면: 앱이 실제로 쓰는 카메라·배경 조합
        val card = 0xFFF2F3F5.toInt()
        val road = 0xFFE9EEF4.toInt()
        val scenes = linkedMapOf(
            "exterior" to (scene(Camera.EXTERIOR) to card),
            "ref" to (scene(Camera.EXTERIOR, elevation = 62.0, relative = -35.0) to 0),
            "cabin" to (scene(Camera.CABIN) to card),
            "cabin-protect" to (scene(Camera.CABIN, preview = true) to card),
            "top-card" to (scene(Camera.TOP) to card),
            "top" to (scene(Camera.TOP) to 0),
            "nav" to (scene(Camera.NAVIGATION, elevation = 30.0, relative = 60.0) to 0),
            "chase" to (scene(Camera.CHASE, elevation = 14.0, relative = -12.0, road = true) to road),
            "driver" to (scene(Camera.DRIVER, elevation = 14.0, relative = -12.0, road = true) to road),
            "rear-seat" to (scene(Camera.REAR_SEAT, elevation = 14.0, relative = -12.0, road = true) to road),
            "lounge" to (scene(Camera.LOUNGE, elevation = 60.0, relative = -65.0, road = true).copy(shadeOverride = SunShades.ROOF_CLEAR) to card),
            "lounge-protect" to (scene(Camera.LOUNGE, elevation = 24.0, relative = -75.0, road = true).copy(shadeOverride = SunShades(closedCurtains = Curtain.entries.toSet())) to card),
            "windshield" to (scene(Camera.WINDSHIELD, elevation = 40.0, relative = -60.0, road = true) to road),
            "tunnel-cue" to (scene(Camera.LOUNGE, elevation = 24.0, relative = -70.0, road = true).copy(sunVisible = false, inTunnel = true, tunnelExitDistanceM = 120.0, ambientCue = AmbientCue(8.0, -70.0, 24.0, 120.0), shadeOverride = SunShades.ROOF_CLEAR) to road),
            "tunnel-idle" to (scene(Camera.LOUNGE, road = true).copy(sunVisible = false, inTunnel = true, tunnelExitDistanceM = 240.0) to road),
            "road-cabin" to (scene(Camera.CABIN, elevation = 14.0, relative = -12.0, road = true) to road),
        )
        val tunnelCue = scenes.getValue("tunnel-cue").first
        scenes["tunnel-cue-10"] = tunnelCue.copy(ambientCue = AmbientCue(10.0, -70.0, 24.0, 150.0)) to road
        scenes["tunnel-cue-3"] = tunnelCue.copy(ambientCue = AmbientCue(3.0, -70.0, 24.0, 45.0)) to road
        scenes["tunnel-exit"] = tunnelCue.copy(inTunnel = false, sunVisible = true, ambientCue = null) to road
        Paint.entries.forEach { scenes["paint-${it.code}"] = scene(Camera.EXTERIOR, paint = it) to card }
        Interior.entries.forEach { scenes["interior-${it.name}"] = scene(Camera.CABIN, interior = it) to card }
        // 주차 모드 항공 그림(ParkSprites 와 같은 장면)
        Paint.entries.forEach { scenes["park-${it.code}"] = VehicleScene(paint = it, interior = Interior.DEFAULT, sunElevationDeg = 58.0, sunRelativeDeg = 35.0, sunVisible = true, groundShadow = false, shadeOverride = SunShades.NONE, autoRoof = false) to 0 }

        writeScenes(GrandeurModel.model, scenes, out)
        // 싼타페(촬영용): data/santafe/ 에 같은 형식으로
        val sfDir = File(out, "santafe").apply { mkdirs() }
        writeModel(SantaFeModel.model, sfDir)
        fun sf(s: VehicleScene) = s.copy(paint = Paint.SANTA_FE_CREAMY_WHITE, interior = Interior.SANTA_FE_GRAY)
        val sfScenes = LinkedHashMap<String, Pair<VehicleScene, Int>>()
        for (name in listOf("exterior", "cabin", "top-card", "chase", "driver", "rear-seat", "lounge", "windshield", "tunnel-cue", "tunnel-cue-10", "tunnel-exit", "road-cabin")) {
            val (sc, bg) = scenes.getValue(name); sfScenes[name] = sf(sc) to bg
        }
        sfScenes["park"] = sf(VehicleScene(sunElevationDeg = 58.0, sunRelativeDeg = 35.0, sunVisible = true, groundShadow = false, shadeOverride = SunShades.NONE, autoRoof = false)) to 0
        // 터널 출구 6초 전(운전석): FilmingActivity 터널 대본과 같은 해(앞 왼쪽 14°), 푸른 앰비언트가 주황으로 섞여 간다
        sfScenes["tunnel-driver"] = sf(scene(Camera.DRIVER, elevation = 14.0, relative = -18.0, road = true)).copy(
            inTunnel = true, sunVisible = false, tunnelExitDistanceM = 100.0, ambientPower = 0.72f, ambientCue = AmbientCue(6.0, -18.0, 14.0, 100.0)) to road
        sfScenes["tunnel-off"] = sfScenes["tunnel-driver"]!!.first.copy(ambientCue = null, ambientPower = 0f) to road
        sfScenes["tunnel-on"] = sfScenes["tunnel-driver"]!!.first.copy(ambientCue = null, ambientPower = 0.80f) to road
        sfScenes["tunnel-out"] = sf(scene(Camera.DRIVER, elevation = 14.0, relative = -18.0, road = true)) to road
        // 도심 주행(아침·낮·석양): FilmingActivity.DayTime 과 같은 해
        for ((name, el, rel, bg) in listOf(Quad("city-morning", 12.0, 72.0, 0xFFEEE7DF.toInt()), Quad("city-noon", 55.0, -40.0, 0xFFE9EEF4.toInt()), Quad("city-sunset", 5.0, -105.0, 0xFFF2DCC6.toInt()))) {
            val base = sf(scene(Camera.CHASE, elevation = el, relative = rel, road = true))
            sfScenes[name] = base.copy(city = true, carLight = CityScene.carLight(0.0, base.sunDirection), plan = com.example.hyundai_sun.cabin.SunCarePlan.IDLE) to bg
        }
        // 싼타페 외장색 8가지(메인 화면 차 고르기와 같은 목록)
        Paint.lineup(Vehicle.SANTA_FE).forEach { p -> sfScenes["paint-${p.code}"] = scene(Camera.EXTERIOR, paint = p, interior = Interior.allowed(p).first()) to card }
        writeScenes(SantaFeModel.model, sfScenes, sfDir)
        println("WEB export: scenes=${scenes.size} santafe=${sfScenes.size}")
    }

    private fun writeModel(model: Model3D, dir: File) {
        val parts = model.parts + GrandeurModel.floor + GrandeurModel.sky + GrandeurModel.tunnel + CityScene.part
        // 1) 메시: 파트를 이어 붙인 Float32 LE 하나 + 목록
        val total = parts.sumOf { it.vertices.size }
        val buffer = ByteBuffer.allocate(total * 4).order(ByteOrder.LITTLE_ENDIAN)
        val index = StringBuilder("{\"stride\":${Part.STRIDE},\"ao\":${Part.AO},\"floor\":${model.parts.size},\"sky\":${model.parts.size + 1},\"tunnel\":${model.parts.size + 2},\"city\":${model.parts.size + 3},\"parts\":[")
        var offset = 0
        parts.forEachIndexed { i, p ->
            val fb = buffer.asFloatBuffer()
            fb.position(offset)
            fb.put(p.vertices)
            val c = SceneLook.centroid(p)
            if (i > 0) index.append(',')
            index.append("{\"name\":\"${p.name}\",\"offset\":$offset,\"count\":${p.vertexCount},\"center\":${vec(c.x, c.y, c.z)}}")
            offset += p.vertices.size
        }
        index.append("],\"wheels\":{")
        index.append(model.wheels.entries.joinToString(",") { (k, c) -> "\"$k\":${vec(c.x, c.y, c.z)}" })
        index.append("},\"wheelRadius\":${model.wheels.values.firstOrNull()?.z ?: GrandeurModel.WHEEL_RADIUS}}")
        File(dir, "model.bin").writeBytes(buffer.array())
        File(dir, "model.json").writeText(index.toString())
    }

    private fun writeScenes(model: Model3D, scenes: Map<String, Pair<VehicleScene, Int>>, dir: File) {
        val json = StringBuilder("{")
        scenes.entries.forEachIndexed { k, (name, pair) ->
            val (s, backdrop) = pair
            val look = SceneLook(s, backdrop)
            if (k > 0) json.append(',')
            json.append("\"$name\":{")
            json.append("\"vehicle\":\"${s.vehicle}\",\"lift\":${s.vehicle.cabinLift},\"camera\":\"${s.camera}\",\"road\":${s.road},\"transparent\":${look.transparent},\"groundShadow\":${look.groundShadow},")
            json.append("\"city\":${s.city},\"tunnel\":${s.inTunnel},\"cue\":\"\",")
            json.append("\"backdrop\":${arr(look.backdropRgb)},")
            json.append("\"sun\":{\"elevation\":${s.sunElevationDeg},\"relative\":${s.sunRelativeDeg},\"visible\":${s.sunVisible},")
            val d = s.sunDirection
            json.append("\"direction\":${vec(d.x, d.y, d.z)}},")
            val post = PostFx.params(s)
            json.append("\"post\":{\"sun\":${arr(post.sun)},\"strength\":${f(post.sunStrength)},\"tol\":${f(post.focusTolerance)},\"aperture\":${f(post.aperture)},\"bloom\":${f(post.bloom)},\"vignette\":${f(post.vignette)},\"focus\":${f(post.focusM)},\"near\":${f(post.nearBlur)},\"warm\":${f(post.warm)}},")
            json.append("\"seats\":[")
            json.append(listOf(Seat.DRIVER, Seat.PASSENGER, Seat.REAR_LEFT, Seat.REAR_CENTER, Seat.REAR_RIGHT).joinToString(",") { seat ->
                "{\"name\":\"${seat.name}\",\"label\":\"${seat.label}\",\"occupied\":${seat in s.occupied},\"exposure\":\"${s.cabin?.seats?.get(seat)?.exposure ?: "NONE"}\"}"
            })
            json.append("],\"actions\":[")
            json.append(s.plan.actions.filter { it.kind != com.example.hyundai_sun.cabin.SunCareAction.Kind.CLEAR }.joinToString(",") { "\"${it.text}\"" })
            json.append("],")
            // 카메라: 화면비마다 다르므로 몇 가지 화면비의 리그를 넣는다
            json.append("\"rigs\":{")
            listOf(0.3, 0.9, 1.2, 1.45, 1.8, 2.2, 2.8).forEachIndexed { j, aspect ->
                val r = CameraRig.rig(s, aspect)
                if (j > 0) json.append(',')
                json.append("\"$aspect\":{\"eye\":${vec(r.eye.x, r.eye.y, r.eye.z)},\"target\":${vec(r.target.x, r.target.y, r.target.z)},")
                json.append("\"up\":${vec(r.up.x, r.up.y, r.up.z)},\"fov\":${r.fovDeg},\"near\":${r.near},\"far\":${r.far}}")
            }
            json.append("},\"globals\":{")
            json.append("\"uCabinDim\":${look.cabinDim},\"uShadowAlpha\":${look.shadowOpacity},\"uTunnel\":${if (s.inTunnel) 1 else 0},\"uTunnelExit\":${s.tunnelExitDistanceM},")
            for (zone in AmbientZone.entries) json.append("\"uAmbient${zone.name.lowercase().replaceFirstChar { it.uppercase() }}\":${arr(look.ambient(zone))},")
            json.append("\"uSunTint\":${arr(look.sunTint)},\"uCarLit\":${f(look.carLit)},\"uCabinLift\":${f(look.cabinLift)},\"uCity\":${if (s.city) 1 else 0},")
            json.append("\"uSun\":${arr(look.sun)},\"uSunI\":${f(look.sunIntensity)},\"uShadowFade\":${f(look.shadowFade)},")
            json.append("\"uShadowDir\":${arr(look.shadowDirection)},\"uOutdoor\":${if (s.road) 1 else 0},\"uRoad\":${if (s.road) 1 else 0},")
            json.append("\"uTravel\":${f((s.distanceM % 11000.0).toFloat())},\"uBg\":${arr(look.floorLinear)},")
            json.append("\"uRoofA\":${arr(look.roofFront)},\"uRoofB\":${arr(look.roofRear)},\"uCurtain\":${arr(look.curtains)},\"uVisor\":${arr(look.visors)}},")
            json.append("\"shadow\":[${model.parts.indices.filter { look.castsShadow(model.parts[it]) }.joinToString(",")}],")
            json.append("\"parts\":[")
            var first = true
            model.parts.forEachIndexed { i, p ->
                val st = s.style(p)
                val m = look.material(p, st, hasScreen = true, hasCluster = true)
                if (!first) json.append(',')
                first = false
                json.append("{\"i\":$i,\"alpha\":${f(st.alpha)},\"visible\":${st.visible},\"u\":{")
                json.append("\"uColor\":${arr(m.color)},\"uInside\":${arr(m.inside)},\"uInsideKind\":${f(m.insideKind)},")
                json.append("\"uAlpha\":${f(st.alpha)},\"uKind\":${f(m.kind)},\"uCoat\":${f(m.coat)},\"uCabin\":${st.cabinLight},")
                json.append("\"uHi\":[${f(m.highlight[0])},${f(m.highlight[1])},${f(m.highlight[2])},${f(st.highlightAmount)}],")
                json.append("\"uReflect\":${f(st.reflect)},\"uEmit\":${f(m.emit)},\"uTex\":${f(m.texture)},\"uQuilt\":${f(m.quilt)}}}")
            }
            json.append("]}")
        }
        json.append("}")
        File(dir, "scenes.json").writeText(json.toString())
    }

    private data class Quad(val name: String, val el: Double, val rel: Double, val bg: Int)
}
