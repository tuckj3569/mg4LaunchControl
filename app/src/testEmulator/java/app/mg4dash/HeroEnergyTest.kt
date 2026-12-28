package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dModel
import app.mg4dash.showroom.Car3dShot
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.EnergyCar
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

/** The Energy page with the 3D car: there only when chosen, the X-ray car showing the battery and the charge, every control in one card. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HeroEnergyTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private lateinit var before: VehicleState

    @Before fun setUp() { before = CarBridge.state.value; prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit() }
    @After fun tearDown() {
        CarBridge.testState { before }
        EnergyActivity.MOCK_PACK_KW = null
        EnergyActivity.MOCK_DC_PLUG = false
        prefs.raw.edit().clear().commit()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun <T : View> all(v: View, c: Class<T>): List<T> =
        (if (c.isInstance(v)) listOf(c.cast(v)!!) else emptyList()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it), c) } } ?: emptyList())
    private fun texts(v: View) = all(v, TextView::class.java).filter { it.visibility == View.VISIBLE }.map { it.text.toString() }

    private fun car(status: Int, soc: Int = 60, speed: Float = 0f) = CarBridge.testState { it.copy(chargeStatus = status, chargeCtrl = if (status == 1) 1 else 2,
        dischargeCtrl = if (status == 13) 1 else 2, batteryPercent = soc, socPrecise = null, speedKmh = speed) }

    private fun page(test: (EnergyActivity, HeroBoard) -> Unit) {
        prefs.car3d = true
        val c = Robolectric.buildActivity(EnergyActivity::class.java).setup()
        try { repeat(3) { lay(c.get().window.decorView); pass(300) }; test(c.get(), c.get().hero!!) } finally { c.pause().stop().destroy() }
    }
    private fun xray(h: HeroBoard): Car3dShot.Xray = h.stage!!.car3d.shot(0L).xray!!

    @Test fun `what the X-ray car has inside fits the car it is drawn in`() {
        val inside = Car3dModel.inside(ctx); val car = Car3dModel.get(ctx)
        assertEquals("one scale", car.unit, inside.unit, 0f)
        assertEquals("each of its own materials", Car3dModel.Use.entries.filter { it > Car3dModel.Use.INDICATOR }.toSet(), inside.parts.flatMap { p -> p.draws.map { it.use } }.toSet())
        for (w in listOf("front_left", "front_right", "rear_left", "rear_right")) {
            val a = inside.parts.single { it.name == w }.at; val b = car.parts.single { it.name == w }.at
            for (i in 0..2) assertEquals(w, b[i], a[i], .001f)
        }
        val triangles = inside.parts.sumOf { p -> p.draws.sumOf { it.count } } / 3
        assertTrue("$triangles triangles", triangles in 30_000..70_000)
    }

    @Test fun `both views show the whole car beside the card`() {
        val rear = Car3dCamera.xrayRear(1130f, 330f, 1260f, 620f); val front = Car3dCamera.xrayFront(1130f, 330f, 1260f, 620f)
        assertTrue(rear.eye()[0] > 0f && rear.eye()[2] < 0f); assertTrue(front.eye()[0] > 0f && front.eye()[2] > 0f)
        for (c in listOf(rear, front)) for (x in listOf(-.95f, .95f)) for (z in listOf(-2.1f, 2.1f)) for (y in listOf(0f, 1f)) {
            val (px, py) = c.shows(x, y, z)
            assertTrue("$px $py", px in 470f..1800f && py in 0f..640f)
        }
    }

    @Test fun `without the 3D car the page is the usual one, in either layout`() {
        prefs.car3d = false
        for (layout in 1..2) {
            prefs.energyLayout = layout
            val c = Robolectric.buildActivity(EnergyActivity::class.java).setup()
            try { assertNull(c.get().hero); assertTrue(all(c.get().window.decorView, Car3dView::class.java).isEmpty()) } finally { c.pause().stop().destroy() }
        }
    }

    @Test fun `with it, one card and the car beside it, dark whatever the theme, and nothing lost`() {
        prefs.raw.edit().putInt("theme_mode", 2).commit()
        car(7)
        page { a, hero ->
            assertEquals(1, all(a.window.decorView, Car3dView::class.java).size)
            assertEquals(HeroBoard.CARD_W, hero.card.width); assertEquals(HeroBoard.CARD_H, hero.card.height)
            assertTrue(hero.stage!!.car3d.currentCamera!!.cx > hero.card.right + 200)
            assertFalse(Themes.isLight(a))
            val words = hero.pages.flatMap { texts(it.view) }
            for (id in listOf(R.string.en_charge_now, R.string.en_ac_current, R.string.en_heating, R.string.en_schedule, R.string.en_start, R.string.en_end, R.string.en_finish,
                R.string.en_v2l_start, R.string.en_v2l_stop_at, R.string.sw_drawn, R.string.simple_graph, R.string.simple_battery)) assertTrue(ctx.getString(id), ctx.getString(id) in words)
            hero.pages.indices.forEach { i ->
                hero.open(i); lay(a.window.decorView); pass(300)
                assertEquals(listOf(i), hero.pages.indices.filter { hero.pages[it].view.visibility == View.VISIBLE })
                for (t in all(hero.pages[i].view, TextView::class.java).filter { it.isShown }) assertTrue("${t.text}", t.textSize >= 20f)
                for (v in (hero.pages[i].view as ViewGroup).let { g -> (0 until g.childCount).map(g::getChildAt) }.filter { it.visibility == View.VISIBLE })
                    assertTrue("page $i holds in the card: ${v.bottom} > ${hero.pages[i].view.height}", v.bottom <= hero.pages[i].view.height)
            }
        }
    }

    @Test fun `the car shows the charge, which way it runs, and nothing when it only stands`() {
        car(7, 60)
        page { _, hero ->
            assertEquals(.60f, xray(hero).soc, .001f); assertEquals(0, xray(hero).charge)
            assertEquals("standing, the cabin's power is not the motor's", 0f, xray(hero).drive, 0f)
            car(1, 61); pass(300)
            assertEquals(.61f, xray(hero).soc, .001f); assertEquals(1, xray(hero).charge)
            car(13, 59); pass(300)
            assertEquals("out of the battery", -1, xray(hero).charge)
        }
    }

    @Test fun `driving, the battery's power goes to the wheels`() {
        car(0, 60, 50f)
        page { a, hero ->
            pass(2_500)
            assertTrue(xray(hero).drive > 0f); assertEquals(0, xray(hero).charge)
            assertEquals("auto-frames front when driving", app.mg4dash.ui.HeroSide.DRIVE, a.heroSide.side)
        }
    }

    @Test fun `DC plug fallback lights fast-charge X-ray cables without charge history`() {
        EnergyActivity.MOCK_DC_PLUG = true
        car(1, 55)
        page { _, hero ->
            pass(700)
            assertEquals(1, xray(hero).charge)
            assertTrue("DC detected from plug fallback", xray(hero).fast)
        }
    }

    @Test fun `an adapter for V2L opens its page, and the flat car stands by`() {
        car(14)
        page { a, hero ->
            assertEquals(R.string.chg_v2l, hero.pages[hero.index].title)
            assertEquals("if the 3D one cannot be drawn", 1, all(a.window.decorView, EnergyCar::class.java).size)
        }
    }

    @Test fun `switched in the settings, the page is the other one on the way back`() {
        prefs.car3d = false
        val c = Robolectric.buildActivity(EnergyActivity::class.java).setup()
        try {
            pass(50); assertNull(c.get().hero)
            c.pause().stop(); prefs.car3d = true; c.start().resume(); pass(500); assertNotNull(c.get().hero)
        } finally { c.pause().stop().destroy() }
    }
}
