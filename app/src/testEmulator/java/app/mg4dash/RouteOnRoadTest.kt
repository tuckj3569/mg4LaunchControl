package app.mg4dash

import android.content.Intent
import android.graphics.Rect
import android.os.Looper
import android.view.View
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.map.NavRepo
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.Car3dWay
import app.mg4dash.system.Prefs
import app.mg4dash.ui.BetterLauncherHost
import app.mg4dash.ui.BetterPane
import app.mg4dash.ui.HeroView
import app.mg4dash.ui.NavGlyph
import app.mg4dash.showroom.CarMotion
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
import kotlin.math.abs
import kotlin.math.hypot

/** A route on the 3D home: the next turn lies on the road ahead of the car, and all of it goes with the route. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-rAU-w1920dp-h720dp-land-mdpi")
class RouteOnRoadTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private lateinit var before: VehicleState
    private var gear: Int? = null

    @Before fun setUp() {
        before = CarBridge.state.value; gear = VehicleActivity.MOCK_GEAR; VehicleActivity.MOCK_GEAR = 4
        prefs.raw.edit().clear().putString("better_car_view", "LAUNCH").commit()
        CarBridge.testState { it.copy(connected = true, chargeStatus = 0, outsideTemp = 30f) }
    }
    @After fun tearDown() { NavRepo.setForTest(null); CarBridge.testState { before }; VehicleActivity.MOCK_GEAR = gear ?: 1; prefs.raw.edit().clear().commit() }

    private fun nav(type: Int = NavRepo.Turn.TURN, side: Int? = 1, metres: Int? = 450, exit: Int? = null, road: String = "Pacific Mwy", battery: Int? = 64) =
        NavRepo.Nav(metres, 35, road, type, "", side, exit, null, 12_400, 14 * 60L, "10:42", arrivalBattery = battery)

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    private fun settle(a: MainActivity) = repeat(3) { lay(a.window.decorView); pass(400) }
    private fun home(test: (MainActivity, BetterLauncherHost) -> Unit) {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent(ctx, MainActivity::class.java)).setup()
        try { settle(c.get()); test(c.get(), c.get().host!!) } finally { c.pause().stop().destroy() }
    }
    private fun box(v: View) = Rect().also { r -> val at = IntArray(2); v.getLocationInWindow(at); r.set(at[0], at[1], at[0] + v.width, at[1] + v.height) }

    @Test fun `a route shows its next turn on the road, and the view chosen comes back after it`() = home { a, h ->
        assertEquals(HeroView.LAUNCH, h.stage.view); assertEquals(View.GONE, h.top.route.top.visibility)
        NavRepo.setForTest(nav()); settle(a)
        assertEquals(HeroView.ROUTE, h.stage.view)
        assertEquals(View.VISIBLE, h.top.route.turn.visibility)
        assertEquals("450 m", h.top.route.distance.text.toString()); assertEquals("Pacific Mwy", h.top.route.road.text.toString())
        assertEquals(View.GONE, h.top.route.exit.visibility); assertEquals(View.GONE, h.top.route.small.visibility)
        val trip = h.top.route.trip.text.toString()
        for (said in listOf("10:42", "14 min", "12 km", "64 %")) assertTrue("$said in $trip", said in trip)
        NavRepo.setForTest(nav(NavRepo.Turn.ROUNDABOUT, metres = 90, exit = 3)); settle(a)
        assertEquals("Exit 3", h.top.route.exit.text.toString())
        NavRepo.setForTest(null); settle(a)
        assertEquals(HeroView.LAUNCH, h.stage.view)
        assertEquals(View.GONE, h.top.route.turn.visibility); assertEquals(View.GONE, h.top.route.top.visibility)
        assertEquals("LAUNCH", prefs.raw.getString("better_car_view", null))
    }

    @Test fun `a touch leaves the road for the chosen view until the route ends, with the turn small in the bar`() = home { a, h ->
        NavRepo.setForTest(nav()); settle(a)
        h.stage.onTap!!(); settle(a)
        assertEquals(HeroView.LAUNCH, h.stage.view)
        assertEquals(View.GONE, h.top.route.turn.visibility); assertEquals(View.VISIBLE, h.top.route.small.visibility)
        NavRepo.setForTest(nav(metres = 200)); settle(a)
        assertEquals("news of the route does not take the view back", HeroView.LAUNCH, h.stage.view)
        // Past the last view, the road again
        h.stage.onTap!!(); settle(a); assertEquals(HeroView.ROUTE, h.stage.view)
        h.stage.onTap!!(); settle(a); NavRepo.setForTest(null); settle(a); NavRepo.setForTest(nav()); settle(a)
        assertEquals("a new route starts on the road", HeroView.ROUTE, h.stage.view)
    }

    @Test fun `a drawer keeps its own view, and reverse is still seen from behind`() = home { a, h ->
        NavRepo.setForTest(nav()); settle(a)
        h.open(BetterPane.ENERGY); settle(a)
        assertEquals(HeroView.ENERGY, h.stage.view); assertEquals(View.VISIBLE, h.top.route.small.visibility)
        h.home(); settle(a); assertEquals(HeroView.ROUTE, h.stage.view)
        VehicleActivity.MOCK_GEAR = 2; pass(1_000); settle(a)
        assertEquals(HeroView.HOME, h.stage.view); assertEquals(View.GONE, h.top.route.turn.visibility)
    }

    @Test fun `what the route says is over nothing else, whatever the turn and with the readings on`() {
        prefs.raw.edit().putBoolean(app.mg4dash.system.HeadPerf.KEY, true).commit()
        home { a, h ->
            for (metres in listOf(2_400, 160, 30)) for ((type, side) in listOf(4 to 1, 4 to 2, 5 to 1, 6 to 2, 9 to 1, 10 to 1, 13 to 1, 14 to 3, 19 to 3)) {
                NavRepo.setForTest(nav(type, side, metres, exit = if (type == 13) 2 else null, road = "Kidston Memorial Drive East towards Oxenford")); settle(a)
                val turn = box(h.top.route.turn); val trip = box(h.top.route.trip); val battery = box(h.top.battery)
                assertFalse("$type $side $metres: $turn over $battery", Rect.intersects(turn, battery)); assertFalse("$trip over $battery", Rect.intersects(trip, battery))
                assertTrue("$turn on the screen", turn.left >= 0 && turn.width() >= 200 && turn.right < 960)
                assertFalse("$trip over the readings", Rect.intersects(trip, box(h.top.perf)))
            }
        }
    }

    // ── What lies on the road ──

    private val shapes = listOf(0f, 45f, -45f, 90f, -90f, 135f, -135f).map { NavGlyph.Shape.Turn(it) } + listOf(NavGlyph.Shape.UTurn(true), NavGlyph.Shape.UTurn(false),
        NavGlyph.Shape.Fork(true), NavGlyph.Shape.Fork(false), NavGlyph.Shape.Merge(true), NavGlyph.Shape.Merge(false), NavGlyph.Shape.Arrival) +
        (0 until 360 step 15).flatMap { listOf(NavGlyph.Shape.Round(it.toFloat(), 1, true), NavGlyph.Shape.Round(it.toFloat(), 1, false)) }

    @Test fun `every manoeuvre starts at the car and ends where it goes`() {
        for (s in shapes) {
            val w = Car3dWay(s); val line = w.bands.first { it.way }.line
            assertEquals("$s", 0f, line.first()[0], .01f); assertTrue(line.first()[1] > 2.2f)
            assertTrue("$s", w.bands.all { b -> b.line.all { it[0].isFinite() && it[1].isFinite() } && b.line.size == b.half.size })
            if (s == NavGlyph.Shape.Arrival) continue
            val end = line.last(); val from = line[line.size - 3]
            val to = Math.toDegrees(Math.atan2(-(end[0] - from[0]).toDouble(), (end[1] - from[1]).toDouble())).toFloat()
            fun off(heading: Float) = abs((to - heading + 540f) % 360f - 180f)
            when (s) {
                is NavGlyph.Shape.Turn -> assertTrue("$s goes $to", off(s.heading) < 1f)
                is NavGlyph.Shape.Round -> if (off(180f) > 50f) assertTrue("$s goes $to", off(s.heading) < 6f)
                is NavGlyph.Shape.Fork -> assertTrue("$s goes $to", if (s.right) to > 20f else to < -20f)
                else -> {}
            }
        }
    }

    @Test fun `the way round a roundabout follows the traffic`() {
        for (clockwise in listOf(true, false)) {
            // Straight over: the traffic's own side is passed, x the car's left
            val line = Car3dWay(NavGlyph.Shape.Round(0f, 2, clockwise)).bands.last().line
            val out = line.maxByOrNull { abs(it[0]) }!![0]
            assertTrue("$clockwise by $out", if (clockwise) out > 2f else out < -2f)
        }
    }

    @Test fun `no band folds over itself on its bends`() {
        for (s in shapes) for (b in Car3dWay(s).bands) {
            val l = b.line
            for (i in 1 until l.size - 4) {
                val ax = l[i][0] - l[i - 1][0]; val az = l[i][1] - l[i - 1][1]; val bx = l[i + 1][0] - l[i][0]; val bz = l[i + 1][1] - l[i][1]
                val turned = abs(Math.atan2((ax * bz - az * bx).toDouble(), (ax * bx + az * bz).toDouble()))
                val step = (hypot(ax, az) + hypot(bx, bz)) / 2
                if (turned > .02) assertTrue("$s at ${l[i].toList()}: radius ${step / turned}", step / turned > b.half[i] * .95)
            }
        }
    }

    @Test fun `the whole car and the turn are in the picture, far from it and at it`() {
        for (near in listOf(0f, .5f, 1f)) {
            val c = Car3dCamera.heroRoute(960f, 344f, 596f, near)
            assertTrue("tail at $near", c.shows(.9f, .2f, -2.1f).second < 626f)
            for (s in shapes) for (b in Car3dWay(s).bands.filter { it.way }) for (p in b.line.dropLast(1)) {
                val (x, y) = c.shows(p[0], 0f, p[1] + Car3dWay.shift(near))
                assertTrue("$s at $near: $x, $y", x in 380f..1560f && y > 70f)
            }
        }
        assertEquals(0f, Car3dWay.nearness(5_000), 0f); assertEquals(1f, Car3dWay.nearness(10), 0f)
        assertTrue(Car3dWay.nearness(null) in .1f.. .9f)
    }

    private fun view() = Car3dView(ctx).apply { layout(0, 0, 1920, 720); placeHero(Car3dCamera.heroRoute(960f, 344f, 596f, 0f), animate = false) }
    private fun Car3dView.run(seconds: Float): Int { var n = 0; repeat((seconds * 30).toInt()) { if (advance(1 / 30f)) n++ }; return n }

    @Test fun `it fades in, gives way to the next, goes with the route, and costs nothing at a red light`() {
        val v = view(); val left = NavGlyph.Shape.Turn(-90f); val right = NavGlyph.Shape.Turn(90f)
        v.run(1f); assertNull(v.shot(0).floorFx!!.way)
        v.way(left, 0f); v.run(2f)
        val f = v.shot(0).floorFx!!
        assertEquals(left, f.way!!.shape); assertEquals(1f, f.wayShare, 0f); assertEquals(1f, f.ahead, 0f); assertEquals("the road is there standing still", 1f, f.roadAlpha, 0f)
        assertEquals("nothing drawn again", 0, v.run(1f))
        v.way(left, 1f); assertTrue(v.run(.5f) > 0); v.run(5f)
        assertEquals(Car3dWay.shift(1f), v.shot(0).floorFx!!.wayShift, .02f); assertEquals(0, v.run(1f))
        v.follow(50f, false, CarMotion.Signal.NONE, false, 0); v.run(1f)
        val a = v.shot(0).floorFx!!.wayRun; v.advance(1 / 30f); assertTrue("its light runs", v.shot(0).floorFx!!.wayRun != a)
        v.way(right, 0f); v.run(.1f); assertEquals(left, v.shot(0).floorFx!!.way!!.shape)
        v.run(1f); assertEquals(right, v.shot(0).floorFx!!.way!!.shape)
        v.way(null, 0f); assertNotNull(v.shot(0).floorFx!!.way); v.run(2f)
        assertNull(v.shot(0).floorFx!!.way); assertEquals(0f, v.shot(0).floorFx!!.ahead, 0f)
    }
}