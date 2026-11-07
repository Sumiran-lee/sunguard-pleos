package com.example.hyundai_sun.navi

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import ai.pleos.playground.navi.constants.NaviErrorCode
import ai.pleos.playground.navi.constants.NaviMode
import ai.pleos.playground.navi.constants.RouteOption
import ai.pleos.playground.navi.constants.WaypointIndex
import ai.pleos.playground.navi.data.DrivingInfo
import ai.pleos.playground.navi.data.RequestWaypointInfo
import ai.pleos.playground.navi.data.RouteInfo
import ai.pleos.playground.navi.data.RouteStateInfo
import ai.pleos.playground.navi.data.RouteWithWaypointsRequest
import ai.pleos.playground.navi.helper.NaviHelper
import ai.pleos.playground.navi.helper.listener.NaviHelperEventListener
import com.example.hyundai_sun.route.Route
import com.example.hyundai_sun.route.TrafficProfile

/**
 * 차량 내비(NaviHelper)의 실시간 교통으로 경로 소요 시간을 잰다.
 *
 * 내비는 출발지를 고를 수 없어서, "경로 출발점 → 중간점 → 도착점"을 경유지로 넣어 길 안내를 잠깐 요청한다.
 * 경유지별 남은 시간(onDrivingInfo)과 정체 구간(onRouteStateInfo)을 받은 뒤 안내를 취소한다.
 * 운전자가 내비 안내를 쓰는 중이거나 [canMeasure]가 false(주차 중이 아님)면 건드리지 않는다.
 */
