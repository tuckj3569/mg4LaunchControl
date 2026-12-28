package app.mg4dash

import android.content.Intent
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
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelPage
import app.mg4dash.ui.BetterLauncherHost
import app.mg4dash.ui.CarButton
import app.mg4dash.ui.CarRoutines
import app.mg4dash.ui.BetterPane
import app.mg4dash.ui.EnergyDrawer
import app.mg4dash.ui.HeroClimatePanel
import app.mg4dash.ui.HeroView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/** The 3D launcher: one thing open at a time over the car, the bar at the bottom always there, and what opens the car asked twice. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class BetterLauncherTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private lateinit var before: VehicleState

    @Before fun setUp() {
        before = CarBridge.state.value
        prefs.raw.edit().clear().putInt("heated_seats", 1).commit()
        VehicleActivity.MOCK_LOCKED = true
        CarBridge.testState {
            it.copy(connected = true, hvacOn = true, driverTemp = 22f, outsideTemp = 30f, fanSpeed = 5, fanDirection = 0, autoOn = false, acOn = true,
                ecoOn = false, recirc = 1, defrostFront = false, defrostRear = false, seatHeatL = 2, seatHeatR = 0, wheelHeat = 1, autoAirVolume = 1, chargeStatus = 0)
        }
    }

    @After fun tearDown() { CarBridge.testState { before }; VehicleActivity.MOCK_LOCKED = true; prefs.raw.edit().clear().commit() }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun touch(v: View, action: Int) = SystemClock.uptimeMillis().let { v.dispatchTouchEvent(MotionEvent.obtain(it, it, action, 5f, 5f, 0)) }
    private fun air(v: View): AirFlow? = v as? AirFlow ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { air(g.getChildAt(it)) } }

    private fun home(intent: Intent = Intent(ctx, MainActivity::class.java), test: (MainActivity, BetterLauncherHost) -> Unit) {
        val c = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        try { repeat(3) { lay(c.get().window.decorView); pass(400) }; test(c.get(), c.get().host!!) } finally { c.pause().stop().destroy() }
    }
    private fun settle(a: MainActivity) = repeat(3) { lay(a.window.decorView); pass(400) }
    private fun box(v: View) = Rect().also { r -> val at = IntArray(2); v.getLocationInWindow(at); r.set(at[0], at[1], at[0] + v.width, at[1] + v.height) }

    @Test fun `each button opens its drawer alone and closes it again`() = home { a, h ->
        assertNull(h.pane)
        val drawers = mapOf(BetterPane.CAR to h.drive.view, BetterPane.APPS to h.apps.view, BetterPane.ENERGY to h.energy.view, BetterPane.KEEPER to h.keeper.view, BetterPane.MEDIA to h.sources.view)
        for ((pane, view) in drawers) {
            h.bottom.button(pane).performClick(); settle(a)
            assertEquals(pane, h.pane)
            for ((p, v) in drawers) assertEquals("$p with $pane open", if (p == pane) View.VISIBLE else View.GONE, v.visibility)
            assertTrue(h.bottom.button(pane).isSelected)
            // Between the two bars, on the screen
            val b = box(view); val screen = Rect(0, 80, 1920, box(h.bottom.view).top)
            assertTrue("$pane at $b in $screen", screen.contains(b))
        }
        h.bottom.button(BetterPane.MEDIA).performClick(); settle(a)
        assertNull(h.pane)
        assertTrue(drawers.values.all { it.visibility == View.GONE })
    }

    @Test fun `a charge says its power, the range it gives a minute, the time left and the mains`() {
        CarBridge.testState { it.copy(chargeStatus = 1, chargeCtrl = 1, dischargeCtrl = 2, chargeRemainMin = 75, batteryPercent = 60, socPrecise = null, rangeKm = 250) }
        home { a, h ->
            val e = h.energy
            fun ac(volts: Float?, amps: Float?) = e.props(EnergyDrawer.Read(null, null, null, volts, amps))
            h.open(BetterPane.ENERGY); settle(a)
            for (miles in listOf(false, true)) {
                Prefs(a).units = if (miles) 2 else 1
                ac(230f, 32f); e.power(-7.1f, true); lay(a.window.decorView)
                val unit = if (miles) "mi/min" else "km/min"
                assertTrue("${e.power.text}", Regex("7\\.1 kW · \\+\\d+\\.\\d $unit · 1 h 15.*").matches(e.power.text))
                assertEquals("230 V · 32 A", e.status.text.toString())
            }
            // The longest there is, whole beside "100 %"
            CarBridge.testState { it.copy(batteryPercent = 100, chargeRemainMin = 1_199) }; pass(100)
            e.power(-10.9f, true); settle(a); e.power(-10.9f, true); lay(a.window.decorView)
            assertEquals(1, e.power.lineCount); assertEquals(0, e.power.layout.getEllipsisCount(0))
            assertTrue(e.power.layout.getLineWidth(0) <= e.power.width)
            // A trickle: no speed. DC: no mains, the car's own word
            e.power(-.2f, true); assertFalse(e.power.text.contains("/min"))
            ac(null, null); e.power(-90f, true)
            assertTrue(e.power.text.startsWith("90 kW · +")); assertEquals(VehicleState.chargeStatusLabel(1), e.status.text.toString())
            // The bar keeps to the battery, the range and the limit
            fun words(v: View): String = (v as? android.widget.TextView)?.text?.toString() ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).joinToString(" ") { words(g.getChildAt(it)) } }.orEmpty()
            assertFalse(words(h.top.view).contains("/min"))
            // Current given away: as before
            CarBridge.testState { it.copy(chargeStatus = 13, dischargeCtrl = 1) }; pass(100); e.power(2f, true)
            assertEquals("+2.0 kW", e.power.text.toString())
        }
    }

    @Test fun `the climate opens over everything and leaves the bar in reach`() = home { a, h ->
        h.open(BetterPane.CAR); settle(a)
        h.bottom.climate.performClick(); settle(a)
        assertTrue(h.climateOpen); assertNull(h.pane)
        val p = h.climate
        assertEquals(1920, p.backdrop.width); assertEquals(720, p.backdrop.height)
        val boxes = (0 until p.view.childCount).map(p.view::getChildAt).filter { it.visibility == View.VISIBLE }.map(::box) + box(h.bottom.view) + box(h.top.battery)
        assertEquals(6, boxes.size)
        for (i in boxes.indices) for (j in 0 until i) assertFalse("${boxes[i]} ${boxes[j]}", Rect.intersects(boxes[i], boxes[j]))
        h.bottom.climate.performClick(); settle(a)
        assertFalse(h.climateOpen)
    }

    @Test fun `two quick touches on the outlets both count, and the last outlet stays open`() = home { _, h ->
        val p = h.climate
        p.zFeet.view.performClick(); p.zScreen.view.performClick()
        assertEquals(5, CarBridge.state.value.fanDirection)
        p.zFace.view.performClick(); p.zFeet.view.performClick(); p.zScreen.view.performClick()
        assertEquals(4, CarBridge.state.value.fanDirection)
    }

    @Test fun `in AUTO the air comes from the outlets the car opened`() = home { _, h ->
        val p = h.climate
        p.render(CarBridge.state.value.copy(autoOn = true, fanDirection = 2))
        val air = air(p.backdrop)!!
        assertFalse(air.face); assertTrue(air.feet); assertFalse(air.screen)
        assertEquals(HeroClimatePanel.Lit.AUTO, p.zFeet.lit); assertEquals(HeroClimatePanel.Lit.OFF, p.zFace.lit)
        assertEquals("AUTO", p.fanVal.text.toString())
    }

    @Test fun `held, minus stops at the lowest fan, pressed again there it turns the climate off`() = home { a, h ->
        h.climate(true); settle(a)
        val p = h.climate
        touch(p.fanDownBtn, MotionEvent.ACTION_DOWN); pass(6_000); touch(p.fanDownBtn, MotionEvent.ACTION_UP)
        assertEquals(VehicleState.FAN_MIN, CarBridge.state.value.fanSpeed); assertEquals(true, CarBridge.state.value.hvacOn)
        touch(p.fanDownBtn, MotionEvent.ACTION_DOWN); touch(p.fanDownBtn, MotionEvent.ACTION_UP)
        assertEquals(false, CarBridge.state.value.hvacOn)
        pass(100); assertEquals("Off", h.bottom.temperature.text.toString())
    }

    @Test fun `the bar's heating is the car's, and gone when the car lacks it or it is hidden`() = home { _, h ->
        assertEquals(2, h.bottom.seatL.level); assertEquals(0, h.bottom.seatR.level);
        assertEquals(View.VISIBLE, h.bottom.seatL.view.visibility)
        prefs.raw.edit().putInt("heated_seats", 2).commit()
        h.bottom.render(CarBridge.state.value)
        assertEquals(View.GONE, h.bottom.seatL.view.visibility); assertEquals(View.GONE, h.bottom.seatR.view.visibility)
    }

    @Test fun `unlocking and venting ask for a second touch, locking does not`() = home { _, h ->
        var asked = 0
        h.doorToggleForTest = { asked++ }
        pass(1_000)
        for (lock in listOf(h.drive.lock, h.keeper.lock)) {
            asked = 0
            lock.view.performClick(); assertEquals("asks first", 0, asked)
            lock.view.performClick(); assertEquals(1, asked)
        }
        VehicleActivity.MOCK_LOCKED = false; pass(1_000)
        asked = 0
        h.keeper.lock.view.performClick(); assertEquals("locks at once", 1, asked)
        val words = h.keeper.vent.said.toString()
        h.keeper.vent.view.performClick()
        assertFalse("asks", words == h.keeper.vent.said.toString())
    }

    @Test fun `turning the car off asks for a second touch, and only in P and standing still`() = home { a, h ->
        try {
            var sent = 0
            h.powerOffForTest = { sent++ }
            h.open(BetterPane.CAR); CarBridge.testState { it.copy(speedKmh = 0f) }; pass(1_000)
            val off = h.drive.off; val name = a.getString(R.string.better_car_off)
            assertTrue(off.view.isEnabled)
            off.view.performClick(); assertEquals("asks first", 0, sent); assertEquals(a.getString(R.string.better_car_off_ask), off.said.toString())
            off.view.performClick(); assertEquals(1, sent); assertEquals(name, off.said.toString())
            // The question goes by itself, and with the drawer
            off.view.performClick(); pass(3_500); assertEquals(name, off.said.toString())
            off.view.performClick(); h.home(); assertEquals(name, off.said.toString()); h.open(BetterPane.CAR)
            // Out of P, or moving: greyed, and what was asked is forgotten
            off.view.performClick(); VehicleActivity.MOCK_GEAR = 4; pass(1_500)
            assertFalse(off.view.isEnabled); assertEquals(name, off.said.toString())
            VehicleActivity.MOCK_GEAR = 1; pass(1_500); assertTrue(off.view.isEnabled)
            off.view.performClick(); CarBridge.testState { it.copy(speedKmh = 12f) }; pass(200)
            assertFalse(off.view.isEnabled); assertEquals(name, off.said.toString())
            assertEquals(1, sent)
        } finally { VehicleActivity.MOCK_GEAR = 1 }
    }

    /** The car is read on another thread: waited for, not guessed. */
    private fun until(what: String, seen: () -> Boolean) { repeat(100) { if (seen()) return; Thread.sleep(20); pass(100) }; throw AssertionError("never: $what") }

    /** The Apps drawer with [b] in it, read once. */
    private fun held(h: BetterLauncherHost, b: CarButton): app.mg4dash.ui.BetterTile {
        h.open(BetterPane.APPS); h.apps.add(b); pass(300); h.apps.show(h.apps.read()); h.apps.render(CarBridge.state.value)
        return h.apps.buttons.getValue(b).tile
    }

    @Test fun `every car button can be put in the drawer, is kept, and comes out again`() = home { _, h ->
        h.open(BetterPane.APPS)
        CarButton.values().take(20).forEach { h.apps.add(it) }
        h.apps.refresh(); assertEquals(CarButton.values().take(20), h.apps.buttons.keys.toList())
        h.apps.add(CarButton.values().first()); assertEquals("not twice", 20, h.apps.buttons.size)
        for (b in CarButton.values()) { prefs.raw.edit().putString("better_apps", CarButton.line(b)).commit(); h.apps.refresh(); assertEquals(setOf(b), h.apps.buttons.keys) }
        prefs.raw.edit().putString("better_apps", "car:GONE\nnonsense").commit(); h.apps.refresh(); assertTrue(h.apps.buttons.isEmpty())
    }

    @Test fun `the home starts with the buttons kept from before`() {
        for (some in CarButton.values().toList().chunked(20)) {
            prefs.raw.edit().putString("better_apps", some.joinToString("\n") { CarButton.line(it) }).commit()
            home { _, h -> assertEquals(some, h.apps.buttons.keys.toList()); h.open(BetterPane.APPS); pass(1_000) }
        }
    }

    @Test fun `ten one-tap actions at least`() = assertTrue(CarButton.values().count { it.kind == CarButton.Kind.ACTION } >= 10)

    @Test fun `the drawer's car buttons ask before they unlock, open or turn off`() = home { a, h ->
        try {
            var doors = 0; var off = 0
            h.doorToggleForTest = { doors++ }; h.powerOffForTest = { off++ }
            CarBridge.testState { it.copy(speedKmh = 0f) }
            val lock = held(h, CarButton.DOORS); until("locked") { h.apps.buttons.getValue(CarButton.DOORS).tile.on }
            lock.view.performClick(); assertEquals("asks first", 0, doors); lock.view.performClick(); assertEquals(1, doors)
            // Locking only: never unlocks
            held(h, CarButton.LOCK).view.performClick(); assertEquals(1, doors)
            VehicleActivity.MOCK_LOCKED = false; until("unlocked") { !h.apps.buttons.getValue(CarButton.LOCK).tile.on }
            h.apps.buttons.getValue(CarButton.LOCK).tile.view.performClick(); assertEquals("locks at once", 2, doors)
            val vent = held(h, CarButton.VENT); vent.view.performClick()
            assertEquals(a.getString(R.string.hero_vent_ask), vent.said.toString())
            h.home(); assertEquals("forgotten with the drawer", a.getString(R.string.better_vent), h.apps.buttons.getValue(CarButton.VENT).tile.said.toString())
            val power = held(h, CarButton.CAR_OFF)
            power.view.performClick(); assertEquals(0, off); power.view.performClick(); assertEquals(1, off)
            // Out of P, or moving: refused at the first touch, and what was asked is forgotten
            power.view.performClick(); VehicleActivity.MOCK_GEAR = 4; until("in D") { power.view.alpha < 1f }; power.view.performClick(); power.view.performClick(); assertEquals(1, off)
            VehicleActivity.MOCK_GEAR = 1; until("in P") { power.view.alpha == 1f }; CarBridge.testState { it.copy(speedKmh = 30f) }; until("moving") { power.view.alpha < 1f }
            power.view.performClick(); power.view.performClick(); assertEquals(1, off)
        } finally { VehicleActivity.MOCK_GEAR = 1 }
    }

    @Test fun `a seat's button goes through its levels, a switch turns on and off`() = home { _, h ->
        val seat = held(h, CarButton.SEAT_LEFT)
        val levels = List(4) { seat.view.performClick(); pass(100); CarBridge.state.value.seatHeatL }
        assertEquals(listOf(1, 0, 3, 2), levels)
        val ac = held(h, CarButton.AC); assertTrue(ac.on)
        ac.view.performClick(); pass(100); assertEquals(false, CarBridge.state.value.acOn); assertFalse(ac.on)
    }

    @Test fun `the actions reach their state whatever the car was in`() = home { _, h ->
        // Off, 3, 2, 1, off: the car's own steps
        for (now in 0..3) for (to in 0..3) { var v = now; repeat(CarRoutines.steps(now, to)) { v = (v + 3) % 4 }; assertEquals(to, v) }
        fun run(b: CarButton) { held(h, b).view.performClick(); repeat(30) { Thread.sleep(100); pass(100) } }
        run(CarButton.RANGE); CarBridge.state.value.let { assertEquals(2, it.driveMode); assertEquals(2, it.regenLevel) }
        run(CarButton.CLEAR); CarBridge.state.value.let { assertEquals(true, it.defrostFront); assertEquals(true, it.defrostRear) }
        run(CarButton.COMFORT_OFF); CarBridge.state.value.let { assertEquals(false, it.hvacOn); assertEquals(0, it.seatHeatL); assertEquals(0, it.seatHeatR); assertEquals(0, it.wheelHeat) }
        run(CarButton.COSY); CarBridge.state.value.let { assertTrue(it.seatHeatL == 3 || it.seatHeatR == 3); assertEquals(1, it.wheelHeat) }
    }

    @Test fun `a wheel button or another page opens its own drawer of the home`() {
        assertEquals(VehicleActivity.MODE_CLIMATE, WheelPage.CLIMATE.intent(ctx).getIntExtra(VehicleActivity.EXTRA_MODE, -1))
        assertEquals(VehicleActivity.MODE_VEHICLE, WheelPage.VEHICLE.intent(ctx).getIntExtra(VehicleActivity.EXTRA_MODE, -1))
        assertEquals(MainActivity::class.java.name, ClimateActivity.open(ctx).component!!.className)
        home(ClimateActivity.open(ctx)) { _, h -> assertTrue(h.climateOpen) }
        home(VehicleActivity.open(ctx, VehicleActivity.MODE_KEEPER)) { _, h -> assertEquals(BetterPane.KEEPER, h.pane) }
        home(VehicleActivity.open(ctx, VehicleActivity.MODE_GAUGES)) { _, h -> assertNull(h.pane); assertEquals(1, h.widget.mode) }
    }

    @Test fun `the Home key and Back close what is open`() = home { a, h ->
        h.open(BetterPane.ENERGY); @Suppress("DEPRECATION") a.onBackPressed()
        assertNull(h.pane); assertFalse(a.isFinishing)
        h.climate(true)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(a, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        assertFalse(h.climateOpen)
    }

    @Test fun `the tyres' figures are in the drawer and their alert on the car`() = home { _, h ->
        h.tyre(0, "1.6 bar", 20, TyreStatus.from(160, 1))
        h.drive.open(1); h.open(BetterPane.CAR); pass(600)
        assertEquals(1, h.drive.tab); assertEquals(BetterPane.CAR, h.pane)
    }

    @Test fun `the home opens on the music, whatever was left there, and keeps the gauge only while it is made again`() {
        home { _, h -> assertEquals(0, h.widget.mode); h.widget.show(1) }
        home { _, h -> assertEquals(0, h.widget.mode) }
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            c.get().host!!.widget.show(1); c.recreate(); pass(100)
            assertEquals("a new theme", 1, c.get().host!!.widget.mode)
            c.pause().stop(); pass(60_000); c.start().resume(); pass(100)
            assertEquals("back from an app", 1, c.get().host!!.widget.mode)
            c.pause().stop(); pass(700_000); c.start().resume(); pass(100)
            assertEquals("another drive", 0, c.get().host!!.widget.mode)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun `the bar's air goes from feet to face to windscreen, the heated wheel is on the climate`() = home { a, h ->
        CarBridge.setFanDirection(2)
        val seen = List(4) { h.bottom.flow.performClick(); CarBridge.state.value.fanDirection }
        assertEquals(listOf(0, 4, 2, 0), seen)
        CarBridge.setFanDirection(5); h.bottom.flow.performClick()
        assertEquals("from all of them, the feet", 2, CarBridge.state.value.fanDirection)
        h.climate(true); settle(a)
        assertEquals(HeroClimatePanel.Lit.ON, h.climate.wheel.lit)
        h.climate.wheel.view.performClick(); pass(100)
        assertEquals(0, CarBridge.state.value.wheelHeat); assertEquals(HeroClimatePanel.Lit.OFF, h.climate.wheel.lit)
    }

    @Test fun `the whole car stays in its room at home and beside the charge`() {
        val ends = listOf(-.95f, .95f).flatMap { x -> listOf(-2.1f, 2.0f).flatMap { z -> listOf(.05f, 1.1f).map { y -> Triple(x, y, z) } } } +
            listOf(-.6f, .6f).flatMap { x -> listOf(-1.6f, .2f).map { z -> Triple(x, 1.52f, z) } }
        val home = Car3dCamera.heroHome(960f, 376f, 1053f, 526f); val energy = Car3dCamera.heroEnergy(1010f, 376f, 946f, 526f)
        // By itself, and turned by hand to any side: between the drawer's or the battery's end and the widget (1544), over the bar (630), square corners counted
        val views = (0 until 360 step 30).map { "turned $it" to home.copy(yaw = Math.toRadians(it.toDouble()).toFloat()) } + ("home" to home) + ("energy" to energy)
        for ((name, seen) in views) {
            val c = seen.fit(420f, 22f, 1500f, 606f)
            for ((x, y, z) in ends) {
                val (px, py) = c.shows(x, y, z)
                assertTrue("$name across $px at $x $y $z", px in 396f..1530f)
                assertTrue("$name down $py at $x $y $z", py in 6f..629f)
            }
            assertTrue("$name larger than before", c.scale > (if (name == "energy") energy else home).scale || name.startsWith("turned"))
        }
    }

    @Test fun `a touch on the car goes through its views at home, and each drawer has its own`() = home { a, h ->
        fun touch() {
            val at = android.os.SystemClock.uptimeMillis()
            for (what in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP))
                android.view.MotionEvent.obtain(at, at + 20, what, 300f, 300f, 0).let { h.stage.touch.dispatchTouchEvent(it); it.recycle() }
            pass(700)
        }
        assertEquals(HeroView.HOME, h.stage.view)
        val seen = List(3) { touch(); h.stage.view }
        assertEquals(listOf(HeroView.CRUISE, HeroView.WHEEL, HeroView.LAUNCH), seen)
        val drawers = listOf(BetterPane.CAR, BetterPane.APPS, BetterPane.ENERGY, BetterPane.KEEPER, BetterPane.MEDIA).map { h.open(it); settle(a); h.stage.view }
        assertEquals("one each", 5, (drawers.toSet() - seen.toSet() - HeroView.HOME).size)
        val there = h.stage.view; touch(); assertEquals("its other side there", there, h.stage.view)
        h.home(); settle(a); assertEquals("as it was left", HeroView.LAUNCH, h.stage.view)
        touch(); assertEquals("the first again", HeroView.HOME, h.stage.view)
    }

    @Test fun `the options open over the climate`() = home { _, h ->
        h.climate(true); h.climate.showOptions(); pass(200)
        assertTrue(ShadowDialog.getLatestDialog().isShowing); ShadowDialog.getLatestDialog().dismiss()
    }
}
