package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.pages.HeroVehicle
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Prefs
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.HeroBoard
import app.mg4dash.ui.HeroSide
import app.mg4dash.ui.HeroSideController
import app.mg4dash.ui.SimpleDrivingPage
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

/** The Vehicle page with the 3D car: there only when chosen, one card whose pages change, and nothing opened by a single touch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HeroVehicleTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private val gear = VehicleActivity.MOCK_GEAR

    @Before fun setUp() { prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit() }
    @After fun tearDown() {
        VehicleActivity.MOCK_GEAR = gear
        VehicleActivity.MOCK_DOORS = listOf(false, false, false, false)
        VehicleActivity.MOCK_STEER_DEG = 0f
        prefs.raw.edit().clear().commit(); CarLook(ctx).stock()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun <T : View> all(v: View, c: Class<T>): List<T> =
        (if (c.isInstance(v)) listOf(c.cast(v)!!) else emptyList()) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it), c) } } ?: emptyList())

    private fun page(test: (VehicleActivity, HeroVehicle) -> Unit) {
        prefs.car3d = true
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup()
        try { repeat(3) { lay(c.get().window.decorView); pass(300) }; test(c.get(), c.get().hero!!) } finally { c.pause().stop().destroy() }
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

    @Test fun `both views show the left side, one from the front and one with the charge port, the nose towards the card`() {
        val front = Car3dCamera.heroFront(1100f, 300f, 1200f, 640f); val rear = Car3dCamera.heroRear(1100f, 300f, 1200f, 640f)
        assertTrue(front.eye()[0] > 0f && front.eye()[2] > 0f)
        assertTrue(rear.eye()[0] > 0f && rear.eye()[2] < 0f)
        for (c in listOf(front, rear)) {
            assertTrue(c.shows(0f, .9f, 2f).first < c.cx)
            for (x in listOf(-.95f, .95f)) for (z in listOf(-2.15f, 2.15f)) for (y in listOf(0f, 1.5f)) {
                assertTrue(c.ahead(x, y, z))
                val (px, py) = c.shows(x, y, z)
                assertTrue("whole in its room: $px $py", px in 500f..1700f && py in 0f..640f)
            }
        }
    }

    @Test fun `without the 3D car the page is the usual one, in either layout`() {
        for (layout in 1..2) {
            prefs.vehicleLayout = layout
            val c = Robolectric.buildActivity(VehicleActivity::class.java).setup()
            try { assertNull(c.get().hero); assertEquals(layout == 1, c.get().simpleView != null); assertTrue(all(c.get().window.decorView, Car3dView::class.java).isEmpty()) }
            finally { c.pause().stop().destroy() }
        }
    }

    @Test fun `with it, one card on the left and the car in the room beside it, dark whatever the theme`() {
        prefs.raw.edit().putInt("theme_mode", 2).commit()
        for (layout in 1..2) {
            prefs.vehicleLayout = layout
            page { a, hero ->
                assertNull(a.simpleView)
                assertEquals(1, all(a.window.decorView, Car3dView::class.java).size)
                assertEquals("the car over the whole page", 1920, hero.stage.width); assertEquals(720, hero.stage.height)
                val card = hero.vehicleHud.view.getChildAt(0)
                assertTrue(card.isShown); assertFalse("the old card is off the page", hero.card.isAttachedToWindow)
                assertEquals(HeroBoard.CARD_W, card.width); assertEquals(HeroBoard.CARD_H, card.height)
                val right = IntArray(2).also(card::getLocationInWindow)[0] + card.width
                assertTrue(hero.stage.car3d.currentCamera!!.cx > right + 200)
                assertFalse(Themes.isLight(a)); assertTrue("the others keep theirs", Themes.isLight(ctx))
            }
        }
    }

    @Test fun `a swipe goes through every page and round, one seen at a time`() = page { _, hero ->
        hero.open(0)
        for (i in 1..hero.pages.size) {
            hero.card.onSwipe(1); pass(300)
            assertEquals(i % hero.pages.size, hero.index)
            assertEquals(listOf(hero.index), hero.pages.indices.filter { hero.pages[it].view.visibility == View.VISIBLE })
        }
        hero.card.onSwipe(-1); assertEquals(hero.pages.size - 1, hero.index)
    }

    @Test fun `unlocking takes two touches, locking one`() = page { a, hero ->
        val calls = mutableListOf<Boolean?>(); a.doorToggleForTest = { calls += it }
        val shut = listOf<Float?>(0f, 0f, 0f, 0f)
        hero.openings(1, shut, true, true)
        val vehicle = hero.vehicleHud.lockPair; val keeper = hero.keeperHud.bLock
        for ((button, said, ask) in listOf(
            Triple(vehicle.first, vehicle.second, "Tap to unlock"),
            Triple(keeper.view, keeper.titleTv, "Unlock?"),
        )) {
            calls.clear()
            hero.openings(1, shut, true, true)
            assertEquals("Locked", said.text.toString())
            button.performClick()
            assertTrue(calls.isEmpty()); assertEquals(ask, said.text.toString())
            hero.openings(1, shut, true, true); assertEquals("read again meanwhile, still asked", ask, said.text.toString())
            button.performClick(); assertEquals(listOf<Boolean?>(true), calls)
            // Left alone, the question goes
            button.performClick(); pass(3_500); assertEquals("Locked", said.text.toString())
            assertEquals(1, calls.size)
            // Unlocked meanwhile by the key: the question goes, and the next touch locks
            button.performClick(); hero.openings(1, shut, false, true); assertEquals("Unlocked", said.text.toString())
            button.performClick()
            assertEquals(listOf(true, false), calls)
        }
    }

    @Test fun `the new panels ask before venting and before freeing the plug`() = page { _, hero ->
        val shut = listOf<Float?>(0f, 0f, 0f, 0f)
        hero.openings(1, shut, true, true)
        val (windows, said) = hero.vehicleHud.aidWindows; val keeper = hero.keeperHud.bVent
        windows.performClick(); assertEquals("Tap to vent", said.text.toString())
        keeper.view.performClick(); assertEquals("Vent?", keeper.titleTv.text.toString())
        hero.openings(1, listOf(.5f, 0f, 0f, 0f), true, true)
        assertEquals("Close", said.text.toString()); assertEquals("Close Win", keeper.titleTv.text.toString())
        hero.openings(1, listOf(null, null, null, null), true, false); assertFalse(windows.isEnabled)
        val (plug, plugSaid) = hero.vehicleHud.aidPlug
        hero.gun(true); plug.performClick(); assertEquals("Tap to unlock", plugSaid.text.toString())
        hero.gun(false); assertEquals("Plug unlocked", plugSaid.text.toString())
    }

    @Test fun `the windows ask before opening and not before closing, and are out of reach where the car has none`() = page { _, hero ->
        hero.openings(1, listOf(0f, 0f, 0f, 0f), true, true)
        hero.windows.view.performClick(); assertEquals("Tap to vent", hero.windows.said)
        hero.openings(1, listOf(.5f, 0f, 0f, 0f), true, true); assertEquals("Close windows", hero.windows.said)
        hero.openings(1, listOf(null, null, null, null), true, false); assertFalse(hero.windows.view.isEnabled)
        hero.gun(null); assertFalse(hero.plug.view.isEnabled)
        hero.gun(true); assertTrue(hero.plug.view.isEnabled); hero.plug.view.performClick(); assertEquals("Tap to unlock", hero.plug.said)
    }

    @Test fun `the indicators answer once the lock has really changed`() = page { _, hero ->
        val shut = listOf<Float?>(0f, 0f, 0f, 0f)
        fun flashing() = (0L..900L step 50).any { hero.stage.car3d.shot(android.os.SystemClock.uptimeMillis() + it).let { s -> s.left && s.right } }
        hero.openings(1, shut, true, true); assertFalse(flashing())
        hero.openings(1, shut, false, true); assertTrue(flashing())
    }

    @Test fun `the tyres are said in one word, the worst of them`() = page { a, hero ->
        fun words() = all(hero.pages.first { it.title == R.string.hero_media }.view, android.widget.TextView::class.java).map { it.text.toString() }
        for (i in 0..3) hero.tyre(i, "2.5 bar", 20, TyreStatus.NORMAL)
        assertTrue("OK" in words())
        for (i in 0..3) hero.tyre(i, "2.5 bar", 20, if (i == 1) TyreStatus.LOW_PRESSURE else if (i == 2) TyreStatus.WATCH else TyreStatus.NORMAL)
        assertTrue(a.getString(R.string.vh_tire_low) in words())
        for (i in 0..3) hero.tyre(i, "—", null, TyreStatus.NORMAL)
        assertFalse("nothing read is not OK", "OK" in words())
    }

    @Test fun `the lean Vehicle card gives way to the 3-panel Tyres-Chrono + 3D drift + Gauge cockpit, and comes back`() = page { a, hero ->
        val card = hero.vehicleHud.view
        assertNotNull(a.gaugeHost)
        assertFalse(hero.gaugesOpen)
        assertEquals(View.VISIBLE, card.visibility)
        assertEquals(View.GONE, hero.gaugesLeftCard.visibility)
        assertEquals(View.GONE, hero.gaugesStage.visibility)
        assertFalse(hero.stage.driftMode)

        hero.showGaugesStage(true)
        assertTrue(hero.gaugesOpen)
        assertEquals("defaults to Tyres tab on left", 0, hero.gaugesLeftIndex)
        pass(400)
        assertEquals(View.GONE, card.visibility)
        assertEquals(View.VISIBLE, hero.gaugesLeftCard.visibility)
        assertEquals(View.VISIBLE, hero.gaugesStage.visibility)
        assertTrue(hero.stage.driftMode)
        assertEquals("centre 3D car pins stay active", View.VISIBLE, hero.stage.overlay.visibility)

        hero.openGaugesLeft(1)
        assertEquals("switches to ChronoTimer", 1, hero.gaugesLeftIndex)

        hero.showGaugesStage(false)
        assertFalse(hero.gaugesOpen)
        assertFalse(hero.stage.driftMode)
        pass(400)
        assertEquals(View.VISIBLE, card.visibility)
        assertEquals(View.GONE, hero.gaugesLeftCard.visibility)
        assertEquals(View.GONE, hero.gaugesStage.visibility)
    }

    @Test fun `never drawn, the car's picture is there after a while`() = page { _, hero ->
        pass(3_000)
        assertEquals(View.VISIBLE, hero.stage.fallback.visibility); assertEquals(View.VISIBLE, hero.stage.picture.visibility)
    }

    @Test fun `everything on the card's pages fits in it`() = page { a, hero ->
        for (i in hero.pages.indices) {
            hero.open(i); pass(300); lay(a.window.decorView)
            val p = hero.pages[i]
            fun check(v: View, bottom: Int) {
                if (v.visibility != View.VISIBLE) return
                assertTrue("${a.getString(p.title)}: $v", v.bottom <= bottom)
                if (v is android.widget.LinearLayout) for (n in 0 until v.childCount) check(v.getChildAt(n), v.height)
            }
            check(p.view, (p.view.parent as View).height)
        }
    }

    @Test fun `3D tyre and charge pins project inside the car stage and jump to Gauges Tyres on tap`() = page { a, hero ->
        for (i in 0..3) hero.tyre(i, "2.5 bar", 21, if (i == 0) TyreStatus.LOW_PRESSURE else TyreStatus.NORMAL)
        lay(a.window.decorView); pass(300)
        val fl = hero.tyrePins[0].view
        assertEquals(View.VISIBLE, fl.visibility)
        assertTrue("pin stays right of the card: ${fl.translationX}", fl.translationX >= hero.stage.zoneLeft)
        hero.open(0)
        fl.performClick()
        assertTrue(hero.gaugesOpen)
        assertEquals(0, hero.gaugesLeftIndex)
    }
}
