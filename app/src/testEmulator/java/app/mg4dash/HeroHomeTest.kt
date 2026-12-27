package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.HeroHome
import app.mg4dash.ui.HeroHotspots
import app.mg4dash.ui.HeroSide
import app.mg4dash.ui.HeroSideController
import app.mg4dash.ui.HomeSlots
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

/** MG4 Hero: the 3D car's home, its two sides, the buttons on the car and what it leaves alone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HeroHomeTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)

    @Before fun setUp() { prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit() }
    @After fun tearDown() { prefs.raw.edit().clear().commit() }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun <T : View> all(v: View, c: Class<T>): List<T> =
        (if (c.isInstance(v)) listOf(c.cast(v)!!) else emptyList()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it), c) } } ?: emptyList())

    private fun home(test: (MainActivity, HeroHome) -> Unit) {
        prefs.homeStyle = Prefs.STYLE_HERO
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val a = c.get()
            val hero = MainActivity::class.java.getDeclaredField("hero").apply { isAccessible = true }.get(a) as HeroHome
            repeat(3) { lay(a.window.decorView); pass(600) }
            test(a, hero)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun `the side follows a change of the car, and leaves the driver's choice otherwise`() {
        val c = HeroSideController()
        c.update(1, 0f, plug = false, keeper = false)
        assertEquals(HeroSide.DRIVE, c.side)
        assertTrue(c.update(1, 0f, plug = true, keeper = false)); assertEquals(HeroSide.KEEPER, c.side)
        c.flip()
        assertFalse("the same again", c.update(1, 0f, plug = true, keeper = false)); assertEquals(HeroSide.DRIVE, c.side)
        c.flip()
        assertTrue(c.update(4, 0f, plug = false, keeper = false)); assertEquals(HeroSide.DRIVE, c.side)
        c.update(1, 0f, plug = false, keeper = false); assertEquals("parked again, it stays", HeroSide.DRIVE, c.side)
        assertTrue(c.update(1, 0f, plug = false, keeper = true)); assertEquals(HeroSide.KEEPER, c.side)
        assertTrue("moving, whatever the gear reads", c.update(null, 12f, plug = false, keeper = true)); assertEquals(HeroSide.DRIVE, c.side)
    }

    @Test fun `a car already plugged in opens on the parked side`() {
        val c = HeroSideController()
        assertTrue(c.update(1, 0f, plug = true, keeper = false))
        assertEquals(HeroSide.KEEPER, c.side)
    }

    @Test fun `from the drive view to the keeper view the car turns past its nose, the charge port comes into sight`() {
        val d = Car3dCamera.heroDrive(600f, 400f, 1150f, 720f); val k = Car3dCamera.heroKeeper(1300f, 400f, 1150f, 720f)
        assertTrue(Car3dCamera.turn(d.yaw, k.yaw) > 0f)
        assertTrue("charge port on the far side of the drive view", d.eye()[0] < 0f)
        assertTrue("left and behind", k.eye()[0] > 0f && k.eye()[2] < 0f)
        assertTrue("nose towards the panel on the right", d.shows(0f, .9f, 2f).first > d.cx)
        assertTrue("then towards the panel on the left", k.shows(0f, .9f, 2f).first < k.cx)
    }

    @Test fun `home is the hero, 65 and 35 per cent, and flips`() = home { a, hero ->
        assertEquals(720, hero.stage.height)
        assertEquals(1, all(a.window.decorView, Car3dView::class.java).size)
        assertEquals("the pretend car is plugged in", HeroSide.KEEPER, hero.controller.side)
        hero.flip(); repeat(3) { pass(600); lay(a.window.decorView) }
        assertEquals(View.VISIBLE, hero.drive.view.visibility)
        assertTrue("about 35 %", hero.drive.view.width in 620..660)
        assertTrue("panel on the right", hero.drive.view.left > 1100)
        val before = hero.stage.car3d.currentCamera!!.cx
        hero.flip(); repeat(3) { pass(600); lay(a.window.decorView) }
        assertEquals(HeroSide.KEEPER, hero.controller.side)
        assertEquals(View.VISIBLE, hero.keeper.view.visibility)
        assertTrue(hero.keeper.view.left < 100)
        assertTrue("the car goes to the right", hero.stage.car3d.currentCamera!!.cx > before)
    }

    @Test fun `no 3D car drawn here - the picture takes its place after a moment`() = home { _, hero ->
        pass(3_000)
        assertEquals(View.VISIBLE, hero.stage.fallback.visibility)
        assertEquals(View.VISIBLE, hero.stage.picture.visibility)
    }

    @Test fun `unlocking from the car takes two touches, locking one`() {
        val calls = mutableListOf<Boolean>()
        prefs.homeStyle = Prefs.STYLE_HERO
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val spots = HeroHotspots(c.get(), { calls += it }, {}, {})
            val door = spots.buttons().first()
            spots.state(locked = true, open = false, gun = null)
            door.performClick()
            assertTrue("asked again", calls.isEmpty())
            door.performClick()
            assertEquals(listOf(false), calls)
            spots.state(locked = false, open = false, gun = null)
            door.performClick()
            assertEquals(listOf(false, true), calls)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun `hero has every gauge, and is not one of the gauges' places`() {
        val set = GaugeSet(prefs)
        set.turn(false)
        val spot = set.spot(GaugePlace.HERO)
        assertEquals(Gauge.entries.toList(), spot.gauges)
        assertEquals(emptySet<GaugePlace>(), set.places)
        val first = spot.now; val next = spot.step(1)
        assertTrue(first != next)
        set.turn(true)
        assertFalse(GaugePlace.HERO in set.places)
    }

    @Test fun `grand affichage and back keeps the hero`() {
        prefs.homeStyle = Prefs.STYLE_HERO
        HomeSlots.toggleBig(prefs); assertEquals(Prefs.STYLE_BIG, prefs.homeStyle)
        HomeSlots.toggleBig(prefs); assertEquals(Prefs.STYLE_HERO, prefs.homeStyle)
    }
}