class NaviTrafficSource(
    context: Context,
    private val routes: List<Route>,
    private val canMeasure: () -> Boolean,
    /** 안내를 요청하면 내비 화면이 앞으로 나와 우리 앱이 멈추므로, 곧바로 우리 화면을 다시 앞으로 가져온다. */
    private val bringToFront: () -> Unit,
    private val onProfile: (TrafficProfile) -> Unit,
) {
    private enum class Step { IDLE, CHECKING, ROUTING, WAITING_TRAFFIC }

    private val helper = NaviHelper(context)
    private val main = Handler(Looper.getMainLooper())
    // 내비가 우리 창을 덮기 전에 앞으로 돌아와야 해서(덮인 뒤에는 시스템이 막는다),
    // 메인 스레드가 바빠도 늦지 않게 별도 스레드에서 시간을 잰다.
    private val frontThread = HandlerThread("navi-front").apply { start() }
    private val front = Handler(frontThread.looper)

    // 아래 상태는 메인 스레드에서만 바꾼다.
    private var step = Step.IDLE
    private var routeIndex = 0
    private var stops: List<TrafficProfile.Stop>? = null
    private var trafficTries = 0
    private var released = false
    /** 우리 요청이 응답 없이 끝났으면, 내비가 늦게 그 안내를 시작했을 수 있다. */
    private var staleRequest = false

    private val listener = object : NaviHelperEventListener {
        override fun onRouteStateInfo(info: RouteStateInfo) {
            main.post { onRouteState(info) }
        }

        override fun onDrivingInfo(info: DrivingInfo) {
            main.post { onDriving(info) }
        }

        override fun onError(code: NaviErrorCode) {
            Log.w(TAG, "navi error $code")
        }
    }

    private val timeout = Runnable {
        Log.w(TAG, "${routes[routeIndex].id}: no answer in $step")
        if (step == Step.ROUTING) staleRequest = true
        finishRoute(null)
    }

    fun start() {
        helper.initialize(
            {
                main.post {
                    runCatching { helper.addListener(listener) }.onFailure { Log.w(TAG, "addListener failed", it) }
                    measure(0)
                }
            },
            { Log.w(TAG, "initialize failed", it) },
        )
    }

    fun release() {
        released = true
        main.removeCallbacksAndMessages(null)
        front.removeCallbacksAndMessages(null)
        frontThread.quitSafely()
        if (step == Step.ROUTING || step == Step.WAITING_TRAFFIC) call { helper.cancelRoute() }
        runCatching {
            helper.removeListener(listener)
            helper.release()
        }
    }

    private fun measure(index: Int) {
        if (released) return
        routeIndex = index
        if (!canMeasure()) {
            main.postDelayed({ measure(index) }, RETRY_MS)
            return
        }
        // 먼저 운전자가 안내를 쓰는 중인지 확인한다
        step = Step.CHECKING
        call { helper.getRouteStateInfo() }
        armTimeout()
    }

    private fun onRouteState(info: RouteStateInfo) {
        when (step) {
            Step.CHECKING -> {
                val guiding = info.naviMode == NaviMode.ROUTE_GUIDING || info.naviMode == NaviMode.SIMULATION_GUIDING
                if (guiding && staleRequest) {
                    // 늦게 시작된 우리 안내: 끄고 다시 잰다
                    Log.i(TAG, "cancel late guidance from our own request")
                    staleRequest = false
                    step = Step.IDLE
                    main.removeCallbacks(timeout)
                    call { helper.cancelRoute() }
                    main.postDelayed({ measure(routeIndex) }, BETWEEN_ROUTES_MS)
                } else if (guiding) {
                    Log.i(TAG, "navi is guiding; try later")
                    step = Step.IDLE
                    main.removeCallbacks(timeout)
                    main.postDelayed({ measure(routeIndex) }, RETRY_MS)
                } else {
                    requestRoute()
                }
            }
            Step.WAITING_TRAFFIC -> {
                // 정체 목록은 안내 시작 몇 초 뒤에 채워진다
                val items = info.trafficStatus?.congestionItemList.orEmpty()
                if (items.isNotEmpty() || ++trafficTries >= TRAFFIC_TRIES) {
                    finishRoute(items.map { TrafficProfile.Congestion(it.offset, it.distance, it.avrSpeed) })
                } else {
                    main.postDelayed({ if (step == Step.WAITING_TRAFFIC) call { helper.getRouteStateInfo() } }, TRAFFIC_POLL_MS)
                }
            }
            else -> Unit
        }
    }

    private fun requestRoute() {
        val route = routes[routeIndex]
        val start = route.positionAtFraction(0.0)
        val middle = route.positionAtFraction(0.5)
        val end = route.positionAtFraction(1.0)
        step = Step.ROUTING
        stops = null
        call {
            helper.requestRouteWithWaypoints(
                RouteWithWaypointsRequest(
                    RouteInfo(end.latitude, end.longitude, null, null, route.endName, "", "", "", RouteOption.RECOMMENDED, "", false),
                    listOf(
                        RequestWaypointInfo(start.latitude, start.longitude, route.startName, WaypointIndex.FIRST, "", "", "", ""),
                        RequestWaypointInfo(middle.latitude, middle.longitude, "${route.name} 중간", WaypointIndex.SECOND, "", "", "", ""),
                    ),
                ),
            )
        }
        scheduleFront()
        armTimeout()
    }

    private fun onDriving(info: DrivingInfo) {
        if (step != Step.ROUTING) return
        val waypoints = info.waypoints.orEmpty()
        val destination = info.destination ?: return
        if (waypoints.size != 2) return // 우리가 넣은 경유지 두 개가 아니면 다른 안내다
        staleRequest = false
        stops = (waypoints + destination).map { TrafficProfile.Stop(it.distance.toDouble(), it.duration.toDouble()) }
        step = Step.WAITING_TRAFFIC
        trafficTries = 0
        call { helper.getRouteStateInfo() }
        armTimeout()
    }

    private fun finishRoute(congestion: List<TrafficProfile.Congestion>?) {
        main.removeCallbacks(timeout)
        val route = routes[routeIndex]
        if (step == Step.ROUTING || step == Step.WAITING_TRAFFIC) {
            call { helper.cancelRoute() }
            scheduleFront()
        }
        val measured = stops
        if (measured != null) {
            val profile = TrafficProfile.fromWaypoints(
                route = route,
                measuredAtMs = System.currentTimeMillis(),
                stopRouteM = listOf(0.0, route.lengthM / 2, route.lengthM),
                stops = measured,
                congestion = congestion.orEmpty(),
            )
            Log.i(TAG, "${route.id}: legs ${profile.measuredLegs}/${profile.legCount}, stops $measured, congestion ${congestion?.size ?: 0}")
            onProfile(profile)
        }
        step = Step.IDLE
        stops = null
        val next = (routeIndex + 1) % routes.size
        // 모든 경로를 한 바퀴 돌면 쉬었다가 다시 잰다. 안내 취소가 끝나도록 경로 사이에도 잠깐 쉰다.
        main.postDelayed({ measure(next) }, if (next == 0) REFRESH_MS else BETWEEN_ROUTES_MS)
    }

    private fun scheduleFront() {
        FRONT_DELAYS_MS.forEach { delay -> front.postDelayed({ bringToFront() }, delay) }
    }

    private fun armTimeout() {
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, STEP_TIMEOUT_MS)
    }

    private fun call(block: () -> Unit) {
        runCatching(block).onFailure { Log.w(TAG, "navi call failed: $it") }
    }

    private companion object {
        const val TAG = "NaviTraffic"
        const val STEP_TIMEOUT_MS = 20_000L
        val FRONT_DELAYS_MS = listOf(400L, 800L)
        const val TRAFFIC_POLL_MS = 3_000L
        const val TRAFFIC_TRIES = 5
        const val BETWEEN_ROUTES_MS = 3_000L
        const val RETRY_MS = 60_000L
        const val REFRESH_MS = 10 * 60 * 1000L
    }
}
