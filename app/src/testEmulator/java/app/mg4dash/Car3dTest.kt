package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dModel
import app.mg4dash.showroom.Car3dScene
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.CarFloor
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarStage
import app.mg4dash.showroom.FloorOverlay
import app.mg4dash.showroom.PaintShop
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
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

/** The car in 3D on the Vehicle page: only when chosen, at the picture's own place, still when the car is, and the picture whenever it cannot be. */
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
    private fun stageOf(a: VehicleActivity) = a.javaClass.getDeclaredField("stage").apply { isAccessible = true }.get(a) as CarStage
    private fun <T : View> find(v: View, c: Class<T>): T? =
        if (c.isInstance(v)) c.cast(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), c) } }
    /** As when its first picture reaches the screen: there is no graphics chip here. */
    private fun shows(v: Car3dView, on: Boolean) { Car3dView::class.java.getDeclaredMethod("setShowing", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(v, on) }

    private fun page(test: (VehicleActivity, CarStage) -> Unit) {
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup()
        try { lay(c.get().window.decorView); pass(50); test(c.get(), stageOf(c.get())) } finally { c.pause().stop().destroy() }
    }

    // ── The model ──

    @Test fun `the packed car has every part the app moves or lights, and nothing out of its bounds`() {
        val m = Car3dModel.get(ctx)
        val names = m.parts.map { it.name }
        assertEquals("names once each", names.size, names.toSet().size)
        for (n in Car3dScene.WHEELS + Car3dScene.WINDOWS + listOf("suspension", "body", "headlights", "daytime_lights", "tail_lights", "brake_lights", "spoiler_brake_light",
            "indicators_left", "indicators_right", "mirror_indicator_left", "mirror_indicator_right"))
            assertTrue(n, n in names)
        val uses = m.parts.flatMap { it.draws }.map { it.use }.toSet()
        assertEquals("every material", Car3dModel.Use.entries.toSet(), uses)
        val vertices = m.vertices.capacity() / Car3dModel.VERTEX_BYTES
        val index = m.indices.duplicate().order(m.indices.order()).asShortBuffer()
        var triangles = 0
        m.parts.forEachIndexed { i, p ->
            assertTrue("${p.name} after its parent", p.parent < i)
            for (d in p.draws) {
                assertTrue(d.index >= 0 && d.index + d.count <= index.capacity() && d.count % 3 == 0)
                val last = (d.index until d.index + d.count).maxOf { index[it].toInt() and 0xFFFF }
                assertTrue("${p.name}: vertex ${d.vertex + last} of $vertices", d.vertex + last < vertices)
                triangles += d.count / 3
            }
            if (p.draws.any { it.use.light }) assertTrue("${p.name} glows somewhere", p.glows.isNotEmpty())
        }
        // The spoiler's brake light: one spot, in the middle of the car
        val high = m.parts.first { it.name == "spoiler_brake_light" }
        assertEquals(listOf(Car3dModel.Use.BRAKE), high.draws.map { it.use }); assertEquals(1, high.glows.size); assertEquals(0f, high.glows[0].at[0], .005f); assertFalse(high.glows[0].front)
        // The head unit draws this many; a much heavier model has to be measured on it first
        assertTrue("$triangles triangles", triangles in 50_000..100_000)
    }

    // ── Where it is seen from ──

    @Test fun `it stands exactly where the picture does, in both views`() {
        for ((q, view, w) in listOf(Triple(true, PaintShop.View.Q34, 1600f), Triple(false, PaintShop.View.SIDE, 1840f))) {
            val left = 40f; val top = -25f; val width = 900f; val k = width / w
            val camera = Car3dCamera.of(q, left, top, width)
            for ((x, y) in CarFloor.WHEELS) {
                val (u, v) = CarFloor.project(view, x, y)!!
                // The floor's y goes backwards, the model's z forwards
                val (px, py) = camera.shows(x, 0f, -y)
                assertEquals("$view across at $x, $y", left + u * k, px, 1.2f)
                assertEquals("$view down at $x, $y", top + v * k, py, 1.2f)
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

    // ── The setting ──

    @Test fun `off by default, and the same for every profile`() {
        assertFalse(Prefs(ctx).car3d)
        assertTrue(Profiles.classified("car_3d")); assertFalse(Profiles.isPersonal("car_3d"))
        page { _, stage -> assertNull(stage.car3d); assertTrue(stage.pictureShown); assertEquals(View.VISIBLE, stage.car.visibility) }
    }

    @Test fun `on, the 3D car takes the picture's place and gives it back`() {
        Prefs(ctx).car3d = true
        VehicleActivity.motionReader = { Triple(1, 30f, 4500) }
        page { a, stage ->
            val v = stage.car3d!!; val floor = find(a.window.decorView, FloorOverlay::class.java)!!
            assertFalse("waited for", stage.pictureShown); assertEquals(View.INVISIBLE, stage.car.visibility)
            shows(v, true); pass(600)
            for (hidden in listOf(stage.car, stage.lights, stage.motion, floor)) assertEquals(View.INVISIBLE, hidden.visibility)
            assertEquals("the labels are the page's own", 1f, stage.front.view.alpha, 0f)
            assertTrue("it follows the car", v.shot(0).braking)
            assertFalse("the picture's own stands still", stage.motion.turning || stage.motion.shownBrake)
            // Turned, the tyres' labels are no longer under its wheels
            v.turn(200f, 0f); assertEquals(0f, stage.front.view.alpha, 0f); v.straighten(); assertEquals(1f, stage.front.view.alpha, 0f)
            // Something over the page: its surface would be above it
            a.covered(true); assertEquals(View.INVISIBLE, v.visibility); assertTrue(stage.pictureShown)
            a.covered(false); assertEquals(View.VISIBLE, v.visibility)
            stage.use3d(false)
            assertNull(stage.car3d); assertTrue(stage.pictureShown); assertNull(find(stage, Car3dView::class.java))
            for (back in listOf(stage.car, stage.lights, stage.motion, floor)) assertEquals(View.VISIBLE, back.visibility)
            pass(600); assertTrue("alive again", stage.motion.turning && stage.motion.shownBrake)
        }
    }

    @Test fun `never drawn, the picture is there`() {
        Prefs(ctx).car3d = true
        page { _, stage ->
            assertNotNull(stage.car3d); assertFalse(stage.pictureShown)
            pass(3_000)
            assertTrue("the picture after a while", stage.pictureShown); assertEquals(View.VISIBLE, stage.car.visibility)
            shows(stage.car3d!!, true); assertFalse("late, but there", stage.pictureShown)
        }
    }

    @Test fun `while the page is away nothing is waited for, nor the picture set going`() {
        Prefs(ctx).car3d = true
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup()
        try {
            lay(c.get().window.decorView); pass(50)
            val stage = stageOf(c.get()); shows(stage.car3d!!, true); assertFalse(stage.pictureShown)
            // Its surface goes with the page
            c.pause().stop(); shows(stage.car3d!!, false)
            pass(10_000); assertFalse("the picture stays still", stage.pictureShown || stage.motion.turning)
            c.start().resume(); pass(100); assertFalse("the 3D car first", stage.pictureShown)
            pass(3_000); assertTrue("the picture if it is late", stage.pictureShown)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun `it cannot be drawn here, the picture is there at once`() {
        Prefs(ctx).car3d = true
        page { a, stage ->
            val v = stage.car3d!!; assertFalse(stage.pictureShown)
            Car3dView::class.java.getDeclaredMethod("giveUp").apply { isAccessible = true }.invoke(v)
            assertTrue(stage.pictureShown && v.failed); assertEquals(View.VISIBLE, stage.car.visibility); assertEquals(View.GONE, v.visibility)
            // And for good: not tried again under it
            a.covered(true); a.covered(false); assertEquals(View.GONE, v.visibility); assertTrue(stage.pictureShown)
        }
    }

    @Test fun `turned on in the settings, it is there on the way back to the page`() {
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup()
        try {
            pass(50); assertNull(stageOf(c.get()).car3d)
            c.pause().stop(); Prefs(ctx).car3d = true
            c.start().resume(); pass(50); assertNotNull(stageOf(c.get()).car3d)
        } finally { c.pause().stop().destroy() }
    }
}
