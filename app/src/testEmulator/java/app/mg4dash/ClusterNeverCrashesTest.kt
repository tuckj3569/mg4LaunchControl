package app.mg4dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import app.mg4dash.cluster.ClusterGaugeKind
import app.mg4dash.cluster.ClusterGaugeView
import app.mg4dash.cluster.ClusterHardware
import app.mg4dash.cluster.ClusterOverlayController
import app.mg4dash.cluster.ClusterPolicy
import app.mg4dash.cluster.ClusterSnapshot
import app.mg4dash.cluster.ClusterTab
import app.mg4dash.cluster.GuardedThread
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.energy.DrivePeak
import app.mg4dash.energy.PowerTrace
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftPowerGaugeView
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.SimpleGaugeView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowPausedLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Whatever happens on the 7" cluster, the app goes on: its window, its display, what is read and what is drawn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClusterNeverCrashesTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private val set get() = GaugeSet(prefs)

    // Robolectric declares a looper dead at its first exception: Android does not
    @Before fun loopersGoOn() = ShadowPausedLooper.setIgnoreUncaughtExceptions(true)
    @After fun loopersStop() = ShadowPausedLooper.setIgnoreUncaughtExceptions(false)

    @Before fun clean() { prefs.raw.edit().clear().commit(); ClusterHardware.simTab = ClusterTab.NAVIGATION.value }

    @After fun tearDown() {
        ClusterHardware.simTab = ClusterTab.NAVIGATION.value
        ClusterOverlayController.setNavTakeover(ctx, false)
        until("taken down") { !ClusterOverlayController.attached }
    }

    /** Waits for the cluster's own threads; the clock stands still in a test unless it is told to go on. */
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!ok()) { if (System.nanoTime() > end) throw AssertionError("never $what"); ShadowSystemClock.advanceBy(Duration.ofMillis(20)); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
    }

    private fun square(v: View = ClusterGaugeView(ctx)): View = v.apply {
        val exact = View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY)
        measure(exact, exact); layout(0, 0, 260, 260)
    }

    @Test fun aThreadThatOutlivesWhatIsThrownInIt() {
        val told = ArrayList<String>()
        val thread = GuardedThread("guarded") { synchronized(told) { told += it.message.orEmpty() }; error("even this one") }.apply { start() }
        val h = Handler(thread.looper); val done = CountDownLatch(1)
        h.post { throw IllegalStateException("one") }
        h.post { throw OutOfMemoryError("two") }
        h.post { throw NullPointerException("three") }
        h.post { done.countDown() }
        assertTrue("still there after them", done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("one", "two", "three"), synchronized(told) { told.toList() })
        thread.quitSafely(); thread.join(5_000)
        assertFalse("and ends when told to", thread.isAlive)
    }

    @Test fun itComesBackLaterAndLaterButAlways() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L), (1..6).map(ClusterPolicy::retryAfterMs))
        assertEquals(15_000L, ClusterPolicy.retryAfterMs(Int.MAX_VALUE)); assertEquals(1_000L, ClusterPolicy.retryAfterMs(0))
    }

    /** The window stays: hidden it is transparent, for the car's own page to be seen. */
    @Test fun hiddenIsTransparentNotBlack() {
        val v = ClusterGaugeView(ctx); square(v)
        val bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888)
        val snap = ClusterHardware.demoSnapshot(ctx, set.spot(GaugePlace.CLUSTER), 0L)
        fun corner(): Int { bmp.eraseColor(0); v.draw(Canvas(bmp)); return bmp.getPixel(2, 2) }
        for (kind in ClusterGaugeKind.entries) {
            v.bind(kind, snap, 0L); assertEquals("$kind", ClusterGaugeView.CLUSTER_BG, corner())
            v.hide(); assertTrue(v.hidden); corner()
            assertTrue("$kind: nothing left of it", (0 until 260 step 4).all { x -> (0 until 260 step 4).all { y -> bmp.getPixel(x, y) == 0 } })
        }
    }

    @Test fun whatDrawingThrowsGoesNoFurther() {
        val v = ClusterGaugeView(ctx)
        v.addView(object : View(ctx) { override fun onDraw(c: Canvas) { c.save(); c.scale(0f, 0f); throw IllegalArgumentException("a gauge") } }); square(v)
        val bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888); val c = Canvas(bmp)
        v.bind(ClusterGaugeKind.DRIFT_POWER, ClusterHardware.demoSnapshot(ctx, set.spot(GaugePlace.CLUSTER), 0L), 0L)
        assertTrue("told by itself, as any view", runCatching { v.draw(Canvas(bmp)) }.exceptionOrNull() is IllegalArgumentException)
        var told: Throwable? = null; v.drawFailed = { told = it }
        val saves = c.saveCount; v.draw(c)
        assertEquals("a gauge", told!!.message); assertEquals("the canvas is given back as it was", saves, c.saveCount)
        for (at in listOf(2, 130, 257)) assertEquals("black, nothing half drawn", ClusterGaugeView.CLUSTER_BG, bmp.getPixel(at, at))
    }

    /** What a car can answer while it wakes, changes mode or is switched off: nothing, or nonsense. */
    @Test fun everyGaugeWithEveryOddReading() {
        val spot = set.spot(GaugePlace.CLUSTER); val base = ClusterHardware.demoSnapshot(ctx, spot, 0L)
        val v = ClusterGaugeView(ctx); square(v)
        // The Vehicle page's own, on the main thread
        val dial = DriftPowerGaugeView(ctx); val simple = SimpleGaugeView(ctx); square(dial); square(simple)
        val bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888); fun c() = Canvas(bmp)
        val odd = listOf(null, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -0f, 1e30f, -1e30f, 999f, -999f)
        val wrong = ArrayList<String>()
        for (g in Gauge.entries) for (strip in g.strips) for (peak in listOf(false, true)) {
            val theme = GaugeLook().with(g, strip).withPeak(g, peak).theme(g, DriftGaugeThemes.MODE_SPORT)
            val snaps = odd.map { x -> "all $x" to ClusterSnapshot(powerKw = x, packVolts = x, packAmps = x, battery12V = x, speedKmh = x, socPercent = x, tripAvgPer100 = x, consPer100 = x, driftTheme = theme,
                    energy = DriveEnergy(lastKms = List(20) { x ?: 0f }, tripPer100 = x, nowPer100 = x, power = List(120) { x }, volts = List(120) { x }, peak = x?.let { DrivePeak(it, List(17) { _ -> x }) })) } +
                ("nothing read" to ClusterSnapshot(driftTheme = theme)) + ("no look" to base.copy(driftTheme = null)) + ("charging" to base.copy(charging = true, driftTheme = theme))
            for ((what, s) in snaps) try {
                if (g.dial) { dial.energy = s.energy; dial.setThemeForTest(theme); dial.setSnapshotForTest(DriftGaugeMath.DriftGaugeTelemetry(s.powerKw, s.packAmps, s.consPer100, s.tripAvgPer100, speedKmh = s.speedKmh)); dial.draw(c()) }
                else { simple.kind = g.kind; simple.theme = theme; simple.snapshot = s; simple.draw(c()) }
            } catch (e: Throwable) { wrong += "page $g $strip peak=$peak $what: $e at ${e.stackTrace.firstOrNull { "mg4dash" in it.className }}" }
            for ((what, s) in snaps) for (ms in listOf(0L, 360L)) try { v.bind(g.onCluster, s, ms); v.draw(c()) } catch (e: Throwable) { wrong += "$g $strip peak=$peak $what: $e at ${e.stackTrace.firstOrNull { "mg4dash" in it.className }}" }
        }
        for (x in odd) try { v.bind(ClusterGaugeKind.CHARGING, base.copy(charging = true, socPercent = x, powerKw = x, socExact = false), 0L); v.draw(c()) } catch (e: Throwable) { wrong += "charge $x: $e" }
        assertEquals("${wrong.size} fail:\n" + wrong.distinctBy { it.substringAfter(": ") }.take(12).joinToString("\n"), 0, wrong.size)
    }

    /** One bad reading of the current does not become the drive's highest power. */
    @Test fun aReadingWithoutEndIsNone() {
        PowerTrace.clearForTest()
        try {
            PowerTrace.add(1_000L, 40f, 50f, 380f); PowerTrace.add(2_000L, Float.POSITIVE_INFINITY, 50f, 380f); PowerTrace.add(3_000L, Float.NaN, 50f, Float.NaN); PowerTrace.add(4_000L, 60f, 50f, Float.NaN)
            PowerTrace.seen(4_500L, Float.POSITIVE_INFINITY)
            assertEquals(60f, PowerTrace.peak()!!.kw)
            assertTrue(PowerTrace.kw(4_000L).all { it == null || it.isFinite() }); assertTrue(PowerTrace.volts(4_000L).all { it == null || it.isFinite() })
        } finally { PowerTrace.clearForTest() }
    }

    /** The Vehicle page draws on the main thread, the cluster on its own: neither disturbs the other. */
    @Test fun twoThreadsDrawTheSameDialAtOnce() {
        val spot = set.spot(GaugePlace.CLUSTER)
        val shots = listOf(Gauge.ARC to -30f, Gauge.DRIFT to 120f).map { (g, kw) ->
            ClusterHardware.demoSnapshot(ctx, spot, 0L).copy(powerKw = kw, driftTheme = GaugeLook().theme(g, DriftGaugeThemes.MODE_SPORT))
        }
        fun drawn(v: ClusterGaugeView, s: ClusterSnapshot, bmp: Bitmap) { bmp.eraseColor(0); v.bind(ClusterGaugeKind.DRIFT_POWER, s, 0L); v.draw(Canvas(bmp)) }
        fun new() = ClusterGaugeView(ctx).also { square(it) }
        val alone = shots.map { s -> Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888).also { drawn(new(), s, it) } }
        val wrong = AtomicReference<String>(); val go = CountDownLatch(1)
        val threads = shots.mapIndexed { i, s -> Thread {
            Looper.prepare(); val v = new(); val bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888); go.await()
            try { repeat(250) { drawn(v, s, bmp); if (!bmp.sameAs(alone[i])) wrong.compareAndSet(null, "drawing $i, time $it: not the same") } } catch (e: Throwable) { wrong.compareAndSet(null, "$e") }
        }.apply { start() } }
        go.countDown(); threads.forEach { it.join(60_000) }
        assertNull(wrong.get(), wrong.get())
    }

    /** The cluster's pages, gauges and drive modes gone through while its display comes and goes: one window, never on the main thread. */
    @Test fun theWindowFollowsItsDisplayAndKeepsItsSurface() {
        set.gauges = Gauge.entries
        val first = ShadowDisplayManager.addDisplay("w800dp-h480dp-mdpi")
        ClusterOverlayController.setNavTakeover(ctx, true)
        until("shown") { ClusterOverlayController.isGaugeVisible() }
        val window = ClusterOverlayController.viewForTest!!
        until("drawn once") { window.isAttachedToWindow }
        assertTrue("not on the main thread", window.handler.looper !== Looper.getMainLooper())
        assertFalse("drawn by the processor", window.isHardwareAccelerated)

        for (tab in listOf(ClusterTab.TRIP_COMPUTER, ClusterTab.NAVIGATION, ClusterTab.MEDIA, ClusterTab.NAVIGATION, ClusterTab.WARNINGS, ClusterTab.NAVIGATION)) {
            ClusterHardware.simTab = tab.value; ClusterOverlayController.nudge()
            val nav = tab == ClusterTab.NAVIGATION
            until("$tab") { window.hidden == !nav && ClusterOverlayController.isGaugeVisible() == nav }
            assertEquals("the window itself is never hidden: it keeps its surface", View.VISIBLE, window.visibility)
            assertNotNull(ClusterOverlayController.cycleGauge(ctx, +1))
        }
        assertEquals("the same window all along", window, ClusterOverlayController.viewForTest)

        ShadowDisplayManager.removeDisplay(first)
        until("gone with its display") { !ClusterOverlayController.attached }
        ShadowDisplayManager.addDisplay("w800dp-h480dp-mdpi")
        until("back with it") { ClusterOverlayController.attached && ClusterOverlayController.isGaugeVisible() }
    }

    /** What Android 9 does when the display goes away under the window: it throws in its own code, on the window's thread. */
    @Test fun aWindowThatFailsComesBack() {
        ShadowDisplayManager.addDisplay("w800dp-h480dp-mdpi")
        ClusterOverlayController.setNavTakeover(ctx, true)
        until("shown") { ClusterOverlayController.isGaugeVisible() }
        val window = ClusterOverlayController.viewForTest!!
        until("drawn once") { window.isAttachedToWindow }
        window.handler.post { throw NullPointerException("Attempt to invoke virtual method 'int android.view.Display.getDisplayId()' on a null object reference") }
        until("another one") { ClusterOverlayController.viewForTest.let { it != null && it !== window } }
        until("shown again") { ClusterOverlayController.isGaugeVisible() && ClusterOverlayController.viewForTest?.isAttachedToWindow == true }
        assertTrue("its thread still there", ClusterOverlayController.viewForTest!!.handler.looper.thread.isAlive)
    }
}
