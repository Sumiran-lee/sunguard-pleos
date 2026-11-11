package com.example.hyundai_sun

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.hyundai_sun.model3d.Camera
import com.example.hyundai_sun.ui.GrandeurCabinView
import com.example.hyundai_sun.ui.GrandeurView
import com.example.hyundai_sun.ui.VehicleModeView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.ZonedDateTime

/** Runs against the real EGL renderer, and saves app-only screenshots for visual review. */
@RunWith(AndroidJUnit4::class)
class GrandeurExperienceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun <T:View> descendant(root:View, type:Class<T>):T? {
        if(type.isInstance(root)) return type.cast(root)
        if(root is ViewGroup) for(i in 0 until root.childCount) descendant(root.getChildAt(i),type)?.let { return it }
        return null
    }
    private fun waitForScene(get:()->GrandeurView?) {
        val deadline=SystemClock.elapsedRealtime()+20_000
        while(SystemClock.elapsedRealtime()<deadline) {
            var distinct=0
            instrumentation.runOnMainSync {
                val bitmap=get()?.getBitmap(160,90)
                if(bitmap != null) {
                    val colors=HashSet<Int>()
                    for(y in 0 until 90 step 3) for(x in 0 until 160 step 3) colors.add(bitmap.getPixel(x,y))
                    distinct=colors.size; bitmap.recycle()
                }
            }
            if(distinct>50) return
            Thread.sleep(250)
        }
        fail("3D surface did not produce a rendered vehicle")
    }
    private fun capture(name:String) {
        instrumentation.waitForIdleSync()
        val bitmap=instrumentation.uiAutomation.takeScreenshot()
        assertNotNull(bitmap)
        val out=File(context.getExternalFilesDir(null),"grandeur-validation/$name.png")
        out.parentFile!!.mkdirs()
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }
    private fun distance(activity:DrivingActivity):Double = DrivingActivity::class.java.getDeclaredField("distance").apply { isAccessible=true }.getDouble(activity)
    private fun clickText(root:View,label:String):Boolean {
        if(root is android.widget.TextView && root.text.toString()==label) {
            // 글자가 스위치 알약 같은 묶음 안에 있으면 눌리는 바깥 묶음을 누른다
            var target: View = root
            while (!target.isClickable && target.parent is View) target = target.parent as View
            return target.performClick()
        }
        // 아이콘 버튼은 글자 대신 설명(contentDescription)으로 찾는다
        if(root !is android.widget.TextView && root.isClickable && root.contentDescription?.toString()==label) return root.performClick()
        if(root is ViewGroup) for(i in 0 until root.childCount) if(clickText(root.getChildAt(i),label)) return true
        return false
    }
    @Test fun garageFinishesAndAllViewpointsRender() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var garage:GrandeurCabinView?=null
            scenario.onActivity { garage=it.findViewById(R.id.cabinView) }
            waitForScene { garage?.renderer }; Thread.sleep(1000); capture("01-garage-silver")
            scenario.onActivity { assertTrue(clickText(garage!!,"실내")) }
            Thread.sleep(600); waitForScene { garage?.renderer }; capture("02-garage-cabin")
            scenario.onActivity { assertTrue(clickText(garage!!,"좌석")); assertTrue(clickText(garage!!,"차광 미리보기")) }
            Thread.sleep(600); capture("03-garage-seats")
            scenario.onActivity { it.findViewById<View>(R.id.vehicleButton).performClick() }
            Thread.sleep(400); capture("04-finishes")
        }
    }
    @Test fun visualModeMovesPausesRestoresAndSurvivesRecreation() {
        val departure=ZonedDateTime.parse("2026-11-10T07:30:00+09:00[Asia/Seoul]").toInstant().toEpochMilli()
        val intent=Intent(context,DrivingActivity::class.java)
            .putExtra(DrivingActivity.EXTRA_ROUTE,"olympic_daero_eastbound")
            .putExtra(DrivingActivity.EXTRA_DEPARTURE,departure)
            .putExtra(DrivingActivity.EXTRA_START_CLOCK,departure)
            .putExtra(DrivingActivity.EXTRA_START_M,1000.0)
            .putExtra(DrivingActivity.EXTRA_OCCUPIED,arrayOf("DRIVER","PASSENGER","REAR_LEFT","REAR_RIGHT"))
        ActivityScenario.launch<DrivingActivity>(intent).use { scenario ->
            var car:GrandeurView?=null
            var mode:VehicleModeView?=null
            scenario.onActivity { car=it.findViewById(R.id.navigationCar) }
            waitForScene { car }; capture("05-driving")
            scenario.onActivity { assertEquals(1000.0,distance(it),0.001); it.findViewById<View>(R.id.visualModeButton).performClick(); mode=descendant(it.window.decorView,VehicleModeView::class.java) }
            waitForScene { mode?.renderer }; Thread.sleep(1500); capture("06-exterior-driving")
            var beforePause=0.0
            scenario.onActivity {
                assertTrue(distance(it)>1000.0)
                assertTrue(clickText(mode!!,"일시정지"))
                beforePause=distance(it)
            }
            Thread.sleep(800)
            scenario.onActivity { assertEquals(beforePause,distance(it),0.001); assertTrue(clickText(mode!!,"운전석")) }
            Thread.sleep(1200); capture("07-driver-live-dashboard")
            scenario.recreate()
            scenario.onActivity { mode=descendant(it.window.decorView,VehicleModeView::class.java); assertNotNull(mode); assertEquals(Camera.DRIVER,mode!!.camera) }
            waitForScene { mode?.renderer }
            Thread.sleep(500)
            scenario.onActivity { assertEquals(beforePause,distance(it),0.001); assertTrue(clickText(mode!!,"전체")); assertTrue(clickText(mode!!,"차광 미리보기")) }
            Thread.sleep(800); capture("08-cabin-protection")
            scenario.onActivity { assertTrue(clickText(mode!!,"시각 모드 닫기")); assertEquals(1000.0,distance(it),0.001); car=it.findViewById(R.id.navigationCar) }
            waitForScene { car }; Thread.sleep(600); capture("09-restored-driving")
            scenario.onActivity { assertEquals(1000.0,distance(it),0.001) }
        }
    }
}
