package app.mg4dash

import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.AirFlow
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HeroClimatePanel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** The 3D cockpit's Climate screen: the dashboard over the whole screen and the controls in its corners. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HeroClimatePanelTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private lateinit var before: VehicleState

    @Before fun setUp() {
        before = CarBridge.state.value
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("heated_seats", 1).commit()
        prefs.car3d = true
        CarBridge.testState {
            it.copy(connected = true, hvacOn = true, driverTemp = 22f, outsideTemp = 30f, fanSpeed = 5, fanDirection = 0, autoOn = false, acOn = true,
                ecoOn = false, recirc = 1, defrostFront = false, defrostRear = false, seatHeatL = 2, seatHeatR = 0, wheelHeat = 1, autoAirVolume = 1)
        }
    }

    @After fun tearDown() { CarBridge.testState { before }; prefs.raw.edit().clear().commit() }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun air(v: View): AirFlow? = v as? AirFlow ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { air(g.getChildAt(it)) } }
    private fun touch(v: View, action: Int) = SystemClock.uptimeMillis().let { v.dispatchTouchEvent(MotionEvent.obtain(it, it, action, 5f, 5f, 0)) }

    private fun screen(test: (VehicleActivity, HeroClimatePanel) -> Unit) {
        val c = Robolectric.buildActivity(VehicleActivity::class.java, ClimateActivity.open(RuntimeEnvironment.getApplication())).setup()
        try { repeat(3) { lay(c.get().window.decorView); pass(400) }; test(c.get(), c.get().hero!!.climatePanel) } finally { c.pause().stop().destroy() }
    }

    @Test fun `the dashboard fills the whole screen and no two controls overlap`() = screen { a, p ->
        assertTrue(a.hero!!.climateOpen)
        assertEquals(1920, p.backdrop.width); assertEquals(720, p.backdrop.height)
        val shown = (0 until p.view.childCount).map(p.view::getChildAt).filter { it.visibility == View.VISIBLE }
        val boxes = shown.map { Rect(it.left, it.top, it.right, it.bottom) }
        assertEquals(6, boxes.size)
        for (b in boxes) assertTrue("$b", b.left >= 0 && b.top >= 0 && b.right <= p.view.width && b.bottom <= p.view.height)
        for (i in boxes.indices) for (j in 0 until i) assertFalse("${boxes[i]} ${boxes[j]}", Rect.intersects(boxes[i], boxes[j]))
    }

    @Test fun `two quick touches on the outlets both count, and the last outlet stays open`() = screen { _, p ->
        p.zFeet.view.performClick(); p.zScreen.view.performClick()
        assertEquals(5, CarBridge.state.value.fanDirection)
        p.zFace.view.performClick(); p.zFeet.view.performClick(); p.zScreen.view.performClick()
        assertEquals(4, CarBridge.state.value.fanDirection)
    }

    @Test fun `heating the car lacks, or hidden in the settings, is neither shown nor lit`() = screen { _, p ->
        assertEquals(View.VISIBLE, p.comfort.visibility); assertEquals(HeroClimatePanel.Lit.ON, p.seatL.lit); assertEquals(HeroClimatePanel.Lit.OFF, p.seatR.lit)
        prefs.raw.edit().putInt("heated_seats", 2).commit()
        p.render(CarBridge.state.value)
        assertEquals(View.GONE, p.comfort.visibility)
    }

    @Test fun `in AUTO the air comes from the outlets the car opened`() = screen { _, p ->
        p.render(CarBridge.state.value.copy(autoOn = true, fanDirection = 2))
        val air = air(p.backdrop)!!
        assertFalse(air.face); assertTrue(air.feet); assertFalse(air.screen)
        assertEquals(HeroClimatePanel.Lit.AUTO, p.zFeet.lit); assertEquals(HeroClimatePanel.Lit.OFF, p.zFace.lit)
        assertEquals("AUTO", p.fanVal.text.toString())
    }

    @Test fun `held, minus stops at the lowest fan, pressed again there it turns the climate off`() = screen { _, p ->
        touch(p.fanDownBtn, MotionEvent.ACTION_DOWN); pass(6_000); touch(p.fanDownBtn, MotionEvent.ACTION_UP)
        assertEquals(VehicleState.FAN_MIN, CarBridge.state.value.fanSpeed); assertEquals(true, CarBridge.state.value.hvacOn)
        touch(p.fanDownBtn, MotionEvent.ACTION_DOWN); touch(p.fanDownBtn, MotionEvent.ACTION_UP)
        assertEquals(false, CarBridge.state.value.hvacOn)
        pass(100); assertEquals("Off", p.tempReadout.text.toString())
        p.tempReadout.performClick(); assertEquals(true, CarBridge.state.value.hvacOn)
    }

    @Test fun `the driving side chosen turns the dashboard's air over, and the options open over the screen`() = screen { _, p ->
        p.setRhd(true); assertTrue(air(p.backdrop)!!.rhd)
        p.setRhd(false); assertFalse(air(p.backdrop)!!.rhd)
        p.showOptions(); pass(200)
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing)
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
    }

    @Test fun `the wheel's Climate and Vehicle shortcuts open their own view of the cockpit`() {
        val c = RuntimeEnvironment.getApplication()
        assertEquals(2, app.mg4dash.system.WheelPage.CLIMATE.intent(c).getIntExtra(VehicleActivity.EXTRA_MODE, -1))
        assertEquals(0, app.mg4dash.system.WheelPage.VEHICLE.intent(c).getIntExtra(VehicleActivity.EXTRA_MODE, -1))
    }

    @Test fun `without the 3D car, Climate stays the usual page`() {        prefs.car3d = false
        assertEquals(ClimateActivity::class.java.name, ClimateActivity.open(RuntimeEnvironment.getApplication()).component!!.className)
    }
}
