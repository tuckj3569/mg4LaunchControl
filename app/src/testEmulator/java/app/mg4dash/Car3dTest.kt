package app.mg4dash

import android.os.Looper
import android.view.View
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dMatrix
import app.mg4dash.showroom.Car3dModel
import app.mg4dash.showroom.Car3dScene
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.CarFloor
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarMotion
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.BetterPane
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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

/** The car in 3D: on its floor, still when the car is, and one and the same for the whole home. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class Car3dTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val reader = VehicleActivity.motionReader

    @Before fun setUp() { Prefs(ctx).raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit() }

    @After fun tearDown() { VehicleActivity.motionReader = reader; Prefs(ctx).raw.edit().clear().commit(); CarLook(ctx).stock() }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun lay(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720) }
    // ── The model ──

    @Test fun `the packed car has every part the app moves or lights, and nothing out of its bounds`() {
        val m = Car3dModel.get(ctx)
        val names = m.parts.map { it.name }
        assertEquals("names once each", names.size, names.toSet().size)
        for (n in Car3dScene.WHEELS + Car3dScene.DOORS + Car3dScene.WINDOWS + listOf("suspension", "body", "headlights", "daytime_lights", "tail_lights", "brake_lights", "spoiler_brake_light",
            "indicators_left", "indicators_right", "mirror_indicator_left", "mirror_indicator_right"))
            assertTrue(n, n in names)
        val uses = m.parts.flatMap { it.draws }.map { it.use }.toSet()
        assertEquals("every material but the X-ray car's own", Car3dModel.Use.entries.filter { it <= Car3dModel.Use.INDICATOR }.toSet(), uses)
        val vertices = m.vertices.capacity() / Car3dModel.VERTEX_BYTES
        val index = m.indices.duplicate().order(m.indices.order()).asShortBuffer()
        var triangles = 0; val chosen = HashMap<String, Int>()
        m.parts.forEachIndexed { i, p ->
            assertTrue("${p.name} after its parent", p.parent < i)
            for (d in p.draws) {
                assertTrue(d.index >= 0 && d.index + d.count <= index.capacity() && d.count % 3 == 0)
                val last = (d.index until d.index + d.count).maxOf { index[it].toInt() and 0xFFFF }
                assertTrue("${p.name}: vertex ${d.vertex + last} of $vertices", d.vertex + last < vertices)
                if (p.only == null) triangles += d.count / 3 else chosen.merge(p.only!!, d.count / 3, Int::plus)
            }
            if (p.draws.any { it.use.light }) assertTrue("${p.name} glows somewhere", p.glows.isNotEmpty())
        }
        // The spoiler's brake light: one spot, in the middle of the car
        val high = m.parts.first { it.name == "spoiler_lamp" }
        assertEquals(listOf(Car3dModel.Use.BRAKE), high.draws.map { it.use }); assertEquals(1, high.glows.size); assertEquals(0f, high.glows[0].at[0], .005f); assertFalse(high.glows[0].front)
        // One wheel and one end of the roof at a time, the heaviest ones
        val (ends, wheels) = chosen.entries.partition { it.key == "spoiler" || it.key == "lip" }
        triangles += ends.maxOf { it.value } + wheels.maxOf { it.value }
        // The head unit draws this many; a much heavier model has to be measured on it first
        assertTrue("$triangles triangles", triangles in 50_000..100_000)
    }

    @Test fun `the bar on the lower spoiler shines with the lights, brighter braking, and its running light stays on then`() {
        fun lit(use: Car3dModel.Use, lights: Boolean, brake: Boolean) =
            Car3dScene.lit(use, "", app.mg4dash.showroom.Car3dShot(100f, 100f, Car3dCamera.of(true, 0f, 0f, 100f), headlights = lights, braking = brake))
        val bar = Car3dModel.Use.TAIL; val stop = Car3dModel.Use.BRAKE
        assertEquals(null, lit(bar, false, false)); assertEquals(null, lit(stop, false, false))
        assertTrue(lit(bar, true, false) != null); assertEquals(null, lit(stop, true, false))
        assertTrue(lit(bar, true, true) != null); assertTrue(lit(stop, true, true)!!.sum() > lit(bar, true, true)!!.sum())
        assertEquals("lights off, only the brake", null, lit(bar, false, true)); assertTrue(lit(stop, false, true) != null)
        // The bar is the car's own: there with the upper spoiler or without
        for (n in listOf("tail_lights", "brake_lights")) assertEquals(null, Car3dModel.get(ctx).parts.first { it.name == n }.only)
    }

    // ── Where it is seen from ──

    @Test fun `it stands on its floor, in both views`() {
        for ((q, w) in listOf(true to 1600f, false to 1840f)) {
            val left = 40f; val top = -25f; val width = 900f; val k = width / w
            val camera = Car3dCamera.of(q, left, top, width)
            for ((x, y) in CarFloor.WHEELS) {
                val (u, v) = CarFloor.project(q, x, y)
                // The floor's y goes backwards, the model's z forwards
                val (px, py) = camera.shows(x, 0f, -y)
                assertEquals("${if (q) "three-quarter" else "side"}, across at $x, $y", left + u * k, px, 1.2f)
                assertEquals("${if (q) "three-quarter" else "side"}, down at $x, $y", top + v * k, py, 1.2f)
            }
        }
    }

    @Test fun `turned by hand the whole car stays in its room, from any side`() {
        for ((w, h, middle) in listOf(Triple(547f, 267f, 273f), Triple(948f, 636f, 424f))) for (yaw in 0 until 360 step 15) for (pitch in listOf(-60, -38, -20, -8, 0)) {
            val c = Car3dCamera.free(Math.toRadians(yaw.toDouble()).toFloat(), Math.toRadians(pitch.toDouble()).toFloat(), w, h, middle)
            val ends = listOf(-.95f, .95f).flatMap { x -> listOf(-2.1f, 2.0f).flatMap { z -> listOf(.15f, 1.1f).map { y -> Triple(x, y, z) } } }
            val roof = listOf(-.6f, .6f).flatMap { x -> listOf(-1.6f, .2f).map { z -> Triple(x, 1.52f, z) } }
            for ((x, y, z) in ends + roof) {
                val (px, py) = c.shows(x, y, z)
                assertTrue("across at $yaw°, $pitch°: $px of $w", px in 0f..w)
                assertTrue("down at $yaw°, $pitch°: $py of $h", py in 0f..h)
            }
        }
    }

    // ── What moves ──

    private fun view() = Car3dView(ctx).apply { layout(0, 0, 900, 500); place(true, 0f, 0f, 900f, 450f) }
    private fun Car3dView.run(seconds: Float): Int { var n = 0; repeat((seconds * 30).toInt()) { if (advance(1 / 30f)) n++ }; return n }

    @Test fun `standing still nothing is drawn again`() {
        val v = view()
        v.windows(listOf(0f, 0f, 0f, 0f)); v.follow(0f, false, CarMotion.Signal.NONE, false, 1_000)
        assertFalse(v.advance(1 / 30f))
        v.follow(0f, false, CarMotion.Signal.NONE, false, 1_250); v.windows(listOf(0f, 0f, 0f, 0f))
        assertFalse(v.advance(1 / 30f))
    }

    @Test fun `the wheels turn forwards, backwards in reverse, and stop with the car`() {
        val v = view()
        v.follow(30f, false, CarMotion.Signal.NONE, false, 1_000); v.advance(1 / 30f); v.advance(1 / 30f)
        val forwards = v.shot(1_100).wheels
        assertTrue("forwards: $forwards", forwards > 0f)
        v.follow(0f, false, CarMotion.Signal.NONE, false, 2_000); v.run(3f)
        assertFalse("stopped", v.advance(1 / 30f))
        val at = v.shot(3_000).wheels
        v.follow(5f, true, CarMotion.Signal.NONE, false, 4_000); v.advance(1 / 30f); v.advance(1 / 30f)
        assertTrue("backwards", v.shot(4_100).wheels < at)
    }

    @Test fun `hero floor road scrolls front-to-rear when driving forward and reverses in R`() {
        val v = view()
        v.placeHero(Car3dCamera.heroFront(1100f, 320f, 1200f, 620f), animate = false)
        // STAGE_FRAGMENT uses fract((z + uRoad.x) / 1.6), so increasing road moves ground marks from +z (front) to -z (rear)
        v.follow(50f, false, CarMotion.Signal.NONE, false, 1_000)
        v.run(.4f)
        val r1 = v.shot(1_400).floorFx!!.road
        v.advance(1 / 30f)
        val r2 = v.shot(1_450).floorFx!!.road
        assertTrue("road advances forward (r1=$r1 -> r2=$r2)", r2 > r1 || (r1 > 1.2f && r2 < .4f))
        v.follow(0f, false, CarMotion.Signal.NONE, false, 2_000); v.run(3f)
        v.follow(15f, true, CarMotion.Signal.NONE, false, 5_000)
        v.run(.4f)
        val b1 = v.shot(5_400).floorFx!!.road
        v.advance(1 / 30f)
        val b2 = v.shot(5_450).floorFx!!.road
        assertTrue("road scrolls backward in R (b1=$b1 -> b2=$b2)", b2 < b1 || (b1 < -.8f && b2 > -.4f))
    }

    @Test fun `it squats pulling away and dives braking, and comes back level`() {
        assertEquals("a steady speed read a little up and down", 0f, Car3dView.tiltOf(.27f), 0f)
        val v = view()
        for (i in 0..8) { v.follow(i * 4f, false, CarMotion.Signal.NONE, false, 1_000L + 250 * i); v.run(.25f) }
        val pulling = v.shot(3_000).tilt
        assertTrue("tail down: $pulling", pulling < -.003f)
        for (i in 1..8) { v.follow(32f - i * 4f, false, CarMotion.Signal.NONE, true, 3_000L + 250 * i); v.run(.25f) }
        assertTrue("nose down: ${v.shot(5_000).tilt}", v.shot(5_000).tilt > .003f)
        for (i in 1..12) { v.follow(0f, false, CarMotion.Signal.NONE, false, 5_000L + 250 * i); v.run(.25f) }
        assertEquals("level", 0f, v.shot(8_000).tilt, 0f)
        assertFalse(v.advance(1 / 30f))
    }

    @Test fun `the lamps and the windows are the car's`() {
        val v = view()
        v.windows(listOf(1f, 0f, null, .5f))
        assertEquals("as they are when the page opens", listOf(1f, 0f, 0f, .5f), v.shot(0).windows.toList())
        v.windows(listOf(0f, 0f, 0f, 0f))
        assertTrue("moving", v.advance(.1f) && v.shot(0).windows[0] in .5f..0.99f)
        v.run(2f); assertEquals(listOf(0f, 0f, 0f, 0f), v.shot(0).windows.toList())
        v.follow(0f, false, CarMotion.Signal.LEFT, true, 1_000)
        assertTrue(v.shot(1_010).let { it.left && !it.right && it.braking })
        assertFalse("blinking", v.shot(1_010 + CarMotion.BLINK_MS).left)
        v.follow(0f, false, CarMotion.Signal.HAZARD, false, 5_000)
        assertTrue(v.shot(5_010).let { it.left && it.right && !it.braking })
        v.still(); assertTrue(v.shot(5_020).let { !it.left && !it.right })
    }

    @Test fun `dragging turns it, and a touch brings the picture's view back`() {
        val v = view()
        assertFalse(v.straighten())
        val was = v.shot(0).camera
        v.turn(300f, 0f); assertTrue(v.turned)
        v.run(2f); assertTrue(abs(Car3dCamera.turn(was.yaw, v.shot(0).camera.yaw)) > .5f)
        assertTrue(v.straighten()); assertFalse(v.turned)
        v.run(3f); assertTrue(v.shot(0).camera.near(was))
    }

    @Test fun `flicking coasts with inertia and settles back to idle`() {
        val v = view()
        val start = v.shot(0).camera.yaw
        v.fling(1_200f, 0f)
        assertTrue(v.turned)
        assertTrue("coasting", v.advance(1 / 30f))
        val mid = v.shot(0).camera.yaw
        assertTrue("moved", abs(Car3dCamera.turn(start, mid)) > .02f)
        v.run(3f)
        assertFalse("settled idle", v.advance(1 / 30f))
        assertTrue("coasted further", abs(Car3dCamera.turn(start, v.shot(0).camera.yaw)) > abs(Car3dCamera.turn(start, mid)))
    }

    @Test fun `doors swing open and front wheels steer smoothly`() {
        val v = view()
        v.doors(listOf(true, false, false, false))
        assertEquals("snaps on initial read", listOf(1f, 0f, 0f, 0f), v.shot(0).doors.toList())
        v.doors(listOf(false, true, false, false))
        assertTrue("animating", v.advance(.1f) && v.shot(0).doors[0] in .1f..0.95f && v.shot(0).doors[1] in .05f..0.9f)
        v.run(1f); assertEquals(listOf(0f, 1f, 0f, 0f), v.shot(0).doors.toList())

        v.steer(Math.toRadians(60.0).toFloat())
        v.run(1f)
        assertEquals("clamped to max steering lock", Math.toRadians(32.0).toFloat(), v.shot(0).steer, .01f)
        // Positive steering turns the front edge of a wheel (+z) to the left (+x)
        val m = Car3dMatrix.placeSteerRoll(floatArrayOf(0f, 0f, 0f), Math.toRadians(30.0).toFloat(), 0f)
        val frontEdge = Car3dMatrix.point(m, floatArrayOf(0f, 0f, .3f))
        assertTrue("turns left (+x): ${frontEdge[0]}", frontEdge[0] > .1f)

        // Drift chase camera reacts subtly to steering angle
        val baseCam = Car3dCamera.heroDriftRear(960f, 340f, 880f, 600f)
        v.placeHero(baseCam, animate = false)
        v.driftChase = true
        assertTrue("drift chase swings yaw with steering", abs(Car3dCamera.turn(baseCam.yaw, v.shot(0).camera.yaw)) > .05f)
    }

    // ── The home ──

    @Test fun `the home shows one 3D car, still there whatever is opened over it`() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            pass(50)
            val h = c.get().host!!; val car = h.stage.car3d
            assertFalse(h.stage.xrayMode)
            h.open(BetterPane.ENERGY); pass(400)
            assertTrue("see-through beside the charge", h.stage.xrayMode); assertSame(car, h.stage.car3d); assertTrue(car.isAttachedToWindow)
            h.climate(true); pass(400)
            assertFalse(h.stage.xrayMode); assertTrue(car.isAttachedToWindow)
        } finally { runCatching { c.pause().stop().destroy() } }
    }

    @Test fun `the choice kept in older backups is still sorted`() {
        assertTrue(Profiles.classified("car_3d_pages")); assertFalse(Profiles.isPersonal("car_3d_pages"))
    }
}