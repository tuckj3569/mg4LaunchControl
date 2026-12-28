package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.HeroClimate
import app.mg4dash.showroom.AirFlow
import app.mg4dash.showroom.Car3dView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HeroBoard
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/** The Climate page in Hero mode: widescreen real MG4 dashboard (no 3D car), unified top pill, 4-tab glass card, and on-dash outlet pills. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HeroClimateTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private lateinit var before: VehicleState

    @Before fun setUp() {
        before = CarBridge.state.value
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("heated_seats", 1).commit()
    }

    @After fun tearDown() {
        CarBridge.testState { before }
        prefs.raw.edit().clear().commit()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun <T : View> all(v: View, c: Class<T>): List<T> =
        (if (c.isInstance(v)) listOf(c.cast(v)!!) else emptyList()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it), c) } } ?: emptyList())

    private fun warmCar() = CarBridge.testState {
        it.copy(
            connected = true, hvacOn = true, driverTemp = 24f, outsideTemp = 10f, fanSpeed = 5, fanDirection = 1,
            autoOn = false, acOn = true, ecoOn = false, recirc = 1, defrostFront = true, defrostRear = false,
            seatHeatL = 2, seatHeatR = 1, wheelHeat = 1, autoAirVolume = 1, defrostLinked = true, ecoLinked = false,
        )
    }

    private fun page(test: (ClimateActivity, HeroClimate) -> Unit) {
        prefs.car3d = true
        val c = Robolectric.buildActivity(ClimateActivity::class.java).setup()
        try { repeat(3) { lay(c.get().window.decorView); pass(300) }; test(c.get(), c.get().hero!!) } finally { c.pause().stop().destroy() }
    }

    @Test fun `without Hero 3D mode the Climate page stays on its classic or simple layout`() {
        for (layout in 1..2) {
            prefs.climateLayout = layout
            val c = Robolectric.buildActivity(ClimateActivity::class.java).setup()
            try { assertNull(c.get().hero); assertTrue(all(c.get().window.decorView, Car3dView::class.java).isEmpty()) }
            finally { c.pause().stop().destroy() }
        }
    }

    @Test fun `in Hero mode, Climate uses the widescreen real dash image (no 3D car) and all 4 card pages fit`() {
        prefs.raw.edit().putInt("theme_mode", 2).commit()
        warmCar()
        page { a, hero ->
            assertTrue("uses real widescreen dash photo instead of 3D exterior car", all(a.window.decorView, Car3dView::class.java).isEmpty())
            assertEquals(1, all(a.window.decorView, AirFlow::class.java).size)
            assertEquals(HeroBoard.CARD_W, hero.card.width); assertEquals(HeroBoard.CARD_H, hero.card.height)
            assertFalse(Themes.isLight(a))
            hero.pages.indices.forEach { i ->
                hero.open(i); lay(a.window.decorView); pass(300)
                assertEquals(listOf(i), hero.pages.indices.filter { hero.pages[it].view.visibility == View.VISIBLE })
                for (t in all(hero.pages[i].view, TextView::class.java).filter { it.isShown }) assertTrue("${t.text}: ${t.textSize}", t.textSize >= 20f)
                for (v in (hero.pages[i].view as ViewGroup).let { g -> (0 until g.childCount).map(g::getChildAt) }.filter { it.visibility == View.VISIBLE })
                    assertTrue("page $i holds in the card: ${v.bottom} > ${hero.pages[i].view.height}", v.bottom <= hero.pages[i].view.height)
            }
        }
    }

    @Test fun `widescreen dash airflow and tappable outlet pills mirror live HVAC`() {
        warmCar()
        page { _, hero ->
            assertTrue(hero.air.face)
            assertTrue(hero.air.feet)
            assertTrue(hero.air.screen)
            assertTrue(hero.air.defrost)
            assertTrue(hero.air.power > 0f)
            assertEquals(View.VISIBLE, hero.dashScreen.visibility)
            assertEquals(View.VISIBLE, hero.dashFace.visibility)
            assertEquals(View.VISIBLE, hero.dashFeet.visibility)
            assertEquals(View.VISIBLE, hero.dashRear.visibility)
            // Turn HVAC off -> airflow power drops to zero
            CarBridge.testState { it.copy(hvacOn = false, defrostFront = false, defrostRear = false) }
            pass(300)
            assertEquals(0f, hero.air.power, 0f)
        }
    }

    @Test fun `switched in the settings, Climate recreates into Hero widescreen dash mode`() {
        val c = Robolectric.buildActivity(ClimateActivity::class.java).setup()
        try {
            pass(50); assertNull(c.get().hero)
            c.pause().stop(); prefs.car3d = true; c.start().resume(); pass(500); assertNotNull(c.get().hero)
        } finally { c.pause().stop().destroy() }
    }
}
