package com.example.hyundai_sun.route

import com.example.hyundai_sun.cabin.*
import com.example.hyundai_sun.vehicle.Seat
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class TunnelLightPredictorTest {
    private val clock = ZonedDateTime.parse("2026-11-11T08:00:00+09:00")
    private fun route(tunnels: List<ClosedFloatingPointRange<Double>> = listOf(0.0..100.0)) = Route("test","test","east","a","b",
        listOf(Route.Node(37.5,127.0,0.0,0.0),Route.Node(37.5,127.02,400.0,40.0)),tunnels)
    @Test fun startsExactlyTenSecondsBeforeTheExitAndTracksSpeed() {
        val p=TunnelLightPredictor(route()) { _,_,_ -> TunnelLightPredictor.Light(-90.0,20.0) }
        assertNull(p.at(0.0,clock,9f))
        val cue=p.at(0.0,clock,10f)!!
        assertEquals(10.0,cue.secondsToLight,1e-6)
        assertEquals(5.0,p.at(50.0,clock,10f)!!.secondsToLight,1e-6)
        assertEquals(10.0,p.at(50.0,clock,5f)!!.secondsToLight,1e-6)
        assertNull(p.at(100.1,clock,10f))
    }
    @Test fun stopsAndMissingTelemetryDoNotTrigger() {
        val p=TunnelLightPredictor(route()) { _,_,_ -> TunnelLightPredictor.Light(0.0,20.0) }
        for (speed in listOf(null,0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)) assertNull(p.at(50.0,clock,speed))
    }
    @Test fun waitsForSunlightPastPostExitShade() {
        val p=TunnelLightPredictor(route()) { d,_,_ -> if(d<130.0)null else TunnelLightPredictor.Light(75.0,25.0) }
        assertNull(p.at(20.0,clock,10f))
        val cue=p.at(40.0,clock,10f)!!
        assertEquals(9.0,cue.secondsToLight,0.001)
        assertEquals(75.0,cue.relativeDeg,0.0)
    }
    @Test fun darkExitsAndAdjacentTunnelsDoNotCreateFalseWarnings() {
        assertNull(TunnelLightPredictor(route()) { _,_,_ -> null }.at(90.0,clock,10f))
        val p=TunnelLightPredictor(route(listOf(0.0..100.0,99.0..220.0))) { _,_,_ -> TunnelLightPredictor.Light(0.0,30.0) }
        assertNull(p.at(90.0,clock,10f))
        assertEquals(10.0,p.at(120.0,clock,10f)!!.secondsToLight,1e-6)
    }
    @Test fun nighttimeHasNoWarningWithActualSunCalculation() {
        val p=TunnelLightPredictor.forVehicle(route(),VehicleGeometries.GRANDEUR,setOf(Seat.DRIVER))
        assertNull(p.at(80.0,clock.withHour(22),10f))
    }
    @Test fun predictionUsesFutureLightDirectionAndSelectedRoofState() {
        val p=TunnelLightPredictor(route()) { _,time,shades ->
            if (shades.clearRoof.isEmpty()) null else TunnelLightPredictor.Light(if(time.second>=5)90.0 else -90.0,70.0)
        }
        assertNull(p.at(20.0,clock,10f))
        val cue=p.at(20.0,clock,10f,SunShades.ROOF_CLEAR)!!
        assertEquals(90.0,cue.relativeDeg,0.0)
        assertEquals(1f,cue.weight(AmbientZone.ROOF),0f)
    }
}
